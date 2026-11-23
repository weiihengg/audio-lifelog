package com.audio.lifelog.sensorfusion;

/**
 * A source of raw sensor readings. A real Android adapter supplies hardware samples; tests supply
 * a scripted {@code FakeSensorEventSource}. Each call drains the readings produced since the last
 * call, in timestamp order.
 */
public interface SensorEventSource {

    /** Returns readings produced since the previous call, oldest first; never {@code null}. */
    java.util.List<SensorReading> read();
}
