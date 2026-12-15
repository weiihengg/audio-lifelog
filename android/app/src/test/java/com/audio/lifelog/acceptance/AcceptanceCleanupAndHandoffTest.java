package com.audio.lifelog.acceptance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.audiocapture.MetadataJson;
import com.audio.lifelog.audiocapture.PartMetadata;
import com.audio.lifelog.audiocapture.RecorderConfiguration;
import com.audio.lifelog.audiocapture.RecordingCodec;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.dashboard.AuditPlayer;
import com.audio.lifelog.dashboard.DashboardController;
import com.audio.lifelog.dashboard.DashboardUi;
import com.audio.lifelog.dashboard.FinalizedSession;
import com.audio.lifelog.dashboard.FinalizedSessionScanner;
import com.audio.lifelog.dashboard.MediaPlayerControl;
import com.audio.lifelog.dashboard.SessionDeleter;
import com.audio.lifelog.retention.RetentionPruner;
import com.audio.lifelog.settings.RetentionPolicy;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SettingsRepository;
import com.audio.lifelog.settings.WorkstationAddress;
import com.audio.lifelog.sync.FileSha256;
import com.audio.lifelog.sync.RetryPolicy;
import com.audio.lifelog.sync.SyncCoordinator;
import com.audio.lifelog.sync.SyncJob;
import com.audio.lifelog.sync.SyncRecord;
import com.audio.lifelog.sync.SyncStatus;
import com.audio.lifelog.sync.SyncTarget;
import com.audio.lifelog.sync.UploadResponse;
import com.audio.lifelog.updates.ReleaseFixtures;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stage 3 of the v0.0.3 acceptance run. Verifies the receiver's dual-digest receipt via
 * {@link SyncCoordinator}, observes the real Pending -> Synced -> Audio pruned transitions through
 * {@link DashboardController}, and runs manual cleanup ({@link DashboardController#cleanUpNow()})
 * leaving PENDING and FAILED parts untouched.
 */
public class AcceptanceCleanupAndHandoffTest {
    private static final String SESSION = AcceptanceArtifacts.SESSION;
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-11-23T02:00:00Z"), ZoneOffset.UTC);

    @Rule
    public TemporaryFolder fallback = new TemporaryFolder();

    @Test
    public void receiverReceipt_movesBadgeThenManualCleanupRemovesOnlySyncedAudio()
            throws Exception {
        boolean fromChain = AcceptanceArtifacts.hasV003Dir();
        Path root = AcceptanceArtifacts.v003Root(fallback.getRoot().toPath());
        RecordingStore store = new RecordingStore(fallback.newFolder("cleanup-store"));

        String digest;
        String metadataDigest;
        String token;
        if (fromChain) {
            String receipt = AcceptanceArtifacts.read(root, "03-receiver/verified.json");
            assertEquals("verified", AcceptanceArtifacts.field(receipt, "status"));
            assertEquals(SESSION, AcceptanceArtifacts.field(receipt, "sessionId"));
            assertEquals("true", AcceptanceArtifacts.field(receipt, "metadataDigestVerifiedOnReceiver"));
            assertEquals("true", AcceptanceArtifacts.field(receipt, "apkDigestVerified"));
            String offload = AcceptanceArtifacts.read(root, "02-offload.json");
            digest = AcceptanceArtifacts.field(offload, "audioSha256");
            metadataDigest = AcceptanceArtifacts.field(offload, "metadataSha256");
            assertEquals(digest, AcceptanceArtifacts.field(receipt, "sha256"));
            assertEquals(metadataDigest, AcceptanceArtifacts.field(receipt, "metadataSha256"));
            String requestJson = AcceptanceArtifacts.read(root, "02-upload-bundle/request.json");
            token = AcceptanceArtifacts.field(requestJson, "token");
            String update = AcceptanceArtifacts.read(root, "05-update.json");
            byte[] cached = Files.readAllBytes(root.resolve("05-update/update-bytes.bin"));
            assertEquals(AcceptanceArtifacts.field(update, "apkSha256"),
                    ReleaseFixtures.sha256(cached));

            Path bundleAudio = root.resolve("02-upload-bundle/part01.opus");
            for (int part = 1; part <= 3; part++) {
                File partFile = store.partFile(AcceptanceArtifacts.START_MILLIS, SESSION, part,
                        ZoneOffset.UTC);
                Files.createDirectories(partFile.getParentFile().toPath());
                Files.copy(bundleAudio, partFile.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Files.copy(root.resolve("04-cleanup/companion-" + part + ".json"),
                        store.metadataFileFor(partFile).toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } else {
            token = "standalone-acceptance-token";
            byte[] fixture = Files.readAllBytes(
                    AcceptanceArtifacts.source("android/app/src/test/resources/acceptance/part01.opus"));
            for (int part = 1; part <= 3; part++) {
                File partFile = store.partFile(AcceptanceArtifacts.START_MILLIS, SESSION, part,
                        ZoneOffset.UTC);
                Files.createDirectories(partFile.getParentFile().toPath());
                Files.write(partFile.toPath(), fixture);
                RecorderConfiguration config = new RecorderConfiguration(
                        RecorderConfiguration.AUDIO_SOURCE_VOICE_RECOGNITION,
                        RecorderConfiguration.OUTPUT_FORMAT_OGG,
                        RecorderConfiguration.AUDIO_ENCODER_OPUS, 16000, 1, 32000);
                PartMetadata meta = new PartMetadata(SESSION, part,
                        AcceptanceArtifacts.START_MILLIS,
                        AcceptanceArtifacts.START_MILLIS + 60_000L, ZoneOffset.UTC, 60L, 0,
                        fixture.length, config);
                store.writeMetadataAtomic(partFile, MetadataJson.serialize(meta));
            }
            File part1 = store.partFile(AcceptanceArtifacts.START_MILLIS, SESSION, 1,
                    ZoneOffset.UTC);
            digest = FileSha256.hex(part1);
            metadataDigest = FileSha256.hex(store.metadataFileFor(part1));
        }

        File syncedAudio = store.partFile(AcceptanceArtifacts.START_MILLIS, SESSION, 1,
                ZoneOffset.UTC);
        File pendingAudio = store.partFile(AcceptanceArtifacts.START_MILLIS, SESSION, 2,
                ZoneOffset.UTC);
        File failedAudio = store.partFile(AcceptanceArtifacts.START_MILLIS, SESSION, 3,
                ZoneOffset.UTC);
        assertTrue(syncedAudio.isFile() && pendingAudio.isFile() && failedAudio.isFile());

        AcceptanceStateStore stateStore = new AcceptanceStateStore();
        stateStore.put(SyncRecord.failed(SESSION, 3, "TIMEOUT", AcceptanceArtifacts.START_MILLIS));
        Settings manual = Settings.defaults().toBuilder()
                .workstation(WorkstationAddress.manual("127.0.0.1", 8765))
                .preSharedToken(token)
                .retentionPolicy(RetentionPolicy.MANUAL_ONLY)
                .build();
        DashboardController controller = new DashboardController(
                store, new AuditPlayer(new NoopMediaControl(), store), new SessionDeleter(store),
                new QuietUi(), stateStore, onResult -> { },
                new RetentionPruner(CLOCK, store),
                new SettingsRepository() {
                    @Override public Settings load() { return manual; }
                    @Override public void save(Settings s) { }
                });

        List<FinalizedSession> rows = new FinalizedSessionScanner(store).scan();
        FinalizedSession row1 = rows.stream()
                .filter(s -> s.sessionId().equals(SESSION) && s.partNumber() == 1)
                .findFirst().orElseThrow();
        String badgeBefore = controller.badgeFor(row1).text();
        assertEquals("Pending", badgeBefore);

        // First reject a receipt whose metadata digest disagrees, then apply the real receipt.
        SyncCoordinator mismatchCoordinator = new SyncCoordinator(request ->
                UploadResponse.of(200, "verified", digest, "0".repeat(64)),
                stateStore, RetryPolicy.bounded(1, 0L), ignored -> { }, CLOCK);
        assertEquals(SyncStatus.FAILED, mismatchCoordinator.sync(new SyncJob(
                SESSION, 1, syncedAudio, row1.metadataFile(), SyncTarget.of("127.0.0.1", 8765)),
                manual));
        assertEquals("Failed", controller.badgeFor(row1).text());
        assertEquals("METADATA_DIGEST_MISMATCH", stateStore.get(SESSION, 1).detail());

        SyncCoordinator verifiedCoordinator = new SyncCoordinator(request -> {
            assertEquals(digest, request.audioSha256());
            assertEquals(metadataDigest, request.metadataSha256());
            return UploadResponse.of(200, "verified", digest, metadataDigest);
        }, stateStore, RetryPolicy.bounded(1, 0L), ignored -> { }, CLOCK);
        assertEquals(SyncStatus.SYNCED, verifiedCoordinator.sync(new SyncJob(
                SESSION, 1, syncedAudio, row1.metadataFile(), SyncTarget.of("127.0.0.1", 8765)),
                manual));
        String badgeAfter = controller.badgeFor(row1).text();
        assertEquals("Synced", badgeAfter);

        Map<String, Object> badgeTrace = new LinkedHashMap<>();
        badgeTrace.put("stage", "04-cleanup");
        badgeTrace.put("badgeBefore", badgeBefore);
        badgeTrace.put("badgeAfter", badgeAfter);
        badgeTrace.put("transitionObservedFromReceipt", true);
        badgeTrace.put("metadataMismatchRejected", true);
        badgeTrace.put("receiverSha256", digest);
        badgeTrace.put("receiverMetadataSha256", metadataDigest);
        AcceptanceArtifacts.writeJson(root, "04-badge.json", AcceptanceJson.value(badgeTrace));

        RetentionPruner pruner = new RetentionPruner(CLOCK, store);
        assertEquals("automatic pass is a no-op in MANUAL_ONLY", 0,
                pruner.prune(manual, stateStore));
        assertEquals("manual cleanup deletes only the SYNCED audio part", 1,
                controller.cleanUpNow());
        assertFalse("synced audio is deleted", syncedAudio.exists());
        assertTrue("unsynced audio is retained", pendingAudio.isFile() && failedAudio.isFile());

        String companion = new String(Files.readAllBytes(
                store.metadataFileFor(syncedAudio).toPath()), StandardCharsets.UTF_8);
        assertEquals("true", AcceptanceArtifacts.field(companion, "audio_pruned"));
        FinalizedSession prunedRow1 = new FinalizedSessionScanner(store).scan().stream()
                .filter(s -> s.sessionId().equals(SESSION) && s.partNumber() == 1)
                .findFirst().orElseThrow();
        assertEquals("Audio pruned", controller.badgeFor(prunedRow1).text());
        assertEquals("a repeated cleanup removes nothing", 0, controller.cleanUpNow());

        Map<String, Object> cleanup = new LinkedHashMap<>();
        cleanup.put("stage", "04-cleanup-result");
        cleanup.put("automaticRemoved", 0);
        cleanup.put("onDemandRemoved", 1);
        cleanup.put("syncedAudioDeleted", !syncedAudio.exists());
        cleanup.put("pendingAudioRetained", pendingAudio.isFile());
        cleanup.put("failedAudioRetained", failedAudio.isFile());
        cleanup.put("companionRetained", store.metadataFileFor(syncedAudio).isFile());
        cleanup.put("companionAudioPruned", "true");
        cleanup.put("badgeAfterCleanup", controller.badgeFor(prunedRow1).text());
        cleanup.put("repeatedTapRemoved", 0);
        AcceptanceArtifacts.writeJson(root, "04-cleanup-result.json",
                AcceptanceJson.value(cleanup));
    }

    private static final class QuietUi implements DashboardUi {
        @Override public void showSessions(List<FinalizedSession> sessions) { }
        @Override public void showEmptyState() { }
        @Override public void showSelected(FinalizedSession session) { }
        @Override public void showPlayback(int p, int d, RecordingCodec c) { }
        @Override public void showStatus(String message) { }
        @Override public void confirmDelete(FinalizedSession session, Runnable onConfirmed) { }
    }

    private static final class NoopMediaControl implements MediaPlayerControl {
        @Override public void setDataSource(String path) { }
        @Override public void prepare() { }
        @Override public void start() { }
        @Override public void pause() { }
        @Override public void seekTo(int milliSeconds) { }
        @Override public int getCurrentPosition() { return 0; }
        @Override public int getDuration() { return 0; }
        @Override public boolean isPlaying() { return false; }
        @Override public void reset() { }
        @Override public void release() { }
    }
}
