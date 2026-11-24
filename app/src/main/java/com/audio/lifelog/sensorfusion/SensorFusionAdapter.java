package com.audio.lifelog.sensorfusion;

import com.audio.lifelog.calibration.CalibrationThresholds;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.MotionVariance;
import com.audio.lifelog.debounce.OrientationEvent;
import com.audio.lifelog.debounce.ProximityEvent;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.debounce.Transition;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Fuses raw gravity, proximity and accelerometer readings into the domain events the debounce
 * state machine consumes, and forwards every one of them through {@link DebounceStateMachine#onEvent}.
 * The adapter has no Android dependency and no clock of its own: time arrives in the readings.
 *
 * <p>Fusion rules (Build_V0.0.1 §2): gravity Z at or below the face-down limit, proximity NEAR,
 * and accelerometer variance below the stillness limit over a trailing window. Every threshold
 * is read from {@link CalibrationThresholds} — the single owner — so no value is mirrored here.
 * The adapter reports measured variance and window span; the state machine applies the limits.
 */
public final class SensorFusionAdapter {

    private final SensorEventSource source;
    private final DebounceStateMachine machine;
    private final StillnessWindow stillness;

    public SensorFusionAdapter(SensorEventSource source, DebounceStateMachine machine) {
        this.source = Objects.requireNonNull(source, "source");
        this.machine = Objects.requireNonNull(machine, "machine");
        this.stillness = new StillnessWindow(CalibrationThresholds.STILLNESS_WINDOW_SECONDS);
    }

    /** Drains the source and forwards every derived event into the state machine. */
    public List<Transition> pump() {
        List<Transition> transitions = new ArrayList<>();
        for (SensorReading reading : source.read()) {
            transitions.addAll(onReading(reading));
        }
        return transitions;
    }

    /** Translates one reading into domain events and delivers them through the injected input. */
    private List<Transition> onReading(SensorReading reading) {
        List<Transition> transitions = new ArrayList<>();

        transitions.add(machine.onEvent(TimerTick.at((long) reading.timestampSeconds())));
        transitions.add(machine.onEvent(reading.gravityZ()
                <= CalibrationThresholds.GRAVITY_Z_FACE_DOWN_LIMIT
                ? OrientationEvent.FACE_DOWN : OrientationEvent.LIFTED));
        transitions.add(machine.onEvent(reading.proximityCm()
                <= CalibrationThresholds.PROXIMITY_NEAR_CM
                ? ProximityEvent.COVERED : ProximityEvent.EXPOSED));

        stillness.add(reading.timestampSeconds(), reading.accelerationMagnitude());
        transitions.add(machine.onEvent(MotionVariance.sample(
                stillness.variance(), stillness.spanSeconds())));

        return transitions;
    }
}
