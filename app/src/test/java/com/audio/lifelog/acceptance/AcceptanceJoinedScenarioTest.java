package com.audio.lifelog.acceptance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.audiocapture.MetadataJson;
import com.audio.lifelog.audiocapture.PartMetadata;
import com.audio.lifelog.audiocapture.RecorderConfiguration;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.dashboard.FinalizedSession;
import com.audio.lifelog.dashboard.FinalizedSessionScanner;
import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.DomainEvent;
import com.audio.lifelog.debounce.MotionVariance;
import com.audio.lifelog.debounce.OrientationEvent;
import com.audio.lifelog.debounce.ProximityEvent;
import com.audio.lifelog.debounce.RecorderCommand;
import com.audio.lifelog.debounce.SessionMetadata;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.debounce.Transition;
import com.audio.lifelog.offload.NightlyOffloadRun;
import com.audio.lifelog.offload.OffloadOutcome;
import com.audio.lifelog.retention.RetentionPruner;
import com.audio.lifelog.settings.RetentionPolicy;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.WorkstationAddress;
import com.audio.lifelog.sync.FileSha256;
import com.audio.lifelog.sync.RetryPolicy;
import com.audio.lifelog.sync.SyncCoordinator;
import com.audio.lifelog.sync.SyncStateStore;
import com.audio.lifelog.sync.SyncStatus;
import com.audio.lifelog.sync.SyncTarget;
import com.audio.lifelog.sync.SyncTransport;
import com.audio.lifelog.sync.SyncTransportException;
import com.audio.lifelog.sync.TransportTimeoutException;
import com.audio.lifelog.sync.UploadRequest;
import com.audio.lifelog.sync.UploadResponse;
import com.audio.lifelog.updates.ApkInstallHandoff;
import com.audio.lifelog.updates.CheckResult;
import com.audio.lifelog.updates.FakeReleaseFeed;
import com.audio.lifelog.updates.FileSystemVerifiedApkStore;
import com.audio.lifelog.updates.InstallIntentSpec;
import com.audio.lifelog.updates.InstallPermissionGate;
import com.audio.lifelog.updates.RecordingInstallLauncher;
import com.audio.lifelog.updates.ReleaseFixtures;
import com.audio.lifelog.updates.UpdateChecker;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stage 1 of the v0.0.3 acceptance run: one joined, observable scenario over the behaviours that
 * are actually in this base. A guarded START/PAUSE/STOP writes metadata; one finalized part is
 * hashed and staged as the exact upload bundle; a verified APK bytes-and-digest update is offered
 * and handed to an install request. Real files carry the outcomes to the later stages. No sensor,
 * socket, router, device or installer is involved.
 */
public class AcceptanceJoinedScenarioTest {
    private static final String SESSION = AcceptanceArtifacts.SESSION;
    private static final String TOKEN = "acceptance-local-token";
    private static final long START_MILLIS = AcceptanceArtifacts.START_MILLIS;
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-11-23T01:00:00Z"), ZoneOffset.UTC);

