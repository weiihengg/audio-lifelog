package com.audio.lifelog.settings;

/** User-selectable pause/resume window; 30 s is the v0.0.1 behaviour and the v0.0.2 default. */
public enum DebounceWindow {
    SECONDS_15(15),
    SECONDS_30(30),
    SECONDS_60(60);

    private final long seconds;

    DebounceWindow(long seconds) {
        this.seconds = seconds;
    }

    public long seconds() {
        return seconds;
    }

    /** Unknown stored values fall back to the documented default rather than silently changing it. */
    public static DebounceWindow fromSeconds(long seconds) {
        for (DebounceWindow window : values()) {
            if (window.seconds == seconds) {
                return window;
            }
        }
        return SECONDS_30;
    }
}
