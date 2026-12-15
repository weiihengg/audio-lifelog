package com.audio.lifelog.sensorfusion;

import com.audio.lifelog.calibration.CalibrationThresholds;
import com.audio.lifelog.debounce.AmbientLight;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.LateralAcceleration;
import com.audio.lifelog.debounce.MotionVariance;
import com.audio.lifelog.debounce.OrientationEvent;
import com.audio.lifelog.debounce.ProximityEvent;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.debounce.Transition;
import com.audio.lifelog.settings.DeskTriggerMode;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Fuses raw gravity, proximity, lateral acceleration, light and accelerometer readings into the
 * domain events the debounce state machine consumes, and forwards every one of them through
 * {@link DebounceStateMachine#onEvent}. The adapter has no Android dependency and no clock of its
 * own: time arrives in the readings.
 *
 * <p>Sensor-level mappings live here (gravity Z, proximity distance). Face-down policy thresholds
 * come from {@link CalibrationThresholds}, the single owner; the new face-up values below are the
 * v0.0.2 additions and do not mirror the face-down limits. The adapter reports measured variance
 * and window span; the state machine applies the limits.
 */
public final class SensorFusionAdapter {

    /** New v0.0.2 face-up gravity threshold; face-down reads CalibrationThresholds. */
    static final double GRAVITY_Z_FACE_UP_LIMIT = 8.5;
    static final double FACE_UP_STILLNESS_WINDOW_SECONDS = 4.0;
    private final SensorEventSource source;
    private final DebounceStateMachine machine;
    private final StillnessWindow stillness;
    private final double stillnessRequiredSeconds;
    private OrientationEvent lastOrientation = OrientationEvent.LIFTED;

    /** The v0.0.1 face-down shape; retained for pure-domain callers with no stored preference. */
    public SensorFusionAdapter(SensorEventSource source, DebounceStateMachine machine) {
        this(source, machine, DeskTriggerMode.FACE_DOWN_ONLY);
    }

    /**
     * @param mode the desk-trigger mode from the one settings record; it selects only how far back
     *             the variance window looks, never a second copy of the mode choice
     */
    public SensorFusionAdapter(SensorEventSource source, DebounceStateMachine machine,
            DeskTriggerMode mode) {
        this.source = Objects.requireNonNull(source, "source");
        this.machine = Objects.requireNonNull(machine, "machine");
        Objects.requireNonNull(mode, "mode");
        double window = (mode == DeskTriggerMode.FACE_UP_DESK
                || mode == DeskTriggerMode.FACE_UP_OR_DOWN)
                ? Math.max(FACE_UP_STILLNESS_WINDOW_SECONDS,
                        CalibrationThresholds.STILLNESS_WINDOW_SECONDS)
                : CalibrationThresholds.STILLNESS_WINDOW_SECONDS;
        this.stillnessRequiredSeconds = window;
        this.stillness = new StillnessWindow(window);
    }

    public double stillnessSpanSeconds() {
        return stillness.spanSeconds();
    }

    public double stillnessRequiredSeconds() {
        return stillnessRequiredSeconds;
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
        OrientationEvent orientation = classifyOrientation(reading.gravityZ());
        lastOrientation = orientation;
        transitions.add(machine.onEvent(orientation));
        transitions.add(machine.onEvent(reading.proximityCm()
                <= CalibrationThresholds.PROXIMITY_NEAR_CM
                ? ProximityEvent.COVERED : ProximityEvent.EXPOSED));
        transitions.add(machine.onEvent(AmbientLight.sample(reading.ambientLux())));
        transitions.add(machine.onEvent(LateralAcceleration.sample(reading.lateralAcceleration())));

        stillness.add(reading.timestampSeconds(), reading.accelerationMagnitude());
        transitions.add(machine.onEvent(MotionVariance.sample(
                stillness.variance(), stillness.spanSeconds())));

        return transitions;
    }

    private OrientationEvent classifyOrientation(double gravityZ) {
        if (gravityZ >= GRAVITY_Z_FACE_UP_LIMIT) {
            return OrientationEvent.FACE_UP;
        }
        if (gravityZ <= CalibrationThresholds.GRAVITY_Z_FACE_DOWN_LIMIT) {
            return OrientationEvent.FACE_DOWN;
        }
        if (lastOrientation == OrientationEvent.FACE_UP
                && gravityZ >= GRAVITY_Z_FACE_UP_LIMIT - CalibrationThresholds.GRAVITY_Z_HYSTERESIS) {
            return OrientationEvent.FACE_UP;
        }
        if (lastOrientation == OrientationEvent.FACE_DOWN
                && gravityZ <= CalibrationThresholds.GRAVITY_Z_FACE_DOWN_LIMIT
                        + CalibrationThresholds.GRAVITY_Z_HYSTERESIS) {
            return OrientationEvent.FACE_DOWN;
        }
        return OrientationEvent.LIFTED;
    }
}
