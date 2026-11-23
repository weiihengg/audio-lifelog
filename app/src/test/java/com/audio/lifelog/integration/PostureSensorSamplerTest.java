package com.audio.lifelog.integration;

import static org.junit.Assert.assertEquals;

import com.audio.lifelog.sensorfusion.SensorReading;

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

        // A fresh gravity sample alone must not be paired with stale proximity/acceleration.
        sampler.onGravity(new float[] {0f, 0f, 2f}, 1_500_000_000L);
        assertEquals(0, sampler.read().size());
        sampler.onAccelerometer(new float[] {0f, 0f, 9.81f}, 1_500_000_000L);
        sampler.onProximity(new float[] {5f}, 1_500_000_000L);
        List<SensorReading> second = sampler.read();
        assertEquals(1, second.size());
        assertEquals(2.0, second.get(0).gravityZ(), 1e-9);
        assertEquals(5.0, second.get(0).proximityCm(), 1e-9);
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
}
