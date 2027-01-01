package com.audio.lifelog.glyph;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.integration.LifelogStatusSnapshot;
import com.audio.lifelog.settings.DeskTriggerMode;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class GlyphMatrixRendererTest {
    @Test
    public void supportsPhone4aPro137LedAndPhone3Matrices() {
        assertEquals(137, GlyphMatrixRenderer.activeMaskCount(GlyphMatrixRenderer.SIZE_PHONE_4A_PRO));
        assertEquals(489, GlyphMatrixRenderer.activeMaskCount(GlyphMatrixRenderer.SIZE_PHONE_3));
        assertEquals(36, GlyphMatrixRenderer.outerRingCoordinates(GlyphMatrixRenderer.SIZE_PHONE_4A_PRO).length);
        assertEquals(68, GlyphMatrixRenderer.outerRingCoordinates(GlyphMatrixRenderer.SIZE_PHONE_3).length);
    }

    @Test
    public void disarmedFrameIsStrictlyAllZerosForPrivacyAndZeroPower() {
        int[] f13 = GlyphMatrixRenderer.renderPwmFrame(
                State.DISARMED, GlyphMatrixRenderer.SIZE_PHONE_4A_PRO, 1.2, false, 100);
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
    public void recordingLightsOnlyOuterRimSnakeTrailAndAdvancesEveryThreeSeconds() {
        int size = GlyphMatrixRenderer.SIZE_PHONE_4A_PRO;
        int[][] ring = GlyphMatrixRenderer.outerRingCoordinates(size);
        Set<Integer> rimIndices = new HashSet<>();
        for (int[] pt : ring) {
            rimIndices.add(pt[1] * size + pt[0]);
        }

        int[] t0 = GlyphMatrixRenderer.renderPwmFrame(State.RECORDING, size, 0.0, false, 20);
        int[] t3 = GlyphMatrixRenderer.renderPwmFrame(State.RECORDING, size, 3.0, false, 20);

        int lit0 = 0;
        for (int i = 0; i < t0.length; i++) {
            if (t0[i] > 0) {
                assertTrue("Interior LED lit during outer-rim snake at index " + i, rimIndices.contains(i));
                lit0++;
            }
        }
        assertEquals(GlyphMatrixRenderer.SNAKE_TRAIL_LENGTH, lit0);

        // Head must advance clockwise by 1 rim dot after 3.0 seconds.
        int head0 = ring[0][1] * size + ring[0][0];
        int head1 = ring[1][1] * size + ring[1][0];
        assertTrue("Expected head at index 0 at t=0", t0[head0] > t0[head1]);
        assertTrue("Expected head to advance to index 1 at t=3s", t3[head1] > t3[head0]);
    }

    @Test
    public void waterDropRippleExpandsContractsAndTerminatesCleanly() {
        int size = GlyphMatrixRenderer.SIZE_PHONE_4A_PRO;
        int[] startBoundary = GlyphMatrixRenderer.renderWaterDropRipple(size, 0.0, true, false, 50);
        int[] endBoundary = GlyphMatrixRenderer.renderWaterDropRipple(size, 1.0, false, false, 50);
        assertEquals(0, sum(startBoundary));
        assertEquals(0, sum(endBoundary));

        int[] outwardEarly = GlyphMatrixRenderer.renderWaterDropRipple(size, 0.25, true, false, 50);
        int[] outwardLate = GlyphMatrixRenderer.renderWaterDropRipple(size, 0.75, true, false, 50);
        assertTrue(sum(outwardEarly) > 0 && sum(outwardLate) > 0);
        assertTrue("Outward ripple should grow in radius", avgRadius(outwardLate, size) > avgRadius(outwardEarly, size));

        int[] inwardEarly = GlyphMatrixRenderer.renderWaterDropRipple(size, 0.25, false, false, 50);
        int[] inwardLate = GlyphMatrixRenderer.renderWaterDropRipple(size, 0.75, false, false, 50);
        assertTrue("Inward ripple should contract in radius", avgRadius(inwardLate, size) < avgRadius(inwardEarly, size));
    }

    @Test
    public void brightnessSliderAndAodScalePwmMonotonically() {
        int size = GlyphMatrixRenderer.SIZE_PHONE_4A_PRO;
        int[] dim = GlyphMatrixRenderer.renderPwmFrame(State.RECORDING, size, 1.0, false, 5);
        int[] bright = GlyphMatrixRenderer.renderPwmFrame(State.RECORDING, size, 1.0, false, 80);
        int[] aod = GlyphMatrixRenderer.renderPwmFrame(State.RECORDING, size, 1.0, true, 80);

        assertTrue(max(dim) > 0 && max(dim) < max(bright));
        assertTrue(max(aod) > 0 && max(aod) <= GlyphMatrixRenderer.MAX_PWM_AOD);
        assertTrue(max(aod) < max(bright));
        assertEquals(1, GlyphMatrixRenderer.clampBrightnessPercent(0));
        assertEquals(100, GlyphMatrixRenderer.clampBrightnessPercent(200));

        // 1% minimum brightness stays visible (> 0) and capped at the 1% ceiling.
        int[] minFloor = GlyphMatrixRenderer.renderPwmFrame(State.RECORDING, size, 1.0, false, 1);
        int minCeiling = GlyphMatrixRenderer.resolveBrightnessCeiling(false, 1);
        assertTrue(max(minFloor) > 0 && max(minFloor) <= minCeiling);

        // Privacy invariant: DISARMED remains strictly all-zero even at 100% brightness.
        int[] disarmedMax = GlyphMatrixRenderer.renderPwmFrame(State.DISARMED, size, 1.0, false, 100);
        assertEquals(0, sum(disarmedMax));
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
    public void toyControllerEmitsRipplesDeduplicatesFramesAndSupportsClearDisplay() {
        List<int[]> frames = new ArrayList<>();
        List<String> actions = new ArrayList<>();
        int[] clearCount = {0};
        int[] closeCount = {0};
        GlyphHardwareSink fakeSink = new GlyphHardwareSink() {
            @Override public boolean isSupported() { return true; }
            @Override public int matrixSize() { return GlyphMatrixRenderer.SIZE_PHONE_4A_PRO; }
            @Override public void showFrame(int[] pwmFrame, int size) { frames.add(pwmFrame); }
            @Override public void clear() { clearCount[0]++; }
            @Override public void close() { closeCount[0]++; }
        };
        LifelogGlyphToyController controller = new LifelogGlyphToyController(
                fakeSink,
                new LifelogGlyphToyController.ArmDisarmPort() {
                    @Override public void arm() { actions.add("arm"); }
                    @Override public void disarm() { actions.add("disarm"); }
                });

        // Disarmed snapshots deduplicate identical all-zero frames.
        controller.onSnapshot(LifelogStatusSnapshot.disarmed(DeskTriggerMode.FACE_DOWN_ONLY), 0.0);
        controller.onSnapshot(LifelogStatusSnapshot.disarmed(DeskTriggerMode.FACE_DOWN_ONLY), 1.0);
        assertEquals(1, frames.size());

        // Long press arms via port.
        controller.onGlyphEvent(LifelogGlyphToyController.EVENT_CHANGE, 0.0);
        assertEquals(List.of("arm"), actions);

        // Entering RECORDING signals an outward water-drop transition.
        LifelogGlyphToyController.TransitionKind startKind = controller.onSnapshot(
                new LifelogStatusSnapshot(
                        State.RECORDING, DeskTriggerMode.FACE_DOWN_ONLY, false, true, false, false,
                        "Face down", true, true, 3.0, 3.0), 0.2);
        assertEquals(LifelogGlyphToyController.TransitionKind.WATER_DROP_START, startKind);
        controller.onTransitionFrame(0.5, true);
        controller.onTick(0.2);
        controller.onGlyphEvent(LifelogGlyphToyController.EVENT_AOD, 0.3);
        assertTrue(controller.isAodMode());

        // Leaving RECORDING signals an inward water-drop stop transition.
        LifelogGlyphToyController.TransitionKind stopKind = controller.onSnapshot(
                LifelogStatusSnapshot.disarmed(DeskTriggerMode.FACE_DOWN_ONLY), 0.4);
        assertEquals(LifelogGlyphToyController.TransitionKind.WATER_DROP_STOP, stopKind);

        // clearDisplay() clears without permanently closing the sink.
        controller.clearDisplay();
        assertEquals(1, clearCount[0]);
        assertEquals(0, closeCount[0]);
        assertFalse(frames.isEmpty());
    }

    private static int sum(int[] frame) {
        int s = 0;
        for (int v : frame) {
            s += v;
        }
        return s;
    }

    private static int max(int[] frame) {
        int m = 0;
        for (int v : frame) {
            m = Math.max(m, v);
        }
        return m;
    }

    private static double avgRadius(int[] frame, int size) {
        double center = (size - 1) / 2.0;
        double weighted = 0.0;
        double total = 0.0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int v = frame[y * size + x];
                if (v > 0) {
                    weighted += v * Math.hypot(x - center, y - center);
                    total += v;
                }
            }
        }
        return total == 0.0 ? 0.0 : weighted / total;
    }
}
