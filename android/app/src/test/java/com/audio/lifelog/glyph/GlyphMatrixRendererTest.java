package com.audio.lifelog.glyph;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.integration.LifelogStatusSnapshot;
import com.audio.lifelog.settings.DeskTriggerMode;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class GlyphMatrixRendererTest {
    @Test
    public void supportsPhone4aPro137LedAndPhone3Matrices() {
        assertEquals(137, GlyphMatrixRenderer.activeMaskCount(GlyphMatrixRenderer.SIZE_PHONE_4A_PRO));
        assertEquals(489, GlyphMatrixRenderer.activeMaskCount(GlyphMatrixRenderer.SIZE_PHONE_3));
    }

    @Test
    public void disarmedFrameIsStrictlyAllZerosForPrivacyAndZeroPower() {
        int[] f13 = GlyphMatrixRenderer.renderPwmFrame(
                State.DISARMED, GlyphMatrixRenderer.SIZE_PHONE_4A_PRO, 1.2, false);
        for (int v : f13) {
            assertEquals(0, v);
        }
        float[] bars = GlyphMatrixRenderer.renderGlyphBar(
                LifelogStatusSnapshot.disarmed(DeskTriggerMode.FACE_DOWN_ONLY));
        assertEquals(6, bars.length);
        for (float b : bars) {
            assertEquals(0f, b, 0.0001f);
        }
    }

    @Test
    public void aodModeCapsBrightnessBelowDiscreetCeiling() {
        int[] normal = GlyphMatrixRenderer.renderPwmFrame(
                State.RECORDING, GlyphMatrixRenderer.SIZE_PHONE_4A_PRO, 0.5, false);
        int[] aod = GlyphMatrixRenderer.renderPwmFrame(
                State.RECORDING, GlyphMatrixRenderer.SIZE_PHONE_4A_PRO, 0.5, true);
        int maxNormal = 0;
        int maxAod = 0;
        for (int v : normal) maxNormal = Math.max(maxNormal, v);
        for (int v : aod) maxAod = Math.max(maxAod, v);
        assertTrue(maxNormal > 0 && maxNormal <= GlyphMatrixRenderer.MAX_PWM_DISCREET);
        assertTrue(maxAod > 0 && maxAod <= GlyphMatrixRenderer.MAX_PWM_AOD);
        assertTrue(maxAod < maxNormal);
    }

    @Test
    public void glyphBarLightsMicSegmentOnlyWhileRecording() {
        LifelogStatusSnapshot armed = new LifelogStatusSnapshot(
                State.IDLE, DeskTriggerMode.FACE_DOWN_ONLY, false, true, false, false,
                "Waiting", true, false, 1.5, 3.0);
        LifelogStatusSnapshot recording = new LifelogStatusSnapshot(
                State.RECORDING, DeskTriggerMode.FACE_DOWN_ONLY, false, true, false, false,
                "Face down", true, true, 3.0, 3.0);
        assertEquals(0f, GlyphMatrixRenderer.renderGlyphBar(armed)[5], 0.0001f);
        assertEquals(1f, GlyphMatrixRenderer.renderGlyphBar(recording)[5], 0.0001f);
    }

    @Test
    public void toyControllerRoutesRearButtonEventsThroughCommandPort() {
        List<int[]> frames = new ArrayList<>();
        List<String> actions = new ArrayList<>();
        GlyphHardwareSink fakeSink = new GlyphHardwareSink() {
            @Override public boolean isSupported() { return true; }
            @Override public int matrixSize() { return GlyphMatrixRenderer.SIZE_PHONE_4A_PRO; }
            @Override public void showFrame(int[] pwmFrame, int size) { frames.add(pwmFrame); }
            @Override public void clear() {}
            @Override public void close() {}
        };
        LifelogGlyphToyController controller = new LifelogGlyphToyController(
                fakeSink,
                new LifelogGlyphToyController.ArmDisarmPort() {
                    @Override public void arm() { actions.add("arm"); }
                    @Override public void disarm() { actions.add("disarm"); }
                });

        controller.onGlyphEvent(LifelogGlyphToyController.EVENT_CHANGE, 0.0);
        assertEquals(List.of("arm"), actions);

        controller.onSnapshot(new LifelogStatusSnapshot(
                State.RECORDING, DeskTriggerMode.FACE_DOWN_ONLY, false, true, false, false,
                "Face down", true, true, 3.0, 3.0), 0.2);
        controller.onGlyphEvent(LifelogGlyphToyController.EVENT_AOD, 0.3);
        assertTrue(controller.isAodMode());
        controller.onGlyphEvent(LifelogGlyphToyController.EVENT_CHANGE, 0.4);
        assertEquals(List.of("arm", "disarm"), actions);
        assertFalse(frames.isEmpty());
    }
}
