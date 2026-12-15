package com.audio.lifelog.sensorfusion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.RecorderCommand;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.debounce.Transition;
import com.audio.lifelog.settings.DeskTriggerMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/**
 * JVM FUSION EVIDENCE — scripted readings enter through the fake {@link SensorEventSource}; the
 * only observations are the state machine's state and the recorder commands it emitted. No
 * Android sensor, clock or device is involved.
 */
public class FaceUpFusionTest {
    private static final double STILL_MAGNITUDE = 9.81;

    @Test
    public void gravityZAtPlus8Point5_withAllGuards_producesExactlyOneFaceUpStart() {
        DebounceStateMachine machine = armedMachine(DeskTriggerMode.FACE_UP_DESK);
        List<Transition> transitions = pump(steady(4.0, 8.5, 5.0, 0.1, 100.0), machine,
                DeskTriggerMode.FACE_UP_DESK);

        assertEquals(State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.START), allCommands(transitions));
    }

    @Test
    public void gravityZAtPlus8Point4_doesNotProduceFaceUp() {
        DebounceStateMachine machine = armedMachine(DeskTriggerMode.FACE_UP_DESK);
        List<Transition> transitions = pump(steady(4.0, 8.4, 5.0, 0.1, 100.0), machine,
                DeskTriggerMode.FACE_UP_DESK);

        assertEquals(State.IDLE, machine.state());
        assertTrue(allCommands(transitions).isEmpty());
    }

    @Test
    public void blockedProximity_doesNotProduceFaceUp() {
        DebounceStateMachine machine = armedMachine(DeskTriggerMode.FACE_UP_DESK);
        List<Transition> transitions = pump(steady(4.0, 9.0, 0.0, 0.1, 100.0), machine,
                DeskTriggerMode.FACE_UP_DESK);

        assertEquals(State.IDLE, machine.state());
        assertTrue(allCommands(transitions).isEmpty());
    }

    @Test
    public void lowLight_doesNotProduceFaceUp() {
        DebounceStateMachine machine = armedMachine(DeskTriggerMode.FACE_UP_DESK);
        List<Transition> transitions = pump(steady(4.0, 9.0, 5.0, 0.1, 9.99), machine,
                DeskTriggerMode.FACE_UP_DESK);

        assertEquals(State.IDLE, machine.state());
        assertTrue(allCommands(transitions).isEmpty());
    }

    @Test
    public void excessLateralAcceleration_doesNotProduceFaceUp() {
        DebounceStateMachine machine = armedMachine(DeskTriggerMode.FACE_UP_DESK);
        List<Transition> transitions = pump(steady(4.0, 9.0, 5.0, 3.51, 100.0), machine,
                DeskTriggerMode.FACE_UP_DESK);

        assertEquals(State.IDLE, machine.state());
        assertTrue(allCommands(transitions).isEmpty());
    }

    @Test
    public void alternatingMagnitudes_overFourSeconds_doesNotProduceFaceUp() {
        DebounceStateMachine machine = armedMachine(DeskTriggerMode.FACE_UP_DESK);
        FakeSensorEventSource source = new FakeSensorEventSource();
        for (double t = 0.0; t <= 4.0 + 1e-9; t += 0.5) {
            double magnitude = (((long) (t * 2)) % 2 == 0) ? 9.0 : 10.0;
            source.enqueue(reading(t, 9.0, 5.0, magnitude, 0.1, 100.0));
        }

        List<Transition> transitions = new SensorFusionAdapter(source, machine,
                DeskTriggerMode.FACE_UP_DESK).pump();

        assertEquals(State.IDLE, machine.state());
        assertTrue(allCommands(transitions).isEmpty());
    }

    @Test
    public void faceUpStillness_completesAtFourSeconds_notAtThree() {
        DebounceStateMachine machine = armedMachine(DeskTriggerMode.FACE_UP_DESK);
        FakeSensorEventSource source = new FakeSensorEventSource();
        SensorFusionAdapter adapter = new SensorFusionAdapter(source, machine,
                DeskTriggerMode.FACE_UP_DESK);

        for (double t = 0.0; t <= 3.0 + 1e-9; t += 0.5) {
            source.enqueue(reading(t, 9.0, 5.0, STILL_MAGNITUDE, 0.1, 100.0));
        }
        adapter.pump();
        assertEquals("3 s is the face-down window, not the face-up window",
                State.IDLE, machine.state());

        source.enqueue(reading(3.5, 9.0, 5.0, STILL_MAGNITUDE, 0.1, 100.0));
        source.enqueue(reading(4.0, 9.0, 5.0, STILL_MAGNITUDE, 0.1, 100.0));
        List<Transition> transitions = adapter.pump();

        assertEquals("stillness completes at exactly 4.0 s", State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.START), allCommands(transitions));
    }

    @Test
    public void faceUpWindow_keepsAFourSecondOldSpikeUntilItAgesOut() {
        DebounceStateMachine machine = armedMachine(DeskTriggerMode.FACE_UP_DESK);
        FakeSensorEventSource source = new FakeSensorEventSource();
        SensorFusionAdapter adapter = new SensorFusionAdapter(source, machine,
                DeskTriggerMode.FACE_UP_DESK);

        for (double t = 0.0; t <= 4.0 + 1e-9; t += 0.5) {
            double magnitude = (t < 1e-9) ? 15.0 : STILL_MAGNITUDE;
            source.enqueue(reading(t, 9.0, 5.0, magnitude, 0.1, 100.0));
        }
        adapter.pump();
        assertEquals("a spike exactly 4.0 s old is still inside the window",
                State.IDLE, machine.state());

        source.enqueue(reading(4.5, 9.0, 5.0, STILL_MAGNITUDE, 0.1, 100.0));
        List<Transition> transitions = adapter.pump();

        assertEquals(State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.START), allCommands(transitions));
    }

    @Test
    public void modeOff_faceUpReadingsNeverStartRecording() {
        DebounceStateMachine machine = armedMachine(DeskTriggerMode.FACE_DOWN_ONLY);
        List<Transition> transitions = new SensorFusionAdapter(steady(4.0, 9.0, 5.0, 0.1, 100.0),
                machine, DeskTriggerMode.FACE_DOWN_ONLY).pump();

        assertEquals(State.IDLE, machine.state());
        assertTrue(allCommands(transitions).isEmpty());
    }

    // --- helpers -----------------------------------------------------------------------------

    private static DebounceStateMachine armedMachine(DeskTriggerMode mode) {
        DebounceStateMachine machine = new DebounceStateMachine(30, mode);
        machine.onEvent(ArmEvent.ARM);
        machine.onEvent(TimerTick.at(0));
        return machine;
    }

    private static FakeSensorEventSource steady(double durationSeconds, double gravityZ,
            double proximityCm, double lateral, double lux) {
        FakeSensorEventSource source = new FakeSensorEventSource();
        for (double t = 0.0; t <= durationSeconds + 1e-9; t += 0.5) {
            source.enqueue(reading(t, gravityZ, proximityCm, STILL_MAGNITUDE, lateral, lux));
        }
        return source;
    }

    private static SensorReading reading(double t, double gravityZ, double proximityCm,
            double magnitude, double lateral, double lux) {
        return SensorReading.at(t, gravityZ, proximityCm, magnitude, lateral, lux);
    }

    private static List<Transition> pump(FakeSensorEventSource source, DebounceStateMachine machine,
            DeskTriggerMode mode) {
        return new SensorFusionAdapter(source, machine, mode).pump();
    }

    private static List<RecorderCommand> allCommands(List<Transition> transitions) {
        List<RecorderCommand> commands = new ArrayList<>();
        for (Transition transition : transitions) {
            commands.addAll(transition.recorderCommands());
        }
        return commands;
    }
}
