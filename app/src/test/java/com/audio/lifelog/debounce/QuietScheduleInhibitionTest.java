package com.audio.lifelog.debounce;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import com.audio.lifelog.calibration.CalibrationThresholds;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.settings.QuietSchedule;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.time.DayOfWeek;
import java.util.Arrays;
import java.util.EnumSet;

/**
 * Verifies QuietSchedule persistence and DebounceStateMachine inhibition/finalization.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class QuietScheduleInhibitionTest {

    @Test
    public void repository_roundTripsMultipleQuietSchedules() {
        Context context = RuntimeEnvironment.getApplication();
        SharedPreferencesSettingsRepository repo = new SharedPreferencesSettingsRepository(context);

        QuietSchedule sleep = QuietSchedule.of("sleep", "Sleep", 22, 30, 6, 30,
                EnumSet.allOf(DayOfWeek.class), true);
        QuietSchedule commute = QuietSchedule.of("commute", "Commute", 8, 15, 9, 0,
                EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), false);

        Settings saved = Settings.defaults().toBuilder()
                .quietSchedules(Arrays.asList(sleep, commute))
                .build();
        repo.save(saved);

        Settings loaded = repo.load();
        assertEquals(Arrays.asList(sleep, commute), loaded.quietSchedules());
    }

    @Test
    public void enteringQuietSchedule_finalizesActiveSessionAndInhibitsUntilEnded() {
        DebounceStateMachine machine = new DebounceStateMachine(
                30, DeskTriggerMode.FACE_DOWN_ONLY, false, 30);
        machine.onEvent(ArmEvent.ARM);
        machine.onEvent(TimerTick.at(10));
        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        machine.onEvent(MotionVariance.sample(0.01, (long) CalibrationThresholds.STILLNESS_WINDOW_SECONDS));
        assertEquals(State.RECORDING, machine.state());

        Transition quietEntered = machine.onEvent(QuietScheduleEvent.ACTIVE);
        assertEquals(State.IDLE, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.STOP), quietEntered.recorderCommands());
        assertEquals(Arrays.asList(HapticCue.LONG_BUZZ), quietEntered.hapticCues());
        assertTrue(machine.isQuietScheduleActive());

        // While quiet schedule is active, desk placement must not start recording
        machine.onEvent(TimerTick.at(20));
        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        machine.onEvent(MotionVariance.sample(0.01, (long) CalibrationThresholds.STILLNESS_WINDOW_SECONDS));
        assertEquals(State.IDLE, machine.state());

        // Once quiet schedule ends, desk placement triggers normally
        machine.onEvent(QuietScheduleEvent.INACTIVE);
        assertFalse(machine.isQuietScheduleActive());
        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        Transition started = machine.onEvent(MotionVariance.sample(
                0.01, (long) CalibrationThresholds.STILLNESS_WINDOW_SECONDS));
        assertEquals(State.RECORDING, started.toState());
    }
}
