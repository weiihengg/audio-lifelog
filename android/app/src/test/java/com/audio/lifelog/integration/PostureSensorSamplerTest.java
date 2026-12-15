package com.audio.lifelog.integration;

import static org.junit.Assert.assertEquals;

import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.sensorfusion.SensorFusionAdapter;
import com.audio.lifelog.sensorfusion.SensorReading;
import com.audio.lifelog.settings.DeskTriggerMode;

import org.junit.Test;

import java.util.List;

/** The Android sensor sampler emits one coherent reading per complete triple. */
public class PostureSensorSamplerTest {

    @Test
    public void partialStreamsDoNotEmit_aCompleteTripleEmitsOneFreshReading() {
        PostureSensorSampler sampler = new PostureSensorSampler(0L, () -> 0L);

        sampler.onGravity(new float[] {0f, 0f, -9.81f}, 1_000_000_000L);
        sampler.onAccelerometer(new float[] {0f, 0f, 9.81f}, 1_000_000_000L);
        assertEquals(0, sampler.read().size());

        sampler.onProximity(new float[] {0f}, 1_000_000_000L);
        List<SensorReading> first = sampler.read();
        assertEquals(1, first.size());
        assertEquals(1.0, first.get(0).timestampSeconds(), 1e-9);
        assertEquals(-9.81, first.get(0).gravityZ(), 0.01);
        assertEquals(0.0, first.get(0).proximityCm(), 1e-9);
        assertEquals(9.81, first.get(0).accelerationMagnitude(), 0.01);

        // A fresh gravity sample alone must not be paired with stale acceleration.
        sampler.onGravity(new float[] {0f, 0f, 2f}, 1_500_000_000L);
        assertEquals(0, sampler.read().size());
        // Once fresh accelerometer arrives, latched proximity (0.0) is reused without a new event.
        sampler.onAccelerometer(new float[] {0f, 0f, 9.81f}, 1_500_000_000L);
        List<SensorReading> second = sampler.read();
        assertEquals(1, second.size());
        assertEquals(2.0, second.get(0).gravityZ(), 1e-9);
        assertEquals(0.0, second.get(0).proximityCm(), 1e-9);

        // When an on-change proximity update arrives later, subsequent pairs carry the new value.
        sampler.onProximity(new float[] {5f}, 2_000_000_000L);
        sampler.onGravity(new float[] {0f, 0f, 2f}, 2_000_000_000L);
        sampler.onAccelerometer(new float[] {0f, 0f, 9.81f}, 2_000_000_000L);
        List<SensorReading> third = sampler.read();
        assertEquals(1, third.size());
        assertEquals(5.0, third.get(0).proximityCm(), 1e-9);
    }

    @Test
    public void faceUpFields_lateralAndLight_areCarriedIntoTheReading() {
        PostureSensorSampler sampler = new PostureSensorSampler(0L, () -> 0L);

        sampler.onGravity(new float[] {0f, 0f, 9.81f}, 1_000_000_000L);
        sampler.onAccelerometer(new float[] {3f, 4f, 9.81f}, 1_000_000_000L);
        sampler.onLight(new float[] {250f});
        sampler.onProximity(new float[] {5f}, 1_000_000_000L);

        List<SensorReading> readings = sampler.read();
        assertEquals(1, readings.size());
        assertEquals("sqrt(3^2 + 4^2)", 5.0, readings.get(0).lateralAcceleration(), 1e-9);
        assertEquals(250.0, readings.get(0).ambientLux(), 1e-9);
    }

    @Test
    public void missingLightSensor_reportsZeroLuxSoFaceUpCannotTrigger() {
        PostureSensorSampler sampler = new PostureSensorSampler(0L, () -> 0L);

        sampler.onGravity(new float[] {0f, 0f, 9.81f}, 1_000_000_000L);
        sampler.onAccelerometer(new float[] {0f, 0f, 9.81f}, 1_000_000_000L);
        sampler.onProximity(new float[] {5f}, 1_000_000_000L);

        List<SensorReading> readings = sampler.read();
        assertEquals(1, readings.size());
        assertEquals(0.0, readings.get(0).ambientLux(), 1e-9);
    }

    @Test
    public void singleInitialProximityEvent_feedsStillnessWindowUntilRecordingStarts() {
        PostureSensorSampler sampler = new PostureSensorSampler(0L, () -> 0L);
        DebounceStateMachine machine = new DebounceStateMachine(30, DeskTriggerMode.FACE_DOWN_ONLY);
        machine.onEvent(ArmEvent.ARM);
        SensorFusionAdapter fusion = new SensorFusionAdapter(
                sampler, machine, DeskTriggerMode.FACE_DOWN_ONLY);

        // Proximity fires once when placed face-down, then stays silent while resting on desk.
        sampler.onProximity(new float[] {0f}, 0L);
        for (int i = 0; i <= 8; i++) {
            long tsNanos = i * 500_000_000L;
            sampler.onGravity(new float[] {0f, 0f, -9.81f}, tsNanos);
            sampler.onAccelerometer(new float[] {0f, 0f, 9.81f}, tsNanos);
            fusion.pump();
        }

        assertEquals(State.RECORDING, machine.state());
    }

    @Test
    public void sensorTimestampsFromDifferentClockBase_stillAdvanceReadingTimestamps() {
        // Suppose originNanos was captured from elapsedRealtimeNanos (e.g. 5_000_000_000L),
        // while HAL SensorEvent.timestamp uses a smaller clock base (e.g. 1_000_000_000L).
        PostureSensorSampler sampler = new PostureSensorSampler(5_000_000_000L, () -> 5_000_000_000L);

        sampler.onProximity(new float[] {0f}, 1_000_000_000L);
        sampler.onGravity(new float[] {0f, 0f, -9.81f}, 1_000_000_000L);
        sampler.onAccelerometer(new float[] {0f, 0f, 9.81f}, 1_000_000_000L);
        List<SensorReading> first = sampler.read();

        sampler.onGravity(new float[] {0f, 0f, -9.81f}, 4_500_000_000L);
        sampler.onAccelerometer(new float[] {0f, 0f, 9.81f}, 4_500_000_000L);
        List<SensorReading> second = sampler.read();

        assertEquals(0.0, first.get(0).timestampSeconds(), 1e-6);
        assertEquals(3.5, second.get(0).timestampSeconds(), 1e-6);
    }
}
