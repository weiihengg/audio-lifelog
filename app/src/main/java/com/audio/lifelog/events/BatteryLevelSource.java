package com.audio.lifelog.events;

/** Current battery charge, or {@link #UNKNOWN} when the platform cannot supply one. */
public interface BatteryLevelSource {
    int UNKNOWN = -1;

    /** An integer 0..100, or {@link #UNKNOWN}. Never throws for a missing reading. */
    int percent();
}
