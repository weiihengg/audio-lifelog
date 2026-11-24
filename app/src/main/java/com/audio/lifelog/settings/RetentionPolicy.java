package com.audio.lifelog.settings;

/** How long successfully synced audio is kept locally; 48 h is the v0.0.2 default. */
public enum RetentionPolicy {
    PURGE_AFTER_24_HOURS(24),
    PURGE_AFTER_48_HOURS(48),
    MANUAL_ONLY(0);

    private final int hours;

    RetentionPolicy(int hours) {
        this.hours = hours;
    }

    /** Zero means pruning is left to the user. */
    public int hours() {
        return hours;
    }

    public static RetentionPolicy fromHours(int hours) {
        for (RetentionPolicy policy : values()) {
            if (policy.hours == hours) {
                return policy;
            }
        }
        return PURGE_AFTER_48_HOURS;
    }
}
