package com.audio.lifelog.sensorfusion;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/**
 * Test double for {@link SensorEventSource}. Holds a scripted queue of readings and drains it
 * once per {@link #read()} call, so a test can pump one window at a time and observe the state
 * machine after each pump.
 */
final class FakeSensorEventSource implements SensorEventSource {

    private final Deque<SensorReading> queued = new ArrayDeque<>();

    FakeSensorEventSource enqueue(SensorReading... readings) {
        queued.addAll(Arrays.asList(readings));
        return this;
    }

    @Override
    public List<SensorReading> read() {
        List<SensorReading> drained = new ArrayList<>(queued);
        queued.clear();
        return drained;
    }
}
