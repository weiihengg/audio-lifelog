package com.audio.lifelog.sensorfusion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.HapticCue;
import com.audio.lifelog.debounce.RecorderCommand;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.debounce.Transition;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/**
 * Fusion rules, proven at the two pre-agreed seams: scripted readings enter through the fake
 * {@link SensorEventSource}; derived events leave only through {@link DebounceStateMachine#onEvent}
 * and are observed on the returned {@link Transition}. No adapter internals are touched.
 */
public class SensorFusionAdapterTest {

    private static final double STILL_MAGNITUDE = 9.81;
    private static final double TAP_MAGNITUDE = 15.0;

    // --- [blocking] Gravity Z <= -8.5 m/s^2 ---------------------------------------------------

    @Test
    public void gravityZAtMinus8Point4_doesNotProduceFaceDown() {
        DebounceStateMachine machine = armedMachine();
        SensorFusionAdapter adapter = new SensorFusionAdapter(
                faceDownNearStationary(3.0, -8.4, 0.0), machine);

        List<Transition> transitions = adapter.pump();

        assertEquals(State.IDLE, machine.state());
        assertEquals("Z = -8.4 is above the limit: no start", 0, startCount(transitions));
    }

    @Test
    public void gravityZAtMinus8Point6_producesFaceDown() {
        DebounceStateMachine machine = armedMachine();
        SensorFusionAdapter adapter = new SensorFusionAdapter(
                faceDownNearStationary(3.0, -8.6, 0.0), machine);

        List<Transition> transitions = adapter.pump();

        assertEquals(State.RECORDING, machine.state());
        assertEquals("Z = -8.6 meets the limit: exactly one start", 1, startCount(transitions));
    }

    // --- [blocking] Proximity NEAR / 0.0 cm ---------------------------------------------------

    @Test
    public void proximityFar_doesNotProduceFaceDown() {
        DebounceStateMachine machine = armedMachine();
        SensorFusionAdapter adapter = new SensorFusionAdapter(
                faceDownNearStationary(3.0, -9.0, 5.0), machine);

        List<Transition> transitions = adapter.pump();

        assertEquals(State.IDLE, machine.state());
        assertEquals("FAR is not a face-down surface: no start", 0, startCount(transitions));
    }

    @Test
    public void proximityNearAtZeroCentimetres_producesFaceDown() {
        DebounceStateMachine machine = armedMachine();
        SensorFusionAdapter adapter = new SensorFusionAdapter(
                faceDownNearStationary(3.0, -9.0, 0.0), machine);

        List<Transition> transitions = adapter.pump();

        assertEquals(State.RECORDING, machine.state());
        assertEquals(1, startCount(transitions));
    }

    // --- Variance < 0.05 m/s^2 sustained over a sliding window >= 3.0 s -----------------------

    @Test
    public void stableAcceleration_crossesStillnessThresholdOnlyAtThreeSeconds() {
        DebounceStateMachine machine = armedMachine();
        FakeSensorEventSource source = new FakeSensorEventSource();
        SensorFusionAdapter adapter = new SensorFusionAdapter(source, machine);

        source.enqueue(reading(0.0, -9.0, 0.0, STILL_MAGNITUDE));
        source.enqueue(reading(1.0, -9.0, 0.0, STILL_MAGNITUDE));
        adapter.pump();
        assertEquals("a 2 s span is short of the 3 s window", State.IDLE, machine.state());

        source.enqueue(reading(2.0, -9.0, 0.0, STILL_MAGNITUDE));
        source.enqueue(reading(3.0, -9.0, 0.0, STILL_MAGNITUDE));
        List<Transition> transitions = adapter.pump();

        assertEquals("stillness completes at exactly 3.0 s", State.RECORDING, machine.state());
        assertEquals(1, startCount(transitions));
    }

    @Test
    public void highVariance_overThreeSeconds_doesNotProduceFaceDown() {
        DebounceStateMachine machine = armedMachine();
        FakeSensorEventSource source = new FakeSensorEventSource();
        SensorFusionAdapter adapter = new SensorFusionAdapter(source, machine);

        // Alternating magnitudes give a variance of 0.25 m/s^2, well above the 0.05 limit.
        for (double t = 0.0; t <= 3.0 + 1e-9; t += 0.5) {
            double magnitude = (((long) (t * 2)) % 2 == 0) ? 9.0 : 10.0;
            source.enqueue(reading(t, -9.0, 0.0, magnitude));
        }

        List<Transition> transitions = adapter.pump();

        assertEquals(State.IDLE, machine.state());
        assertEquals("variance 0.25 >= 0.05 must not trigger", 0, startCount(transitions));
    }

    // --- Momentary surface vibration ----------------------------------------------------------

    @Test
    public void momentarySurfaceVibration_neverProducesFaceDown() {
        DebounceStateMachine machine = armedMachine();
        FakeSensorEventSource source = new FakeSensorEventSource();
        SensorFusionAdapter adapter = new SensorFusionAdapter(source, machine);

        // Face-down and covered throughout; one brief tap at 2.0 s. Run to 5.0 s so the tap is
        // still inside the 3 s sliding window at the end — no stillness window can complete.
        for (double t = 0.0; t <= 5.0 + 1e-9; t += 0.5) {
            double magnitude = (Math.abs(t - 2.0) < 1e-9) ? TAP_MAGNITUDE : STILL_MAGNITUDE;
            source.enqueue(reading(t, -9.0, 0.0, magnitude));
        }

        List<Transition> transitions = adapter.pump();

        assertEquals(State.IDLE, machine.state());
        assertEquals("a tap must not start a session", 0, startCount(transitions));
        assertTrue("a tap must not emit any recorder command", allCommands(transitions).isEmpty());
    }