    @Test
    public void oneSettingsSnapshot_drivesGuardsBundleAndVerifiedInstallRequest() throws Exception {
        Path root = AcceptanceArtifacts.root();
        Path bundle = root.resolve("02-upload-bundle");
        Files.createDirectories(bundle);

        // 1. Context guards through the one pure domain seam.
        DebounceStateMachine machine = new DebounceStateMachine(Settings.defaults());
        List<Transition> transitions = new ArrayList<>();
        send(machine, transitions, ArmEvent.ARM, TimerTick.at(0),
                OrientationEvent.FACE_DOWN, ProximityEvent.COVERED,
                MotionVariance.sample(0.01, 3));
        send(machine, transitions, TimerTick.at(4), OrientationEvent.LIFTED);
        send(machine, transitions, TimerTick.at(34));
        assertEquals(List.of(RecorderCommand.START, RecorderCommand.PAUSE, RecorderCommand.STOP),
                commands(transitions));
        List<SessionMetadata> writes = new ArrayList<>();
        for (Transition transition : transitions) {
            writes.addAll(transition.metadataWrites());
        }
        assertEquals("one metadata write at finalization", 1, writes.size());
        assertEquals(4L, writes.get(0).recordedSeconds());
        Map<String, Object> guardTrace = new LinkedHashMap<>();
        guardTrace.put("stage", "01-guards");
        guardTrace.put("scenario", "face-down");
        guardTrace.put("commands", commands(transitions).stream().map(Enum::name).toList());
        guardTrace.put("metadataWrites", writes.size());
        guardTrace.put("recordedSeconds", writes.get(0).recordedSeconds());
        guardTrace.put("finalState", transitions.get(transitions.size() - 1).toState().name());
        AcceptanceArtifacts.writeJson("01-guards/face-down.json", AcceptanceJson.value(guardTrace));

        // 2. A real finalized part from the committed speech fixture, plus two parts that must
        //    survive the later manual cleanup untouched.
        Path fixture = AcceptanceArtifacts.source("app/src/test/resources/acceptance/part01.opus");
        assertTrue("committed acceptance fixture missing: " + fixture, Files.isRegularFile(fixture));
        Path audio = bundle.resolve("part01.opus");
        Files.copy(fixture, audio, StandardCopyOption.REPLACE_EXISTING);
        RecordingStore store = new RecordingStore(root.resolve("04-cleanup/store").toFile());
        File partFile = writePart(store, 1, audio);
        File pendingPart = writePart(store, 2, audio);
        File failedPart = writePart(store, 3, audio);
        assertTrue(pendingPart.isFile() && failedPart.isFile());
        for (int part = 1; part <= 3; part++) {
            File companion = store.metadataFileFor(
                    store.partFile(START_MILLIS, SESSION, part, ZoneOffset.UTC));
            Files.copy(companion.toPath(), root.resolve("04-cleanup/companion-" + part + ".json"),
                    StandardCopyOption.REPLACE_EXISTING);
        }
        FinalizedSession finalized = new FinalizedSessionScanner(store).scan().stream()
                .filter(s -> s.sessionId().equals(SESSION) && s.partNumber() == 1)
                .findFirst().orElseThrow();
        Files.copy(finalized.metadataFile().toPath(), bundle.resolve("part01.json"),
                StandardCopyOption.REPLACE_EXISTING);

        // 3. The one offload orchestration. The transport captures the public UploadRequest and
        //    reports a timeout, so the part honestly stays FAILED for the receiver stage.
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
        assertEquals(SyncStatus.FAILED, stateStore.get(SESSION, 1).status());
        assertEquals("a timeout is retried within the bounded policy before FAILED", 3,
                transport.attempts());
        assertEquals(FileSha256.hex(partFile), transport.audioDigest());
        assertEquals(FileSha256.hex(finalized.metadataFile()), transport.metadataDigest());
        Map<String, Object> offload = new LinkedHashMap<>();
        offload.put("stage", "02-offload");
        offload.put("sessionId", SESSION);
        offload.put("partNumber", 1);
        offload.put("attempted", outcome.attempted());
        offload.put("synced", outcome.synced());
        offload.put("failed", outcome.failed());
        offload.put("recordedStatus", stateStore.get(SESSION, 1).status().name());
        offload.put("audioSha256", transport.audioDigest());
        offload.put("metadataSha256", transport.metadataDigest());
        offload.put("audioBytes", Files.size(audio));
        AcceptanceArtifacts.writeJson("02-offload.json", AcceptanceJson.value(offload));

        // The transfer-state facts the cleanup stage will rebuild from real files.
        writeStateRecord(root, SESSION, 1, "SYNCED", "VERIFIED", transport.audioDigest(),
                START_MILLIS);
        writeStateRecord(root, SESSION, 2, "PENDING", "", "", 0L);
        writeStateRecord(root, SESSION, 3, "FAILED", "TIMEOUT", "", START_MILLIS);

        // 4. Release check -> verified bytes -> install request, all at the task 15/16 seams.
        byte[] apkBytes = ("acceptance-release-apk-"
                + ReleaseFixtures.sha256(Files.readAllBytes(audio)))
                .getBytes(StandardCharsets.UTF_8);
        String apkDigest = ReleaseFixtures.sha256(apkBytes);
        FakeReleaseFeed feed = new FakeReleaseFeed()
                .releaseJson(ReleaseFixtures.releaseJson())
                .manifestJson(ReleaseFixtures.manifest(42, apkDigest, "lifelog-release.apk"))
                .apk(apkBytes);
        File cacheDir = root.resolve("05-update/cache").toFile();
        FileSystemVerifiedApkStore apkStore = new FileSystemVerifiedApkStore(cacheDir);
        CheckResult result = new UpdateChecker(ReleaseFixtures.contract(), 41, feed, apkStore)
                .check();
        assertEquals(CheckResult.Status.UPDATE_AVAILABLE, result.status());
        assertTrue(result.installMayBeOffered());
        assertEquals(42, result.remoteVersionCode());

        Gate gate = new Gate();
        RecordingInstallLauncher launcher = new RecordingInstallLauncher();
        ApkInstallHandoff handoff = new ApkInstallHandoff(apkStore, gate, launcher);
        assertEquals("no install permission is touched before the accept", 0, gate.canCalls);
        assertEquals("no install request exists before the accept", 0, launcher.emitted().size());
        assertEquals(ApkInstallHandoff.HandoffOutcome.HANDED_OFF, handoff.handoff(result));
        assertEquals(1, gate.canCalls);
        assertEquals(0, gate.requestCalls);
        assertEquals(1, launcher.emitted().size());
        InstallIntentSpec spec = launcher.emitted().get(0);
        assertEquals("android.intent.action.INSTALL_PACKAGE", spec.action());
        assertEquals("content://com.audio.lifelog.verified-apk/update.apk", spec.contentUri());
        assertTrue(spec.mimeType().contains("android.package-archive"));
        assertEquals("the handoff must serve the exact bytes the checker verified",
                apkDigest, ReleaseFixtures.sha256(
                        Files.readAllBytes(apkStore.verifiedFile(result).toPath())));

        FakeReleaseFeed badFeed = new FakeReleaseFeed()
                .releaseJson(ReleaseFixtures.releaseJson())
                .manifestJson(ReleaseFixtures.manifest(42, "0".repeat(64),
                        "lifelog-release.apk"))
                .apk(apkBytes);
        CheckResult bad = new UpdateChecker(ReleaseFixtures.contract(), 41, badFeed).check();
        assertEquals(CheckResult.Reason.DIGEST_MISMATCH, bad.reason());
        assertFalse(bad.installMayBeOffered());
        assertEquals(ApkInstallHandoff.HandoffOutcome.NO_VERIFIED_UPDATE,
                handoff.handoff(bad));

        Files.write(root.resolve("05-update/update-bytes.bin"), apkBytes);
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("stage", "05-update");
        update.put("bytesKind", "synthetic release-asset fixture bytes, not a signed APK");
        update.put("installedVersionCode", 41);
        update.put("remoteVersionCode", result.remoteVersionCode());
        update.put("apkSha256", apkDigest);
        update.put("apkBytes", apkBytes.length);
        update.put("checkStatus", result.status().name());
        update.put("handoffOutcome", "HANDED_OFF");
        update.put("permissionChecksBeforeAccept", 0);
        update.put("permissionChecksAtHandoff", gate.canCalls);
        update.put("permissionRequests", gate.requestCalls);
        update.put("installAction", spec.action());
        update.put("installContentUri", spec.contentUri());
        update.put("installMime", spec.mimeType());
        update.put("digestMismatchRejected", !bad.installMayBeOffered());
        AcceptanceArtifacts.writeJson("05-update.json", AcceptanceJson.value(update));
    }

