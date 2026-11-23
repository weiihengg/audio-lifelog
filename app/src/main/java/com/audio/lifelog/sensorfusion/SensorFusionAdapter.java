package com.audio.lifelog.sensorfusion;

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
 * <p>Fusion rules (Build_V0.0.1 §2): gravity Z <= -8.5 m/s^2, proximity NEAR/0.0 cm, and
 * accelerometer variance < 0.05 m/s^2 over a sliding window of >= 3.0 s. The variance limit lives
 * in the state machine; this adapter reports the measured variance and window span, so there is a
 * single source of truth for the threshold. The 3.0 s window length is mirrored here so the
 * adapter knows how far back to look.
 */
public final class SensorFusionAdapter {

    static final double GRAVITY_Z_FACE_DOWN_LIMIT = -8.5;
    static final double PROXIMITY_NEAR_CM = 0.0;
    static final double STILLNESS_WINDOW_SECONDS = 3.0;

    private final SensorEventSource source;
    private final DebounceStateMachine machine;
    private final StillnessWindow stillness;

    public SensorFusionAdapter(SensorEventSource source, DebounceStateMachine machine) {
        this.source = Objects.requireNonNull(source, "source");
        this.machine = Objects.requireNonNull(machine, "machine");
        this.stillness = new StillnessWindow(STILLNESS_WINDOW_SECONDS);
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
        transitions.add(machine.onEvent(reading.gravityZ() <= GRAVITY_Z_FACE_DOWN_LIMIT
                ? OrientationEvent.FACE_DOWN : OrientationEvent.LIFTED));
        transitions.add(machine.onEvent(reading.proximityCm() <= PROXIMITY_NEAR_CM
                ? ProximityEvent.COVERED : ProximityEvent.EXPOSED));

        stillness.add(reading.timestampSeconds(), reading.accelerationMagnitude());
        transitions.add(machine.onEvent(MotionVariance.sample(
                stillness.variance(), stillness.spanSeconds())));

        return transitions;
    }
}
