package com.audio.lifelog.offload;

/** Observable result of one nightly run; never inferred from a transport exception. */
public final class OffloadOutcome {
    private final boolean enabled;
    private final long runAtMillis;
    private final int attempted;
    private final int synced;
    private final int failed;
    private final boolean discoveryAttempted;
    private final boolean targetResolved;

    private OffloadOutcome(boolean enabled, long runAtMillis, int attempted, int synced,
            int failed, boolean discoveryAttempted, boolean targetResolved) {
        this.enabled = enabled;
        this.runAtMillis = runAtMillis;
        this.attempted = attempted;
        this.synced = synced;
        this.failed = failed;
        this.discoveryAttempted = discoveryAttempted;
        this.targetResolved = targetResolved;
    }

    static OffloadOutcome disabled(long runAtMillis) {
        return new OffloadOutcome(false, runAtMillis, 0, 0, 0, false, false);
    }

    static OffloadOutcome idle(long runAtMillis) {
        return new OffloadOutcome(true, runAtMillis, 0, 0, 0, false, false);
    }

    static OffloadOutcome completed(long runAtMillis, int attempted, int synced, int failed,
            boolean discoveryAttempted, boolean targetResolved) {
        return new OffloadOutcome(true, runAtMillis, attempted, synced, failed,
                discoveryAttempted, targetResolved);
    }

    public boolean enabled() {
        return enabled;
    }

    public long runAtMillis() {
        return runAtMillis;
    }

    public int attempted() {
        return attempted;
    }

    public int synced() {
        return synced;
    }

    public int failed() {
        return failed;
    }

    /** True when a part is still unsynced, so WorkManager should retry after backoff. */
    public boolean needsRetry() {
        return failed > 0;
    }

    public boolean discoveryAttempted() {
        return discoveryAttempted;
    }

    public boolean targetResolved() {
        return targetResolved;
    }
}
