package com.audio.lifelog.ui;

import com.audio.lifelog.debounce.State;

/**
 * Pure JVM frame generator for the 13x13 circular Glyph Matrix (137 mini-LED mask,
 * inspired by the Nothing Phone (4a) Pro Glyph Matrix + Phone (4a) red recording square).
 *
 * Zero Android framework imports so every state invariant (including the DISARMED
 * zero-crimson privacy guarantee) is directly unit-testable.
 */
public final class GlyphMatrixFrames {
    public static final int GRID_SIZE = 13;
    public static final int CENTER = 6;

    public enum Accent {
        NEUTRAL,
        AMBER,
        CRIMSON,
        GREEN
    }

    public static final class Frame {
        private final float[] brightness;
        private final Accent[] accents;

        Frame(float[] brightness, Accent[] accents) {
            this.brightness = brightness;
            this.accents = accents;
        }

        public float brightnessAt(int x, int y) {
            return brightness[y * GRID_SIZE + x];
        }

        public Accent accentAt(int x, int y) {
            return accents[y * GRID_SIZE + x];
        }

        public boolean hasCrimsonLed() {
            for (int i = 0; i < brightness.length; i++) {
                if (accents[i] == Accent.CRIMSON && brightness[i] > 0.05f) {
                    return true;
                }
            }
            return false;
        }

        public int activeLedCount() {
            int count = 0;
            for (float b : brightness) {
                if (b > 0.05f) {
                    count++;
                }
            }
            return count;
        }
    }

    private static final boolean[] CIRCULAR_MASK = buildCircularMask();

    private GlyphMatrixFrames() {
    }

    private static boolean[] buildCircularMask() {
        boolean[] mask = new boolean[GRID_SIZE * GRID_SIZE];
        // Radius 6.45 yields exactly 137 mini-LEDs in a 13x13 symmetric circular matrix.
        double r2 = 6.45 * 6.45;
        for (int y = 0; y < GRID_SIZE; y++) {
            for (int x = 0; x < GRID_SIZE; x++) {
                double dx = x - CENTER;
                double dy = y - CENTER;
                mask[y * GRID_SIZE + x] = (dx * dx + dy * dy) <= r2;
            }
        }
        return mask;
    }

    public static boolean isInMask(int x, int y) {
        if (x < 0 || x >= GRID_SIZE || y < 0 || y >= GRID_SIZE) {
            return false;
        }
        return CIRCULAR_MASK[y * GRID_SIZE + x];
    }

    public static int totalLedCount() {
        int count = 0;
        for (boolean present : CIRCULAR_MASK) {
            if (present) {
                count++;
            }
        }
        return count;
    }

    public static Frame render(State state, double phaseSeconds) {
        float[] b = new float[GRID_SIZE * GRID_SIZE];
        Accent[] a = new Accent[GRID_SIZE * GRID_SIZE];
        for (int i = 0; i < a.length; i++) {
            a[i] = Accent.NEUTRAL;
        }
        if (state == null) {
            state = State.DISARMED;
        }
        switch (state) {
            case RECORDING:
                renderRecording(b, a, phaseSeconds);
                break;
            case SUSPENDED:
                renderSuspended(b, a, phaseSeconds);
                break;
            case IDLE:
                renderArmedIdle(b, a, phaseSeconds);
                break;
            case DISARMED:
            default:
                renderDisarmed(b, a, phaseSeconds);
                break;
        }
        return new Frame(b, a);
    }

    /** Adds an interactive touch-ripple overlay without overriding the privacy invariant. */
    public static Frame withRipple(Frame base, double rippleAgeSeconds, Accent rippleAccent) {
        if (rippleAgeSeconds < 0.0 || rippleAgeSeconds > 0.9) {
            return base;
        }
        float[] b = new float[GRID_SIZE * GRID_SIZE];
        Accent[] a = new Accent[GRID_SIZE * GRID_SIZE];
        double waveRadius = rippleAgeSeconds * 10.0;
        double fade = Math.max(0.0, 1.0 - (rippleAgeSeconds / 0.9));
        for (int y = 0; y < GRID_SIZE; y++) {
            for (int x = 0; x < GRID_SIZE; x++) {
                int idx = y * GRID_SIZE + x;
                b[idx] = base.brightness[idx];
                a[idx] = base.accents[idx];
                if (!CIRCULAR_MASK[idx]) {
                    continue;
                }
                double dist = Math.hypot(x - CENTER, y - CENTER);
                double band = Math.max(0.0, 1.0 - Math.abs(dist - waveRadius) / 1.15);
                float boost = (float) (band * fade * 0.85);
                if (boost > b[idx]) {
                    b[idx] = Math.min(1.0f, boost);
                    if (a[idx] == Accent.NEUTRAL) {
                        a[idx] = rippleAccent;
                    }
                }
            }
        }
        return new Frame(b, a);
    }

    private static void setPixel(float[] b, Accent[] a, int x, int y, float val, Accent accent) {
        if (!isInMask(x, y)) {
            return;
        }
        int idx = y * GRID_SIZE + x;
        float clamped = Math.max(0.0f, Math.min(1.0f, val));
        if (clamped >= b[idx]) {
            b[idx] = clamped;
            a[idx] = accent;
        }
    }

