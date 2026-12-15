package com.audio.lifelog.sync;

/** Bounded attempts and linear backoff; timeout and 5xx are the only retryable outcomes. */
public final class RetryPolicy {
    private final int maxAttempts;
    private final long backoffMillis;

    private RetryPolicy(int maxAttempts, long backoffMillis) {
        this.maxAttempts = maxAttempts;
        this.backoffMillis = backoffMillis;
    }

    public static RetryPolicy bounded(int maxAttempts, long backoffMillis) {
        if (maxAttempts < 1 || maxAttempts > 5) {
            throw new IllegalArgumentException("maxAttempts must be in 1..5: " + maxAttempts);
        }
        if (backoffMillis < 0) {
            throw new IllegalArgumentException("backoffMillis must not be negative");
        }
        return new RetryPolicy(maxAttempts, backoffMillis);
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    public long backoffMillis() {
        return backoffMillis;
    }
}
