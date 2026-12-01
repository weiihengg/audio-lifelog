package com.audio.lifelog.debounce;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.ActivityEvent.Kind;
import com.audio.lifelog.settings.DeskTriggerMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/**
 * PURE JVM DOMAIN EVIDENCE — activity events are injected through the public
 * {@link DebounceStateMachine#onEvent} boundary and every result is observed on the returned
 * {@link Transition}. No Android framework, no clock, no sensors, no Google Play Services binary
 * and no physical motion: the four transit activities are value events supplied by the test.
 */
public class TransitMotionGuardTest {

    @Test
    public void guardOn_transitWhileIdle_flatCoveredStillPhoneNeverStartsRecording() {
        DebounceStateMachine machine = armedGuardedMachine(30);
        machine.onEvent(TimerTick.at(10));

        // Walking is detected first; every posture guard is then satisfied at the desk.
        machine.onEvent(ActivityEvent.of(Kind.WALKING));
        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        Transition t = machine.onEvent(MotionVariance.sample(0.01, 3));

        assertEquals("transit is a guard on the IDLE -> RECORDING transition",
                State.IDLE, machine.state());
        assertTrue("no recorder command while walking: " + t, t.recorderCommands().isEmpty());
        assertTrue("no haptic cue while walking: " + t, t.hapticCues().isEmpty());
        assertTrue("no session can be allocated while walking", t.metadataWrites().isEmpty());
        assertNull(machine.currentSessionId());
    }

    @Test
    public void allFourTransitKinds_inhibitANewRecording() {
        for (Kind kind : Arrays.asList(Kind.WALKING, Kind.RUNNING, Kind.ON_BICYCLE,
                Kind.IN_VEHICLE)) {
            DebounceStateMachine machine = armedGuardedMachine(30);
            machine.onEvent(TimerTick.at(10));
            machine.onEvent(ActivityEvent.of(kind));
            machine.onEvent(OrientationEvent.FACE_DOWN);
            machine.onEvent(ProximityEvent.COVERED);

            Transition t = machine.onEvent(MotionVariance.sample(0.01, 3));

            assertEquals(kind + " must inhibit: ", State.IDLE, machine.state());
            assertTrue(commands(t).isEmpty());
        }
    }

    @Test
    public void stillAndUnknown_doNotInhibit_aFlatCoveredStillPhoneRecords() {
        for (Kind kind : Arrays.asList(Kind.STILL, Kind.UNKNOWN)) {
            DebounceStateMachine machine = armedGuardedMachine(30);
            machine.onEvent(TimerTick.at(10));
            machine.onEvent(ActivityEvent.of(kind));
            machine.onEvent(OrientationEvent.FACE_DOWN);
            machine.onEvent(ProximityEvent.COVERED);

            Transition t = machine.onEvent(MotionVariance.sample(0.01, 3));

            assertEquals(kind + " is not transit: ", State.RECORDING, machine.state());
            assertEquals(Arrays.asList(RecorderCommand.START), commands(t));
        }
    }

    @Test
    public void guardOn_transitWhileRecording_suspendsImmediately_withoutAnyPostureLift() {
        DebounceStateMachine machine = armedGuardedMachine(30);
        String session = startFaceDownRecording(machine, 10);
        // No LIFTED event and no proximity change: the phone still looks flat on the desk.
        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);

        Transition t = machine.onEvent(ActivityEvent.of(Kind.WALKING));

