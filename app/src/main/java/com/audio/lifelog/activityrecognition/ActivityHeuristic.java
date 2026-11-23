package com.audio.lifelog.activityrecognition;

import com.audio.lifelog.debounce.ActivityEvent.Kind;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Platform-free activity heuristic for the optional transit guard. It consumes only numbers an
 * Android {@code SensorEvent} can supply — linear-acceleration magnitude, its vertical component,
 * and step-detector taps — so it runs on any phone through {@code SensorManager} without Google
 * Play Services, a cloud service, a proprietary SDK, or any permission beyond the already-declared
 * optional {@code ACTIVITY_RECOGNITION}.
 *
 * <p><strong>Small documented heuristic (a two-second window):</strong>
 * <ol>
 *   <li>step rate &gt;= {@link #RUN_STEPS_PER_SECOND} -&gt; RUNNING;</li>
 *   <li>else step rate &gt;= {@link #WALK_STEPS_PER_SECOND} -&gt; WALKING;</li>
 *   <li>else RMS linear acceleration &lt;= {@link #STILL_RMS_LIMIT} -&gt; STILL;</li>
 *   <li>else peak-to-peak vertical oscillation &gt;= {@link #BICYCLE_OSCILLATION_LIMIT}
 *       -&gt; ON_BICYCLE, otherwise IN_VEHICLE.</li>
 * </ol>
 * Pedalling and riding are approximations from the same accelerometer signal; the exact
 * bicycle/vehicle split is deliberately coarse because both are transit and the guard treats
 * them identically ({@code ActivityEvent.meansInTransit()}). An unclassified window returns
 * {@code null} so the adapter emits nothing rather than guessing. Samples older than the window
 * are pruned, so a source that goes quiet cannot keep a stale classification alive.
 *
 * <p>Single-threaded by design: the owning adapter calls it from one sensor callback serialized
 * by the runtime's synchronized boundary. No Android dependency, no clock of its own — the
 * timestamp arrives with each sample.
 */
public final class ActivityHeuristic {

    static final long WINDOW_NANOS = 2_000_000_000L;
    static final double WINDOW_SECONDS = WINDOW_NANOS / 1_000_000_000.0;
    static final double WALK_STEPS_PER_SECOND = 0.8;
    static final double RUN_STEPS_PER_SECOND = 2.2;
    static final double STILL_RMS_LIMIT = 0.35;
    static final double BICYCLE_OSCILLATION_LIMIT = 1.5;

    private final Deque<AccelerationSample> accelerations = new ArrayDeque<>();
    private final Deque<Long> steps = new ArrayDeque<>();

    /** Magnitude of linear (gravity-free) acceleration in m/s^2 plus its vertical component. */
    public void acceptAcceleration(double linearMagnitude, double verticalComponent,
            long timestampNanos) {
        accelerations.addLast(new AccelerationSample(linearMagnitude, verticalComponent,
                timestampNanos));
    }

    /** One step-detector tap; the detector already debounces a physical step. */
    public void acceptStep(long timestampNanos) {
        steps.addLast(timestampNanos);
    }

    /**
     * Classifies the current window, or returns {@code null} when it holds no acceleration
     * sample (a classifier with no motion evidence must not invent a transit event).
     */
    public Kind classify(long nowNanos) {
        prune(nowNanos - WINDOW_NANOS);
        if (accelerations.isEmpty()) {
            return null;
        }

        double stepsPerSecond = steps.size() / WINDOW_SECONDS;
        if (stepsPerSecond >= RUN_STEPS_PER_SECOND) {
            return Kind.RUNNING;
        }
        if (stepsPerSecond >= WALK_STEPS_PER_SECOND) {
            return Kind.WALKING;
        }

        double sumOfSquares = 0.0;
        double minVertical = Double.POSITIVE_INFINITY;
        double maxVertical = Double.NEGATIVE_INFINITY;
        for (AccelerationSample sample : accelerations) {
            sumOfSquares += sample.magnitude * sample.magnitude;
            minVertical = Math.min(minVertical, sample.vertical);
            maxVertical = Math.max(maxVertical, sample.vertical);
        }
        double rms = Math.sqrt(sumOfSquares / accelerations.size());
        if (rms <= STILL_RMS_LIMIT) {
            return Kind.STILL;
        }
        return (maxVertical - minVertical) >= BICYCLE_OSCILLATION_LIMIT
                ? Kind.ON_BICYCLE : Kind.IN_VEHICLE;
    }

    /** Drops every sample at or before the window start; never called with a future cutoff. */
    private void prune(long windowStartNanos) {
        while (!accelerations.isEmpty()
                && accelerations.peekFirst().timestampNanos < windowStartNanos) {
            accelerations.removeFirst();
        }
        while (!steps.isEmpty() && steps.peekFirst() < windowStartNanos) {
            steps.removeFirst();
        }
    }

    private static final class AccelerationSample {
        private final double magnitude;
        private final double vertical;
        private final long timestampNanos;

        private AccelerationSample(double magnitude, double vertical, long timestampNanos) {
            this.magnitude = magnitude;
            this.vertical = vertical;
            this.timestampNanos = timestampNanos;
        }
    }
}
