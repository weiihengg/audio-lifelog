package com.audio.lifelog.debounce;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.settings.DeskTriggerMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/**
 * PURE JVM DOMAIN EVIDENCE — face-up desk guards are injected as domain events and observed only
 * on the returned {@link Transition}. No Android framework, clock, sensors or file I/O. The
 * face-down constants and haptic cues are asserted unchanged in the same seam.
 */
public class FaceUpDeskModeTest {

    @Test
    public void faceUpPlacement_meetingEveryGuard_whileModeOn_entersRecordingWithSameCues() {
        DebounceStateMachine machine = armedFaceUpMachine(30);
        goodFaceUpPlacement(machine);

        Transition t = machine.onEvent(stillForFaceUp());

        assertEquals(State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.START), commands(t));
        assertEquals(Arrays.asList(HapticCue.DOUBLE_PULSE), cues(t));
        assertNotNull(machine.currentSessionId());
    }

    @Test
    public void modeOff_faceUpPlacement_neverStartsRecording() {
        DebounceStateMachine machine = new DebounceStateMachine(30, DeskTriggerMode.FACE_DOWN_ONLY);
        machine.onEvent(ArmEvent.ARM);
        machine.onEvent(TimerTick.at(10));
        goodFaceUpPlacement(machine);

        Transition t = machine.onEvent(stillForFaceUp());

        assertEquals(State.IDLE, machine.state());
        assertTrue(commands(t).isEmpty());
        assertTrue(cues(t).isEmpty());
    }

    @Test
    public void lowLight_preventsFaceUpTrigger() {
        DebounceStateMachine machine = armedFaceUpMachine(30);
        machine.onEvent(OrientationEvent.FACE_UP);
        machine.onEvent(ProximityEvent.EXPOSED);
        machine.onEvent(AmbientLight.sample(9.99)); // below 10 lux: bag/drawer
        machine.onEvent(LateralAcceleration.sample(0.1));

        Transition t = machine.onEvent(stillForFaceUp());

        assertEquals(State.IDLE, machine.state());
        assertTrue(commands(t).isEmpty());
    }

    @Test
    public void lightAtTenLux_allowsFaceUpTrigger() {
        DebounceStateMachine machine = armedFaceUpMachine(30);
        machine.onEvent(OrientationEvent.FACE_UP);
        machine.onEvent(ProximityEvent.EXPOSED);
        machine.onEvent(AmbientLight.sample(10.0)); // inclusive boundary
        machine.onEvent(LateralAcceleration.sample(0.1));

        Transition t = machine.onEvent(stillForFaceUp());

        assertEquals(Arrays.asList(RecorderCommand.START), commands(t));
    }

    @Test
    public void blockedProximity_preventsFaceUpTrigger() {
        DebounceStateMachine machine = armedFaceUpMachine(30);
        machine.onEvent(OrientationEvent.FACE_UP);
        machine.onEvent(ProximityEvent.COVERED); // blocked: inside a bag or drawer
        machine.onEvent(AmbientLight.sample(500.0));
        machine.onEvent(LateralAcceleration.sample(0.1));

        Transition t = machine.onEvent(stillForFaceUp());

        assertEquals(State.IDLE, machine.state());
        assertTrue(commands(t).isEmpty());
    }

    @Test
    public void excessLateralAcceleration_preventsFaceUpTrigger() {
        DebounceStateMachine machine = armedFaceUpMachine(30);
        machine.onEvent(OrientationEvent.FACE_UP);
        machine.onEvent(ProximityEvent.EXPOSED);
        machine.onEvent(AmbientLight.sample(500.0));
        machine.onEvent(LateralAcceleration.sample(3.51)); // above 3.5 m/s^2

        Transition t = machine.onEvent(stillForFaceUp());

        assertEquals(State.IDLE, machine.state());
        assertTrue(commands(t).isEmpty());
    }

    @Test
    public void lateralAtLimit_allowsFaceUpTrigger() {
        DebounceStateMachine machine = armedFaceUpMachine(30);
        machine.onEvent(OrientationEvent.FACE_UP);
        machine.onEvent(ProximityEvent.EXPOSED);
        machine.onEvent(AmbientLight.sample(500.0));
        machine.onEvent(LateralAcceleration.sample(3.5)); // inclusive boundary

        Transition t = machine.onEvent(stillForFaceUp());

        assertEquals(Arrays.asList(RecorderCommand.START), commands(t));
    }

    @Test
    public void varianceAtFaceUpLimit_preventsFaceUpTrigger() {
        DebounceStateMachine machine = armedFaceUpMachine(30);
        goodFaceUpPlacement(machine);

        // 0.04 would pass the unchanged face-down 0.05 limit but fails the stricter 0.03.
        Transition t = machine.onEvent(MotionVariance.sample(0.04, 4));

        assertEquals(State.IDLE, machine.state());
        assertTrue(commands(t).isEmpty());
    }

    @Test
    public void shorterStillness_preventsFaceUpTrigger() {
        DebounceStateMachine machine = armedFaceUpMachine(30);
        goodFaceUpPlacement(machine);

        // The face-down 3 s window must not be reused for face-up.
        Transition t = machine.onEvent(MotionVariance.sample(0.01, 3));

        assertEquals(State.IDLE, machine.state());
        assertTrue(commands(t).isEmpty());
    }

    @Test
    public void gravityNotFaceUp_preventsFaceUpTrigger() {
        DebounceStateMachine machine = armedFaceUpMachine(30);
        machine.onEvent(OrientationEvent.FACE_DOWN); // +8.5 guard not met
        machine.onEvent(ProximityEvent.EXPOSED);
        machine.onEvent(AmbientLight.sample(500.0));
        machine.onEvent(LateralAcceleration.sample(0.1));

        Transition t = machine.onEvent(stillForFaceUp());

        assertEquals(State.IDLE, machine.state());
        assertTrue(commands(t).isEmpty());
    }

    @Test
    public void faceDownBehaviour_unchangedThreeSecondsAndPointZeroFiveLimit() {
        DebounceStateMachine machine = new DebounceStateMachine(30, DeskTriggerMode.FACE_DOWN_ONLY);
        machine.onEvent(ArmEvent.ARM);
        machine.onEvent(TimerTick.at(10));
        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);

        // 0.04 < 0.05 over exactly 3 s: the v0.0.1 trigger must still fire.
        Transition t = machine.onEvent(MotionVariance.sample(0.04, 3));

        assertEquals(State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.START), commands(t));
        assertEquals(Arrays.asList(HapticCue.DOUBLE_PULSE), cues(t));
    }

    @Test
    public void faceUpSession_losingOrientation_suspendsWithPauseThenResumesSameSession() {
        DebounceStateMachine machine = armedFaceUpMachine(30);
        goodFaceUpPlacement(machine);
        Transition started = machine.onEvent(stillForFaceUp());
        String session = sessionIdOf(started);

        Transition lifted = machine.onEvent(OrientationEvent.LIFTED);
        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), commands(lifted));
        assertEquals(Arrays.asList(HapticCue.SUSPEND_DETENT), cues(lifted));

        machine.onEvent(TimerTick.at(29));
        goodFaceUpPlacement(machine);
        Transition resumed = machine.onEvent(stillForFaceUp());
        assertEquals(Arrays.asList(RecorderCommand.RESUME), commands(resumed));
        assertEquals(Arrays.asList(HapticCue.SINGLE_PULSE), cues(resumed));
        assertEquals(session, sessionIdOf(resumed));
    }

    @Test
    public void faceUpSession_blockedProximity_suspendsWithPause() {
        DebounceStateMachine machine = armedFaceUpMachine(30);
        goodFaceUpPlacement(machine);
        machine.onEvent(stillForFaceUp());

        Transition covered = machine.onEvent(ProximityEvent.COVERED);

        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), commands(covered));
    }

    @Test
    public void fifteenSecondWindow_governsFaceUpSessionFinalization() {
        DebounceStateMachine machine = armedFaceUpMachine(15);
        goodFaceUpPlacement(machine);
        machine.onEvent(stillForFaceUp()); // started at t=10
        machine.onEvent(OrientationEvent.LIFTED);

        assertTrue("14 s into suspension must not finalize",
                commands(machine.onEvent(TimerTick.at(24))).isEmpty());
        Transition finalized = machine.onEvent(TimerTick.at(25));

        assertEquals(State.IDLE, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.STOP), commands(finalized));
        assertEquals(Arrays.asList(HapticCue.LONG_BUZZ), cues(finalized));
        assertEquals(1, finalized.metadataWrites().size());
    }

    @Test
    public void sixtySecondWindow_governsFaceUpSessionResumePastThirtySeconds() {
        DebounceStateMachine machine = armedFaceUpMachine(60);
        goodFaceUpPlacement(machine);
        String session = sessionIdOf(machine.onEvent(stillForFaceUp()));
        machine.onEvent(OrientationEvent.LIFTED);
        machine.onEvent(TimerTick.at(50)); // past the old 30 s boundary

        goodFaceUpPlacement(machine);
        Transition resumed = machine.onEvent(stillForFaceUp());

        assertEquals(State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.RESUME), commands(resumed));
        assertEquals(session, sessionIdOf(resumed));
    }

    @Test
    public void faceDownMode_flippingToFaceUp_whileRecording_suspendsWithPause() {
        DebounceStateMachine machine = new DebounceStateMachine(30, DeskTriggerMode.FACE_DOWN_ONLY);
        machine.onEvent(ArmEvent.ARM);
        machine.onEvent(TimerTick.at(10));
        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        machine.onEvent(MotionVariance.sample(0.01, 3));
        assertEquals(State.RECORDING, machine.state());

        Transition t = machine.onEvent(OrientationEvent.FACE_UP);

        assertEquals("a flip to the other flat orientation is still a lift",
                State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), commands(t));
    }

    @Test
    public void faceUpMode_flippingToFaceDown_whileRecording_suspendsWithPause() {
        DebounceStateMachine machine = armedFaceUpMachine(30);
        goodFaceUpPlacement(machine);
        machine.onEvent(stillForFaceUp());
        assertEquals(State.RECORDING, machine.state());

        Transition t = machine.onEvent(OrientationEvent.FACE_DOWN);

        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), commands(t));
    }

    @Test
    public void disarmWhileFaceUpRecording_finalizesOnceWithTheSameCues() {
        DebounceStateMachine machine = armedFaceUpMachine(30);
        goodFaceUpPlacement(machine);
        machine.onEvent(stillForFaceUp());

        Transition t = machine.onEvent(DisarmEvent.DISARM);

        assertEquals(State.DISARMED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.STOP), commands(t));
        assertEquals(Arrays.asList(HapticCue.LONG_BUZZ), cues(t));
        assertEquals(1, t.metadataWrites().size());
    }

    // --- helpers -----------------------------------------------------------------------------

    private static DebounceStateMachine armedFaceUpMachine(long debounceSeconds) {
        DebounceStateMachine machine = new DebounceStateMachine(debounceSeconds,
                DeskTriggerMode.FACE_UP_DESK);
        machine.onEvent(ArmEvent.ARM);
        machine.onEvent(TimerTick.at(10));
        return machine;
    }

    /** Feeds every guard at a passing value; the caller may replace one before the last sample. */
    private static void goodFaceUpPlacement(DebounceStateMachine machine) {
        machine.onEvent(OrientationEvent.FACE_UP);
        machine.onEvent(ProximityEvent.EXPOSED);
        machine.onEvent(AmbientLight.sample(500.0));
        machine.onEvent(LateralAcceleration.sample(0.1));
    }

    private static MotionVariance stillForFaceUp() {
        return MotionVariance.sample(0.01, 4);
    }

    private static String sessionIdOf(Transition transition) {
        for (Effect effect : transition.effects()) {
            if (effect instanceof Effect.RecorderCommandEmitted) {
                return ((Effect.RecorderCommandEmitted) effect).sessionId();
            }
        }
        throw new AssertionError("no recorder command in " + transition);
    }

    private static List<RecorderCommand> commands(Transition transition) {
        List<RecorderCommand> result = new ArrayList<>();
        for (Effect effect : transition.effects()) {
            if (effect instanceof Effect.RecorderCommandEmitted) {
                result.add(((Effect.RecorderCommandEmitted) effect).command());
            }
        }
        return result;
    }

    private static List<HapticCue> cues(Transition transition) {
        List<HapticCue> result = new ArrayList<>();
        for (Effect effect : transition.effects()) {
            if (effect instanceof Effect.HapticCueEmitted) {
                result.add(((Effect.HapticCueEmitted) effect).cue());
            }
        }
        return result;
    }
}
