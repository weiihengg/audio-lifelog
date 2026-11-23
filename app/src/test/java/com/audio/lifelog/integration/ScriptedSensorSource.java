package com.audio.lifelog.integration;

import com.audio.lifelog.sensorfusion.SensorEventSource;
import com.audio.lifelog.sensorfusion.SensorReading;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/** Scripted fake at the SensorEventSource seam: one read drains everything queued so far. */
final class ScriptedSensorSource implements SensorEventSource {
    private final Deque<SensorReading> queued = new ArrayDeque<>();

    ScriptedSensorSource enqueue(SensorReading... readings) {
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