    private static File writePart(RecordingStore store, int part, Path audio) throws Exception {
        File file = store.partFile(START_MILLIS, SESSION, part, ZoneOffset.UTC);
        Files.write(file.toPath(), Files.readAllBytes(audio));
        RecorderConfiguration configuration = new RecorderConfiguration(
                RecorderConfiguration.AUDIO_SOURCE_VOICE_RECOGNITION,
                RecorderConfiguration.OUTPUT_FORMAT_OGG,
                RecorderConfiguration.AUDIO_ENCODER_OPUS, 16000, 1, 32000);
        PartMetadata metadata = new PartMetadata(SESSION, part, START_MILLIS,
                START_MILLIS + 60_000L, ZoneOffset.UTC, 60L, 0, (int) Files.size(audio),
                configuration);
        store.writeMetadataAtomic(file, MetadataJson.serialize(metadata));
        return file;
    }

    private static void writeStateRecord(Path root, String session, int part, String status,
            String detail, String digest, long updatedAt) throws Exception {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("sessionId", session);
        record.put("partNumber", part);
        record.put("status", status);
        record.put("detail", detail);
        record.put("audioSha256", digest);
        record.put("updatedAtMillis", updatedAt);
        AcceptanceArtifacts.writeJson("04-cleanup/state-" + part + ".json",
                AcceptanceJson.value(record));
    }

    private static void send(DebounceStateMachine machine, List<Transition> transitions,
            DomainEvent... events) {
        for (DomainEvent event : events) {
            transitions.add(machine.onEvent(event));
        }
    }

    private static List<RecorderCommand> commands(List<Transition> transitions) {
        List<RecorderCommand> all = new ArrayList<>();
        for (Transition transition : transitions) {
            all.addAll(transition.recorderCommands());
        }
        return all;
    }

    /** Captures the exact public UploadRequest bytes at a file seam; reports no receiver yet. */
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

        String audioDigest() {
            return audioDigest;
        }

        int attempts() {
            return attempts;
        }

        String metadataDigest() {
            return metadataDigest;
        }
    }

    private static final class Gate implements InstallPermissionGate {
        int canCalls;
        int requestCalls;

        @Override
        public boolean canRequestInstalls() {
            canCalls++;
            return true;
        }

        @Override
        public void requestInstallPermission() {
            requestCalls++;
        }
    }
}
