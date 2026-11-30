package com.audio.lifelog.haptics;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.VibrationEffect;
import android.os.Vibrator;

import com.audio.lifelog.debounce.HapticCue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowVibrator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Verifies API 31+ linear actuator composition synthesis and graceful fallback when hardware
 * primitives are unsupported.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class LinearTactileEngineTest {

    @Test
    public void playTactileCue_usesLinearCompositionWhenPrimitivesSupported() {
        Vibrator vibrator = (Vibrator) RuntimeEnvironment.getApplication()
                .getSystemService(Context.VIBRATOR_SERVICE);
        ShadowVibrator shadow = shadowOf(vibrator);
        shadow.setSupportedPrimitives(Arrays.asList(
                VibrationEffect.Composition.PRIMITIVE_CLICK,
                VibrationEffect.Composition.PRIMITIVE_TICK,
                VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                VibrationEffect.Composition.PRIMITIVE_QUICK_FALL,
                VibrationEffect.Composition.PRIMITIVE_SLOW_RISE,
                VibrationEffect.Composition.PRIMITIVE_THUD));

        List<VibrationEffect> effects = new ArrayList<>();
        AndroidVibratorOutput output = new AndroidVibratorOutput(vibrator, effects::add);
        long[] fallback = {0, 120, 120, 120};
        output.playTactileCue(HapticCue.DOUBLE_PULSE, fallback);

        assertEquals(1, effects.size());
        assertNotNull(effects.get(0));
        assertNull("Linear composition should not fall back to legacy timing pattern",
                shadow.getPattern());
    }

    @Test
    public void playTactileCue_fallsBackToTimingPatternWhenPrimitivesUnsupported() {
        Vibrator vibrator = (Vibrator) RuntimeEnvironment.getApplication()
                .getSystemService(Context.VIBRATOR_SERVICE);
        ShadowVibrator shadow = shadowOf(vibrator);

        List<VibrationEffect> effects = new ArrayList<>();
        AndroidVibratorOutput output = new AndroidVibratorOutput(vibrator, effects::add);
        long[] fallback = {0, 600};
        output.playTactileCue(HapticCue.LONG_BUZZ, fallback);

        assertEquals("Unsupported primitives must not emit composed effects", 0, effects.size());
        assertArrayEquals(fallback, shadow.getPattern());
        assertEquals(-1, shadow.getRepeat());
    }

    @Test
    public void allPhysicalCues_andEscalatingActions_synthesizeCleanlyWithSupportedPrimitives() {
        Vibrator vibrator = (Vibrator) RuntimeEnvironment.getApplication()
                .getSystemService(Context.VIBRATOR_SERVICE);
        ShadowVibrator shadow = shadowOf(vibrator);
        shadow.setSupportedPrimitives(Arrays.asList(
                VibrationEffect.Composition.PRIMITIVE_CLICK,
                VibrationEffect.Composition.PRIMITIVE_TICK,
                VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                VibrationEffect.Composition.PRIMITIVE_QUICK_FALL,
                VibrationEffect.Composition.PRIMITIVE_SLOW_RISE,
                VibrationEffect.Composition.PRIMITIVE_THUD));

        List<VibrationEffect> effects = new ArrayList<>();
        AndroidVibratorOutput output = new AndroidVibratorOutput(vibrator, effects::add);
        for (HapticCue cue : HapticCue.values()) {
            output.playTactileCue(cue, new long[]{0, 120});
        }
        output.playArmEngaged();
        output.playSuspendDetent();

        assertEquals(HapticCue.values().length + 2, effects.size());
        assertNull(shadow.getPattern());
    }
}
