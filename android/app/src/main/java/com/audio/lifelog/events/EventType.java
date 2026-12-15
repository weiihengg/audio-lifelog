package com.audio.lifelog.events;

/** What happened, as recorded in the on-device trigger timeline. */
public enum EventType {
    STATE_TRANSITION,
    GUARD_REJECTION,
    INTERRUPTION,
    CHUNK_ROTATED,
    BATTERY_CHANGED
}
