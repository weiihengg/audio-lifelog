package com.audio.lifelog.integration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.audiocapture.AudioCaptureCoordinator;
import com.audio.lifelog.audiocapture.RecordingClock;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.audiocapture.RecorderConfigurationPolicy;
import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.DisarmEvent;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.haptics.HapticCuePlayer;
import com.audio.lifelog.sensorfusion.SensorReading;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * JVM INTEGRATION EVIDENCE — the real wiring of tickets 02/03/05/06 driven by scripted sensor
 * readings and an injected clock. No Android hardware, MediaRecorder or vibrator is involved.
 *
 * <p>Observation is confined to the OUTPUT ADAPTERS: the recorder command log, the committed
 * part/JSON artifacts, the captured vibrator patterns and the runtime's read-only state. The
 * runtime does not hand back consumed domain {@code Transition}s, so this test never re-reads a
 * domain effect to reconstruct behaviour.
 */
public class LifelogIntegrationTest {
    private static final long BASE_EPOCH_MILLIS = 1_700_000_000_000L;
    private static final double STILL_MAGNITUDE = 9.81;
    private static final long SENSOR_CYCLE_MILLIS = 500L;

    @Rule
    public TemporaryFolder files = new TemporaryFolder();

    private ScriptedSensorSource source;
    private LoggedRecorderBackend backend;
    private CapturingVibrator vibrator;
    private StepClock clock;
    private RecordingStore store;
    private LifelogRuntime runtime;
    private final List<State> observedStates = new ArrayList<>();

    @Before
    public void setUp() {
        source = new ScriptedSensorSource();
        backend = new LoggedRecorderBackend();
        vibrator = new CapturingVibrator();
        clock = new StepClock(BASE_EPOCH_MILLIS, ZoneId.of("UTC"));
        store = new RecordingStore(files.getRoot());
        runtime = new LifelogRuntime(new DebounceStateMachine(), source,
                new AudioCaptureCoordinator(store, backend,
                        RecorderConfigurationPolicy.configure(new FixedEncoderCapability(true)),
                        clock),
                new HapticCuePlayer(vibrator), observedStates::add);
        runtime.dispatch(ArmEvent.ARM);
        runtime.dispatch(TimerTick.at(0));
    }

    @Test
    public void finalizeOpenSession_isSingleOwnerOfTickThenDisarm() {
        feed(0.0, 3.0, true, true, STILL_MAGNITUDE);
        assertEquals(Arrays.asList("start"), backend.commands());

        runtime.finalizeOpenSession(3L);

        assertEquals(Arrays.asList("start", "stop"), backend.commands());
        assertEquals(State.DISARMED, runtime.state());
        assertEquals(1, filesWith(".opus").size());
        assertEquals(1, filesWith(".json").size());
        assertEquals(Arrays.asList("double", "long"), vibrator.shapeNames());

        // The second exit path through the same owner cannot emit a second STOP or metadata write.
        runtime.finalizeOpenSession(4L);
        assertEquals(Arrays.asList("start", "stop"), backend.commands());
        assertEquals(1, filesWith(".json").size());
    }

    @Test
    public void stateChangeFanOut_notifiesOneSinkForEveryCommandAndSensorBatch() {
        assertEquals("ARM and the initial tick each fan out once",
                Arrays.asList(State.IDLE, State.IDLE), observedStates);

        feed(0.0, 3.0, true, true, STILL_MAGNITUDE);
        assertEquals(State.RECORDING, observedStates.get(observedStates.size() - 1));

        feed(3.5, 3.5, false, false, STILL_MAGNITUDE);
        assertEquals(State.SUSPENDED, observedStates.get(observedStates.size() - 1));

        int beforeFinalize = observedStates.size();
        runtime.finalizeOpenSession(4L);
        assertEquals("tick then disarm fan out once each", beforeFinalize + 2, observedStates.size());
        assertEquals(State.DISARMED, observedStates.get(observedStates.size() - 1));
        assertEquals(Arrays.asList("start", "pause", "stop"), backend.commands());
        assertEquals(1, filesWith(".json").size());
    }

