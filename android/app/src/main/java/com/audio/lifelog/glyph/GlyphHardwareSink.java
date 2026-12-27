package com.audio.lifelog.glyph;

/**
 * Narrow hardware boundary for physical Nothing Phone Glyph Matrix LEDs.
 * Keeps {@code com.nothing.ketchum.*} isolated from domain logic, CI, and non-Nothing devices.
 */
public interface GlyphHardwareSink extends AutoCloseable {
    boolean isSupported();

    int matrixSize();

    void showFrame(int[] pwmFrame, int size);

    void clear();

    @Override
    void close();
}
