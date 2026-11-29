package com.audio.lifelog.events;

/** Injectable UTC clock. Production reads the system clock; tests supply a fixed value. */
public interface EventClock {
    /** Milliseconds since the Unix epoch, UTC. */
    long nowUtcMillis();
}
