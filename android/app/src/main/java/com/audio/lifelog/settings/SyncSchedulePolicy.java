package com.audio.lifelog.settings;

import java.time.DayOfWeek;
import java.util.Objects;

/**
 * Pure scheduling policy mapping {@link SyncFrequency}, {@code weeklySyncDay},
 * {@code syncRequireCharging}, and {@code syncRequireUnmetered} into WorkManager parameters.
 */
public final class SyncSchedulePolicy {
    public final SyncFrequency frequency;
    public final DayOfWeek weeklySyncDay;
    public final boolean requireCharging;
    public final boolean requireUnmetered;

    public SyncSchedulePolicy(
            SyncFrequency frequency,
            DayOfWeek weeklySyncDay,
            boolean requireCharging,
            boolean requireUnmetered) {
        this.frequency = Objects.requireNonNull(frequency, "frequency");
        this.weeklySyncDay = Objects.requireNonNull(weeklySyncDay, "weeklySyncDay");
        this.requireCharging = requireCharging;
        this.requireUnmetered = requireUnmetered;
    }

    public static SyncSchedulePolicy defaults() {
        return new SyncSchedulePolicy(SyncFrequency.DAILY, DayOfWeek.SUNDAY, true, true);
    }

    public boolean isEnabled() {
        return frequency != SyncFrequency.OFF;
    }

    public int repeatIntervalHours() {
        return frequency.repeatIntervalHours();
    }
}
