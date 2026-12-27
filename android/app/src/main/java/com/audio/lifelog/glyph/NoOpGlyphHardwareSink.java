package com.audio.lifelog.glyph;

/** Zero-cost safe fallback on non-Nothing phones, emulators, and JVM/Robolectric tests. */
public final class NoOpGlyphHardwareSink implements GlyphHardwareSink {
    public static final NoOpGlyphHardwareSink INSTANCE = new NoOpGlyphHardwareSink();

    private NoOpGlyphHardwareSink() {
    }

    @Override
    public boolean isSupported() {
        return false;
    }

    @Override
    public int matrixSize() {
        return GlyphMatrixRenderer.SIZE_PHONE_4A_PRO;
    }

    @Override
    public void showFrame(int[] pwmFrame, int size) {
        // Intentional no-op on non-Nothing hardware.
    }

    @Override
    public void clear() {
        // Intentional no-op on non-Nothing hardware.
    }

    @Override
    public void close() {
        // Intentional no-op on non-Nothing hardware.
    }
}
