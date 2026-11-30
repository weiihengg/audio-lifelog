package com.audio.lifelog.ui;

import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;

import com.audio.lifelog.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/**
 * Verifies that the launcher icon resolves as an Android 13+ adaptive icon with a
 * non-null monochrome layer for Material You dynamic theming.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class AdaptiveIconTest {

    @Test
    public void launcherIcon_isAdaptiveWithMonochromeLayer() {
        Context app = RuntimeEnvironment.getApplication();
        assertNotEquals(0, app.getApplicationInfo().icon);

        Drawable drawable = app.getResources().getDrawable(R.mipmap.ic_launcher, app.getTheme());
        assertTrue("Expected AdaptiveIconDrawable", drawable instanceof AdaptiveIconDrawable);

        AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) drawable;
        assertNotNull(adaptive.getBackground());
        assertNotNull(adaptive.getForeground());
        assertNotNull("Expected <monochrome> layer for Android 13+ themed icons",
                adaptive.getMonochrome());
    }
}