    @Test
    public void lift_pausesWithinOneSensorEventCycle() {
        for (double t = 0.0; t <= 3.0 + 1e-9; t += 0.5) {
            posture(t, true, true, STILL_MAGNITUDE);
        }
        pump();
        assertEquals(Arrays.asList("start"), backend.commands());
        assertEquals(State.RECORDING, runtime.state());

        // The interval is measured with the INJECTED clock: the lift reading is stamped one
        // 500 ms cycle after the last face-down reading, and PAUSE is asserted after that single
        // cycle's pump. No wall-clock timing claim is made (device latency is ticket 10).
        long beforeLiftMillis = clock.nowEpochMillis();
        posture(3.5, false, false, STILL_MAGNITUDE);
        pump();

        assertEquals("PAUSE is in the recorder log after exactly one injected sensor cycle",
                SENSOR_CYCLE_MILLIS, clock.nowEpochMillis() - beforeLiftMillis);
        assertEquals(Arrays.asList("start", "pause"), backend.commands());
        assertEquals(State.SUSPENDED, runtime.state());
        assertEquals("pause must not open another part", 1, backend.startedFiles().size());
        assertEquals("pause is not a finalization", 0, filesWith(".json").size());
        assertFalse("pause is silent on the single-pulse shape",
                vibrator.shapeNames().contains("single"));
        assertEquals(Arrays.asList("double"), vibrator.shapeNames());

        // A later timer tick must not emit a second PAUSE.
        posture(4.0, false, false, STILL_MAGNITUDE);
        pump();
        assertEquals(Arrays.asList("start", "pause"), backend.commands());
        assertEquals(State.SUSPENDED, runtime.state());
    }

    @Test
    public void replacementBeforeThirtySeconds_resumesSameFileWithoutCreatingASecond() {
        feed(0.0, 3.0, true, true, STILL_MAGNITUDE);
        File firstPart = backend.startedFiles().get(0);
        String session = sessionIdFromPart(firstPart); // derived from the artifact itself

        feed(3.5, 3.5, false, false, STILL_MAGNITUDE);
        feed(4.0, 10.0, false, false, STILL_MAGNITUDE);
        assertEquals(State.SUSPENDED, runtime.state());

        feed(10.5, 13.5, true, true, STILL_MAGNITUDE);

        assertEquals(Arrays.asList("start", "pause", "resume"), backend.commands());
        assertEquals(State.RECORDING, runtime.state());
        assertEquals("resume stays in the session named by the first part file",
                session, sessionIdFromPart(backend.startedFiles().get(0)));
        assertEquals("no second file on replacement", 1, backend.startedFiles().size());
        assertEquals(firstPart, backend.startedFiles().get(0));
        assertEquals(1, filesWith(".opus").size());
        assertEquals("nothing to finalize yet", 0, filesWith(".json").size());
        assertEquals(Arrays.asList("double", "single"), vibrator.shapeNames());
    }

