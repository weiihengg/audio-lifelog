package com.audio.lifelog.service;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Owns the posture sensors' listener registration for the foreground service. Registration is the
 * privacy boundary for this ticket: while DISARMED there is no listener, so no sensor can be
 * sampled into the capture path. This class owns the idempotent registration lifecycle that makes
 * the "no listener while DISARMED" guarantee observable. A sample sink, when supplied by the
 * lifecycle integration, receives raw events for fusion; with no sink this class keeps its
 * original registration-only behaviour.
 */
public final class SensorListenerController {
    private static final int[] POSTURE_SENSORS = {
            Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GRAVITY, Sensor.TYPE_PROXIMITY,
            Sensor.TYPE_LIGHT // face-up ambient-light guard; no permission required
    };

    private final SensorManager manager;
    private final Consumer<SensorEvent> sampleSink;
    private final SensorEventListener listener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            sampleSink.accept(event);
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };
    private boolean registered;

    public SensorListenerController(Context context) {
        this(context, event -> { });
    }

    /** Preserves the registration-only constructor and adds the integration's sample seam. */
    public SensorListenerController(Context context, Consumer<SensorEvent> sampleSink) {
        this.sampleSink = Objects.requireNonNull(sampleSink, "sampleSink");
        manager = (SensorManager) Objects.requireNonNull(context, "context")
                .getSystemService(Context.SENSOR_SERVICE);
    }

    /** Registers on entry to an armed state, unregisters on DISARMED. Idempotent. */
    public void setArmed(boolean armed) {
        if (armed == registered) {
            return;
        }
        if (armed) {
            register();
        } else {
            unregister();
        }
    }

    public boolean isRegistered() {
        return registered;
    }

    private void register() {
        if (manager == null) {
            return; // a device with none of these sensors has nothing to listen to
        }
        for (int type : POSTURE_SENSORS) {
            Sensor sensor = manager.getDefaultSensor(type);
            if (sensor != null) {
                manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL);
                registered = true;
            }
        }
    }

    private void unregister() {
        if (manager != null) {
            manager.unregisterListener(listener);
        }
        registered = false;
    }
}
