package com.audio.lifelog.activityrecognition;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.audio.lifelog.debounce.ActivityEvent.Kind;

import org.junit.Test;

/**
 * PURE JVM EVIDENCE for the on-device classifier's heuristic. Every sample is a worked example
 * supplied by the test: no Android sensor, no Play Services binary and no physical motion. The
 * asserted kinds come from the documented thresholds, not from a second copy of the algorithm.
 */
public class ActivityHeuristicTest {
    private static final long S = 1_000_000_000L;

    @Test
    public void noAccelerationSamples_yieldsNoClassification() {
        ActivityHeuristic heuristic = new ActivityHeuristic();

        assertNull("a classifier with no motion samples must not invent an event",
                heuristic.classify(3 * S));
    }

    @Test
    public void flatPhoneWithLowLinearAcceleration_isStill() {
        ActivityHeuristic heuristic = new ActivityHeuristic();
        feedStill(heuristic, 2 * S, 3 * S);

        assertEquals(Kind.STILL, heuristic.classify(3 * S));
    }

    @Test
    public void walkingStepCadence_withMotion_isWalking() {
        ActivityHeuristic heuristic = new ActivityHeuristic();
        // Three steps in a two-second window = 1.5 steps/s (the walking band).
        heuristic.acceptStep(1 * S);
        heuristic.acceptStep(1700_000_000L);
        heuristic.acceptStep(2300_000_000L);
        feedMotion(heuristic, 2.5, 0.0, 2 * S, 3 * S);

        assertEquals(Kind.WALKING, heuristic.classify(3 * S));
    }

    @Test
    public void runningStepCadence_withMotion_isRunning() {
        ActivityHeuristic heuristic = new ActivityHeuristic();
        // Six steps in a two-second window = 3 steps/s, above the running threshold.
        for (int i = 0; i < 6; i++) {
            heuristic.acceptStep(1 * S + i * 300_000_000L);
        }
        feedMotion(heuristic, 4.5, 0.0, 2 * S, 3 * S);

        assertEquals(Kind.RUNNING, heuristic.classify(3 * S));
    }

    @Test
    public void noStepsButBouncyOscillation_isOnBicycle() {
        ActivityHeuristic heuristic = new ActivityHeuristic();
        // Pedalling shows no step-detector taps but a pronounced vertical oscillation.
        for (int i = 0; i < 6; i++) {
            long t = 2 * S + i * 200_000_000L;
            heuristic.acceptAcceleration(3.0, i % 2 == 0 ? -2.0 : 2.0, t);
        }

        assertEquals(Kind.ON_BICYCLE, heuristic.classify(3 * S));
    }

    @Test
    public void noStepsButSmoothVibration_isInVehicle() {
        ActivityHeuristic heuristic = new ActivityHeuristic();
        // Engine/road vibration is above the still floor but has almost no vertical bounce.
        for (int i = 0; i < 6; i++) {
            long t = 2 * S + i * 200_000_000L;
            heuristic.acceptAcceleration(0.8, 0.05, t);
        }

        assertEquals(Kind.IN_VEHICLE, heuristic.classify(3 * S));
    }

    @Test
    public void aStepOutsideTheWindow_doesNotInhibitADeskPhone() {
        ActivityHeuristic heuristic = new ActivityHeuristic();
        heuristic.acceptStep(0L); // long gone by classification time
        feedStill(heuristic, 4 * S, 5 * S);

        assertEquals("only current motion counts; a stale step is pruned",
                Kind.STILL, heuristic.classify(5 * S));
    }

    @Test
    public void motionAfterStillness_escalatesFromStillToWalking() {
        ActivityHeuristic heuristic = new ActivityHeuristic();
        feedStill(heuristic, 1 * S, 2 * S);
        assertEquals(Kind.STILL, heuristic.classify(2 * S));

        // The still samples age out while walking samples and steps arrive.
        heuristic.acceptStep(2500_000_000L);
        heuristic.acceptStep(3000_000_000L);
        heuristic.acceptStep(3500_000_000L);
        for (int i = 0; i < 5; i++) {
            heuristic.acceptAcceleration(2.5, 0.0, 2500_000_000L + i * 200_000_000L);
        }

        assertEquals(Kind.WALKING, heuristic.classify(3500_000_000L));
    }

    private static void feedStill(ActivityHeuristic heuristic, long fromNanos, long toNanos) {
        for (int i = 0; i < 5; i++) {
            long t = fromNanos + (toNanos - fromNanos) * i / 4;
            heuristic.acceptAcceleration(0.05, 0.0, t);
        }
    }

    private static void feedMotion(ActivityHeuristic heuristic, double magnitude, double z,
            long fromNanos, long toNanos) {
        for (int i = 0; i < 5; i++) {
            long t = fromNanos + (toNanos - fromNanos) * i / 4;
            heuristic.acceptAcceleration(magnitude, z, t);
        }
    }
}
