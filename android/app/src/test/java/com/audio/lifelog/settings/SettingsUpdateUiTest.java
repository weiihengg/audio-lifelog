package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.widget.Button;
import android.widget.CompoundButton;

import com.audio.lifelog.R;
import com.audio.lifelog.updates.FakeReleaseFeed;
import com.audio.lifelog.updates.LaunchUpdateCheck;
import com.audio.lifelog.updates.ReleaseFixtures;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowAlertDialog;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, NOT device evidence. Real widgets in the real
 * SettingsActivity are driven through public widget APIs; the stored record is read through
 * SettingsRepository and the visible result through the latest AlertDialog. The update check is
 * fed controlled responses at the HTTP seam — no live GitHub request. Robolectric does not
 * rasterize pixels or show OS dialogs.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class SettingsUpdateUiTest {
    private SettingsRepository repository;

    @Before
    public void setUp() {
        repository = new SharedPreferencesSettingsRepository(RuntimeEnvironment.getApplication());
    }

    @After
    public void tearDown() {
        System.setProperty(LaunchUpdateCheck.PROPERTY_DISABLE, "true");
        LaunchUpdateCheck.resetForTests();
    }

    @Test
    public void launchToggle_isOnByDefaultAndPersistsAcrossAScreenRestart() {
        SettingsActivity first =
                Robolectric.buildActivity(SettingsActivity.class).create().get();
        CompoundButton toggle = first.findViewById(R.id.auto_update_toggle);
        assertNotNull("the setting is visible on the settings screen", toggle);
        assertTrue(toggle.isChecked());
        assertTrue(repository.load().autoCheckUpdatesOnLaunch());

        toggle.setChecked(false);
        assertFalse(repository.load().autoCheckUpdatesOnLaunch());

        SettingsActivity second =
                Robolectric.buildActivity(SettingsActivity.class).create().get();
        assertFalse("the off choice survives a fresh screen",
                ((CompoundButton) second.findViewById(R.id.auto_update_toggle)).isChecked());
    }

    @Test
    public void checkForUpdatesButton_existsWithTheTicketLabel() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        Button button = activity.findViewById(R.id.check_updates_button);
        assertNotNull(button);
        assertEquals("Check for Updates", button.getText().toString());
    }

    @Test
    public void checkForUpdatesButton_reportsTheControlledResultPlainly() {
        byte[] apk = ReleaseFixtures.apk();
        FakeReleaseFeed feed = new FakeReleaseFeed()
                .releaseJson(ReleaseFixtures.releaseJson())
                .manifestJson(ReleaseFixtures.manifest(999,
                        ReleaseFixtures.sha256(apk), "lifelog-release.apk"))
                .apk(apk);
        System.clearProperty(LaunchUpdateCheck.PROPERTY_DISABLE);
        LaunchUpdateCheck.setFeedFactoryForTests(context -> feed);
        LaunchUpdateCheck.setBackgroundExecutorForTests(Runnable::run);

        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        ((Button) activity.findViewById(R.id.check_updates_button)).performClick();
        // The production runner delivers the message on the main executor; Robolectric needs the
        // main looper drained explicitly before the dialog is observable.
        shadowOf(android.os.Looper.getMainLooper()).idle();

        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull("the manual button reports a result on screen", dialog);
        CharSequence message = shadowOf(dialog).getMessage();
        assertNotNull(message);
        assertTrue("the message reports the verified newer build",
                message.toString().toLowerCase().contains("verified"));
        assertTrue("the message names the published version code",
                message.toString().contains("999"));
        org.robolectric.shadows.ShadowActivity.PermissionsRequest permissions =
                shadowOf(activity).getLastRequestedPermission();
        assertFalse("the check path never requests REQUEST_INSTALL_PACKAGES; it is hard-gated to "
                + "the moment of an accepted install",
                permissions != null && java.util.Arrays.asList(permissions.requestedPermissions)
                        .contains(Manifest.permission.REQUEST_INSTALL_PACKAGES));
    }

    @Test
    public void updateChannelSelector_defaultsToStable_persistsBeta_andChecksBetaFeedArray() {
        SettingsActivity first =
                Robolectric.buildActivity(SettingsActivity.class).create().get();
        android.widget.RadioGroup group = first.findViewById(R.id.update_channel_group);
        assertNotNull("update channel selector must be visible in settings", group);
        assertEquals(R.id.update_channel_stable_radio, group.getCheckedRadioButtonId());
        assertEquals(UpdateChannel.STABLE, repository.load().updateChannel());

        group.check(R.id.update_channel_beta_radio);
        assertEquals(UpdateChannel.BETA, repository.load().updateChannel());

        SettingsActivity second =
                Robolectric.buildActivity(SettingsActivity.class).create().get();
        android.widget.RadioGroup reloadedGroup = second.findViewById(R.id.update_channel_group);
        assertEquals(R.id.update_channel_beta_radio, reloadedGroup.getCheckedRadioButtonId());

        byte[] apk = ReleaseFixtures.apk();
        String arrayJson = "[{\"tag_name\":\"v0.0.99-beta.1\",\"draft\":false,\"prerelease\":true,\"assets\":["
                + "{\"name\":\"version.json\",\"browser_download_url\":\"https://example.invalid/version.json\"},"
                + "{\"name\":\"lifelog-release.apk\",\"browser_download_url\":\"https://example.invalid/lifelog-release.apk\"}"
                + "]}]";
        FakeReleaseFeed feed = new FakeReleaseFeed()
                .releaseJson(arrayJson)
                .manifestJson(ReleaseFixtures.manifest(999,
                        ReleaseFixtures.sha256(apk), "lifelog-release.apk"))
                .apk(apk);
        System.clearProperty(LaunchUpdateCheck.PROPERTY_DISABLE);
        LaunchUpdateCheck.setFeedFactoryForTests(context -> feed);
        LaunchUpdateCheck.setBackgroundExecutorForTests(Runnable::run);

        ((Button) second.findViewById(R.id.check_updates_button)).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();

        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        assertTrue(shadowOf(dialog).getMessage().toString().contains("999"));
    }
}
