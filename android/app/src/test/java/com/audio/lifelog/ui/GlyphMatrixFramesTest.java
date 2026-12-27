package com.audio.lifelog.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.State;

import org.junit.Test;

public class GlyphMatrixFramesTest {
    @Test
    public void circularMaskContainsExactly137MiniLeds() {
        assertEquals(137, GlyphMatrixFrames.totalLedCount());
        assertFalse(GlyphMatrixFrames.isInMask(0, 0));
        assertTrue(GlyphMatrixFrames.isInMask(GlyphMatrixFrames.CENTER, GlyphMatrixFrames.CENTER));
    }

    @Test
    public void disarmedStateNeverLightsAnyCrimsonLed() {
        for (double t = 0.0; t <= 4.0; t += 0.5) {
            GlyphMatrixFrames.Frame frame = GlyphMatrixFrames.render(State.DISARMED, t);
            assertFalse("DISARMED must never show crimson", frame.hasCrimsonLed());
            assertTrue(frame.activeLedCount() > 0);
        }
    }

    @Test
    public void recordingStateShowsSignatureCrimsonSquareLed() {
        GlyphMatrixFrames.Frame frame = GlyphMatrixFrames.render(State.RECORDING, 0.25);
        assertTrue(frame.hasCrimsonLed());
        assertEquals(GlyphMatrixFrames.Accent.CRIMSON,
                frame.accentAt(GlyphMatrixFrames.CENTER, GlyphMatrixFrames.CENTER));
        assertEquals(1.0f,
                frame.brightnessAt(GlyphMatrixFrames.CENTER, GlyphMatrixFrames.CENTER), 0.001f);
    }

    @Test
    public void suspendedAndIdleProduceDistinctAmberGlyphs() {
        GlyphMatrixFrames.Frame idle = GlyphMatrixFrames.render(State.IDLE, 0.4);
        GlyphMatrixFrames.Frame suspended = GlyphMatrixFrames.render(State.SUSPENDED, 0.4);
        assertFalse(idle.hasCrimsonLed());
        assertFalse(suspended.hasCrimsonLed());
        assertEquals(GlyphMatrixFrames.Accent.AMBER,
                idle.accentAt(GlyphMatrixFrames.CENTER, GlyphMatrixFrames.CENTER));
        assertTrue(suspended.brightnessAt(GlyphMatrixFrames.CENTER - 2, GlyphMatrixFrames.CENTER) > 0.4f);
    }

    @Test
    public void touchRippleExpandsWithoutBreakingDisarmedPrivacyInvariant() {
        GlyphMatrixFrames.Frame base = GlyphMatrixFrames.render(State.DISARMED, 0.0);
        GlyphMatrixFrames.Frame rippled =
                GlyphMatrixFrames.withRipple(base, 0.35, GlyphMatrixFrames.Accent.NEUTRAL);
        assertFalse(rippled.hasCrimsonLed());
        assertTrue(rippled.activeLedCount() > base.activeLedCount());
    }
}
