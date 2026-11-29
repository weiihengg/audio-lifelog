package com.audio.lifelog.dashboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.acceptance.AcceptanceArtifacts;
import com.audio.lifelog.acceptance.AcceptanceJson;
import com.audio.lifelog.acceptance.AcceptanceStateStore;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.retention.RetentionPruner;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SettingsRepository;
import com.audio.lifelog.settings.WorkstationAddress;
import com.audio.lifelog.sync.SyncCoordinator;
import com.audio.lifelog.sync.SyncJob;
import com.audio.lifelog.sync.SyncStatus;
import com.audio.lifelog.sync.SyncTarget;
import com.audio.lifelog.sync.UploadResponse;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stage 4 of the acceptance run. The verified response is built from the receipt written by the
 * real workstation receiver, not from a locally invented digest. The badge must change from
 * Pending to Synced through the production controller's recorded-state seam.
 *
 * In a standalone Gradle run no receiver receipt exists; JUnit reports one skipped test with an
 * explicit reason rather than fabricating cross-language evidence.
 */
public class AcceptanceBadgeTest {
    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    @Test
    public void receiverVerifiedReceipt_movesDashboardBadgeFromPendingToSynced() throws Exception {
        Path receipt = AcceptanceArtifacts.root().resolve("03-receiver/verified.json");
        Assume.assumeTrue("run ./scripts/acceptance-v002.sh to produce the receiver receipt",
                Files.isRegularFile(receipt));

        String receiptJson = AcceptanceArtifacts.read("03-receiver/verified.json");
        String receiptStatus = AcceptanceArtifacts.field(receiptJson, "responseStatus");
        String verifiedDigest = AcceptanceArtifacts.field(receiptJson, "sha256");
        String verifiedMetadataDigest = AcceptanceArtifacts.field(receiptJson, "metadataSha256");
        assertEquals("the receiver must have verified the upload", "verified", receiptStatus);
        String sessionId = AcceptanceArtifacts.field(receiptJson, "sessionId");
        String transcript = AcceptanceArtifacts.field(receiptJson, "transcript");
        String requestJson = AcceptanceArtifacts.read("02-upload-bundle/request.json");
        assertEquals("the receiver must verify the exact bytes Java staged",
                AcceptanceArtifacts.field(requestJson, "audioSha256"), verifiedDigest);
        assertEquals("the receiver must keep the phone's session identity",
                AcceptanceArtifacts.field(requestJson, "sessionId"), sessionId);
        int partNumber = Integer.parseInt(AcceptanceArtifacts.field(requestJson, "partNumber"));
        assertTrue("a transcript document must exist: " + transcript,
                Files.isRegularFile(new File(transcript).toPath()));

        Path bundle = AcceptanceArtifacts.root().resolve("02-upload-bundle");
        RecordingStore store = new RecordingStore(filesDir.getRoot());
        File partFile = store.partFile(AcceptanceStateStore.START_MILLIS, sessionId, partNumber,
                java.time.ZoneOffset.UTC);
        Files.write(partFile.toPath(), Files.readAllBytes(bundle.resolve("part01.opus")));
        store.writeMetadataAtomic(partFile, new String(
                Files.readAllBytes(bundle.resolve("part01.json")), java.nio.charset.StandardCharsets.UTF_8));
        FinalizedSession row = new FinalizedSessionScanner(store).scan().stream()
                .filter(s -> s.sessionId().equals(sessionId) && s.partNumber() == partNumber)
                .findFirst().orElseThrow();

        AcceptanceStateStore stateStore = new AcceptanceStateStore();
        DashboardController controller = new DashboardController(store,
                new AuditPlayer(new FakeMediaControl(), store), new SessionDeleter(store),
                new QuietUi(), stateStore, onResult -> { },
                new RetentionPruner(java.time.Clock.systemUTC(), store),
                new SettingsRepository() {
                    @Override public Settings load() { return Settings.defaults(); }
                    @Override public void save(Settings s) { }
                });
        assertEquals("Pending", controller.badgeFor(row).text());
        assertEquals("Sync status: Pending", controller.badgeFor(row).contentDescription());

        Settings settings = Settings.defaults().toBuilder()
                .workstation(WorkstationAddress.manual("127.0.0.1", 8765))
                .preSharedToken(AcceptanceArtifacts.field(requestJson, "token"))
                .build();
        SyncCoordinator coordinator = new SyncCoordinator(request -> {
            assertEquals("the coordinator must hash the same bytes the receiver verified",
                    verifiedDigest, request.audioSha256());
            assertEquals("the coordinator must hash the same metadata bytes the receiver verified",
                    verifiedMetadataDigest, request.metadataSha256());
            return UploadResponse.of(200, "verified", verifiedDigest, verifiedMetadataDigest);
        }, stateStore);
        SyncStatus status = coordinator.sync(new SyncJob(sessionId, partNumber, partFile,
                row.metadataFile(), SyncTarget.of("127.0.0.1", 8765)), settings);

        assertEquals(SyncStatus.SYNCED, status);
        assertEquals("Synced", controller.badgeFor(row).text());
        assertEquals("Sync status: Synced", controller.badgeFor(row).contentDescription());

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("stage", "04-badge");
        report.put("sessionId", sessionId);
        report.put("partNumber", partNumber);
        report.put("badgeBefore", "Pending");
        report.put("badgeAfter", controller.badgeFor(row).text());
        report.put("recordedStatus", stateStore.get(sessionId, partNumber).status().name());
        report.put("receiverSha256", verifiedDigest);
        report.put("transcript", transcript);
        AcceptanceArtifacts.writeJson("04-badge.json", AcceptanceJson.value(report));
    }

    private static final class QuietUi implements DashboardUi {
        @Override public void showSessions(List<FinalizedSession> sessions) { }
        @Override public void showEmptyState() { }
        @Override public void showSelected(FinalizedSession session) { }
        @Override public void showPlayback(int p, int d, com.audio.lifelog.audiocapture.RecordingCodec c) { }
        @Override public void showStatus(String message) { }
        @Override public void confirmDelete(FinalizedSession session, Runnable onConfirmed) { }
    }
}
