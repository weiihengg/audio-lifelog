package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.widget.CompoundButton;
import android.widget.RadioGroup;

import com.audio.lifelog.service.LifelogForegroundService;
import com.audio.lifelog.R;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, NOT device evidence. Real widgets in the real
 * SettingsActivity are driven through public widget APIs; the stored record is read through
 * {@link SettingsRepository}. Robolectric neither rasterizes views nor renders OS dialogs.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class SettingsAdditionsActivityTest {
    private SettingsRepository repository;

    @Before
    public void setUp() {
        repository = new SharedPreferencesSettingsRepository(RuntimeEnvironment.getApplication());
    }

    @Test
    public void freshLaunch_chunkLengthShows30Minutes() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();

        assertEquals(R.id.chunk_30_radio,
                ((RadioGroup) activity.findViewById(R.id.chunk_group)).getCheckedRadioButtonId());
        assertEquals(ChunkDuration.DEFAULT, repository.load().chunkDuration());
    }

    @Test
    public void selectingEveryChunkChoice_survivesARestart() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        RadioGroup group = (RadioGroup) activity.findViewById(R.id.chunk_group);

        group.check(R.id.chunk_60_radio);
        assertEquals(60, repository.load().chunkDurationMinutes());
        group.check(R.id.chunk_off_radio);
        assertEquals(0, repository.load().chunkDurationMinutes());
        group.check(R.id.chunk_30_radio);
        assertEquals(30, repository.load().chunkDurationMinutes());

        group.check(R.id.chunk_60_radio);
        Activity afterRestart = Robolectric.buildActivity(SettingsActivity.class).create().get();
        assertEquals(R.id.chunk_60_radio, ((RadioGroup) afterRestart
                .findViewById(R.id.chunk_group)).getCheckedRadioButtonId());
        assertEquals(60, repository.load().chunkDurationMinutes());
    }

    @Test
    public void freshLaunch_autoArmIsOffAndInert_autoUpdateIsOn() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();

        CompoundButton autoArm = (CompoundButton) activity.findViewById(R.id.wifi_auto_arm_toggle);
        CompoundButton autoUpdate = (CompoundButton) activity.findViewById(R.id.auto_update_toggle);
        assertFalse(autoArm.isChecked());
        assertFalse("the whitelist filter is off, so rejoin arming cannot be offered",
                autoArm.isEnabled());
        assertTrue(autoUpdate.isChecked());
        assertFalse(repository.load().wifiAutoArmOnRejoin());
        assertTrue(repository.load().autoCheckUpdatesOnLaunch());
        assertNull("no new control may request a permission",
                shadowOf(activity).getLastRequestedPermission());
    }

    @Test
    public void autoUpdateToggle_persistsAcrossRestart_withoutRequestingAnything() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        ((CompoundButton) activity.findViewById(R.id.auto_update_toggle)).setChecked(false);

        assertFalse(repository.load().autoCheckUpdatesOnLaunch());
        Activity afterRestart = Robolectric.buildActivity(SettingsActivity.class).create().get();
        assertFalse(((CompoundButton) afterRestart.findViewById(R.id.auto_update_toggle)).isChecked());
        assertNull(shadowOf(afterRestart).getLastRequestedPermission());
    }

    @Test
    public void autoArm_isAvailableOnlyWithTheFilterOn_andSurvivesRestart() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
                Manifest.permission.ACCESS_FINE_LOCATION);
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        CompoundButton wifiFilter = (CompoundButton) activity.findViewById(R.id.wifi_filter_toggle);
        CompoundButton autoArm = (CompoundButton) activity.findViewById(R.id.wifi_auto_arm_toggle);

        wifiFilter.setChecked(true);
        assertTrue(autoArm.isEnabled());
        autoArm.setChecked(true);
        assertTrue(repository.load().wifiAutoArmEffective());

        Activity afterRestart = Robolectric.buildActivity(SettingsActivity.class).create().get();
        assertTrue(((CompoundButton) afterRestart.findViewById(R.id.wifi_auto_arm_toggle)).isChecked());
        ((CompoundButton) afterRestart.findViewById(R.id.wifi_filter_toggle)).setChecked(false);

        assertFalse("turning the filter off makes auto-arm inert",
                repository.load().wifiAutoArmOnRejoin());
        assertFalse(((CompoundButton) afterRestart.findViewById(R.id.wifi_auto_arm_toggle)).isEnabled());
        assertNull("auto-arm must never request a permission of its own",
                shadowOf(afterRestart).getLastRequestedPermission());
    }

    @Test
    public void toggleOnlySave_notifiesTheRunningService_withoutChangingTheFilter() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
                Manifest.permission.ACCESS_FINE_LOCATION);
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        ((CompoundButton) activity.findViewById(R.id.wifi_filter_toggle)).setChecked(true);
        int before = settingsChangedCount(activity);
        CompoundButton autoArm = (CompoundButton) activity.findViewById(R.id.wifi_auto_arm_toggle);

        autoArm.setChecked(true);

        assertTrue(repository.load().wifiAutoArmEffective());
        assertEquals("a toggle-only save must reach the live service",
                before + 1, settingsChangedCount(activity));
        assertNull("auto-arm itself requests nothing",
                shadowOf(activity).getLastRequestedPermission());
    }

    private int settingsChangedCount(Activity activity) {
        int count = 0;
        for (Intent started : shadowOf(activity).getAllStartedServices()) {
            if (LifelogForegroundService.ACTION_SETTINGS_CHANGED.equals(started.getAction())) {
                count++;
            }
        }
        return count;
    }

    @Test
    public void autoArm_checkboxIsInertWhileTheFilterIsOff() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        CompoundButton autoArm = (CompoundButton) activity.findViewById(R.id.wifi_auto_arm_toggle);

        autoArm.setChecked(true);

        assertFalse("a disabled feature cannot be stored as enabled",
                repository.load().wifiAutoArmOnRejoin());
        assertNull("a disabled feature cannot request a permission",
                shadowOf(activity).getLastRequestedPermission());
    }

    @Test
    public void newControls_doNotRequestAnyPermission() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();

        ((RadioGroup) activity.findViewById(R.id.chunk_group)).check(R.id.chunk_60_radio);
        ((CompoundButton) activity.findViewById(R.id.wifi_auto_arm_toggle)).setChecked(true);
        ((CompoundButton) activity.findViewById(R.id.auto_update_toggle)).setChecked(false);

        assertNull("no new control may request a permission",
                shadowOf(activity).getLastRequestedPermission());
    }
}