    @Test
    public void absencePastThirtySeconds_finalizesOnceAndWritesMetadataOnce() throws IOException {
        feed(0.0, 3.0, true, true, STILL_MAGNITUDE);
        File part = backend.startedFiles().get(0);
        String session = sessionIdFromPart(part);
        feed(3.5, 3.5, false, false, STILL_MAGNITUDE);
        feed(4.0, 33.5, false, false, STILL_MAGNITUDE);

        assertEquals(Arrays.asList("start", "pause", "stop"), backend.commands());
        assertEquals(State.IDLE, runtime.state());
        assertEquals(1, filesWith(".opus").size());
        assertEquals(1, filesWith(".json").size());

        File jsonFile = filesWith(".json").get(0);
        String json = new String(Files.readAllBytes(jsonFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("the JSON session must match the part filename, not runtime state",
                json.contains("\"sessionId\": \"" + session + "\""));
        assertTrue(json.contains("\"pauseCount\": 1"));
        assertTrue(json.contains("\"fileSize\": " + Files.size(part.toPath())));
        assertEquals(Arrays.asList("double", "long"), vibrator.shapeNames());

        // "Exactly once" is read from the artifact/observable seam: the store commits metadata
        // by atomic rename, so a second write would give the JSON a different file identity.
        Object committedWrite = metadataIdentity(jsonFile);
        assertTrue("the storage seam must expose a stable artifact identity",
                committedWrite != null);
        assertEquals("no temporary file left by the atomic write", 0, filesWith(".tmp").size());

        // Further idle clock cycles must neither replace nor append to that artifact.
        feed(34.0, 35.0, false, false, STILL_MAGNITUDE);
        assertEquals(1, filesWith(".json").size());
        assertEquals("further idle ticks must not rewrite the committed metadata",
                committedWrite, metadataIdentity(filesWith(".json").get(0)));
        assertEquals(0, filesWith(".tmp").size());
        assertEquals(Arrays.asList("start", "pause", "stop"), backend.commands());
    }

    @Test
    public void fullSequence_exactCommandsAndFilesWithRecordedTrace() throws IOException {
        feed(0.0, 3.0, true, true, STILL_MAGNITUDE);
        step("face-down t=0..3");
        feed(3.5, 4.0, true, true, STILL_MAGNITUDE);
        step("repeat face-down t=3.5..4");
        feed(4.5, 4.5, false, false, STILL_MAGNITUDE);
        step("lift t=4.5");
        feed(5.0, 5.5, false, false, STILL_MAGNITUDE);
        step("repeat lift t=5..5.5");
        feed(6.0, 9.0, true, true, STILL_MAGNITUDE);
        step("replace t=6..9");
        runtime.dispatch(DisarmEvent.DISARM);
        step("disarm while recording");

        assertEquals(Arrays.asList("start", "pause", "resume", "stop"), backend.commands());
        assertEquals(State.DISARMED, runtime.state());
        assertEquals(1, backend.startedFiles().size());
        assertEquals(1, filesWith(".opus").size());
        assertEquals(1, filesWith(".json").size());
        assertEquals(0, filesWith(".tmp").size());
        assertEquals(Arrays.asList("double", "single", "long"), vibrator.shapeNames());

        String json = new String(
                Files.readAllBytes(filesWith(".json").get(0).toPath()), StandardCharsets.UTF_8);
        String session = sessionIdFromPart(backend.startedFiles().get(0));
        assertTrue(json.contains("\"sessionId\": \"" + session + "\""));
        assertTrue(json.contains("\"pauseCount\": 1"));

        System.out.println("TRACE final | state=" + runtime.state()
                + " | commands=" + backend.commands()
                + " | session=" + session
                + " | files=" + fileNames()
                + " | writtenJson=" + filesWith(".json").size());
    }

    @Test
    public void disarmed_readingsNeverStartAudioOrCreateFiles() {
        runtime.dispatch(DisarmEvent.DISARM);

        feed(0.0, 3.0, true, true, STILL_MAGNITUDE);

        assertEquals(State.DISARMED, runtime.state());
        assertTrue(backend.commands().isEmpty());
        assertTrue(backend.startedFiles().isEmpty());
        assertTrue(vibrator.patterns().isEmpty());
        assertEquals(0, filesWith(".opus").size());
        assertEquals(0, filesWith(".json").size());
    }

    // --- helpers -----------------------------------------------------------------------------

    /** Prints only output-adapter observations; no domain effect object is re-read. */
    private void step(String label) {
        List<File> parts = filesWith(".opus");
        System.out.println("TRACE " + label + " | state=" + runtime.state()
                + " | commands=" + backend.commands()
                + " | cues=" + vibrator.shapeNames()
                + " | session=" + (parts.isEmpty() ? "null" : sessionIdFromPart(parts.get(0)))
                + " | opus=" + parts.size()
                + " | json=" + filesWith(".json").size());
    }

    private void feed(double from, double to, boolean faceDown, boolean near, double magnitude) {
        for (double t = from; t <= to + 1e-9; t += 0.5) {
            posture(t, faceDown, near, magnitude);
        }
        pump();
    }

    /** LIFELOG_&lt;stamp&gt;_&lt;session&gt;_part&lt;NN&gt;.opus — session id read from the artifact. */
    private static String sessionIdFromPart(File part) {
        String name = part.getName();
        int dateMark = name.indexOf('_');
        int timeMark = name.indexOf('_', dateMark + 1);
        int sessionStart = name.indexOf('_', timeMark + 1) + 1;
        int partMarker = name.indexOf("_part", sessionStart);
        assertTrue("unexpected part name: " + name, sessionStart > 0 && partMarker > sessionStart);
        return name.substring(sessionStart, partMarker);
    }

    /**
     * Identity of the committed metadata artifact. The store writes to a temp file and atomically
     * renames over the target, so a second write under the same part name changes this identity.
     */
    private static Object metadataIdentity(File json) throws IOException {
        BasicFileAttributes attributes =
                Files.readAttributes(json.toPath(), BasicFileAttributes.class);
        Object fileKey = attributes.fileKey();
        return fileKey != null ? fileKey : attributes.lastModifiedTime();
    }

    private List<File> filesWith(String suffix) {
        List<File> matches = new ArrayList<>();
        File[] listed = store.directory().listFiles();
        if (listed != null) {
            for (File file : listed) {
                if (file.isFile() && file.getName().endsWith(suffix)) {
                    matches.add(file);
                }
            }
        }
        return matches;
    }

    private List<String> fileNames() {
        List<String> names = new ArrayList<>();
        for (File file : filesWith(".opus")) {
            names.add(file.getName());
        }
        for (File file : filesWith(".json")) {
            names.add(file.getName());
        }
        return names;
    }

    private void posture(double t, boolean faceDown, boolean near, double magnitude) {
        source.enqueue(SensorReading.at(t, faceDown ? -9.0 : 2.0, near ? 0.0 : 5.0, magnitude));
        clock.setEpochMillis(BASE_EPOCH_MILLIS + (long) (t * 1000.0));
    }

    private void pump() {
        runtime.pumpSensors();
    }
}
