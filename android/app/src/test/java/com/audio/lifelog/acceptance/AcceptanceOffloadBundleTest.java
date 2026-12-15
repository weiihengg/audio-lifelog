package com.audio.lifelog.acceptance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.audiocapture.MetadataJson;
import com.audio.lifelog.audiocapture.PartMetadata;
import com.audio.lifelog.audiocapture.RecorderConfiguration;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.dashboard.FinalizedSession;
import com.audio.lifelog.dashboard.FinalizedSessionScanner;
import com.audio.lifelog.offload.NightlyOffloadRun;
import com.audio.lifelog.offload.OffloadOutcome;
import com.audio.lifelog.retention.RetentionPruner;
import com.audio.lifelog.settings.RetentionPolicy;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.WorkstationAddress;
import com.audio.lifelog.sync.FileSha256;
import com.audio.lifelog.sync.RetryPolicy;
import com.audio.lifelog.sync.SyncCoordinator;
import com.audio.lifelog.sync.SyncStatus;
import com.audio.lifelog.sync.SyncTarget;
import com.audio.lifelog.sync.SyncTransport;
import com.audio.lifelog.sync.SyncTransportException;
import com.audio.lifelog.sync.TransportTimeoutException;
import com.audio.lifelog.sync.UploadRequest;
import com.audio.lifelog.sync.UploadResponse;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stage 2 of the acceptance run. A real finalized part with a committed speech-bearing fixture
 * goes through the one offload orchestration. The injected transport writes the exact
 * UploadRequest bytes and headers to disk and reports a timeout, so the part stays unsynced for
 * the workstation receiver stage. No socket, router or real WorkManager dispatch is involved.
 */
public class AcceptanceOffloadBundleTest {
    private static final String SESSION = "acceptance-session";
    private static final int PART = 1;
    private static final String TOKEN = "acceptance-local-token";
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-11-23T01:00:00Z"), ZoneOffset.UTC);

    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    @Test
    public void unsyncedPart_isSelectHashedAndStagedAsTheExactUploadBundle() throws Exception {
        Path bundle = AcceptanceArtifacts.root().resolve("02-upload-bundle");
        Files.createDirectories(bundle);
        Path fixture = AcceptanceArtifacts.source("android/app/src/test/resources/acceptance/part01.opus");
        assertTrue("committed acceptance fixture missing: " + fixture, Files.isRegularFile(fixture));
        Path audio = bundle.resolve("part01.opus");
        Files.copy(fixture, audio, StandardCopyOption.REPLACE_EXISTING);

        RecordingStore store = new RecordingStore(filesDir.getRoot());
        File partFile = store.partFile(AcceptanceStateStore.START_MILLIS, SESSION, PART,
                ZoneOffset.UTC);
        Files.write(partFile.toPath(), Files.readAllBytes(audio));
        RecorderConfiguration configuration = new RecorderConfiguration(
                RecorderConfiguration.AUDIO_SOURCE_VOICE_RECOGNITION,
                RecorderConfiguration.OUTPUT_FORMAT_OGG,
                RecorderConfiguration.AUDIO_ENCODER_OPUS, 16000, 1, 32000);
        PartMetadata metadata = new PartMetadata(SESSION, PART,
                AcceptanceStateStore.START_MILLIS,
                AcceptanceStateStore.START_MILLIS + 60_000L,
                ZoneOffset.UTC, 60L, 0, (int) Files.size(audio), configuration);
        store.writeMetadataAtomic(partFile, MetadataJson.serialize(metadata));
        FinalizedSession finalized = new FinalizedSessionScanner(store).scan().stream()
                .filter(s -> s.sessionId().equals(SESSION) && s.partNumber() == PART)
                .findFirst().orElseThrow();
        Files.copy(finalized.metadataFile().toPath(), bundle.resolve("part01.json"),
                StandardCopyOption.REPLACE_EXISTING);

        BundleTransport transport = new BundleTransport(bundle);
        AcceptanceStateStore stateStore = new AcceptanceStateStore();
        SyncCoordinator coordinator = new SyncCoordinator(transport, stateStore,
                RetryPolicy.bounded(3, 0L), ignored -> { }, CLOCK);
        NightlyOffloadRun run = new NightlyOffloadRun(CLOCK, new RetentionPruner(CLOCK, store));
        Settings settings = Settings.defaults().toBuilder()
                .workstation(WorkstationAddress.manual("127.0.0.1", 8765))
                .preSharedToken(TOKEN)
                .retentionPolicy(RetentionPolicy.MANUAL_ONLY)
                .build();

        OffloadOutcome outcome = run.run(settings, List.of(finalized), stateStore,
                () -> SyncTarget.unresolved(), coordinator);

        assertEquals(1, outcome.attempted());
        assertEquals(0, outcome.synced());
        assertEquals(1, outcome.failed());
        assertEquals(SyncStatus.FAILED, stateStore.get(SESSION, PART).status());
        assertEquals(3, transport.attempts());
        assertEquals(FileSha256.hex(partFile), transport.audioDigest());
        assertEquals(FileSha256.hex(finalized.metadataFile()), transport.metadataDigest());

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("stage", "02-offload");
        report.put("sessionId", SESSION);
        report.put("partNumber", PART);
        report.put("attempted", outcome.attempted());
        report.put("synced", outcome.synced());
        report.put("failed", outcome.failed());
        report.put("recordedStatus", stateStore.get(SESSION, PART).status().name());
        report.put("audioSha256", transport.audioDigest());
        report.put("metadataSha256", transport.metadataDigest());
        report.put("audioBytes", Files.size(audio));
        AcceptanceArtifacts.writeJson("02-offload.json", AcceptanceJson.value(report));
    }

    /** Writes the public UploadRequest at a file seam; reports a timeout like a silent receiver. */
    private static final class BundleTransport implements SyncTransport {
        private final Path bundle;
        private int attempts;
        private String audioDigest;
        private String metadataDigest;

        BundleTransport(Path bundle) {
            this.bundle = bundle;
        }

        @Override
        public UploadResponse upload(UploadRequest request) throws SyncTransportException {
            attempts++;
            audioDigest = request.audioSha256();
            metadataDigest = request.metadataSha256();
            try {
                Files.copy(request.audioFile().toPath(), bundle.resolve("part01.opus"),
                        StandardCopyOption.REPLACE_EXISTING);
                Files.copy(request.metadataFile().toPath(), bundle.resolve("part01.json"),
                        StandardCopyOption.REPLACE_EXISTING);
                Map<String, Object> headers = new LinkedHashMap<>();
                headers.put("host", request.host());
                headers.put("port", request.port());
                headers.put("token", request.token());
                headers.put("sessionId", request.sessionId());
                headers.put("partNumber", request.partNumber());
                headers.put("audioSha256", request.audioSha256());
                headers.put("metadataSha256", request.metadataSha256());
                headers.put("audioFileName", request.audioFile().getName());
                headers.put("metadataFileName", request.metadataFile().getName());
                AcceptanceArtifacts.writeJson("02-upload-bundle/request.json",
                        AcceptanceJson.value(headers));
            } catch (Exception e) {
                throw new SyncTransportException("cannot stage acceptance bundle", e);
            }
            throw new TransportTimeoutException("receiver not verified yet");
        }

        int attempts() {
            return attempts;
        }

        String audioDigest() {
            return audioDigest;
        }

        String metadataDigest() {
            return metadataDigest;
        }
    }
}
