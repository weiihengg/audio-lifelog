package com.audio.lifelog.debounce;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/**
 * Behaviour of the pure debounce domain engine. This suite runs on the JVM with no Android
 * framework and no device: every decision is made through {@link DebounceStateMachine#onEvent}
 * and observed on the returned {@link Transition}.
 */
public class DebounceStateMachineTest {

    @Test
    public void armingFromDisarmed_entersIdleWithoutTouchingRecorder() {
        DebounceStateMachine machine = new DebounceStateMachine();
        assertEquals(State.DISARMED, machine.state());

        Transition t = machine.onEvent(ArmEvent.ARM);

        assertEquals(State.IDLE, machine.state());
        assertEquals(State.DISARMED, t.fromState());
        assertEquals(State.IDLE, t.toState());
        assertEquals(Arrays.asList(State.IDLE), t.statesVisited());
        assertTrue("arming must not drive the recorder", t.recorderCommands().isEmpty());
        assertTrue("arming must not buzz", t.hapticCues().isEmpty());
    }

    @Test
    public void faceDownCoveredAndStill_whileIdle_entersRecording_withStartAndDoublePulse() {
        DebounceStateMachine machine = armedMachine();
        machine.onEvent(TimerTick.at(10));

        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        Transition t = machine.onEvent(stationarySample());

        assertEquals(State.RECORDING, machine.state());
        assertEquals(State.RECORDING, t.toState());
        assertEquals(Arrays.asList(State.RECORDING), t.statesVisited());
        assertEquals(Arrays.asList(RecorderCommand.START), t.recorderCommands());
        assertEquals(Arrays.asList(HapticCue.DOUBLE_PULSE), t.hapticCues());
        assertTrue("no metadata at session start", t.metadataWrites().isEmpty());
        assertNotNull("a session id is allocated on start", machine.currentSessionId());
        assertEquals(machine.currentSessionId(), sessionIdOf(t));
        assertEquals("start then double-pulse",
                Arrays.asList(Effect.RecorderCommandEmitted.class, Effect.HapticCueEmitted.class),
                effectTypes(t));
    }

