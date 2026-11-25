package com.audio.lifelog.settings;

import java.util.concurrent.TimeUnit;

/**
 * User-selectable recording chunk length. {@link #OFF} disables rotation; the 30-minute choice is
 * the v0.0.3 default. This enum is the single owner of both the allowed values and that default,
 * so storage and UI fallbacks cannot invent a second one.
 */
public enum ChunkDuration {
    MINUTES_30(30),
    MINUTES_60(60),
    OFF(0);

    /** The documented fresh-install choice; never restate it as a literal elsewhere. */
    public static final ChunkDuration DEFAULT = MINUTES_30;

    private final int minutes;

    ChunkDuration(int minutes) {
        this.minutes = minutes;
    }

    public int minutes() {
        return minutes;
    }

    public boolean isChunkingEnabled() {
        return this != OFF;
    }

    /** Continuous captured time allowed in one part; the capture domain owns no minute literal. */
    public long limitMillis() {
        return TimeUnit.MINUTES.toMillis(minutes);
    }

    /** Unknown stored values fall back to the documented default. */
    public static ChunkDuration fromMinutes(int minutes) {
        for (ChunkDuration duration : values()) {
            if (duration.minutes == minutes) {
                return duration;
            }
        }
        return DEFAULT;
    }
}
