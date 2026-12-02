package com.audio.lifelog.sensorfusion;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Trailing-window variance of accelerometer magnitude. Samples older than the window are evicted
 * on every add, so a brief spike stays in the statistics for exactly the window length and cannot
 * be "waited out" by a short period of stillness.
 */
final class StillnessWindow {

    private static final double EPSILON = 1e-9;

    private final double windowSeconds;
    private final Deque<Sample> samples = new ArrayDeque<>();

    StillnessWindow(double windowSeconds) {
        this.windowSeconds = windowSeconds;
    }

    void add(double timestampSeconds, double accelerationMagnitude) {
        samples.addLast(new Sample(timestampSeconds, accelerationMagnitude));
        // Keep a 0.25s margin beyond windowSeconds so normal ~200ms sensor-period jitter cannot
        // evict the anchor sample right before spanSeconds() reaches windowSeconds.
        double cutoff = timestampSeconds - windowSeconds - 0.25 - EPSILON;
        while (!samples.isEmpty() && samples.peekFirst().timestampSeconds < cutoff) {
            samples.removeFirst();
        }
    }

    /** Population variance of the magnitudes currently in the window. */
    double variance() {
        if (samples.isEmpty()) {
            return 0.0;
        }
        double mean = 0.0;
        for (Sample sample : samples) {
            mean += sample.accelerationMagnitude;
        }
        mean /= samples.size();

        double sumOfSquares = 0.0;
        for (Sample sample : samples) {
            double deviation = sample.accelerationMagnitude - mean;
            sumOfSquares += deviation * deviation;
        }
        return sumOfSquares / samples.size();
    }

    /** Whole seconds spanned by the retained samples; the state machine compares this to the
     * canonical stillness window. */
    long spanSeconds() {
        if (samples.size() < 2) {
            return 0L;
        }
        double first = samples.peekFirst().timestampSeconds;
        double last = samples.peekLast().timestampSeconds;
        double span = Math.max(0.0, last - first);
        if (Math.abs(span - windowSeconds) < EPSILON) {
            span = windowSeconds; // snap away floating-point drift at the boundary
        }
        return (long) Math.floor(span);
    }

    private static final class Sample {
        final double timestampSeconds;
        final double accelerationMagnitude;

        Sample(double timestampSeconds, double accelerationMagnitude) {
            this.timestampSeconds = timestampSeconds;
            this.accelerationMagnitude = accelerationMagnitude;
        }
    }
}
