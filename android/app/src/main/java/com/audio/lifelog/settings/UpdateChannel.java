package com.audio.lifelog.settings;

/** Release channel used by the Android self-updater. */
public enum UpdateChannel {
    STABLE,
    BETA;

    public static UpdateChannel fromStored(String raw) {
        if (raw == null) {
            return STABLE;
        }
        try {
            return valueOf(raw);
        } catch (IllegalArgumentException ignored) {
            return STABLE;
        }
    }
}