    private static void renderDisarmed(float[] b, Accent[] a, double t) {
        // Calm dormant horizon line + quiet center ring (never any crimson LED).
        float breath = (float) (0.28 + 0.14 * Math.sin(t * 1.4));
        for (int x = 3; x <= 9; x++) {
            float dist = Math.abs(x - CENTER);
            float level = (float) Math.max(0.08, breath * (1.0 - dist / 5.5));
            setPixel(b, a, x, CENTER, level, Accent.NEUTRAL);
        }
        setPixel(b, a, CENTER, CENTER - 1, breath * 0.45f, Accent.NEUTRAL);
        setPixel(b, a, CENTER, CENTER + 1, breath * 0.45f, Accent.NEUTRAL);
    }

    private static void renderArmedIdle(float[] b, Accent[] a, double t) {
        // Warm amber desk-level crosshair + rotating perimeter radar sweep.
        float corePulse = (float) (0.72 + 0.22 * Math.sin(t * 2.2));
        setPixel(b, a, CENTER, CENTER, corePulse, Accent.AMBER);
        for (int d = 1; d <= 2; d++) {
            setPixel(b, a, CENTER - d, CENTER, 0.36f, Accent.NEUTRAL);
            setPixel(b, a, CENTER + d, CENTER, 0.36f, Accent.NEUTRAL);
            setPixel(b, a, CENTER, CENTER - d, 0.28f, Accent.NEUTRAL);
            setPixel(b, a, CENTER, CENTER + d, 0.28f, Accent.NEUTRAL);
        }
        double sweepAngle = (t * 1.25) % (Math.PI * 2.0);
        for (int y = 0; y < GRID_SIZE; y++) {
            for (int x = 0; x < GRID_SIZE; x++) {
                if (!isInMask(x, y)) {
                    continue;
                }
                double dx = x - CENTER;
                double dy = y - CENTER;
                double dist = Math.hypot(dx, dy);
                if (dist >= 4.7 && dist <= 6.1) {
                    double angle = Math.atan2(dy, dx);
                    double diff = Math.abs(Math.atan2(Math.sin(angle - sweepAngle),
                            Math.cos(angle - sweepAngle)));
                    if (diff < 0.75) {
                        float glow = (float) ((1.0 - diff / 0.75) * 0.65);
                        setPixel(b, a, x, y, glow, Accent.AMBER);
                    } else {
                        setPixel(b, a, x, y, 0.11f, Accent.NEUTRAL);
                    }
                }
            }
        }
    }

    private static void renderRecording(float[] b, Accent[] a, double t) {
        // Nothing Phone (4a) signature red square LED core (centered 3x3 crimson cluster)
        // surrounded by concentric living acoustic wave rings.
        float corePulse = (float) (0.85 + 0.15 * Math.sin(t * 4.2));
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                float level = (dx == 0 && dy == 0) ? 1.0f : corePulse * 0.88f;
                setPixel(b, a, CENTER + dx, CENTER + dy, level, Accent.CRIMSON);
            }
        }
        double waveA = 2.6 + ((t * 3.1) % 3.8);
        double waveB = 2.6 + (((t * 3.1) + 1.9) % 3.8);
        for (int y = 0; y < GRID_SIZE; y++) {
            for (int x = 0; x < GRID_SIZE; x++) {
                if (!isInMask(x, y)) {
                    continue;
                }
                double dist = Math.hypot(x - CENTER, y - CENTER);
                if (dist < 2.1) {
                    continue;
                }
                double bandA = Math.max(0.0, 1.0 - Math.abs(dist - waveA) / 0.85);
                double bandB = Math.max(0.0, 1.0 - Math.abs(dist - waveB) / 0.85);
                float fadeA = (float) Math.max(0.0, 1.0 - (waveA - 2.6) / 3.8);
                float fadeB = (float) Math.max(0.0, 1.0 - (waveB - 2.6) / 3.8);
                float amp = Math.max((float) bandA * fadeA * 0.85f, (float) bandB * fadeB * 0.72f);
                if (amp > 0.05f) {
                    setPixel(b, a, x, y, amp, amp > 0.45f ? Accent.CRIMSON : Accent.NEUTRAL);
                }
            }
        }
    }

    private static void renderSuspended(float[] b, Accent[] a, double t) {
        // Dual amber pause bars with gentle vertical breathing shimmer.
        float pulse = (float) (0.58 + 0.34 * (0.5 + 0.5 * Math.sin(t * 2.8)));
        for (int y = CENTER - 3; y <= CENTER + 3; y++) {
            float rowFalloff = 1.0f - Math.abs(y - CENTER) * 0.08f;
            float val = pulse * rowFalloff;
            setPixel(b, a, CENTER - 2, y, val, Accent.AMBER);
            setPixel(b, a, CENTER - 1, y, val * 0.9f, Accent.AMBER);
            setPixel(b, a, CENTER + 1, y, val * 0.9f, Accent.AMBER);
            setPixel(b, a, CENTER + 2, y, val, Accent.AMBER);
        }
    }
}
