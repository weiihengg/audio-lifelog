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
import com.audio.lifelog.debounce.HapticCue;
import com.audio.lifelog.debounce.RecorderCommand;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.debounce.Transition;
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
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * JVM INTEGRATION EVIDENCE — the real wiring of tickets 02/03/05/06 driven by scripted sensor
 * readings and a fake clock. No Android hardware, MediaRecorder or vibrator is involved; the
 * file and command sequences below are observed outputs of the fakes at the production seams.
 */
public class LifelogIntegrationTest {
    private static final long BASE_EPOCH_MILLIS = 1_700_000_000_000L;
    private static final double STILL_MAGNITUDE = 9.81;

    @Rule
    public TemporaryFolder files = new TemporaryFolder();

    private ScriptedSensorSource source;
    private LoggedRecorderBackend backend;
    private CapturingVibrator vibrator;
    private StepClock clock;
    private RecordingStore store;
    private LifelogRuntime runtime;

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
                new HapticCuePlayer(vibrator));
        runtime.dispatch(ArmEvent.ARM);
        runtime.dispatch(TimerTick.at(0));
    }

    @Test
    public void lift_pausesWithinOneSensorEventCycle() {
        for (double t = 0.0; t <= 3.0 + 1e-9; t += 0.5) {
            posture(t, true, true, STILL_MAGNITUDE);
        }
        List<Transition> startTransitions = pump();

        assertEquals(Arrays.asList(RecorderCommand.START), commandsOf(startTransitions));
        assertEquals(State.RECORDING, runtime.state());

        long before = System.nanoTime();
        posture(3.5, false, false, STILL_MAGNITUDE);
        List<Transition> liftTransitions = pump();
        long elapsedMillis = (System.nanoTime() - before) / 1_000_000L;

        assertEquals(Arrays.asList(RecorderCommand.PAUSE), commandsOf(liftTransitions));
        assertEquals("the orientation event of the lift reading pauses, not a later timer",
                Arrays.asList(RecorderCommand.PAUSE),
                commandsOf(liftTransitions.subList(0, 2)));
        assertEquals(State.SUSPENDED, runtime.state());
        assertTrue("pause observed within one 500 ms sensor cycle, was " + elapsedMillis + " ms",
                elapsedMillis <= 500L);
        assertEquals(Arrays.asList("start", "pause"), backend.commands());
        assertEquals("pause must not open another part", 1, backend.startedFiles().size());
        assertFalse("pause is silent", vibrator.shapeNames().contains("single"));
        assertEquals(Arrays.asList("double"), vibrator.shapeNames());
    }

    @Test
    public void replacementBeforeThirtySeconds_resumesSameFileWithoutCreatingASecond() {
        feed(0.0, 3.0, true, true, STILL_MAGNITUDE);
        String session = runtime.currentSessionId();
        File firstPart = backend.startedFiles().get(0);

        feed(3.5, 3.5, false, false, STILL_MAGNITUDE);
        feed(4.0, 10.0, false, false, STILL_MAGNITUDE);
        assertEquals(State.SUSPENDED, runtime.state());

        List<Transition> replacement = feed(10.5, 13.5, true, true, STILL_MAGNITUDE);

        assertEquals(Arrays.asList(RecorderCommand.RESUME), commandsOf(replacement));
        assertEquals(State.RECORDING, runtime.state());
        assertEquals("resume must stay in the same session", session, runtime.currentSessionId());
        assertEquals(Arrays.asList("start", "pause", "resume"), backend.commands());
        assertEquals("no second file on replacement", 1, backend.startedFiles().size());
        assertEquals(firstPart, backend.startedFiles().get(0));
        assertEquals("nothing to finalize yet", 0, filesWith(".json").size());
        assertEquals(Arrays.asList("double", "single"), vibrator.shapeNames());
    }

    @Test
    public void absencePastThirtySeconds_finalizesOnceAndWritesMetadataOnce() throws IOException {
        List<Transition> all = new ArrayList<>();
        all.addAll(feed(0.0, 3.0, true, true, STILL_MAGNITUDE));
        File part = backend.startedFiles().get(0);
        all.addAll(feed(3.5, 3.5, false, false, STILL_MAGNITUDE));
        all.addAll(feed(4.0, 33.5, false, false, STILL_MAGNITUDE));

        assertEquals(Arrays.asList("start", "pause", "stop"), backend.commands());
        assertEquals(State.IDLE, runtime.state());
        assertEquals("the metadata effect is emitted once", 1, countMetadataWrites(all));
        assertEquals("the audio module closes one part", 1, runtime.finalizedParts().size());
        assertEquals(1, filesWith(".opus").size());
        assertEquals(1, filesWith(".json").size());

        File jsonFile = filesWith(".json").get(0);
        String json = new String(Files.readAllBytes(jsonFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"sessionId\": \"" + runtime.lastFinalizedSession().sessionId() + "\""));
        assertTrue(json.contains("\"pauseCount\": 1"));
        assertTrue(json.contains("\"fileSize\": " + Files.size(part.toPath())));
        assertEquals(1, runtime.lastFinalizedSession().pauseCount());
        assertEquals(Arrays.asList("double", "long"), vibrator.shapeNames());

        // Further clock cycles while idle must not write metadata a second time.
        all.addAll(feed(34.0, 35.0, false, false, STILL_MAGNITUDE));
        assertEquals(1, countMetadataWrites(all));
        assertEquals(1, filesWith(".json").size());
        assertEquals(Arrays.asList("start", "pause", "stop"), backend.commands());
    }

    @Test
    public void fullSequence_exactCommandsAndFilesWithRecordedTrace() {
        List<Transition> all = new ArrayList<>();
        all.addAll(step("face-down t=0..3", feed(0.0, 3.0, true, true, STILL_MAGNITUDE)));
        all.addAll(step("repeat face-down t=3.5..4", feed(3.5, 4.0, true, true, STILL_MAGNITUDE)));
        all.addAll(step("lift t=4.5", feed(4.5, 4.5, false, false, STILL_MAGNITUDE)));
        all.addAll(step("repeat lift t=5..5.5", feed(5.0, 5.5, false, false, STILL_MAGNITUDE)));
        all.addAll(step("replace t=6..9", feed(6.0, 9.0, true, true, STILL_MAGNITUDE)));
        all.addAll(step("disarm while recording", Collections.singletonList(
                runtime.dispatch(DisarmEvent.DISARM))));

        assertEquals(Arrays.asList("start", "pause", "resume", "stop"), backend.commands());
        assertEquals(Arrays.asList(RecorderCommand.START, RecorderCommand.PAUSE,
                RecorderCommand.RESUME, RecorderCommand.STOP), commandsOf(all));
        assertEquals(State.DISARMED, runtime.state());
        assertEquals(1, backend.startedFiles().size());
        assertEquals(1, filesWith(".opus").size());
        assertEquals(1, filesWith(".json").size());
        assertEquals(1, countMetadataWrites(all));
        assertEquals(Arrays.asList("double", "single", "long"), vibrator.shapeNames());
        assertEquals(1, runtime.lastFinalizedSession().pauseCount());
        System.out.println("TRACE final | state=" + runtime.state()
                + " | commands=" + backend.commands()
                + " | session=" + runtime.lastFinalizedSession().sessionId()
                + " | files=" + fileNames()
                + " | writtenJson=" + filesWith(".json").size());
    }

    @Test
    public void disarmed_readingsNeverStartAudioOrCreateFiles() {
        runtime.dispatch(DisarmEvent.DISARM);

        List<Transition> transitions = feed(0.0, 3.0, true, true, STILL_MAGNITUDE);

        assertEquals(State.DISARMED, runtime.state());
        assertTrue(commandsOf(transitions).isEmpty());
        assertTrue(backend.commands().isEmpty());
        assertTrue(vibrator.patterns().isEmpty());
        assertEquals(0, filesWith(".opus").size());
        assertEquals(0, filesWith(".json").size());
    }

    // --- helpers -----------------------------------------------------------------------------

    private List<Transition> step(String label, List<Transition> transitions) {
        System.out.println("TRACE " + label + " | state=" + runtime.state()
                + " | commands=" + commandsOf(transitions)
                + " | cues=" + cuesOf(transitions)
                + " | session=" + runtime.currentSessionId()
                + " | opus=" + filesWith(".opus").size()
                + " | json=" + filesWith(".json").size());
        return transitions;
    }

    private List<Transition> feed(double from, double to, boolean faceDown, boolean near,
            double magnitude) {
        for (double t = from; t <= to + 1e-9; t += 0.5) {
            posture(t, faceDown, near, magnitude);
        }
        return pump();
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

    private static int countMetadataWrites(List<Transition> transitions) {
        int count = 0;
        for (Transition transition : transitions) {
            count += transition.metadataWrites().size();
        }
        return count;
    }

    private static List<HapticCue> cuesOf(List<Transition> transitions) {
        List<HapticCue> cues = new ArrayList<>();
        for (Transition transition : transitions) {
            cues.addAll(transition.hapticCues());
        }
        return cues;
    }

    private void posture(double t, boolean faceDown, boolean near, double magnitude) {
        source.enqueue(SensorReading.at(t, faceDown ? -9.0 : 2.0, near ? 0.0 : 5.0, magnitude));
        clock.setEpochMillis(BASE_EPOCH_MILLIS + (long) (t * 1000.0));
    }

    private List<Transition> pump() {
        return runtime.pumpSensors();
    }

    private static List<RecorderCommand> commandsOf(List<Transition> transitions) {
        List<RecorderCommand> commands = new ArrayList<>();
        for (Transition transition : transitions) {
            commands.addAll(transition.recorderCommands());
        }
        return commands;
    }
}
