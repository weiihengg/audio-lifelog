package com.audio.lifelog.acceptance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.state.ArmedStateRestorer;
import com.audio.lifelog.service.WifiRejoinAutoArmer;
import com.audio.lifelog.audiocapture.AudioCaptureCoordinator;
import com.audio.lifelog.audiocapture.EncoderCapability;
import com.audio.lifelog.audiocapture.FakeContextTagSource;
import com.audio.lifelog.audiocapture.MetadataJson;
import com.audio.lifelog.audiocapture.PartMetadata;
import com.audio.lifelog.audiocapture.RecorderBackend;
import com.audio.lifelog.audiocapture.RecorderConfiguration;
import com.audio.lifelog.audiocapture.RecorderConfigurationPolicy;
import com.audio.lifelog.audiocapture.RecordingClock;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.call.CallState;
import com.audio.lifelog.call.CallStateManager;
import com.audio.lifelog.dashboard.FinalizedSession;
import com.audio.lifelog.dashboard.FinalizedSessionScanner;
import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.AudioFocusEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.DomainEvent;
import com.audio.lifelog.debounce.MotionVariance;
import com.audio.lifelog.debounce.NetworkFilterEvent;
import com.audio.lifelog.debounce.OrientationEvent;
import com.audio.lifelog.debounce.ProximityEvent;
import com.audio.lifelog.debounce.RecorderCommand;
import com.audio.lifelog.debounce.SessionMetadata;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.debounce.Transition;
import com.audio.lifelog.eventlog.EventLogExportWriter;
import com.audio.lifelog.eventlog.EventLogFormatter;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.EventType;
import com.audio.lifelog.events.TriggerEventStore;
import com.audio.lifelog.focus.AudioFocusManager;
import com.audio.lifelog.focus.FocusOutcome;
import com.audio.lifelog.haptics.HapticCuePlayer;
import com.audio.lifelog.integration.LifelogRuntime;
import com.audio.lifelog.offload.NightlyOffloadRun;
import com.audio.lifelog.offload.OffloadOutcome;
import com.audio.lifelog.retention.RetentionPruner;
import com.audio.lifelog.settings.ChunkDuration;
import com.audio.lifelog.settings.DeskTriggerMode;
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
import com.audio.lifelog.updates.ApkInstallHandoff;
import com.audio.lifelog.updates.CheckResult;
import com.audio.lifelog.updates.FakeReleaseFeed;
import com.audio.lifelog.updates.FileSystemVerifiedApkStore;
import com.audio.lifelog.updates.InstallIntentSpec;
import com.audio.lifelog.updates.InstallPermissionGate;
import com.audio.lifelog.updates.RecordingInstallLauncher;
import com.audio.lifelog.updates.ReleaseFixtures;
import com.audio.lifelog.updates.UpdateChecker;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Stage 1 of the v0.0.3 acceptance run: exercises the joined v0.0.3 behaviours through public
 * seams against real temporary storage — context guards, 30-minute chunk rotation, audio-focus
 * pause/resume, call interruption finalization, sticky service-restart restore, opt-in Wi-Fi
 * rejoin auto-arm, persistent event log + text export, dual-digest offload staging, and the
 * verified APK install handoff. No real sensor, socket, telephony stack or package installer runs.
 */
public class AcceptanceJoinedScenarioTest {
    private static final String SESSION = AcceptanceArtifacts.SESSION;
    private static final String TOKEN = "acceptance-local-token";
    private static final long START_MILLIS = AcceptanceArtifacts.START_MILLIS;
    private static final long WEEK_MILLIS = TriggerEventStore.DEFAULT_MAX_AGE_MILLIS;
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-11-23T01:00:00Z"), ZoneOffset.UTC);

    @Rule
    public TemporaryFolder fallback = new TemporaryFolder();

    @Test
    public void oneJoinedRun_exercisesAllMergedV003BehavioursAndStagesArtifacts() throws Exception {
        Path root = AcceptanceArtifacts.v003Root(fallback.getRoot().toPath());
        recordPureGuardChain(root);
        recordV003RuntimeAndRecovery(root, fallback.newFolder("lifecycle").toPath());
        Path audio = stageOffloadAndCleanupParts(root, fallback.newFolder("offload-store"));
        verifyReleaseCheckAndInstallHandoff(root, audio);
    }

