package com.audio.lifelog.offload;

import java.util.Objects;

/**
 * Immutable, framework-independent description of the nightly offload request. The WorkManager
 * adapter is the only place that translates it into platform types, so tests can assert the
 * 24 h cycle, the charging/unmetered guards and the retry backoff without a device.
 */
public final class OffloadSchedule {
    /** Unique work name; re-installing the app's schedule must not create a second worker. */
    public static final String NIGHTLY_WORK_NAME = "nightly_offload";

    private static final long INTERVAL_MILLIS = 24L * 60L * 60L * 1000L;
    /** Shared with the manual one-time request: one retry budget for both entry points. */
    public static final long BACKOFF_MILLIS = 15L * 60L * 1000L;

    private final String workName;
    private final long intervalMillis;
    private final OffloadNetworkType networkType;
    private final boolean requiresCharging;
    private final long backoffMillis;

    private OffloadSchedule(String workName, long intervalMillis,
            OffloadNetworkType networkType, boolean requiresCharging, long backoffMillis) {
        this.workName = Objects.requireNonNull(workName, "workName");
        this.intervalMillis = intervalMillis;
        this.networkType = Objects.requireNonNull(networkType, "networkType");
        this.requiresCharging = requiresCharging;
        this.backoffMillis = backoffMillis;
    }

    public static OffloadSchedule nightly() {
        return new OffloadSchedule(NIGHTLY_WORK_NAME, INTERVAL_MILLIS,
                OffloadNetworkType.UNMETERED, true, BACKOFF_MILLIS);
    }

    public String workName() {
        return workName;
    }

    public long intervalMillis() {
        return intervalMillis;
    }

    public OffloadNetworkType networkType() {
        return networkType;
    }

    public boolean requiresCharging() {
        return requiresCharging;
    }

    public long backoffMillis() {
        return backoffMillis;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof OffloadSchedule)) {
            return false;
        }
        OffloadSchedule that = (OffloadSchedule) other;
        return intervalMillis == that.intervalMillis
                && requiresCharging == that.requiresCharging
                && backoffMillis == that.backoffMillis
                && workName.equals(that.workName)
                && networkType == that.networkType;
    }

    @Override
    public int hashCode() {
        return Objects.hash(workName, intervalMillis, networkType, requiresCharging, backoffMillis);
    }
}
