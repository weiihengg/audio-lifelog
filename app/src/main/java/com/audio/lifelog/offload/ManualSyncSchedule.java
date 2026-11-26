package com.audio.lifelog.offload;

import java.util.Objects;

/**
 * Immutable, framework-independent description of the user-initiated one-time offload. Only the
 * network requirement differs from the nightly request; retry budget, worker class, transport,
 * clock and sleeper are the task-7 production objects and are not re-declared here.
 */
public final class ManualSyncSchedule {
    public static final String WORK_NAME = "sync_now";

    private static final ManualSyncSchedule INSTANCE = new ManualSyncSchedule();

    private final String workName;
    private final OffloadNetworkType networkType;
    private final boolean requiresCharging;
    private final long backoffMillis;
    private final boolean manual;

    private ManualSyncSchedule() {
        this.workName = WORK_NAME;
        this.networkType = OffloadNetworkType.CONNECTED;
        this.requiresCharging = false;
        this.backoffMillis = OffloadSchedule.BACKOFF_MILLIS;
        this.manual = true;
    }

    public static ManualSyncSchedule now() {
        return INSTANCE;
    }

    public String workName() {
        return workName;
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

    /** The worker bypasses only the nightly-enabled gate; every transfer guard still applies. */
    public boolean manual() {
        return manual;
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof ManualSyncSchedule;
    }

    @Override
    public int hashCode() {
        return Objects.hash(workName, networkType, requiresCharging, backoffMillis, manual);
    }
}