    private static void recordPureGuardChain(Path root) throws IOException {
        DebounceStateMachine machine = new DebounceStateMachine(
                Settings.defaults().toBuilder().liftGraceSeconds(0L).build());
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
        AcceptanceArtifacts.writeJson(root, "01-guards/face-down.json",
                AcceptanceJson.value(guardTrace));
    }

    private static void recordV003RuntimeAndRecovery(Path root, Path runtimeDir) throws IOException {
        Files.createDirectories(runtimeDir);
        StubRecordingClock clock = new StubRecordingClock(START_MILLIS, ZoneOffset.UTC);
        AtomicLong domainSeconds = new AtomicLong(0L);
        TriggerEventStore eventStore = new TriggerEventStore(
                runtimeDir.toFile(), clock::nowEpochMillis, () -> 80,
                TriggerEventStore.DEFAULT_MAX_ENTRIES, WEEK_MILLIS);
        RecordingStore store = new RecordingStore(runtimeDir.toFile());
        StubRecorderBackend backend = new StubRecorderBackend();
        Settings settings = Settings.defaults();
        LifelogRuntime runtime = new LifelogRuntime(
                settings, new DebounceStateMachine(settings), List::of,
                new AudioCaptureCoordinator(store, backend,
                        RecorderConfigurationPolicy.configure((EncoderCapability) () -> true),
                        clock, DeskTriggerMode.FACE_DOWN_ONLY,
                        FakeContextTagSource.unavailable(), settings.chunkDuration(),
                        eventStore::recordChunkRotated),
                new HapticCuePlayer(pattern -> { }), state -> { });
        AudioFocusManager focus = new AudioFocusManager(
                clock::nowEpochMillis, domainSeconds::get,
                eventStore::recordInterruption, runtime::dispatchFocus);
        CallStateManager calls = new CallStateManager(
                clock::nowEpochMillis, domainSeconds::get,
                eventStore::recordInterruption, runtime::dispatchFocus);

        // Start a session, cross the 30-minute chunk boundary, suspend/resume on transient focus,
        // then let an incoming call outlast the 30-second debounce window to finalize cleanly.
        runtime.dispatch(ArmEvent.ARM);
        runtime.dispatch(TimerTick.at(domainSeconds.get()));
        runtime.dispatch(OrientationEvent.FACE_DOWN);
        runtime.dispatch(ProximityEvent.COVERED);
        runtime.dispatch(MotionVariance.sample(0.01, 3));
        assertEquals(State.RECORDING, runtime.state());

        long chunkMillis = ChunkDuration.MINUTES_30.limitMillis();
        clock.advanceBy(chunkMillis);
        domainSeconds.addAndGet(chunkMillis / 1000L);
        runtime.dispatch(TimerTick.at(domainSeconds.get()));
        assertEquals("chunk limit rotates to part 2", 2, backend.startedFiles.size());

        assertEquals(FocusOutcome.PAUSED, focus.handle(AudioFocusEvent.LOSS_TRANSIENT));
        clock.advanceBy(4_000L);
        domainSeconds.addAndGet(4L);
        assertEquals(FocusOutcome.RESUMED, focus.handle(AudioFocusEvent.GAIN));

        assertEquals(FocusOutcome.PAUSED, calls.handle(CallState.RINGING));
        clock.advanceBy(35_000L);
        domainSeconds.addAndGet(35L);
        assertEquals(FocusOutcome.FINALIZED, calls.handle(CallState.IDLE));
        assertEquals(State.IDLE, runtime.state());
        assertEquals(2, new FinalizedSessionScanner(store).scan().size());

        // Sticky restart restore (in-session only; boot restore is out of scope per INTENT.md)
        // and opt-in Wi-Fi rejoin auto-arm writing through the same event store.
        AtomicBoolean restored = new AtomicBoolean(false);
        com.audio.lifelog.state.ArmedStateStore armedStore = new com.audio.lifelog.state.ArmedStateStore() {
            private boolean armed = true;
            @Override public boolean isArmed() { return armed; }
            @Override public void setArmed(boolean a) { armed = a; }
        };
        ArmedStateRestorer restorer = new ArmedStateRestorer(
                armedStore,
                new ArmedStateRestorer.Permissions() {
                    @Override public boolean recordAudioGranted() { return true; }
                    @Override public boolean postNotificationsGranted() { return true; }
                },
                eventStore,
                () -> {
                    restored.set(true);
                    return ArmedStateRestorer.RearmResult.ARMED;
                });
        assertEquals(ArmedStateRestorer.Outcome.RESTORED, restorer.restore());
        assertTrue(restored.get());

        ArmedStateRestorer blockedRestorer = new ArmedStateRestorer(
                new com.audio.lifelog.state.ArmedStateStore() {
                    @Override public boolean isArmed() { return true; }
                    @Override public void setArmed(boolean armed) { }
                },
                new ArmedStateRestorer.Permissions() {
                    @Override public boolean recordAudioGranted() { return false; }
                    @Override public boolean postNotificationsGranted() { return true; }
                },
                eventStore,
                () -> ArmedStateRestorer.RearmResult.ARMED);
        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, blockedRestorer.restore());

