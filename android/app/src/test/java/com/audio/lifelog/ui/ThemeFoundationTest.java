package com.audio.lifelog.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.util.TypedValue;

import com.audio.lifelog.ui.MainActivity;
import com.audio.lifelog.R;
import com.audio.lifelog.dashboard.AuditDashboardActivity;
import com.audio.lifelog.eventlog.EventLogActivity;
import com.audio.lifelog.settings.SettingsActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/**
 * Verifies the Monochrome White & Black Material 3 theme tokens and clean inflation of all
 * core activities under {@code Theme.Lifelog}.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class ThemeFoundationTest {

    @Test
    public void applicationTheme_resolvesWhiteAndBlackMaterial3Tokens() {
        Context app = RuntimeEnvironment.getApplication();
        app.setTheme(R.style.Theme_Lifelog);

        assertEquals(Color.parseColor("#111827"),
                resolveColor(app, com.google.android.material.R.attr.colorPrimary));
        assertEquals(Color.parseColor("#FFFFFF"),
                resolveColor(app, com.google.android.material.R.attr.colorOnPrimary));
        assertEquals(Color.parseColor("#FFFFFF"),
                resolveColor(app, com.google.android.material.R.attr.colorSurface));
        assertEquals(Color.parseColor("#F9FAFB"),
                resolveColor(app, com.google.android.material.R.attr.colorSurfaceVariant));
        assertEquals(Color.parseColor("#E5E7EB"),
                resolveColor(app, com.google.android.material.R.attr.colorOutline));
        assertEquals(Color.parseColor("#C40014"),
                resolveColor(app, android.R.attr.colorError));

        TypedValue dialogTheme = new TypedValue();
        assertTrue("Theme.Lifelog must set materialAlertDialogTheme",
                app.getTheme().resolveAttribute(
                        com.google.android.material.R.attr.materialAlertDialogTheme, dialogTheme, true));
        assertEquals(R.style.ThemeOverlay_Lifelog_Dialog, dialogTheme.resourceId);

        TypedValue popupStyle = new TypedValue();
        assertTrue("Theme.Lifelog must set popupMenuStyle",
                app.getTheme().resolveAttribute(
                        androidx.appcompat.R.attr.popupMenuStyle, popupStyle, true));
        assertEquals(R.style.Widget_Lifelog_PopupMenu, popupStyle.resourceId);
    }

    @Test
    public void allCoreActivities_inflateCleanlyUnderLifelogTheme() {
        assertInflates(MainActivity.class);
        assertInflates(AuditDashboardActivity.class);
        assertInflates(SettingsActivity.class);
        assertInflates(EventLogActivity.class);
    }

    private static <T extends Activity> void assertInflates(Class<T> activityClass) {
        T activity = Robolectric.buildActivity(activityClass).create().get();
        assertNotNull(activity);
        assertNotNull(activity.findViewById(android.R.id.content));
    }

    private static int resolveColor(Context context, int attr) {
        TypedValue out = new TypedValue();
        assertTrue("Missing theme attribute: " + attr,
                context.getTheme().resolveAttribute(attr, out, true));
        return out.data;
    }
}
