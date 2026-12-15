package com.audio.lifelog.ui;

import com.audio.lifelog.R;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowActivity;

/**
 * Observes the real battery-exemption AlertDialog on the JVM (no device). Answers the QA gap
 * for the first-run prompt: it is shown, "Later" defers it, "Allow" consumes it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class OnboardingDialogTest {
    private static final String KEY_BATTERY_PROMPT_SHOWN = "battery_prompt_shown";

    private Application app;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(
                Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS);
        PowerManager powerManager = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        shadowOf(powerManager).setIgnoringBatteryOptimizations(app.getPackageName(), false);
    }

    private SharedPreferences onboardingPrefs() {
        return app.getSharedPreferences("onboarding", Context.MODE_PRIVATE);
    }

    private AlertDialog launchAndGetDialog() {
        Activity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull("first-run onboarding must show a dialog", dialog);
        assertTrue(dialog.isShowing());
        assertEquals(app.getString(R.string.battery_title), shadowOf(dialog).getTitle());
        return dialog;
    }

    private void click(AlertDialog dialog, int which) {
        dialog.getButton(which).performClick();
        // SharedPreferences.apply() and Dialog.dismiss() queue work on the main looper.
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void freshInstall_showsBatteryOptimizationDialog() {
        launchAndGetDialog();
    }

    @Test
    public void laterButton_defersPrompt_soNextLaunchShowsItAgain() {
        AlertDialog first = launchAndGetDialog();

        click(first, AlertDialog.BUTTON_NEGATIVE);

        assertFalse(first.isShowing());
        assertFalse("Later must not consume the one-time prompt",
                onboardingPrefs().getBoolean(KEY_BATTERY_PROMPT_SHOWN, false));
        AlertDialog second = launchAndGetDialog();
        assertNotSame(first, second);
    }

    @Test
    public void backDismissal_defersPrompt_soNextLaunchShowsItAgain() {
        AlertDialog first = launchAndGetDialog();

        first.cancel();
        shadowOf(Looper.getMainLooper()).idle();

        assertFalse(onboardingPrefs().getBoolean(KEY_BATTERY_PROMPT_SHOWN, false));
        AlertDialog second = launchAndGetDialog();
        assertNotSame(first, second);
    }

    @Test
    public void allowButton_acceptsPrompt_andNextLaunchDoesNotShowIt() {
        AlertDialog first = launchAndGetDialog();

        click(first, AlertDialog.BUTTON_POSITIVE);

        assertTrue("Allow must consume the one-time prompt",
                onboardingPrefs().getBoolean(KEY_BATTERY_PROMPT_SHOWN, false));
        Robolectric.buildActivity(MainActivity.class).setup();
        AlertDialog latest = ShadowAlertDialog.getLatestAlertDialog();
        assertTrue("accepted prompt must not reappear", latest == null || !latest.isShowing());
    }

    @Test
    public void alreadyExemptDevice_doesNotConsumeTheOneTimePrompt() {
        PowerManager powerManager = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        shadowOf(powerManager).setIgnoringBatteryOptimizations(app.getPackageName(), true);

        Robolectric.buildActivity(MainActivity.class).setup();

        AlertDialog latest = ShadowAlertDialog.getLatestAlertDialog();
        assertTrue("an already-exempt device must not be prompted",
                latest == null || !latest.isShowing());
        assertFalse("consume only a prompt that was actually shown",
                onboardingPrefs().getBoolean(KEY_BATTERY_PROMPT_SHOWN, false));
    }

    @Test
    public void declinesInSettings_onResult_reOffersPromptOnNextLaunch() {
        Activity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        AlertDialog first = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(first);

        click(first, AlertDialog.BUTTON_POSITIVE);
        assertTrue(onboardingPrefs().getBoolean(KEY_BATTERY_PROMPT_SHOWN, false));

        // Observe the Settings launch through the shadow, then drive the real result callback
        // with the exemption still not granted (user backed out / declined in Settings).
        ShadowActivity.IntentForResult settings =
                shadowOf(activity).getNextStartedActivityForResult();
        assertNotNull("Allow must launch the exemption Settings screen", settings);
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                settings.intent.getAction());
        shadowOf(activity).receiveResult(settings.intent, Activity.RESULT_CANCELED, null);
        shadowOf(Looper.getMainLooper()).idle();

        assertFalse("a declined exemption must make the prompt available again",
                onboardingPrefs().getBoolean(KEY_BATTERY_PROMPT_SHOWN, false));
        launchAndGetDialog();
    }
}
