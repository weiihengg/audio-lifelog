package com.audio.lifelog.debounce;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.calibration.CalibrationThresholds;
import com.audio.lifelog.sensorfusion.SensorFusionAdapter;
import com.audio.lifelog.sensorfusion.SensorReading;
import com.audio.lifelog.settings.DeskTriggerMode;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Pure-JVM tests for Three-Gate Lift Grace and tap-tolerance hysteresis.
 */
public class LiftGraceTest {

    @Test
    public void postureLossWhileRecording_entersLiftGrace_withoutPausingOrVibrating() {
        DebounceStateMachine machine = machineWithLiftGrace(30, 30);
        startRecordingFaceDown(machine, 10);

        Transition t = machine.onEvent(OrientationEvent.LIFTED);

        assertEquals(State.RECORDING, machine.state());
        assertTrue("must not pause recorder during Lift Grace", t.recorderCommands().isEmpty());
        assertTrue("must not emit haptics during Lift Grace", t.hapticCues().isEmpty());
        assertTrue("machine must report Lift Grace active", machine.isInLiftGrace());
        assertEquals(30L, machine.liftGraceRemainingSeconds());
    }

    @Test
    public void liftGraceExpiry_transitionsToSuspended_withPauseAndSuspendDetent() {
        DebounceStateMachine machine = machineWithLiftGrace(30, 30);
        startRecordingFaceDown(machine, 10);

        machine.onEvent(OrientationEvent.LIFTED);
        Transition beforeExpiry = machine.onEvent(TimerTick.at(39));
        assertEquals(State.RECORDING, machine.state());
        assertTrue(beforeExpiry.recorderCommands().isEmpty());
        assertEquals(1L, machine.liftGraceRemainingSeconds());

        Transition onExpiry = machine.onEvent(TimerTick.at(40));
        assertEquals(State.SUSPENDED, machine.state());
        assertFalse(machine.isInLiftGrace());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), onExpiry.recorderCommands());
        assertEquals(Arrays.asList(HapticCue.SUSPEND_DETENT), onExpiry.hapticCues());

        // Debounce window (30s) starts at suspension (t=40 -> finalizes at t=70)
        Transition stillSuspended = machine.onEvent(TimerTick.at(69));
        assertEquals(State.SUSPENDED, machine.state());
        assertTrue(stillSuspended.recorderCommands().isEmpty());

        Transition finalized = machine.onEvent(TimerTick.at(70));
        assertEquals(State.IDLE, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.STOP), finalized.recorderCommands());
        assertEquals(Arrays.asList(HapticCue.LONG_BUZZ), finalized.hapticCues());
    }

    @Test
    public void returningToDeskBeforeExpiry_cancelsAndResetsFullLiftGraceWindow() {
        DebounceStateMachine machine = machineWithLiftGrace(30, 30);
        startRecordingFaceDown(machine, 10);

        // First lift at t=10 for 15s
        machine.onEvent(OrientationEvent.LIFTED);
        machine.onEvent(TimerTick.at(25));
        assertTrue(machine.isInLiftGrace());
        assertEquals(15L, machine.liftGraceRemainingSeconds());

        // Put back down on desk at t=25 -> cancels Lift Grace immediately
        Transition returned = machine.onEvent(OrientationEvent.FACE_DOWN);
        assertEquals(State.RECORDING, machine.state());
        assertFalse("returning to desk must exit Lift Grace", machine.isInLiftGrace());
        assertTrue(returned.recorderCommands().isEmpty());
        assertTrue(returned.hapticCues().isEmpty());

        // Pick up again at t=27 -> must get a fresh full 30s grace (expires at t=57, not t=40)
        machine.onEvent(TimerTick.at(27));
        machine.onEvent(OrientationEvent.LIFTED);
        assertTrue(machine.isInLiftGrace());
        assertEquals(30L, machine.liftGraceRemainingSeconds());

        machine.onEvent(TimerTick.at(56));
        assertEquals("must still be recording 29s after second lift", State.RECORDING, machine.state());

        Transition secondExpiry = machine.onEvent(TimerTick.at(57));
        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), secondExpiry.recorderCommands());
        assertEquals(Arrays.asList(HapticCue.SUSPEND_DETENT), secondExpiry.hapticCues());
    }

    @Test
    public void customLiftGraceDuration_isHonored() {
        DebounceStateMachine machine = machineWithLiftGrace(45, 20);
        startRecordingFaceDown(machine, 0);

        machine.onEvent(OrientationEvent.LIFTED);
        machine.onEvent(TimerTick.at(44));
        assertEquals(State.RECORDING, machine.state());

        Transition expiry = machine.onEvent(TimerTick.at(45));
        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), expiry.recorderCommands());

        // Custom 20s debounce expires at 45 + 20 = 65
        machine.onEvent(TimerTick.at(64));
        assertEquals(State.SUSPENDED, machine.state());
        Transition fin = machine.onEvent(TimerTick.at(65));
        assertEquals(State.IDLE, fin.toState());
    }

    @Test
    public void audioFocusAndTransitLoss_bypassLiftGraceAndSuspendImmediately() {
        DebounceStateMachine machine = machineWithLiftGrace(30, 30);
        startRecordingFaceDown(machine, 10);

        Transition focusLoss = machine.onEvent(AudioFocusEvent.LOSS_TRANSIENT);
        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), focusLoss.recorderCommands());
        assertEquals(Arrays.asList(HapticCue.SUSPEND_DETENT), focusLoss.hapticCues());
    }

    @Test
    public void orientationHysteresis_ignoresSmallTapDipAfterSettledFaceUp() {
        DebounceStateMachine machine = new DebounceStateMachine(
                30, DeskTriggerMode.FACE_UP_DESK, false, 30);
        machine.onEvent(ArmEvent.ARM);

        // Feed settled face-up readings (gravityZ = 9.8, uncovered, bright, calm)
        List<SensorReading> readings = Arrays.asList(
                SensorReading.at(0.0, 9.8, 5.0, 9.81, 0.2, 100.0),
                SensorReading.at(2.0, 9.8, 5.0, 9.81, 0.2, 100.0),
                SensorReading.at(4.0, 9.8, 5.0, 9.81, 0.2, 100.0),
                // Quick tap rocks gravityZ to 7.8 (above 8.5 - 1.0 = 7.5 hysteresis floor)
                SensorReading.at(5.0, 7.8, 5.0, 9.95, 0.2, 100.0)
        );
        SensorFusionAdapter adapter = new SensorFusionAdapter(
                () -> readings, machine, DeskTriggerMode.FACE_UP_DESK);
        adapter.pump();

        assertEquals(State.RECORDING, machine.state());
        assertFalse("tap dip to 7.8 must not trigger Lift Grace", machine.isInLiftGrace());
    }

    private static DebounceStateMachine machineWithLiftGrace(long liftGraceSeconds, long debounceSeconds) {
        DebounceStateMachine machine = new DebounceStateMachine(
                debounceSeconds, DeskTriggerMode.FACE_DOWN_ONLY, false, liftGraceSeconds);
        machine.onEvent(ArmEvent.ARM);
        return machine;
    }

    private static void startRecordingFaceDown(DebounceStateMachine machine, long atSecond) {
        machine.onEvent(TimerTick.at(atSecond));
        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        machine.onEvent(MotionVariance.sample(0.01, (long) CalibrationThresholds.STILLNESS_WINDOW_SECONDS));
        assertEquals(State.RECORDING, machine.state());
    }
}
