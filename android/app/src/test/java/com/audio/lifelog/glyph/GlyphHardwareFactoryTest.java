package com.audio.lifelog.glyph;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class GlyphHardwareFactoryTest {
    @Test
    public void createWithNullContextFallsBackToNoOpSink() {
        assertSame(NoOpGlyphHardwareSink.INSTANCE, GlyphHardwareFactory.create(null));
    }

    @Test
    public void resolveMatrixSizeMatchesKnownModelsAndDefaultsTo13x13() {
        assertEquals(
                GlyphMatrixRenderer.SIZE_PHONE_3,
                GlyphHardwareFactory.resolveMatrixSize("Nothing Phone (3)"));
        assertEquals(
                GlyphMatrixRenderer.SIZE_PHONE_3,
                GlyphHardwareFactory.resolveMatrixSize("A024"));
        assertEquals(
                GlyphMatrixRenderer.SIZE_PHONE_4A_PRO,
                GlyphHardwareFactory.resolveMatrixSize("Nothing Phone (4a) Pro"));
        assertEquals(
                GlyphMatrixRenderer.SIZE_PHONE_4A_PRO,
                GlyphHardwareFactory.resolveMatrixSize(null));
    }
}
