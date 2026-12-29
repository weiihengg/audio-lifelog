package com.audio.lifelog.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.pm.PackageInfo;
import android.widget.TextView;

import com.audio.lifelog.R;
import com.audio.lifelog.settings.SettingsActivity;
import com.google.android.material.materialswitch.MaterialSwitch;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/**
 * Verifies the redesigned White & Black Settings screen: 4 categorized MaterialCardView groups,
 * MaterialSwitch toggles, segmented pill selectors, and preserved View IDs.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class SettingsRedesignTest {

    @Test
    public void settings_displaysFourCategorizedCardsAndMaterialSwitches() {
        SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();

        assertNotNull(activity.findViewById(R.id.card_detection_posture));
        assertNotNull(activity.findViewById(R.id.card_location_wifi));
        assertNotNull(activity.findViewById(R.id.card_sync_storage));
        assertNotNull(activity.findViewById(R.id.card_about_updates));

        assertTrue(activity.findViewById(R.id.wifi_filter_toggle) instanceof MaterialSwitch);
        assertTrue(activity.findViewById(R.id.wifi_auto_arm_toggle) instanceof MaterialSwitch);
        assertTrue(activity.findViewById(R.id.transit_inhibit_toggle) instanceof MaterialSwitch);
        assertTrue(activity.findViewById(R.id.nightly_sync_toggle) instanceof MaterialSwitch);
        assertTrue(activity.findViewById(R.id.workstation_auto_toggle) instanceof MaterialSwitch);
        assertTrue(activity.findViewById(R.id.auto_update_toggle) instanceof MaterialSwitch);
    }

    @Test
    public void settings_displaysInstalledAppVersionAndBuildCode() throws Exception {
        SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        PackageInfo info = activity.getPackageManager()
                .getPackageInfo(activity.getPackageName(), 0);
        String expected = "Version " + info.versionName + " (Build " + info.getLongVersionCode() + ")";

        TextView versionView = activity.findViewById(R.id.settings_app_version);
        assertNotNull(versionView);
        assertEquals(expected, versionView.getText().toString());
        assertEquals("tnum", versionView.getFontFeatureSettings());
    }
}
