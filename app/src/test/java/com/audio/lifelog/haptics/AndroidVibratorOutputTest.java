package com.audio.lifelog.haptics;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Vibrator;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowVibrator;

/**
 * FRAMEWORK OBSERVATION — NOT on-device evidence. Robolectric's shadow records the pattern the
 * adapter hands to the Android Vibrator API; it does not drive a real motor. The pure-JVM fake
 * seam in {@link HapticCuePlayerTest} is what proves the cue-to-pattern mapping.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class AndroidVibratorOutputTest {

    @Test
    public void vibrate_handsTheExactPatternToTheFrameworkWithNoRepeat() {
        Vibrator vibrator = (Vibrator) RuntimeEnvironment.getApplication()
                .getSystemService(Context.VIBRATOR_SERVICE);
        ShadowVibrator shadow = shadowOf(vibrator);
        long[] pattern = {0, 120, 120, 120};

        new AndroidVibratorOutput(vibrator).vibrate(pattern);

        assertArrayEquals(pattern, shadow.getPattern());
        assertEquals("patterns must play once, never loop", -1, shadow.getRepeat());
    }
}