        assertEquals("walking suspends even though every posture guard still reads flat",
                State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(State.SUSPENDED), t.statesVisited());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), commands(t));
        assertEquals(Arrays.asList(HapticCue.SUSPEND_DETENT), cues(t));
        assertTrue(t.metadataWrites().isEmpty());
        assertEquals(session, sessionIdOf(t));
        assertEquals(session, machine.currentSessionId());
    }

    @Test
    public void transitSuspendedSession_finalizesWhenDebounceExpires_bankingOnlyPreTransitSeconds() {
        DebounceStateMachine machine = armedGuardedMachine(30);
        String session = startFaceDownRecording(machine, 10);
        machine.onEvent(TimerTick.at(14));
        machine.onEvent(ActivityEvent.of(Kind.WALKING)); // suspend at 14 s

        Transition inside = machine.onEvent(TimerTick.at(43));
        assertEquals("29 s into the suspension is inside the window",
                State.SUSPENDED, machine.state());
        assertTrue("no effects before the 30 s deadline: " + inside, inside.effects().isEmpty());

        Transition t = machine.onEvent(TimerTick.at(44));
        assertEquals(State.IDLE, machine.state());
        assertEquals(Arrays.asList(State.FINALIZED, State.IDLE), t.statesVisited());
        assertEquals(Arrays.asList(RecorderCommand.STOP), commands(t));
        assertEquals(Arrays.asList(HapticCue.LONG_BUZZ), cues(t));
        assertEquals("finalized exactly once", 1, t.metadataWrites().size());
        SessionMetadata metadata = t.metadataWrites().get(0);
        assertEquals(session, metadata.sessionId());
        assertEquals("one transit pause", 1, metadata.pauseCount());
        assertEquals("walking seconds 14..44 are excluded from the capture",
                4, metadata.recordedSeconds());
        assertEquals(44, metadata.finalizedAtSecond());
        assertNull("session is closed after finalization", machine.currentSessionId());
    }

    @Test
    public void repeatedTransitEvent_whileSuspended_doesNotRestartTheDebounceWindow() {
        DebounceStateMachine machine = armedGuardedMachine(30);
        startFaceDownRecording(machine, 10);
        machine.onEvent(ActivityEvent.of(Kind.WALKING)); // suspend at 10 s

        machine.onEvent(TimerTick.at(30));
        machine.onEvent(ActivityEvent.of(Kind.RUNNING)); // still travelling, no new window
        assertTrue("a repeated event must not emit a second PAUSE",
                commands(machine.onEvent(ActivityEvent.of(Kind.ON_BICYCLE))).isEmpty());

        Transition t = machine.onEvent(TimerTick.at(40));
        assertEquals("the window still expires 30 s after the first transit event",
                State.IDLE, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.STOP), commands(t));
    }

    @Test
    public void returningToStill_withFreshPlacement_insideWindow_resumesTheSameSession() {
        DebounceStateMachine machine = armedGuardedMachine(30);
        String session = startFaceDownRecording(machine, 10);
        machine.onEvent(ActivityEvent.of(Kind.WALKING)); // suspend at 10 s
        machine.onEvent(TimerTick.at(20));

        machine.onEvent(ActivityEvent.of(Kind.STILL));
        Transition idleOnly = machine.onEvent(TimerTick.at(21));
        assertEquals("STILL alone cannot resume a cleared trigger", State.SUSPENDED, machine.state());
        assertTrue(idleOnly.effects().isEmpty());

        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        Transition resumed = machine.onEvent(MotionVariance.sample(0.01, 3));

        assertEquals(State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.RESUME), commands(resumed));
        assertEquals(Arrays.asList(HapticCue.SINGLE_PULSE), cues(resumed));
        assertEquals(session, machine.currentSessionId());
        assertEquals(session, sessionIdOf(resumed));
    }

    @Test
    public void guardOff_transitWhileIdle_stationaryDeskMeetingStillRecords() {
        DebounceStateMachine machine = armedUnguardedMachine(30);
        machine.onEvent(TimerTick.at(10));
        machine.onEvent(ActivityEvent.of(Kind.IN_VEHICLE)); // smooth train/plane, guard disabled

        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        Transition t = machine.onEvent(MotionVariance.sample(0.01, 3));

        assertEquals(State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.START), commands(t));
        assertNotNull(machine.currentSessionId());
    }

    @Test
    public void guardOff_everyTransitEventWhileRecording_hasNoEffect() {
        DebounceStateMachine machine = armedUnguardedMachine(30);
        String session = startFaceDownRecording(machine, 10);

        List<Transition> transitions = new ArrayList<>();
        for (Kind kind : Arrays.asList(Kind.WALKING, Kind.RUNNING, Kind.ON_BICYCLE,
                Kind.IN_VEHICLE)) {
            transitions.add(machine.onEvent(ActivityEvent.of(kind)));
        }

        assertEquals("recording continues while travelling with the guard off",
                State.RECORDING, machine.state());
        for (Transition t : transitions) {
            assertTrue("no state change with the guard off: " + t, t.statesVisited().isEmpty());
            assertTrue("no effect with the guard off: " + t, t.effects().isEmpty());
        }
        assertEquals(session, machine.currentSessionId());
    }

    @Test
    public void guardOn_faceUpMode_transitAlsoInhibits_aFlatLitStillPhoneNeverStarts() {
        DebounceStateMachine machine = new DebounceStateMachine(30,
                DeskTriggerMode.FACE_UP_DESK, true);
        machine.onEvent(ArmEvent.ARM);
        machine.onEvent(TimerTick.at(10));
        machine.onEvent(ActivityEvent.of(Kind.IN_VEHICLE));

        machine.onEvent(OrientationEvent.FACE_UP);
        machine.onEvent(ProximityEvent.EXPOSED);
        machine.onEvent(AmbientLight.sample(500.0));
        machine.onEvent(LateralAcceleration.sample(0.1));
        Transition t = machine.onEvent(MotionVariance.sample(0.01, 4));

        assertEquals(State.IDLE, machine.state());
        assertTrue(commands(t).isEmpty());
    }

    @Test
    public void afterTransitFinalization_validDeskPlacement_startsANewSessionWithoutAnyActivityReport() {
        DebounceStateMachine machine = armedGuardedMachine(30);
        String finalizedSession = startFaceDownRecording(machine, 10);
        machine.onEvent(ActivityEvent.of(Kind.WALKING)); // suspend at 10 s
        Transition finalizing = machine.onEvent(TimerTick.at(40)); // 30 s expiry -> finalize
        assertEquals(State.IDLE, machine.state());
        assertEquals(1, finalizing.metadataWrites().size());
        assertNull("finalization closed the old session", machine.currentSessionId());

        // No further ActivityEvent is injected: a real source may report only on change and go
        // quiet once the trip ends. A valid desk placement must still open a fresh session.
        machine.onEvent(TimerTick.at(41));
        List<RecorderCommand> newSessionCommands = new ArrayList<>();
        newSessionCommands.addAll(commands(machine.onEvent(OrientationEvent.FACE_DOWN)));
        newSessionCommands.addAll(commands(machine.onEvent(ProximityEvent.COVERED)));
        newSessionCommands.addAll(commands(machine.onEvent(MotionVariance.sample(0.01, 3))));

        assertEquals(State.RECORDING, machine.state());
        assertEquals("only the completed desk trigger starts the new session",
                Arrays.asList(RecorderCommand.START), newSessionCommands);
        assertNotEquals("the recovery opens a new session id", finalizedSession,
                machine.currentSessionId());
        assertTrue("starting the new session writes no metadata yet",
                machine.onEvent(TimerTick.at(42)).metadataWrites().isEmpty());
    }

    @Test
    public void beforeFinalization_aStaleTransitReportStillBlocksANewRecording() {
        DebounceStateMachine machine = armedGuardedMachine(30);
        startFaceDownRecording(machine, 10);
        machine.onEvent(ActivityEvent.of(Kind.WALKING)); // suspend at 10 s
        machine.onEvent(TimerTick.at(20)); // inside the 30 s window: still suspended

        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        Transition t = machine.onEvent(MotionVariance.sample(0.01, 3));

        assertEquals("clearing the latch happens on finalization, not during suspension",
                State.SUSPENDED, machine.state());
        assertTrue(commands(t).isEmpty());
    }

    @Test
    public void disarmWhileTransitSuspended_finalizesOnceWithTheSameStopAndMetadata() {
        DebounceStateMachine machine = armedGuardedMachine(30);
        String session = startFaceDownRecording(machine, 10);
        machine.onEvent(ActivityEvent.of(Kind.WALKING));

        Transition t = machine.onEvent(DisarmEvent.DISARM);

        assertEquals(State.DISARMED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.STOP), commands(t));
        assertEquals(Arrays.asList(HapticCue.LONG_BUZZ), cues(t));
        assertEquals(1, t.metadataWrites().size());
        assertEquals(session, t.metadataWrites().get(0).sessionId());
    }

    // --- helpers -----------------------------------------------------------------------------

    private static DebounceStateMachine armedGuardedMachine(long debounceSeconds) {
        DebounceStateMachine machine = new DebounceStateMachine(debounceSeconds,
                DeskTriggerMode.FACE_DOWN_ONLY, true);
        machine.onEvent(ArmEvent.ARM);
        return machine;
    }

    private static DebounceStateMachine armedUnguardedMachine(long debounceSeconds) {
        DebounceStateMachine machine = new DebounceStateMachine(debounceSeconds);
        machine.onEvent(ArmEvent.ARM);
        return machine;
    }

    private static String startFaceDownRecording(DebounceStateMachine machine, long second) {
        machine.onEvent(TimerTick.at(second));
        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        Transition t = machine.onEvent(MotionVariance.sample(0.01, 3));
        assertEquals(Arrays.asList(RecorderCommand.START), commands(t));
        return machine.currentSessionId();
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
