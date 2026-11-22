package com.audio.lifelog.debounce;

/** A stillness observation: accelerometer variance measured over a sliding window. */
public final class MotionVariance implements DomainEvent {
    private final double variance;
    private final long windowSeconds;

    private MotionVariance(double variance, long windowSeconds) {
        this.variance = variance;
        this.windowSeconds = windowSeconds;
    }

    public static MotionVariance sample(double variance, long windowSeconds) {
        return new MotionVariance(variance, windowSeconds);
    }

    public double variance() {
        return variance;
    }

    public long windowSeconds() {
        return windowSeconds;
    }
}
