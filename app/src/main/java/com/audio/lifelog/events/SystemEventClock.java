package com.audio.lifelog.events;

/** Production clock: UTC milliseconds from the system wall clock. */
public final class SystemEventClock implements EventClock {
    @Override
    public long nowUtcMillis() {
        return System.currentTimeMillis();
    }
}
