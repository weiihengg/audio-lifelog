package com.audio.lifelog.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;

import com.audio.lifelog.ui.MainActivity;
import com.audio.lifelog.R;
import com.audio.lifelog.dashboard.AuditDashboardActivity;
import com.audio.lifelog.eventlog.EventLogActivity;
import com.audio.lifelog.settings.SettingsActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.shape.MaterialShapeDrawable;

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

        assertEquals(Color.parseColor("#1D1D1F"),
                resolveColor(app, com.google.android.material.R.attr.colorPrimary));
        assertEquals(Color.parseColor("#FFFFFF"),
                resolveColor(app, com.google.android.material.R.attr.colorOnPrimary));
        assertEquals(Color.parseColor("#FFFFFF"),
                resolveColor(app, com.google.android.material.R.attr.colorSurface));
        assertEquals(Color.parseColor("#F5F5F7"),
                resolveColor(app, com.google.android.material.R.attr.colorSurfaceVariant));
        assertEquals(Color.parseColor("#E5E5EA"),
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
    public void applicationTheme_mapsMaterial3ContainerTokensToMonochrome() {
        Context app = RuntimeEnvironment.getApplication();
        app.setTheme(R.style.Theme_Lifelog);

        assertEquals(Color.parseColor("#FFFFFF"),
                resolveColor(app, com.google.android.material.R.attr.colorSurfaceContainerHigh));
        assertEquals(Color.parseColor("#FFFFFF"),
                resolveColor(app, com.google.android.material.R.attr.colorSurfaceContainer));
        assertEquals(Color.parseColor("#FFFFFF"),
                resolveColor(app, com.google.android.material.R.attr.colorSurfaceContainerHighest));
        assertEquals(Color.parseColor("#FFFFFF"),
                resolveColor(app, com.google.android.material.R.attr.colorSurfaceContainerLowest));
        assertEquals(Color.parseColor("#FFFFFF"),
                resolveColor(app, com.google.android.material.R.attr.colorSurfaceBright));

        TypedValue popupBackground = new TypedValue();
        assertTrue("Theme.Lifelog must override popupMenuBackground",
                app.getTheme().resolveAttribute(
                        com.google.android.material.R.attr.popupMenuBackground, popupBackground, true));
        assertEquals(R.drawable.bg_popup_surface, popupBackground.resourceId);
    }

    @Test
    public void materialAlertDialogBuilder_usesCanvasWhiteBackgroundNotMaterialLavender() {
        Context app = RuntimeEnvironment.getApplication();
        app.setTheme(R.style.Theme_Lifelog);
        Context themed = new ContextThemeWrapper(app, R.style.Theme_Lifelog);

        assertDialogBackground(themed, R.style.ThemeOverlay_Lifelog_Dialog);
        assertDialogBackground(themed, 0);
    }

    private static void assertDialogBackground(Context context, int themeResId) {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context, themeResId);
        Drawable background = builder.getBackground();
        assertTrue("MaterialAlertDialog must expose its MaterialShapeDrawable background",
                background instanceof MaterialShapeDrawable);
        ColorStateList fill = ((MaterialShapeDrawable) background).getFillColor();
        assertNotNull("MaterialAlertDialog background must have a fill color", fill);
        assertEquals(
                "Dialogs must use the app canvas white (#FFFFFF), never Material 3 lavender",
                Color.parseColor("#FFFFFF"),
                fill.getDefaultColor());
    }

    @Test
    public void lifelogDialogsBuilder_appliesCanvasFillAndHairlineOutline() {
        Context app = RuntimeEnvironment.getApplication();
        app.setTheme(R.style.Theme_Lifelog);
        Context themed = new ContextThemeWrapper(app, R.style.Theme_Lifelog);

        Drawable background = LifelogDialogs.builder(themed).getBackground();
        assertTrue("LifelogDialogs must return a MaterialShapeDrawable surface",
                background instanceof MaterialShapeDrawable);
        MaterialShapeDrawable shape = (MaterialShapeDrawable) background;
        assertEquals(Color.parseColor("#FFFFFF"), shape.getFillColor().getDefaultColor());
        assertNotNull("Dialogs must draw a hairline outline stroke", shape.getStrokeColor());
        assertEquals(Color.parseColor("#D1D5DB"), shape.getStrokeColor().getDefaultColor());
        assertEquals(themed.getResources().getDisplayMetrics().density, shape.getStrokeWidth(), 0.01f);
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
