package com.audio.lifelog.glyph;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.integration.LifelogStatusSnapshot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure JVM monochrome PWM renderer for physical Nothing Phone Glyph hardware:
 * <ul>
 *   <li>{@link #SIZE_PHONE_4A_PRO} (13x13, 137 mini-LEDs, 36-LED outer rim) — Nothing Phone (4a) Pro</li>
 *   <li>{@link #SIZE_PHONE_3} (25x25, 489 mini-LEDs, 68-LED outer rim) — Nothing Phone (3)</li>
 *   <li>6-segment float vector — Nothing Phone (4a) standard Glyph Bar</li>
 * </ul>
 *
 * Physical Glyph LEDs are monochrome white (no RGB), controlled via 0..2047 PWM values
 * in {@code GlyphMatrixManager.setAppMatrixFrame(int[])} / {@code setMatrixFrame(int[])}.
 * <p>
 * Design ethos (Braun restraint × Nothing hardware honesty):
 * <ul>
 *   <li><b>DISARMED:</b> strictly all zeros (0 mW, unambiguous privacy).</li>
 *   <li><b>RECORDING:</b> ultra-dim, calm outer-edge "snake" trail ({@value #SNAKE_TRAIL_LENGTH}
 *       LEDs) advancing clockwise by 1 LED every {@value #SNAKE_STEP_SECONDS} seconds along the
 *       exact circular perimeter.</li>
 *   <li><b>Start / Stop transitions:</b> transient expanding/contracting water-drop ripple
 *       ({@link #renderWaterDropRipple}) instead of harsh steady-state stop/start icons.</li>
 *   <li><b>User brightness slider:</b> scales every non-zero LED via {@code brightnessPercent}
 *       ({@value #MIN_BRIGHTNESS_PERCENT}..{@value #MAX_BRIGHTNESS_PERCENT}%), ideal for taming
 *       the Phone (4a) Pro's 3,000-nit mini-LEDs at night.</li>
 * </ul>
 */
public final class GlyphMatrixRenderer {
    public static final int SIZE_PHONE_4A_PRO = 13;
    public static final int SIZE_PHONE_3 = 25;
    public static final int MAX_PWM = 2047;
    public static final int MAX_PWM_DISCREET = 512;
    public static final int MAX_PWM_AOD = 240;
    public static final int GLYPH_BAR_SEGMENTS = 6;

    public static final int MIN_BRIGHTNESS_PERCENT = 1;
    public static final int MAX_BRIGHTNESS_PERCENT = 100;
    public static final int DEFAULT_BRIGHTNESS_PERCENT = 15;

    /** Calm clockwise advance cadence along the outer circular rim. */
    public static final double SNAKE_STEP_SECONDS = 3.0;
    /** Number of consecutive rim LEDs illuminated at once (head + fading tail). */
    public static final int SNAKE_TRAIL_LENGTH = 12;

    /** Precomputed clockwise outer-ring coordinates ([x, y]) starting at 12 o'clock. */
    private static final int[][] OUTER_RING_13 = buildOuterRing(SIZE_PHONE_4A_PRO);
    private static final int[][] OUTER_RING_25 = buildOuterRing(SIZE_PHONE_3);

    private GlyphMatrixRenderer() {
    }

    /** Clamps a user-supplied brightness percentage into {@code 1..100}. */
    public static int clampBrightnessPercent(int brightnessPercent) {
        return Math.max(MIN_BRIGHTNESS_PERCENT, Math.min(MAX_BRIGHTNESS_PERCENT, brightnessPercent));
    }

    /** Resolves the effective PWM ceiling for the requested mode and brightness percentage. */
    public static int resolveBrightnessCeiling(boolean aodMode, int brightnessPercent) {
        int base = aodMode ? MAX_PWM_AOD : MAX_PWM_DISCREET;
        int pct = clampBrightnessPercent(brightnessPercent);
        return Math.max(1, (int) Math.round(base * (pct / 100.0)));
    }

    /** Returns true when (x, y) falls inside the circular bezel mask for {@code size}. */
    public static boolean isInCircularMask(int size, int x, int y) {
        if (x < 0 || x >= size || y < 0 || y >= size) {
            return false;
        }
        double center = (size - 1) / 2.0;
        // center + 0.45 produces the exact hardware masks: 137 LEDs (13x13) and 489 LEDs (25x25).
        double radius = center + 0.45;
        double dx = x - center;
        double dy = y - center;
        return (dx * dx + dy * dy) <= (radius * radius);
    }

    public static int activeMaskCount(int size) {
        int count = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (isInCircularMask(size, x, y)) {
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * Returns the ordered clockwise outer-perimeter LED coordinates {@code [x, y]} starting at
     * 12 o'clock (36 LEDs on 13×13, 68 LEDs on 25×25). Returns defensive copies.
     */
    public static int[][] outerRingCoordinates(int size) {
        validateSize(size);
        int[][] source = size == SIZE_PHONE_3 ? OUTER_RING_25 : OUTER_RING_13;
        int[][] copy = new int[source.length][2];
        for (int i = 0; i < source.length; i++) {
            copy[i][0] = source[i][0];
            copy[i][1] = source[i][1];
        }
        return copy;
    }

    /**
     * Renders a monochrome PWM frame using {@link #DEFAULT_BRIGHTNESS_PERCENT}.
     */
    public static int[] renderPwmFrame(State state, int size, double phaseSeconds, boolean aodMode) {
        return renderPwmFrame(state, size, phaseSeconds, aodMode, DEFAULT_BRIGHTNESS_PERCENT);
    }

    /**
     * Renders a monochrome PWM frame scaled to {@code brightnessPercent} ({@code 1..100%}).
     * {@link State#DISARMED} is always strictly all zeros regardless of brightness or AOD.
     */
    public static int[] renderPwmFrame(
            State state, int size, double phaseSeconds, boolean aodMode, int brightnessPercent) {
        validateSize(size);
        int[] frame = new int[size * size];
        if (state == null || state == State.DISARMED) {
            // Strict privacy & zero-battery invariant: completely dark when disarmed.
            return frame;
        }
        int ceiling = resolveBrightnessCeiling(aodMode, brightnessPercent);
        int[][] ring = size == SIZE_PHONE_3 ? OUTER_RING_25 : OUTER_RING_13;
        double safePhase = Double.isFinite(phaseSeconds) && phaseSeconds >= 0.0 ? phaseSeconds : 0.0;

        switch (state) {
            case RECORDING:
                renderOuterSnake(frame, size, ring, ceiling, safePhase);
                break;
            case SUSPENDED:
                renderSuspendedRimTicks(frame, size, ring, ceiling, aodMode);
                break;
            case IDLE:
            default:
                renderIdleMinimalAnchor(frame, size, ring, ceiling, aodMode);
                break;
        }
        return frame;
    }

    /**
     * Renders a transient water-drop ripple frame for dynamic state transitions:
     * <ul>
     *   <li>{@code outward = true} — expanding drop when recording begins</li>
     *   <li>{@code outward = false} — collapsing ripple when recording stops / pauses</li>
     * </ul>
     * Returns strictly all zeros when {@code progress <= 0} or {@code progress >= 1}.
     */
    public static int[] renderWaterDropRipple(
            int size, double progress, boolean outward, boolean aodMode, int brightnessPercent) {
        validateSize(size);
        int[] frame = new int[size * size];
        if (!Double.isFinite(progress) || progress <= 0.0 || progress >= 1.0) {
            return frame;
        }
        int ceiling = resolveBrightnessCeiling(aodMode, brightnessPercent);
        double center = (size - 1) / 2.0;
        double maxRadius = center + 0.45;
        double eased = outward
                ? (1.0 - (1.0 - progress) * (1.0 - progress))
                : (1.0 - progress * progress);
        double radius = eased * maxRadius;
        double band = size == SIZE_PHONE_3 ? 1.8 : 1.25;
        double envelope = Math.sin(progress * Math.PI);
        double peak = ceiling * envelope;

        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (!isInCircularMask(size, x, y)) {
                    continue;
                }
                double dist = Math.hypot(x - center, y - center);
                double delta = Math.abs(dist - radius);
                if (delta <= band) {
                    double falloff = Math.pow(1.0 - delta / band, 1.5);
                    setPwm(frame, size, x, y, (int) Math.round(peak * falloff), ceiling);
                }
            }
        }
        return frame;
    }

    /**
     * Computes 6 monochrome readiness intensities (0..1) for the Nothing Phone (4a)
     * standard Glyph Bar: [Wi-Fi, Motion, Desk, Still, Private, Mic].
     */
    public static float[] renderGlyphBar(LifelogStatusSnapshot snapshot) {
        float[] bars = new float[GLYPH_BAR_SEGMENTS];
        if (snapshot == null || snapshot.state() == State.DISARMED) {
            // All off when disarmed (privacy & zero power).
            return bars;
        }
        bars[0] = (!snapshot.wifiFilterEnabled() || snapshot.wifiAllowed()) ? 0.55f : 0.1f;
        bars[1] = (!snapshot.transitInhibitEnabled() || !snapshot.inTransit()) ? 0.55f : 0.1f;
        bars[2] = snapshot.postureReady() ? 0.7f : 0.18f;
        float req = Math.max(0.1f, (float) snapshot.stillnessRequiredSeconds());
        bars[3] = snapshot.stillnessReady()
                ? 0.75f
                : Math.max(0.12f, Math.min(0.75f, (float) snapshot.stillnessSeconds() / req * 0.75f));
        bars[4] = 0.65f; // Local-only privacy sandbox active.
        bars[5] = snapshot.state() == State.RECORDING ? 1.0f : 0.0f;
        return bars;
    }

    private static void validateSize(int size) {
        if (size != SIZE_PHONE_4A_PRO && size != SIZE_PHONE_3) {
            throw new IllegalArgumentException("Unsupported matrix size: " + size);
        }
    }

    private static int[][] buildOuterRing(int size) {
        double center = (size - 1) / 2.0;
        List<double[]> points = new ArrayList<>();
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (!isInCircularMask(size, x, y)) {
                    continue;
                }
                boolean isBoundary = !isInCircularMask(size, x - 1, y)
                        || !isInCircularMask(size, x + 1, y)
                        || !isInCircularMask(size, x, y - 1)
                        || !isInCircularMask(size, x, y + 1);
                if (!isBoundary) {
                    continue;
                }
                // Clockwise angle starting at 12 o'clock (dx = 0, dy < 0 -> 0 rad).
                double angle = Math.atan2(x - center, -(y - center));
                if (angle < 0.0) {
                    angle += 2.0 * Math.PI;
                }
                points.add(new double[]{angle, x, y});
            }
        }
        points.sort(Comparator.comparingDouble(p -> p[0]));
        int[][] result = new int[points.size()][2];
        for (int i = 0; i < points.size(); i++) {
            result[i][0] = (int) points.get(i)[1];
            result[i][1] = (int) points.get(i)[2];
        }
        return result;
    }

    private static void setPwm(int[] frame, int size, int x, int y, int value, int ceiling) {
        if (!isInCircularMask(size, x, y)) {
            return;
        }
        int clamped = Math.max(0, Math.min(ceiling, value));
        int idx = y * size + x;
        if (clamped > frame[idx]) {
            frame[idx] = clamped;
        }
    }

    /**
     * Outer-edge slow snake trail: only {@value #SNAKE_TRAIL_LENGTH} perimeter LEDs are lit,
     * advancing clockwise by one dot every {@value #SNAKE_STEP_SECONDS} seconds with a soft
     * gamma-curved fade from head to tail.
     */
    private static void renderOuterSnake(
            int[] frame, int size, int[][] ring, int ceiling, double phaseSeconds) {
        int n = ring.length;
        int trail = Math.min(SNAKE_TRAIL_LENGTH, n);
        int head = (int) (Math.floor(phaseSeconds / SNAKE_STEP_SECONDS) % n);
        for (int k = 0; k < trail; k++) {
            int idx = (head - k + n) % n;
            double linear = (double) (trail - k) / trail;
            // Gamma curve keeps the tail whisper-dim and distinct from the calm leading dot.
            double gamma = Math.pow(linear, 1.7);
            int pwm = Math.max(1, (int) Math.round(ceiling * gamma));
            setPwm(frame, size, ring[idx][0], ring[idx][1], pwm, ceiling);
        }
    }

    /**
     * Quiet idle anchor: avoids a persistent heavy reticle; leaves only a single calm top rim dot
     * (completely dark in AOD so an idle phone stays discreet overnight).
     */
    private static void renderIdleMinimalAnchor(
            int[] frame, int size, int[][] ring, int ceiling, boolean aodMode) {
        if (aodMode || ring.length == 0) {
            return;
        }
        int dim = Math.max(1, (int) Math.round(ceiling * 0.35));
        setPwm(frame, size, ring[0][0], ring[0][1], dim, ceiling);
    }

    /**
     * Minimal suspended indicator: two subtle opposing outer-rim dots (3 o'clock & 9 o'clock)
     * instead of chunky persistent pause bars.
     */
    private static void renderSuspendedRimTicks(
            int[] frame, int size, int[][] ring, int ceiling, boolean aodMode) {
        int n = ring.length;
        if (n == 0) {
            return;
        }
        int dim = Math.max(1, (int) Math.round(ceiling * (aodMode ? 0.35 : 0.45)));
        int right = n / 4;
        int left = (3 * n) / 4;
        setPwm(frame, size, ring[right][0], ring[right][1], dim, ceiling);
        setPwm(frame, size, ring[left][0], ring[left][1], dim, ceiling);
    }
}
