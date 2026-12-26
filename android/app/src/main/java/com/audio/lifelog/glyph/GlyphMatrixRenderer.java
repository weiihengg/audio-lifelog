package com.audio.lifelog.glyph;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.integration.LifelogStatusSnapshot;

/**
 * Pure JVM monochrome PWM renderer for physical Nothing Phone Glyph hardware:
 * <ul>
 *   <li>{@link #SIZE_PHONE_4A_PRO} (13x13, 137 mini-LEDs) — Nothing Phone (4a) Pro</li>
 *   <li>{@link #SIZE_PHONE_3} (25x25, 489 mini-LEDs) — Nothing Phone (3)</li>
 *   <li>6-segment float vector — Nothing Phone (4a) standard Glyph Bar</li>
 * </ul>
 *
 * Physical Glyph LEDs are monochrome white (no RGB), controlled via 0..2047 PWM values
 * in {@code GlyphMatrixManager.setMatrixFrame(int[])}. Every state therefore uses a
 * distinct silhouette and calm rhythm rather than color. DISARMED is strictly all zeros
 * (0 mW, unambiguous privacy).
 */
public final class GlyphMatrixRenderer {
    public static final int SIZE_PHONE_4A_PRO = 13;
    public static final int SIZE_PHONE_3 = 25;
    public static final int MAX_PWM = 2047;
    public static final int MAX_PWM_DISCREET = 512;
    public static final int MAX_PWM_AOD = 240;
    public static final int GLYPH_BAR_SEGMENTS = 6;

    private GlyphMatrixRenderer() {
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
     * Renders a monochrome PWM frame ({@code 0..MAX_PWM_DISCREET}, or {@code 0..MAX_PWM_AOD}
     * when {@code aodMode} is true).
     */
    public static int[] renderPwmFrame(State state, int size, double phaseSeconds, boolean aodMode) {
        if (size != SIZE_PHONE_4A_PRO && size != SIZE_PHONE_3) {
            throw new IllegalArgumentException("Unsupported matrix size: " + size);
        }
        int[] frame = new int[size * size];
        if (state == null || state == State.DISARMED) {
            // Strict privacy & zero-battery invariant: completely dark when disarmed.
            return frame;
        }
        int ceiling = aodMode ? MAX_PWM_AOD : MAX_PWM_DISCREET;
        int center = size / 2;
        double scale = size / 13.0;
        double pulse = aodMode ? 0.85 : (0.68 + 0.32 * Math.sin(phaseSeconds * 2.4));

        switch (state) {
            case RECORDING:
                renderRecordingSilhouette(frame, size, center, scale, ceiling, pulse, aodMode, phaseSeconds);
                break;
            case SUSPENDED:
                renderSuspendedBars(frame, size, center, scale, ceiling, pulse);
                break;
            case IDLE:
            default:
                renderArmedReticle(frame, size, center, scale, ceiling, pulse);
                break;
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

    private static void renderArmedReticle(int[] frame, int size, int center,
            double scale, int ceiling, double pulse) {
        // Thin hollow corner reticle + gentle center dot (minimal LEDs lit for low power).
        int base = (int) Math.round(ceiling * 0.62 * pulse);
        int dot = Math.max(1, (int) Math.round(ceiling * 0.45 * pulse));
        int off = (int) Math.round(3.0 * scale);
        setPwm(frame, size, center, center, dot, ceiling);
        for (int dx = -1; dx <= 1; dx += 2) {
            for (int dy = -1; dy <= 1; dy += 2) {
                int cx = center + dx * off;
                int cy = center + dy * off;
                setPwm(frame, size, cx, cy, base, ceiling);
                setPwm(frame, size, cx - dx, cy, base / 2, ceiling);
                setPwm(frame, size, cx, cy - dy, base / 2, ceiling);
            }
        }
    }

    private static void renderRecordingSilhouette(int[] frame, int size, int center,
            double scale, int ceiling, double pulse, boolean aodMode, double phaseSeconds) {
        // Solid centered REC square + outer breathing ring (unmistakable without color).
        int halfCore = Math.max(1, (int) Math.round(scale));
        int coreVal = (int) Math.round(ceiling * (aodMode ? 0.9 : (0.82 + 0.18 * pulse)));
        for (int dy = -halfCore; dy <= halfCore; dy++) {
            for (int dx = -halfCore; dx <= halfCore; dx++) {
                setPwm(frame, size, center + dx, center + dy, coreVal, ceiling);
            }
        }
        double ringRadius = (aodMode ? 4.8 : 4.3 + 0.7 * Math.sin(phaseSeconds * 2.4)) * scale;
        double band = 0.6 * scale;
        int ringVal = (int) Math.round(ceiling * (aodMode ? 0.35 : 0.48 * pulse));
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double dist = Math.hypot(x - center, y - center);
                if (Math.abs(dist - ringRadius) <= band) {
                    setPwm(frame, size, x, y, ringVal, ceiling);
                }
            }
        }
    }

    private static void renderSuspendedBars(int[] frame, int size, int center,
            double scale, int ceiling, double pulse) {
        // Twin vertical pause bars ("II").
        int halfHeight = Math.max(2, (int) Math.round(3.0 * scale));
        int offset = Math.max(2, (int) Math.round(2.0 * scale));
        int width = size == SIZE_PHONE_3 ? 2 : 1;
        int val = (int) Math.round(ceiling * 0.78 * pulse);
        for (int y = center - halfHeight; y <= center + halfHeight; y++) {
            for (int w = 0; w < width; w++) {
                setPwm(frame, size, center - offset - w, y, val, ceiling);
                setPwm(frame, size, center + offset + w, y, val, ceiling);
            }
        }
    }
}
