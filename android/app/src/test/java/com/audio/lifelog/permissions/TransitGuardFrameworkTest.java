package com.audio.lifelog.permissions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Looper;
import android.widget.CompoundButton;

import com.audio.lifelog.service.LifelogForegroundService;
import com.audio.lifelog.R;
import com.audio.lifelog.debounce.ActivityEvent;
import com.audio.lifelog.debounce.ActivityEvent.Kind;
import com.audio.lifelog.debounce.MotionVariance;
import com.audio.lifelog.debounce.OrientationEvent;
import com.audio.lifelog.debounce.ProximityEvent;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SettingsActivity;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowAlertDialog;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, NOT device evidence. Drives the real
 * {@link SettingsActivity} checkbox, rationale dialog and permission callback through public
 * framework shadows, and the real service through its public dispatch/state seam. Robolectric
 * does not render the OS permission dialog and supplies no activity-recognition hardware: no
 * motion was detected by a device and no Google Play Services binary is loaded.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class TransitGuardFrameworkTest {
    private static final int REQUEST_TRANSIT_ACTIVITY = 7;

    private Application app;
    private SharedPreferencesSettingsRepository repository;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        // A fresh user has not granted motion access. The two microphone-service permissions
        // are granted so a denial of activity recognition cannot be confused with an arm block.
        shadowOf(app).denyPermissions(Manifest.permission.ACTIVITY_RECOGNITION);
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS);
        repository = new SharedPreferencesSettingsRepository(app);
    }

    @Test
    public void freshSettings_guardOff_neverRequestsActivityRecognition() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();

        assertNull("opening Settings must request nothing",
                shadowOf(activity).getLastRequestedPermission());
        assertFalse(repository.load().transitInhibitEnabled());
    }

    @Test
    public void enablingGuard_showsContextualExplanation_beforeAnyPermissionRequest() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();

        box(activity).setChecked(true);

        assertNull("a rationale must be shown before the OS request",
                shadowOf(activity).getLastRequestedPermission());
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull("enabling the guard must explain why motion access is needed", dialog);
        assertTrue(dialog.isShowing());
        assertEquals(app.getString(R.string.transit_permission_title), shadowOf(dialog).getTitle());
        assertEquals(app.getString(R.string.transit_permission_message),
                shadowOf(dialog).getMessage().toString());
        assertFalse("the guard is not enabled until permission is granted",
                repository.load().transitInhibitEnabled());
    }

    @Test
    public void confirmingExplanation_requestsOnlyActivityRecognition() {
        Activity activity = enableGuardAndShowRationale();

        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        click(dialog, AlertDialog.BUTTON_POSITIVE);

        ShadowActivity.PermissionsRequest request = shadowOf(activity).getLastRequestedPermission();
        assertNotNull("confirming the rationale must make exactly one runtime request", request);
        assertEquals(REQUEST_TRANSIT_ACTIVITY, request.requestCode);
        assertEquals(1, request.requestedPermissions.length);
        assertEquals(Manifest.permission.ACTIVITY_RECOGNITION, request.requestedPermissions[0]);
    }

    @Test
    public void cancelingExplanation_leavesGuardOff_andRequestsNothing() {
        Activity activity = enableGuardAndShowRationale();

        click(ShadowAlertDialog.getLatestAlertDialog(), AlertDialog.BUTTON_NEGATIVE);

        assertNull("canceling the explanation must not request a permission",
                shadowOf(activity).getLastRequestedPermission());
        assertFalse(box(activity).isChecked());
        assertFalse(repository.load().transitInhibitEnabled());
    }

    @Test
    public void denyingActivityRecognition_leavesGuardOff_andKeepsOtherSettingsWorking() {
        Activity activity = enableGuardConfirmAndGetRequest();
        deliverResult(activity, activityRequest(activity), PackageManager.PERMISSION_DENIED);

        assertFalse(repository.load().transitInhibitEnabled());
        assertFalse("a denied guard must render as off", box(activity).isChecked());
        // The rest of the settings screen remains usable after the denial.
        CompoundButton nightly = (CompoundButton) activity.findViewById(R.id.nightly_sync_toggle);
        nightly.setChecked(false);
        assertFalse(repository.load().nightlySyncEnabled());
    }

    @Test
    public void denyingActivityRecognition_doesNotBlockNormalDeskArming() {
        Activity activity = enableGuardConfirmAndGetRequest();
        deliverResult(activity, activityRequest(activity), PackageManager.PERMISSION_DENIED);

        LifelogForegroundService service = armService();

        assertEquals("desk capture still arms without motion permission", State.IDLE, service.state());
        assertFalse(service.domainSettings().transitInhibitEnabled());
    }

    @Test
    public void grantingActivityRecognition_persistsTheEnabledGuard() {
        Activity activity = enableGuardConfirmAndGetRequest();
        deliverResult(activity, activityRequest(activity), PackageManager.PERMISSION_GRANTED);

        assertTrue(repository.load().transitInhibitEnabled());
        assertTrue(box(activity).isChecked());
        assertEquals("ACTIVITY_RECOGNITION must now be granted for this package",
                PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(
                        Manifest.permission.ACTIVITY_RECOGNITION));
    }

    @Test
    public void disablingAnAlreadyEnabledGuard_neverRequestsAPermission() {
        shadowOf(app).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION);
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();

        box(activity).setChecked(true); // already granted: no rationale, no request
        box(activity).setChecked(false);

        assertNull("turning the guard off must never request anything",
                shadowOf(activity).getLastRequestedPermission());
        assertFalse(repository.load().transitInhibitEnabled());
    }

    @Test
    public void storedGuardOn_serviceDomainSuspendsOnInjectedTransitEvent() {
        repository.save(Settings.defaults().toBuilder().transitInhibitEnabled(true).build());
        LifelogForegroundService service = armService();
        driveToRecording(service);

        service.dispatch(ActivityEvent.of(Kind.WALKING));

        assertEquals("the stored guard must reach the domain at arm time",
                State.SUSPENDED, service.state());
    }

    @Test
    public void storedGuardOff_serviceDomainIgnoresInjectedTransitEvent() {
        repository.save(Settings.defaults());
        LifelogForegroundService service = armService();
        driveToRecording(service);

        service.dispatch(ActivityEvent.of(Kind.IN_VEHICLE));

        assertEquals("with the guard off a smooth train ride must not stop desk capture",
                State.RECORDING, service.state());
    }

    // --- helpers -----------------------------------------------------------------------------

    private CompoundButton box(Activity activity) {
        return (CompoundButton) activity.findViewById(R.id.transit_inhibit_toggle);
    }

    private Activity enableGuardAndShowRationale() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        box(activity).setChecked(true);
        return activity;
    }

    private Activity enableGuardConfirmAndGetRequest() {
        Activity activity = enableGuardAndShowRationale();
        click(ShadowAlertDialog.getLatestAlertDialog(), AlertDialog.BUTTON_POSITIVE);
        assertNotNull(shadowOf(activity).getLastRequestedPermission());
        return activity;
    }

    private ShadowActivity.PermissionsRequest activityRequest(Activity activity) {
        return shadowOf(activity).getLastRequestedPermission();
    }

    private void click(AlertDialog dialog, int which) {
        dialog.getButton(which).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    /**
     * Drives the real callback with the framework state already updated by the shadow, mirroring
     * the pattern in RecordAudioPermissionTest: grantResults is the delivered outcome, not a
     * second source of truth inside the app.
     */
    private void deliverResult(Activity activity, ShadowActivity.PermissionsRequest request,
            int outcome) {
        int[] grantResults = new int[request.requestedPermissions.length];
        for (int i = 0; i < grantResults.length; i++) {
            grantResults[i] = outcome;
        }
        if (outcome == PackageManager.PERMISSION_GRANTED) {
            shadowOf(app).grantPermissions(request.requestedPermissions);
        } else {
            shadowOf(app).denyPermissions(request.requestedPermissions);
        }
        activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions,
                grantResults);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private LifelogForegroundService armService() {
        Intent intent = new Intent(app, LifelogForegroundService.class)
                .setAction(LifelogForegroundService.ACTION_ARM);
        return Robolectric.buildService(LifelogForegroundService.class)
                .withIntent(intent).create().startCommand(0, 0).get();
    }

    private void driveToRecording(LifelogForegroundService service) {
        service.dispatch(TimerTick.at(10));
        service.dispatch(OrientationEvent.FACE_DOWN);
        service.dispatch(ProximityEvent.COVERED);
        service.dispatch(MotionVariance.sample(0.01, 3));
        assertEquals(State.RECORDING, service.state());
    }
}