    @Test
    public void afterMomentaryTap_stillnessMustReaccumulateBeforeTrigger() {
        DebounceStateMachine machine = armedMachine();
        FakeSensorEventSource source = new FakeSensorEventSource();
        SensorFusionAdapter adapter = new SensorFusionAdapter(source, machine);

        for (double t = 0.0; t <= 3.0 + 1e-9; t += 0.5) {
            double magnitude = (Math.abs(t - 2.0) < 1e-9) ? TAP_MAGNITUDE : STILL_MAGNITUDE;
            source.enqueue(reading(t, -9.0, 0.0, magnitude));
        }
        assertEquals("3.0 s: the tap is still inside the window", 0,
                startCount(adapter.pump()));

        for (double t = 3.5; t <= 5.0 + 1e-9; t += 0.5) {
            source.enqueue(reading(t, -9.0, 0.0, STILL_MAGNITUDE));
        }
        assertEquals("5.0 s: the tap is on the window boundary", 0,
                startCount(adapter.pump()));

        // The tap is now older than the window; only fresh, genuinely still samples can trigger.
        source.enqueue(reading(5.5, -9.0, 0.0, STILL_MAGNITUDE));
        List<Transition> afterStillness = adapter.pump();

        assertEquals("only sustained post-tap stillness may start a session",
                Arrays.asList(RecorderCommand.START), allCommands(afterStillness));
    }

    // --- Integration: events flow through the injected input interface -----------------------

    @Test
    public void fusedReadings_flowIntoInjectedStateMachine_startThenPause() {
        DebounceStateMachine machine = armedMachine();
        FakeSensorEventSource source = faceDownNearStationary(3.0, -9.0, 0.0);
        SensorFusionAdapter adapter = new SensorFusionAdapter(source, machine);

        List<Transition> transitions = adapter.pump();

        assertEquals(State.RECORDING, machine.state());
        assertNotNull("the machine allocates a session through onEvent", machine.currentSessionId());
        assertEquals(Arrays.asList(RecorderCommand.START), allCommands(transitions));
        assertEquals(Arrays.asList(HapticCue.DOUBLE_PULSE), allCues(transitions));

        // A lift is likewise delivered through onEvent and pauses immediately.
        source.enqueue(reading(4.0, 2.0, 5.0, STILL_MAGNITUDE));
        List<Transition> afterLift = adapter.pump();

        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), allCommands(afterLift));
        assertEquals(Arrays.asList(HapticCue.SUSPEND_DETENT), allCues(afterLift));
    }

    @Test
    public void realDeviceJitter_faceUpPlacement_reachesStillnessAndStartsRecording() {
        List<SensorReading> queue = new java.util.ArrayList<>();
        SensorEventSource source = () -> {
            List<SensorReading> batch = new java.util.ArrayList<>(queue);
            queue.clear();
            return batch;
        };
        com.audio.lifelog.settings.DeskTriggerMode mode =
                com.audio.lifelog.settings.DeskTriggerMode.FACE_UP_OR_DOWN;
        DebounceStateMachine machine = new DebounceStateMachine(30, mode);
        machine.onEvent(ArmEvent.ARM);
        SensorFusionAdapter adapter = new SensorFusionAdapter(source, machine, mode);

        // Simulate ~205ms Android SENSOR_DELAY_NORMAL samples: without a retention margin,
        // t0=0.0 is evicted at t=4.100, leaving span=3.895 (< 4.0) forever.
        for (int i = 0; i <= 30; i++) {
            double t = i * 0.205;
            queue.add(SensorReading.at(t, 9.81, 5.0, STILL_MAGNITUDE, 0.1, 150.0));
            adapter.pump();
        }

        assertEquals(State.RECORDING, machine.state());
    }

    // --- helpers -----------------------------------------------------------------------------

    private static SensorReading reading(double t, double gravityZ, double proximityCm,
            double accelerationMagnitude) {
        return SensorReading.at(t, gravityZ, proximityCm, accelerationMagnitude);
    }

    private static DebounceStateMachine armedMachine() {
        DebounceStateMachine machine = new DebounceStateMachine();
        machine.onEvent(ArmEvent.ARM);
        machine.onEvent(TimerTick.at(0));
        return machine;
    }

    private static FakeSensorEventSource faceDownNearStationary(double durationSeconds,
            double gravityZ, double proximityCm) {
        FakeSensorEventSource source = new FakeSensorEventSource();
        for (double t = 0.0; t <= durationSeconds + 1e-9; t += 0.5) {
            source.enqueue(reading(t, gravityZ, proximityCm, STILL_MAGNITUDE));
        }
        return source;
    }

    private static int startCount(List<Transition> transitions) {
        int count = 0;
        for (RecorderCommand command : allCommands(transitions)) {
            if (command == RecorderCommand.START) {
                count++;
            }
        }
        return count;
    }

    private static List<RecorderCommand> allCommands(List<Transition> transitions) {
        List<RecorderCommand> commands = new ArrayList<>();
        for (Transition transition : transitions) {
            commands.addAll(transition.recorderCommands());
        }
        return commands;
    }

    private static List<HapticCue> allCues(List<Transition> transitions) {
        List<HapticCue> cues = new ArrayList<>();
        for (Transition transition : transitions) {
            cues.addAll(transition.hapticCues());
        }
        return cues;
    }
}
