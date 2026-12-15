package com.audio.lifelog.integration;

import com.audio.lifelog.sensorfusion.SensorEventSource;
import com.audio.lifelog.sensorfusion.SensorReading;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Fuses the platform sensor streams into the {@link SensorReading} shape the fusion module
 * already consumes. One reading is emitted per platform sample once all three posture kinds have
 * been seen; each reading carries the latest values and the sample's timestamp, so a 2 Hz test
 * script and a real Android sensor callback cross exactly the same seam. Lateral acceleration is
 * derived from the same accelerometer vector; ambient light is an optional fourth stream whose
 * latest value is carried, defaulting to 0 lux when the device has no light sensor.
 *
 * <p>Timestamps are relative to {@code originNanos} (elapsed-realtime nanoseconds captured when
 * the service starts). Android's sensor timestamp base is device-specific in principle; a device
 * calibration check in ticket 10 remains open. No Android classes are used here.
 */
public final class PostureSensorSampler implements SensorEventSource {
    private final long originNanos;
    private final LongSupplier nowNanos;
    private final Deque<SensorReading> pending = new ArrayDeque<>();
    private Long sensorOriginNanos;

    private Double gravityZ;
    private Double proximityCm;
    private Double accelerationMagnitude;
    private double lateralAcceleration;
    private double ambientLux;
    private boolean accelerometerSeen;
    private boolean gravitySeen;
    private boolean proximitySeen;

    public PostureSensorSampler(long originNanos, LongSupplier nowNanos) {
        this.originNanos = originNanos;
        this.nowNanos = Objects.requireNonNull(nowNanos, "nowNanos");
    }

    /** Accelerometer magnitudes are sqrt(x^2 + y^2 + z^2) in m/s^2. */
    public synchronized void onAccelerometer(float[] values, long timestampNanos) {
        if (values == null || values.length < 3) {
            return;
        }
        accelerationMagnitude = Math.sqrt(values[0] * values[0]
                + values[1] * values[1] + values[2] * values[2]);
        lateralAcceleration = Math.sqrt(values[0] * values[0] + values[1] * values[1]);
        accelerometerSeen = true;
        emit(timestampNanos);
    }

    public synchronized void onGravity(float[] values, long timestampNanos) {
        if (values == null || values.length < 3) {
            return;
        }
        gravityZ = (double) values[2];
        gravitySeen = true;
        emit(timestampNanos);
    }

    /** Proximity distance in cm; contact/NEAR is 0.0. */
    public synchronized void onProximity(float[] values, long timestampNanos) {
        if (values == null || values.length < 1) {
            return;
        }
        proximityCm = (double) values[0];
        proximitySeen = true;
        emit(timestampNanos);
    }

    /** Ambient light in lux; the latest value is carried into every posture reading. */
    public synchronized void onLight(float[] values) {
        if (values == null || values.length < 1) {
            return;
        }
        ambientLux = values[0];
    }

    /** Current domain time in whole seconds, used to tick the debounce on cancellation. */
    public synchronized long nowSeconds() {
        long elapsed = Math.max(0L, nowNanos.getAsLong() - originNanos);
        return elapsed / 1_000_000_000L;
    }

    @Override
    public synchronized List<SensorReading> read() {
        List<SensorReading> drained = new ArrayList<>(pending);
        pending.clear();
        return drained;
    }

    private void emit(long timestampNanos) {
        if (!accelerometerSeen || !gravitySeen || !proximitySeen) {
            return; // one coherent reading per complete triple, no stale pairings
        }
        if (gravityZ == null || proximityCm == null || accelerationMagnitude == null) {
            return;
        }
        if (sensorOriginNanos == null) {
            sensorOriginNanos = (timestampNanos >= originNanos) ? originNanos : timestampNanos;
        }
        double seconds = Math.max(0.0, (timestampNanos - sensorOriginNanos) / 1_000_000_000.0);
        pending.addLast(SensorReading.at(seconds, gravityZ, proximityCm, accelerationMagnitude,
                lateralAcceleration, ambientLux));
        accelerometerSeen = false;
        gravitySeen = false;
        // Proximity is an on-change sensor on Android: keep the latest reading latched so
        // continuous accelerometer/gravity streams continue feeding StillnessWindow.
    }
}
