package com.audio.lifelog.haptics;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.MotionVariance;
import com.audio.lifelog.debounce.OrientationEvent;
import com.audio.lifelog.debounce.ProximityEvent;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;

import org.junit.Test;

/**
 * JVM evidence for the domain-cue -> vibrator-pattern translation. Expected patterns are
 * hard-coded literal timings (the spec's two short pulses / one short pulse / one long pulse),
 * never read back from constants owned by the module under test.
 */
public class HapticCuePlayerTest {

    private static final long[] DOUBLE = {0, 120, 120, 120};
    private static final long[] SINGLE = {0, 120};
    private static final long[] SUSPEND = {0, 40, 45, 70, 50, 35};
    private static final long[] LONG = {0, 600};

    @Test
    public void recordingEntry_playsExactlyOneDoublePulse() {
        DebounceStateMachine machine = new DebounceStateMachine();
        FakeVibratorOutput out = new FakeVibratorOutput();
        HapticCuePlayer player = new HapticCuePlayer(out);

        player.play(machine.onEvent(ArmEvent.ARM));
        player.play(machine.onEvent(TimerTick.at(10)));
        player.play(machine.onEvent(OrientationEvent.FACE_DOWN));
        player.play(machine.onEvent(ProximityEvent.COVERED));
        player.play(machine.onEvent(MotionVariance.sample(0.01, 3)));

        assertEquals(State.RECORDING, machine.state());
        assertEquals("the whole entry sequence must produce one vibration, not one per event",
                1, out.count());
        assertArrayEquals("RECORDING entry = two pulses separated by a gap",
                DOUBLE, out.patterns().get(0));
    }

    @Test
    public void resume_playsOneSingleShortPulseIntoTheSameSequence() {
        DebounceStateMachine machine = armedMachine();
        FakeVibratorOutput out = new FakeVibratorOutput();
        HapticCuePlayer player = new HapticCuePlayer(out);

        reachRecording(machine, player, 10);
        player.play(machine.onEvent(OrientationEvent.LIFTED));
        player.play(machine.onEvent(TimerTick.at(29)));
        player.play(machine.onEvent(OrientationEvent.FACE_DOWN));
        player.play(machine.onEvent(ProximityEvent.COVERED));
        player.play(machine.onEvent(MotionVariance.sample(0.01, 3)));

        assertEquals(State.RECORDING, machine.state());
        assertEquals("start, immediate suspend, then resume = three vibrations", 3, out.count());
        assertArrayEquals(DOUBLE, out.patterns().get(0));
        assertArrayEquals("suspend = immediate descending detent", SUSPEND, out.patterns().get(1));
        assertArrayEquals("resume = one short pulse", SINGLE, out.patterns().get(2));
    }

    @Test
    public void finalize_playsOneLongBuzzIntoTheSameSequence() {
        DebounceStateMachine machine = armedMachine();
        FakeVibratorOutput out = new FakeVibratorOutput();
        HapticCuePlayer player = new HapticCuePlayer(out);

        reachRecording(machine, player, 10);
        player.play(machine.onEvent(OrientationEvent.LIFTED));
        player.play(machine.onEvent(TimerTick.at(41)));

        assertEquals(State.IDLE, machine.state());
        assertEquals("start, immediate suspend, then finalize = three vibrations", 3, out.count());
        assertArrayEquals(DOUBLE, out.patterns().get(0));
        assertArrayEquals(SUSPEND, out.patterns().get(1));
        assertArrayEquals("finalize = one long buzz", LONG, out.patterns().get(2));
    }

    @Test
    public void suspend_emitsImmediateDetentOnLift() {
        DebounceStateMachine machine = armedMachine();
        FakeVibratorOutput out = new FakeVibratorOutput();
        HapticCuePlayer player = new HapticCuePlayer(out);

        reachRecording(machine, player, 10);
        player.play(machine.onEvent(OrientationEvent.LIFTED));

        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(2, out.count());
        assertArrayEquals(SUSPEND, out.patterns().get(1));
    }

    @Test
    public void disarmedFalseTriggerAndDuplicateEvents_playNothing() {
        // DISARMED: no cue for any injected posture/timer input.
        DebounceStateMachine disarmed = new DebounceStateMachine();
        FakeVibratorOutput disarmedOut = new FakeVibratorOutput();
        HapticCuePlayer disarmedPlayer = new HapticCuePlayer(disarmedOut);
        disarmedPlayer.play(disarmed.onEvent(OrientationEvent.FACE_DOWN));
        disarmedPlayer.play(disarmed.onEvent(ProximityEvent.COVERED));
        disarmedPlayer.play(disarmed.onEvent(MotionVariance.sample(0.01, 3)));
        disarmedPlayer.play(disarmed.onEvent(TimerTick.at(40)));
        disarmedPlayer.play(disarmed.onEvent(OrientationEvent.LIFTED));
        assertEquals(State.DISARMED, disarmed.state());
        assertEquals("DISARMED must be silent", 0, disarmedOut.count());

        // False trigger: face-down and covered but still moving past the stillness window.
        DebounceStateMachine idle = armedMachine();
        FakeVibratorOutput idleOut = new FakeVibratorOutput();
        HapticCuePlayer idlePlayer = new HapticCuePlayer(idleOut);
        idlePlayer.play(idle.onEvent(OrientationEvent.FACE_DOWN));
        idlePlayer.play(idle.onEvent(ProximityEvent.COVERED));
        idlePlayer.play(idle.onEvent(MotionVariance.sample(0.20, 3)));
        assertEquals("a moving phone is a false trigger", State.IDLE, idle.state());
        assertEquals("false trigger must be silent", 0, idleOut.count());

        // Repeated duplicate events while already RECORDING: no second cue.
        DebounceStateMachine recording = armedMachine();
        recording.onEvent(TimerTick.at(10));
        reachRecording(recording, new HapticCuePlayer(new FakeVibratorOutput()), 10);
        FakeVibratorOutput duplicateOut = new FakeVibratorOutput();
        HapticCuePlayer duplicatePlayer = new HapticCuePlayer(duplicateOut);
        duplicatePlayer.play(recording.onEvent(OrientationEvent.FACE_DOWN));
        duplicatePlayer.play(recording.onEvent(ProximityEvent.COVERED));
        duplicatePlayer.play(recording.onEvent(MotionVariance.sample(0.01, 3)));
        duplicatePlayer.play(recording.onEvent(TimerTick.at(11)));
        assertEquals(State.RECORDING, recording.state());
        assertEquals("repeated duplicate events must be silent", 0, duplicateOut.count());
    }

    private static DebounceStateMachine armedMachine() {
        DebounceStateMachine machine = new DebounceStateMachine();
        machine.onEvent(ArmEvent.ARM);
        return machine;
    }

    /** Reaches RECORDING through the public event seam and plays every emitted transition. */
    private static void reachRecording(DebounceStateMachine machine, HapticCuePlayer player,
            int second) {
        machine.onEvent(TimerTick.at(second));
        player.play(machine.onEvent(OrientationEvent.FACE_DOWN));
        player.play(machine.onEvent(ProximityEvent.COVERED));
        player.play(machine.onEvent(MotionVariance.sample(0.01, 3)));
        assertEquals(State.RECORDING, machine.state());
    }
}
