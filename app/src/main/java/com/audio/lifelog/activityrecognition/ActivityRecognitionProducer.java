package com.audio.lifelog.activityrecognition;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

import com.audio.lifelog.debounce.ActivityEvent;
import com.audio.lifelog.debounce.ActivityEvent.Kind;
import com.audio.lifelog.permissions.PermissionChecks;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * The production source of activity classification for the optional transit guard. It listens to
 * on-device {@code SensorManager} streams (linear acceleration, with an accelerometer fallback,
 * plus the step detector when motion access is granted), feeds the numbers into the pure
 * {@link ActivityHeuristic}, and dispatches each classification as an {@link ActivityEvent} when it
 * changes (and re-asserts a continuing one at most once per second, so a trip still in progress
 * re-latches the domain after finalization). In production that sink is the service's existing
 * {@code dispatch(DomainEvent)} seam; the domain owns the suspend/finalize decision.
 *
 * <p>No Google Play Services, proprietary SDK, cloud call or new permission: the only optional
 * permission is the already-declared {@code ACTIVITY_RECOGNITION}, and this producer never
 * requests it — {@code SettingsActivity} is the sole requester. The producer exists only when the
 * guard is enabled and is inactive (no listener, no emission) whenever the service is disarmed.
 * It is also inert on a device with none of the required sensors: {@link #isActive()} stays false.
 */
public final class ActivityRecognitionProducer {
    private static final double GRAVITY_M_S2 = 9.81;
    /**
     * A continuing classification is re-asserted at most once per second. The domain clears its
     * transit latch at finalization, so a trip that is still in progress must re-latch even if the
     * kind has not changed; one second is far below the shortest (15 s) debounce window.
     */
    private static final long REASSERT_NANOS = 1_000_000_000L;

    private final Context context;
    private final SensorManager manager;
    private final Consumer<ActivityEvent> sink;
    private final ActivityHeuristic heuristic = new ActivityHeuristic();
    private final SensorEventListener listener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            onDeviceEvent(event);
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
            // Threshold heuristics use the vector only; accuracy is advisory here.
        }
    };

    private boolean active;
    private Kind lastEmitted;
    private long lastEmissionNanos = Long.MIN_VALUE;

    public ActivityRecognitionProducer(Context context, Consumer<ActivityEvent> sink) {
        this.context = Objects.requireNonNull(context, "context");
        this.sink = Objects.requireNonNull(sink, "sink");
        Object service = context.getSystemService(Context.SENSOR_SERVICE);
        this.manager = service instanceof SensorManager ? (SensorManager) service : null;
    }

    /**
     * Idempotently registers or unregisters the on-device listeners. Deactivation also clears the
     * classification memory so the next trip starts from no assumed activity.
     */
    public synchronized void setActive(boolean enabled) {
        if (enabled == active) {
            return;
        }
        if (!enabled) {
            unregister();
            lastEmitted = null;
            lastEmissionNanos = Long.MIN_VALUE;
            active = false;
            return;
        }
        if (manager == null) {
            return; // a device with a sensor service but no usable motion sensor stays inert
        }
        boolean registeredAcceleration = false;
        Sensor linear = manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
        if (linear != null) {
            manager.registerListener(listener, linear, SensorManager.SENSOR_DELAY_NORMAL);
            registeredAcceleration = true;
        } else {
            Sensor accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (accelerometer != null) {
                manager.registerListener(listener, accelerometer, SensorManager.SENSOR_DELAY_NORMAL);
                registeredAcceleration = true;
            }
        }
        // The step detector needs ACTIVITY_RECOGNITION on API 29+. The guard cannot be enabled
        // without that grant, but a degraded classification (no step cadence) is still safe:
        // linear acceleration alone still distinguishes transit from a flat desk.
        Sensor step = PermissionChecks.hasActivityRecognition(context)
                ? manager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) : null;
        if (step != null) {
            manager.registerListener(listener, step, SensorManager.SENSOR_DELAY_NORMAL);
        }
        active = registeredAcceleration;
    }

    /** True only while on-device sensors are actually registered. Observable, not a second gate. */
    public synchronized boolean isActive() {
        return active;
    }

    /** Handles one real SensorManager callback; classification is emitted only when it changes. */
    private synchronized void onDeviceEvent(SensorEvent event) {
        if (!active || event == null || event.sensor == null) {
            return;
        }
        float[] values = event.values;
        long timestampNanos = event.timestamp;
        int type = event.sensor.getType();
        if (type == Sensor.TYPE_STEP_DETECTOR) {
            heuristic.acceptStep(timestampNanos);
        } else if (type == Sensor.TYPE_LINEAR_ACCELERATION) {
            if (values == null || values.length < 1) {
                return;
            }
            double magnitude = values.length >= 3 ? vectorMagnitude(values) : Math.abs(values[0]);
            double vertical = values.length >= 3 ? values[2] : 0.0;
            heuristic.acceptAcceleration(magnitude, vertical, timestampNanos);
        } else if (type == Sensor.TYPE_ACCELEROMETER) {
            if (values == null || values.length < 3) {
                return;
            }
            // Fallback only: subtract gravity to approximate the gravity-free signal the
            // dedicated linear-acceleration sensor would have supplied.
            double magnitude = Math.max(0.0, vectorMagnitude(values) - GRAVITY_M_S2);
            heuristic.acceptAcceleration(magnitude, values[2] - GRAVITY_M_S2, timestampNanos);
        } else {
            return;
        }

        Kind kind = heuristic.classify(timestampNanos);
        if (kind == null) {
            return;
        }
        boolean changed = kind != lastEmitted;
        boolean due = lastEmissionNanos == Long.MIN_VALUE
                || timestampNanos - lastEmissionNanos >= REASSERT_NANOS;
        if (changed || due) {
            lastEmitted = kind;
            lastEmissionNanos = timestampNanos;
            sink.accept(ActivityEvent.of(kind));
        }
    }

    private static double vectorMagnitude(float[] values) {
        return Math.sqrt(values[0] * values[0] + values[1] * values[1] + values[2] * values[2]);
    }

    private void unregister() {
        if (manager != null) {
            manager.unregisterListener(listener);
        }
    }
}
