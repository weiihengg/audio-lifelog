package com.audio.lifelog.haptics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.VibrationEffect;
import android.os.Vibrator;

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
 * Verifies UI micro-haptic touchpoints (click, tick, arm escalation, destructive warning).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class UiHapticFeedbackTest {

    @Test
    public void uiMicroHaptics_emitClickTickAndWarningEffects() {
        Vibrator vibrator = (Vibrator) RuntimeEnvironment.getApplication()
                .getSystemService(Context.VIBRATOR_SERVICE);
        List<VibrationEffect> effects = new ArrayList<>();
        UiHapticFeedback feedback = new UiHapticFeedback(vibrator, effects::add);

        feedback.performClick();
        feedback.performTick();
        feedback.performDestructiveWarning();
        feedback.performArmEscalation();

        assertEquals(4, effects.size());
        for (VibrationEffect effect : effects) {
            assertNotNull(effect);
        }
    }

    @Test
    public void armEscalationAndWarning_useLinearCompositionWhenSupported() {
        Vibrator vibrator = (Vibrator) RuntimeEnvironment.getApplication()
                .getSystemService(Context.VIBRATOR_SERVICE);
        ShadowVibrator shadow = shadowOf(vibrator);
        shadow.setSupportedPrimitives(Arrays.asList(
                VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                VibrationEffect.Composition.PRIMITIVE_CLICK));

        List<VibrationEffect> effects = new ArrayList<>();
        UiHapticFeedback feedback = new UiHapticFeedback(vibrator, effects::add);

        feedback.performArmEscalation();
        feedback.performDestructiveWarning();

        assertEquals(2, effects.size());
    }
}
