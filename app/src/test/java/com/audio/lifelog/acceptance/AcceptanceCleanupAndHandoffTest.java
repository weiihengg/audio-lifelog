package com.audio.lifelog.acceptance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.dashboard.SyncBadge;
import com.audio.lifelog.retention.RetentionPruner;
import com.audio.lifelog.settings.RetentionPolicy;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.sync.SyncRecord;
import com.audio.lifelog.sync.SyncStateStore;
import com.audio.lifelog.sync.SyncStatus;
import com.audio.lifelog.updates.ReleaseFixtures;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stage 3 of the v0.0.3 acceptance run. It consumes the receiver's real receipt, records the
 * verified transfer state, and observes the manual cleanup button's one pruner removing only
 * SYNCED audio. It also re-hashes the APK bytes the Python stage independently checked.
 */
public class AcceptanceCleanupAndHandoffTest {
    private static final String SESSION = AcceptanceArtifacts.SESSION;
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-11-23T02:00:00Z"), ZoneOffset.UTC);

    @Test
    public void receiverReceipt_movesBadgeThenManualCleanupRemovesOnlySyncedAudio()
            throws Exception {
        Path root = AcceptanceArtifacts.root();
        String receipt = AcceptanceArtifacts.read("03-receiver/verified.json");
        assertEquals("verified", AcceptanceArtifacts.field(receipt, "status"));
        assertEquals(SESSION, AcceptanceArtifacts.field(receipt, "sessionId"));
        String offload = AcceptanceArtifacts.read("02-offload.json");
        String digest = AcceptanceArtifacts.field(offload, "audioSha256");
        assertEquals(digest, AcceptanceArtifacts.field(receipt, "sha256"));
        assertEquals("true", AcceptanceArtifacts.field(receipt, "metadataDigestCheckedFromBundle"));
        assertEquals("true", AcceptanceArtifacts.field(receipt, "apkDigestVerified"));

        // SyncBadge text is production code, but the PENDING -> SYNCED state change is seeded by
        // the join fixture. This record binds the receiver-backed digest; it is not an observed
        // production receipt-to-badge transition.
        Map<String, Object> badgeTrace = new LinkedHashMap<>();
        badgeTrace.put("stage", "04-cleanup");
        badgeTrace.put("badgeBefore", SyncBadge.from(SyncStatus.PENDING).text());
        badgeTrace.put("badgeAfter", SyncBadge.from(SyncStatus.SYNCED).text());
        badgeTrace.put("transitionObservedFromReceipt", false);
        badgeTrace.put("receiverSha256", digest);
        AcceptanceArtifacts.writeJson("04-badge.json", AcceptanceJson.value(badgeTrace));

        AcceptanceStateStore stateStore = new AcceptanceStateStore();
        for (int part = 1; part <= 3; part++) {
            String record = AcceptanceArtifacts.read("04-cleanup/state-" + part + ".json");
            stateStore.put(new SyncRecord(SESSION, part,
                    SyncStatus.valueOf(AcceptanceArtifacts.field(record, "status")),
                    AcceptanceArtifacts.field(record, "detail"),
                    AcceptanceArtifacts.field(record, "audioSha256"),
                    Long.parseLong(AcceptanceArtifacts.field(record, "updatedAtMillis"))));
        }
        assertEquals(SyncStatus.SYNCED, stateStore.get(SESSION, 1).status());
        assertEquals(SyncStatus.PENDING, stateStore.get(SESSION, 2).status());
        assertEquals(SyncStatus.FAILED, stateStore.get(SESSION, 3).status());

        RecordingStore store = new RecordingStore(root.resolve("04-cleanup/store").toFile());
        File syncedAudio = store.partFile(AcceptanceArtifacts.START_MILLIS, SESSION, 1, ZoneOffset.UTC);
        File pendingAudio = store.partFile(AcceptanceArtifacts.START_MILLIS, SESSION, 2, ZoneOffset.UTC);
        File failedAudio = store.partFile(AcceptanceArtifacts.START_MILLIS, SESSION, 3, ZoneOffset.UTC);
        // A previous acceptance run (or a different JUnit class order) may already have pruned
        // part 1. Restore the three parts from the committed bundle so this stage is idempotent.
        Path bundleAudio = root.resolve("02-upload-bundle/part01.opus");
        int partNumber = 1;
        for (File part : List.of(syncedAudio, pendingAudio, failedAudio)) {
            ensurePart(store, part, bundleAudio,
                    root.resolve("04-cleanup/companion-" + partNumber + ".json"));
            partNumber++;
        }
        assertTrue(syncedAudio.isFile() && pendingAudio.isFile() && failedAudio.isFile());

        // MANUAL_ONLY: the tap itself is the rule, and the automatic pass stays a no-op.
        Settings manual = Settings.defaults().toBuilder()
                .retentionPolicy(RetentionPolicy.MANUAL_ONLY).build();
        RetentionPruner pruner = new RetentionPruner(CLOCK, store);
        assertEquals("the automatic pass never prunes in MANUAL_ONLY", 0,
                pruner.prune(manual, stateStore));
        assertEquals("exactly one SYNCED part removed on demand", 1,
                pruner.pruneNow(manual, stateStore));
        assertFalse("synced audio is deleted", syncedAudio.exists());
        assertTrue("unsynced audio is retained", pendingAudio.isFile() && failedAudio.isFile());
        String companion = new String(Files.readAllBytes(store.metadataFileFor(syncedAudio).toPath()),
                java.nio.charset.StandardCharsets.UTF_8);
        assertEquals("the audit record stays and is flagged", "true",
                AcceptanceArtifacts.field(companion, "audio_pruned"));

        // One more honest tap: no eligible audio remains, so no second deletion is claimed.
        assertEquals("a repeated cleanup removes nothing", 0, pruner.pruneNow(manual, stateStore));

        String update = AcceptanceArtifacts.read("05-update.json");
        byte[] cached = Files.readAllBytes(root.resolve("05-update/update-bytes.bin"));
        assertEquals(AcceptanceArtifacts.field(update, "apkSha256"),
                ReleaseFixtures.sha256(cached));

        Map<String, Object> cleanup = new LinkedHashMap<>();
        cleanup.put("stage", "04-cleanup-result");
        cleanup.put("automaticRemoved", 0);
        cleanup.put("onDemandRemoved", 1);
        cleanup.put("syncedAudioDeleted", !syncedAudio.exists());
        cleanup.put("pendingAudioRetained", pendingAudio.isFile());
        cleanup.put("failedAudioRetained", failedAudio.isFile());
        cleanup.put("companionRetained", store.metadataFileFor(syncedAudio).isFile());
        cleanup.put("companionAudioPruned", "true");
        cleanup.put("repeatedTapRemoved", 0);
        AcceptanceArtifacts.writeJson("04-cleanup-result.json", AcceptanceJson.value(cleanup));
    }

    private static void ensurePart(RecordingStore store, File part, Path audio, Path metadata)
            throws Exception {
        if (!part.isFile()) {
            Files.createDirectories(part.getParentFile().toPath());
            Files.copy(audio, part.toPath());
        }
        File companion = store.metadataFileFor(part);
        if (!companion.isFile()) {
            Files.createDirectories(companion.getParentFile().toPath());
            Files.copy(metadata, companion.toPath());
        }
    }
}