        AtomicReference<Settings> wifiSettings = new AtomicReference<>(Settings.defaults());
        AtomicReference<State> liveState = new AtomicReference<>(State.DISARMED);
        WifiRejoinAutoArmer armer = new WifiRejoinAutoArmer(
                wifiSettings::get, liveState::get, eventStore,
                () -> {
                    liveState.set(State.IDLE);
                    return ArmedStateRestorer.RearmResult.ARMED;
                });
        assertEquals("default settings never auto-arm on rejoin",
                WifiRejoinAutoArmer.Outcome.NO_ATTEMPT,
                armer.onNetworkEvent(NetworkFilterEvent.connectedTo("Home_5G")));
        wifiSettings.set(Settings.defaults().toBuilder()
                .wifiFilterEnabled(true)
                .allowedSsids(List.of("Home_5G"))
                .wifiAutoArmOnRejoin(true)
                .build());
        assertEquals(WifiRejoinAutoArmer.Outcome.ARMED,
                armer.onNetworkEvent(NetworkFilterEvent.connectedTo("Home_5G")));
        assertEquals(State.IDLE, liveState.get());

        List<EventEntry> entries = eventStore.entries();
        int chunkRotations = 0;
        int interruptions = 0;
        int transitions = 0;
        for (EventEntry entry : entries) {
            if (entry.eventType() == EventType.CHUNK_ROTATED) {
                chunkRotations++;
            } else if (entry.eventType() == EventType.INTERRUPTION) {
                interruptions++;
            } else if (entry.eventType() == EventType.STATE_TRANSITION) {
                transitions++;
            }
        }
        assertEquals(1, chunkRotations);
        assertEquals(4, interruptions);
        assertTrue(transitions >= 4);

        EventLogFormatter formatter = new EventLogFormatter(
                TriggerEventStore.DEFAULT_MAX_ENTRIES, 7L);
        File exported = new EventLogExportWriter(runtimeDir.toFile())
                .write(formatter.exportText(entries));
        assertTrue(exported.isFile());
        String exportText = new String(Files.readAllBytes(exported.toPath()), StandardCharsets.UTF_8);
        assertTrue(exportText.contains(ArmedStateRestorer.EVENT_MARKER));
        assertTrue(exportText.contains(WifiRejoinAutoArmer.EVENT_MARKER));
        Path persistedExport = root.resolve("01-guards/event_log_export.txt");
        Files.createDirectories(persistedExport.getParent());
        Files.copy(exported.toPath(), persistedExport, StandardCopyOption.REPLACE_EXISTING);

