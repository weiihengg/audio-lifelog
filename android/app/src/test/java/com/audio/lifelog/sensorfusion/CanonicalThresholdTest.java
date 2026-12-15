package com.audio.lifelog.sensorfusion;

import static org.junit.Assert.assertTrue;

import com.audio.lifelog.calibration.CalibrationThresholds;
import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.RecorderCommand;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.debounce.Transition;

import java.util.List;

import org.junit.Test;

/**
 * Boundary behaviour derived from the single threshold owner. Every literal under test comes
 * from {@link CalibrationThresholds}; a module that reverts to its own hard-coded value diverges
 * at one of these boundaries and fails. No internals or private methods are touched.
 */
public class CanonicalThresholdTest {

    @Test
    public void gravityLimit_comesFromTheSingleOwner() {
        assertTrue(triggers(scriptAt(CalibrationThresholds.GRAVITY_Z_FACE_DOWN_LIMIT, 0.0)));
        assertTrue(!triggers(scriptAt(CalibrationThresholds.GRAVITY_Z_FACE_DOWN_LIMIT + 0.01, 0.0)));
    }

    @Test
    public void proximityLimit_comesFromTheSingleOwner() {
        assertTrue(triggers(scriptAt(-9.0, CalibrationThresholds.PROXIMITY_NEAR_CM)));
        assertTrue(!triggers(scriptAt(-9.0, CalibrationThresholds.PROXIMITY_NEAR_CM + 0.01)));
    }

    @Test
    public void varianceLimit_comesFromTheSingleOwner() {
        double below = CalibrationThresholds.STILLNESS_VARIANCE_LIMIT - 0.02;
        double above = CalibrationThresholds.STILLNESS_VARIANCE_LIMIT + 0.02;
        assertTrue("variance below the canonical limit must admit placement",
                triggers(alternating(Math.sqrt(below))));
        assertTrue("variance above the canonical limit must reject placement",
                !triggers(alternating(Math.sqrt(above))));
    }

    @Test
    public void stillnessWindow_comesFromTheSingleOwner() {
        FakeSensorEventSource full = new FakeSensorEventSource();
        double w = CalibrationThresholds.STILLNESS_WINDOW_SECONDS;
        for (double t = 0.0; t <= w + 1e-9; t += 1.0) {
            full.enqueue(SensorReading.at(t, -9.0, 0.0, 9.81));
        }
        assertTrue("a span at the canonical window must admit placement", triggers(full));

        FakeSensorEventSource shortWindow = new FakeSensorEventSource();
        for (double t = 0.0; t <= w - 1.0 + 1e-9; t += 1.0) {
            shortWindow.enqueue(SensorReading.at(t, -9.0, 0.0, 9.81));
        }
        assertTrue("a span short of the canonical window must reject placement",
                !triggers(shortWindow));
    }

    /** Samples span the canonical window, so a ratified window change needs no edit here. */
    private static FakeSensorEventSource scriptAt(double gravityZ, double proximityCm) {
        FakeSensorEventSource source = new FakeSensorEventSource();
        double w = CalibrationThresholds.STILLNESS_WINDOW_SECONDS;
        for (double t = 0.0; t <= w + 1e-9; t += 1.0) {
            source.enqueue(SensorReading.at(t, gravityZ, proximityCm, 9.81));
        }
        return source;
    }

    /** Four samples one second apart: population variance equals deviation^2 exactly. */
    private static FakeSensorEventSource alternating(double deviation) {
        FakeSensorEventSource source = new FakeSensorEventSource();
        for (int i = 0; i <= 3; i++) {
            double magnitude = 9.81 + ((i % 2 == 0) ? deviation : -deviation);
            source.enqueue(SensorReading.at(i, -9.0, 0.0, magnitude));
        }
        return source;
    }

    private static boolean triggers(FakeSensorEventSource source) {
        DebounceStateMachine machine = new DebounceStateMachine();
        machine.onEvent(ArmEvent.ARM);
        machine.onEvent(TimerTick.at(0));
        SensorFusionAdapter adapter = new SensorFusionAdapter(source, machine);
        List<Transition> transitions = adapter.pump();
        int starts = 0;
        for (Transition transition : transitions) {
            for (RecorderCommand command : transition.recorderCommands()) {
                if (command == RecorderCommand.START) {
                    starts++;
                }
            }
        }
        return starts == 1;
    }
}