    @Test
    public void phoneLift_whileRecording_immediatelySuspends_withPause() {
        DebounceStateMachine machine = armedMachine();
        String sessionId = startRecording(machine);

        Transition t = machine.onEvent(OrientationEvent.LIFTED);

        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(State.SUSPENDED), t.statesVisited());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), t.recorderCommands());
        assertEquals(Arrays.asList(HapticCue.SUSPEND_DETENT), t.hapticCues());
        assertTrue(t.metadataWrites().isEmpty());
        assertEquals(sessionId, sessionIdOf(t));
        assertEquals(sessionId, machine.currentSessionId());
    }

    @Test
    public void replacementAtTwentyNineSeconds_resumesSameSession_withResumeAndSinglePulse() {
        DebounceStateMachine machine = armedMachine();
        String sessionId = startRecording(machine);
        machine.onEvent(OrientationEvent.LIFTED);

        Transition tick = machine.onEvent(TimerTick.at(29));
        assertEquals("29 s is inside the debounce window", State.SUSPENDED, machine.state());
        assertTrue("no effects before the 30 s deadline", tick.effects().isEmpty());

        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        Transition t = machine.onEvent(stationarySample());

        assertEquals(State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.RESUME), t.recorderCommands());
        assertEquals(Arrays.asList(HapticCue.SINGLE_PULSE), t.hapticCues());
        assertEquals("resume keeps the original session id", sessionId, machine.currentSessionId());
        assertEquals(sessionId, sessionIdOf(t));
        assertTrue("resume writes no metadata", t.metadataWrites().isEmpty());
    }

    @Test
    public void timerTickAtThirtyOneSeconds_finalizesViaFinalizedToIdle_withStopLongBuzzAndOneMetadataWrite() {
        DebounceStateMachine machine = armedMachine();
        String sessionId = startRecording(machine);
        machine.onEvent(OrientationEvent.LIFTED);

        Transition t = machine.onEvent(TimerTick.at(31));

        assertEquals(State.IDLE, machine.state());
        assertEquals(State.SUSPENDED, t.fromState());
        assertEquals("FINALIZED is traversed before returning to IDLE",
                Arrays.asList(State.FINALIZED, State.IDLE), t.statesVisited());
        assertEquals(Arrays.asList(RecorderCommand.STOP), t.recorderCommands());
        assertEquals(Arrays.asList(HapticCue.LONG_BUZZ), t.hapticCues());
        assertEquals("metadata written exactly once", 1, t.metadataWrites().size());
        assertEquals(sessionId, sessionIdOf(t));
        SessionMetadata metadata = t.metadataWrites().get(0);
        assertEquals(sessionId, metadata.sessionId());
        assertEquals("one lift means one pause", 1, metadata.pauseCount());
        assertEquals(31, metadata.finalizedAtSecond());
        assertEquals("stop, long buzz, metadata",
                Arrays.asList(Effect.RecorderCommandEmitted.class, Effect.HapticCueEmitted.class,
                        Effect.MetadataWritten.class),
                effectTypes(t));
        assertNull("session is closed after finalization", machine.currentSessionId());
    }

    @Test
    public void spuriousEventsWhileDisarmed_emitNoCommandsCuesOrMetadata() {
        DebounceStateMachine machine = new DebounceStateMachine();
        List<Transition> transitions = Arrays.asList(
                machine.onEvent(OrientationEvent.FACE_DOWN),
                machine.onEvent(ProximityEvent.COVERED),
                machine.onEvent(stationarySample()),
                machine.onEvent(TimerTick.at(40)),
                machine.onEvent(OrientationEvent.LIFTED));

        assertEquals(State.DISARMED, machine.state());
        for (Transition t : transitions) {
            assertTrue("no recorder command while disarmed: " + t, t.recorderCommands().isEmpty());
            assertTrue("no haptic cue while disarmed: " + t, t.hapticCues().isEmpty());
            assertTrue("no metadata while disarmed: " + t, t.metadataWrites().isEmpty());
        }
    }

    @Test
    public void falseTriggersWhileIdle_emitNoRecorderCommands() {
        DebounceStateMachine moving = armedMachine();
        moving.onEvent(OrientationEvent.FACE_DOWN);
        moving.onEvent(ProximityEvent.COVERED);
        assertEquals(State.IDLE, moving.state());
        assertTrue("face-down but moving is a false trigger",
                moving.onEvent(movingSample()).recorderCommands().isEmpty());

        DebounceStateMachine tooBrief = armedMachine();
        tooBrief.onEvent(OrientationEvent.FACE_DOWN);
        tooBrief.onEvent(ProximityEvent.COVERED);
        assertTrue("stillness shorter than the 3 s window is a false trigger",
                tooBrief.onEvent(MotionVariance.sample(0.01, 1)).recorderCommands().isEmpty());

        DebounceStateMachine uncovered = armedMachine();
        uncovered.onEvent(OrientationEvent.FACE_DOWN);
        uncovered.onEvent(stationarySample());
        assertEquals(State.IDLE, uncovered.state());
        assertTrue("face-down but not covered is a false trigger",
                uncovered.onEvent(ProximityEvent.EXPOSED).recorderCommands().isEmpty());

        DebounceStateMachine lifted = armedMachine();
        lifted.onEvent(ProximityEvent.COVERED);
        lifted.onEvent(stationarySample());
        assertEquals(State.IDLE, lifted.state());
        assertTrue("covered and still but not face-down is a false trigger",
                lifted.onEvent(OrientationEvent.LIFTED).recorderCommands().isEmpty());
    }

    @Test
    public void fullLifecycle_emitsStartPauseResumePauseStop_inOrder() {
        DebounceStateMachine machine = new DebounceStateMachine();
        List<Effect> all = new ArrayList<>();
        all.addAll(machine.onEvent(ArmEvent.ARM).effects());
        all.addAll(machine.onEvent(OrientationEvent.FACE_DOWN).effects());
        all.addAll(machine.onEvent(ProximityEvent.COVERED).effects());
        all.addAll(machine.onEvent(stationarySample()).effects());
        all.addAll(machine.onEvent(OrientationEvent.LIFTED).effects());
        all.addAll(machine.onEvent(TimerTick.at(29)).effects());
        all.addAll(machine.onEvent(OrientationEvent.FACE_DOWN).effects());
        all.addAll(machine.onEvent(ProximityEvent.COVERED).effects());
        all.addAll(machine.onEvent(stationarySample()).effects());
        all.addAll(machine.onEvent(OrientationEvent.LIFTED).effects());
        all.addAll(machine.onEvent(TimerTick.at(60)).effects());

        assertEquals(Arrays.asList(RecorderCommand.START, RecorderCommand.PAUSE,
                RecorderCommand.RESUME, RecorderCommand.PAUSE, RecorderCommand.STOP),
                commandsIn(all));
        assertEquals(Arrays.asList(HapticCue.DOUBLE_PULSE, HapticCue.SUSPEND_DETENT,
                HapticCue.SINGLE_PULSE, HapticCue.SUSPEND_DETENT, HapticCue.LONG_BUZZ),
                cuesIn(all));
        assertEquals("exactly one metadata write for the whole session", 1, metadataIn(all).size());
        assertEquals(State.IDLE, machine.state());
    }

    @Test
    public void disarmFromIdle_returnsToDisarmed_withoutTouchingRecorder() {
        DebounceStateMachine machine = armedMachine();

        Transition t = machine.onEvent(DisarmEvent.DISARM);

        assertEquals(State.DISARMED, machine.state());
        assertEquals(State.IDLE, t.fromState());
        assertEquals(Arrays.asList(State.DISARMED), t.statesVisited());
        assertTrue("disarming an idle service must not drive the recorder",
                t.recorderCommands().isEmpty());
        assertTrue(t.hapticCues().isEmpty());
        assertTrue(t.metadataWrites().isEmpty());
        assertNull(machine.currentSessionId());
    }

    @Test
    public void disarmWhileRecording_finalizesSessionThenReturnsToDisarmed() {
        DebounceStateMachine machine = armedMachine();
        machine.onEvent(TimerTick.at(10));
        String sessionId = startRecording(machine);

        Transition t = machine.onEvent(DisarmEvent.DISARM);

        assertEquals(State.DISARMED, machine.state());
        assertEquals(State.RECORDING, t.fromState());
        assertEquals("FINALIZED is traversed before DISARMED, as on the timeout path",
                Arrays.asList(State.FINALIZED, State.DISARMED), t.statesVisited());
        assertEquals(Arrays.asList(RecorderCommand.STOP), t.recorderCommands());
        assertEquals(Arrays.asList(HapticCue.LONG_BUZZ), t.hapticCues());
        assertEquals("disarm finalizes exactly once", 1, t.metadataWrites().size());
        SessionMetadata metadata = t.metadataWrites().get(0);
        assertEquals(sessionId, metadata.sessionId());
        assertEquals(10, metadata.startedAtSecond());
        assertEquals(10, metadata.finalizedAtSecond());
        assertNull("session is closed after disarm", machine.currentSessionId());
    }

    @Test
    public void disarmWhileSuspended_finalizesOnce_withoutDoubleCountingRecordedTime() {
        DebounceStateMachine machine = armedMachine();
        machine.onEvent(TimerTick.at(10));
        String sessionId = startRecording(machine);
        machine.onEvent(TimerTick.at(14));
        machine.onEvent(OrientationEvent.LIFTED);
        machine.onEvent(TimerTick.at(20)); // still inside the 30 s window

        Transition t = machine.onEvent(DisarmEvent.DISARM);

        assertEquals(State.DISARMED, machine.state());
        assertEquals(1, t.metadataWrites().size());
        SessionMetadata metadata = t.metadataWrites().get(0);
        assertEquals(sessionId, metadata.sessionId());
        assertEquals("one lift means one pause", 1, metadata.pauseCount());
        assertEquals("only the pre-lift segment counts", 4, metadata.recordedSeconds());
        assertEquals(20, metadata.finalizedAtSecond());
    }

    @Test
    public void disarmWhileDisarmed_isIdempotentAndClearsNothing() {
        DebounceStateMachine machine = new DebounceStateMachine();

        Transition t = machine.onEvent(DisarmEvent.DISARM);

        assertEquals(State.DISARMED, machine.state());
        assertTrue(t.statesVisited().isEmpty());
        assertTrue(t.effects().isEmpty());
    }

    @Test
    public void rearmAfterDisarm_startsFreshSession_withoutStaleTrigger() {
        DebounceStateMachine machine = armedMachine();
        machine.onEvent(TimerTick.at(10));
        startRecording(machine);
        machine.onEvent(DisarmEvent.DISARM);

        machine.onEvent(ArmEvent.ARM);
        assertEquals(State.IDLE, machine.state());
        // No new sensor readings: stale face-down/covered/still flags must not restart capture.
        assertTrue("re-arming alone must not start a session",
                machine.onEvent(TimerTick.at(12)).recorderCommands().isEmpty());
        assertEquals(State.IDLE, machine.state());

        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        Transition t = machine.onEvent(stationarySample());
        assertEquals(Arrays.asList(RecorderCommand.START), t.recorderCommands());
        assertNotNull(machine.currentSessionId());
    }

    private static MotionVariance stationarySample() {
        return MotionVariance.sample(0.01, 3);
    }

    private static MotionVariance movingSample() {
        return MotionVariance.sample(0.20, 3);
    }

    private static DebounceStateMachine armedMachine() {
        DebounceStateMachine machine = new DebounceStateMachine();
        machine.onEvent(ArmEvent.ARM);
        return machine;
    }

    /** Reaches RECORDING through the public event interface and returns the allocated session. */
    private static String startRecording(DebounceStateMachine machine) {
        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        Transition t = machine.onEvent(stationarySample());
        assertEquals(State.RECORDING, machine.state());
        return sessionIdOf(t);
    }

    private static String sessionIdOf(Transition transition) {
        for (Effect effect : transition.effects()) {
            if (effect instanceof Effect.RecorderCommandEmitted) {
                return ((Effect.RecorderCommandEmitted) effect).sessionId();
            }
        }
        throw new AssertionError("no recorder command in " + transition);
    }

    private static List<Class<?>> effectTypes(Transition transition) {
        return effectTypes(transition.effects());
    }

    private static List<Class<?>> effectTypes(List<Effect> effects) {
        List<Class<?>> types = new ArrayList<>();
        for (Effect effect : effects) {
            types.add(effect.getClass());
        }
        return types;
    }

    private static List<RecorderCommand> commandsIn(List<Effect> effects) {
        List<RecorderCommand> result = new ArrayList<>();
        for (Effect effect : effects) {
            if (effect instanceof Effect.RecorderCommandEmitted) {
                result.add(((Effect.RecorderCommandEmitted) effect).command());
            }
        }
        return result;
    }

    private static List<HapticCue> cuesIn(List<Effect> effects) {
        List<HapticCue> result = new ArrayList<>();
        for (Effect effect : effects) {
            if (effect instanceof Effect.HapticCueEmitted) {
                result.add(((Effect.HapticCueEmitted) effect).cue());
            }
        }
        return result;
    }

    private static List<SessionMetadata> metadataIn(List<Effect> effects) {
        List<SessionMetadata> result = new ArrayList<>();
        for (Effect effect : effects) {
            if (effect instanceof Effect.MetadataWritten) {
                result.add(((Effect.MetadataWritten) effect).metadata());
            }
        }
        return result;
    }
}