        Map<String, Object> lifecycleTrace = new LinkedHashMap<>();
        lifecycleTrace.put("stage", "01-v003-lifecycle");
        lifecycleTrace.put("rotatedPartCount", backend.startedFiles.size());
        lifecycleTrace.put("chunkRotatedEvents", chunkRotations);
        lifecycleTrace.put("interruptionEvents", interruptions);
        lifecycleTrace.put("stateTransitionEvents", transitions);
        lifecycleTrace.put("totalEventEntries", entries.size());
        lifecycleTrace.put("exportedPath", persistedExport.toAbsolutePath().toString());
        lifecycleTrace.put("serviceRestartOutcome", ArmedStateRestorer.Outcome.RESTORED.name());
        lifecycleTrace.put("wifiDefaultOutcome", WifiRejoinAutoArmer.Outcome.NO_ATTEMPT.name());
        lifecycleTrace.put("wifiOptInOutcome", WifiRejoinAutoArmer.Outcome.ARMED.name());
        AcceptanceArtifacts.writeJson(root, "01-guards/v003-lifecycle.json",
                AcceptanceJson.value(lifecycleTrace));
    }

    private static Path stageOffloadAndCleanupParts(Path root, File offloadStoreDir)
            throws Exception {
        Path bundle = root.resolve("02-upload-bundle");
        Files.createDirectories(bundle);
        Files.createDirectories(root.resolve("04-cleanup"));

        Path fixture = AcceptanceArtifacts.source("android/app/src/test/resources/acceptance/part01.opus");
        Path audio = bundle.resolve("part01.opus");
        Files.copy(fixture, audio, StandardCopyOption.REPLACE_EXISTING);

        RecordingStore store = new RecordingStore(offloadStoreDir);
        File partFile = writePart(store, 1, audio);
        writePart(store, 2, audio);
        writePart(store, 3, audio);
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

        BundleTransport transport = new BundleTransport(root, bundle);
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
        assertEquals(3, transport.attempts());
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
        AcceptanceArtifacts.writeJson(root, "02-offload.json", AcceptanceJson.value(offload));
        return audio;
    }

    private static void verifyReleaseCheckAndInstallHandoff(Path root, Path audio)
            throws Exception {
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
        assertEquals(0, gate.canCalls);
        assertEquals(0, launcher.emitted().size());
        assertEquals(ApkInstallHandoff.HandoffOutcome.HANDED_OFF, handoff.handoff(result));
        assertEquals(1, gate.canCalls);
        assertEquals(0, gate.requestCalls);
        assertEquals(1, launcher.emitted().size());
        InstallIntentSpec spec = launcher.emitted().get(0);
        assertEquals("android.intent.action.INSTALL_PACKAGE", spec.action());
        assertEquals("content://com.audio.lifelog.verified-apk/update.apk", spec.contentUri());
        assertTrue(spec.mimeType().contains("android.package-archive"));
        assertEquals(apkDigest, ReleaseFixtures.sha256(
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

        Files.createDirectories(root.resolve("05-update"));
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
        AcceptanceArtifacts.writeJson(root, "05-update.json", AcceptanceJson.value(update));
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

    private static final class StubRecordingClock implements RecordingClock {
        private long nowEpochMillis;
        private final ZoneId zone;

        StubRecordingClock(long nowEpochMillis, ZoneId zone) {
            this.nowEpochMillis = nowEpochMillis;
            this.zone = zone;
        }

        @Override public long nowEpochMillis() { return nowEpochMillis; }
        @Override public ZoneId zone() { return zone; }
        void advanceBy(long millis) { nowEpochMillis += millis; }
    }

    private static final class StubRecorderBackend implements RecorderBackend {
        final List<File> startedFiles = new ArrayList<>();

        @Override public void configure(RecorderConfiguration configuration) { }
        @Override public void start(File outputFile) {
            startedFiles.add(outputFile);
            try {
                Files.createDirectories(outputFile.getParentFile().toPath());
                Files.write(outputFile.toPath(), "stub-opus-payload".getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        @Override public void pause() { }
        @Override public void resume() { }
        @Override public void stop() { }
    }

    private static final class BundleTransport implements SyncTransport {
        private final Path root;
        private final Path bundle;
        private int attempts;
        private String audioDigest;
        private String metadataDigest;

        BundleTransport(Path root, Path bundle) {
            this.root = root;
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
                AcceptanceArtifacts.writeJson(root, "02-upload-bundle/request.json",
                        AcceptanceJson.value(headers));
            } catch (Exception e) {
                throw new SyncTransportException("cannot stage acceptance bundle", e);
            }
            throw new TransportTimeoutException("receiver not verified yet");
        }

        String audioDigest() { return audioDigest; }
        int attempts() { return attempts; }
        String metadataDigest() { return metadataDigest; }
    }

    private static final class Gate implements InstallPermissionGate {
        int canCalls;
        int requestCalls;

        @Override public boolean canRequestInstalls() {
            canCalls++;
            return true;
        }
        @Override public void requestInstallPermission() {
            requestCalls++;
        }
    }
}
