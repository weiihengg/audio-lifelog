package com.audio.lifelog.ui;

import com.audio.lifelog.R;
import com.audio.lifelog.service.LifelogForegroundService;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.content.pm.PackageManager;
import android.widget.TextView;

import com.audio.lifelog.permissions.PermissionChecks;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowActivity;

/**
 * JVM FRAMEWORK OBSERVATION — NOT on-device evidence.
 *
 * <p>Observes, through Robolectric shadows of public Android interfaces, that a fresh MainActivity
 * requests RECORD_AUDIO before starting any foreground service, and that feeding a denial through
 * the real {@code onRequestPermissionsResult} callback leaves the service disarmed. Robolectric
 * does not render the system permission dialog, so this is a framework-level observation only;
 * the OS dialog and a real denial still require a device (see README "Evidence status").
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class RecordAudioPermissionTest {
    private static final int REQUEST_PERMISSIONS = 1;

    private Application app;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        // Fresh launch: neither runtime permission is granted. Nothing is pre-granted here.
        shadowOf(app).denyPermissions(
                Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS);
    }

    /** Public UI observation; never touches a private field. */
    private CharSequence statusOf(Activity activity) {
        return ((TextView) activity.findViewById(R.id.status_text)).getText();
    }

    /**
     * Drives the real framework callback with a denial for every requested permission.
     * Robolectric's denyPermissions (setUp) is the framework state that checkSelfPermission reads;
     * on a device the OS updates that state before delivering the callback. The grantResults
     * below are the delivered denial, not a source of truth duplicated from the app.
     */
    private void deliverDenial(Activity activity, ShadowActivity.PermissionsRequest request) {
        assertFalse("framework state must be denied before the callback",
                PermissionChecks.hasRecordAudio(app));
        int[] grantResults = new int[request.requestedPermissions.length];
        for (int i = 0; i < grantResults.length; i++) {
            grantResults[i] = PackageManager.PERMISSION_DENIED;
        }
        activity.onRequestPermissionsResult(
                request.requestCode, request.requestedPermissions, grantResults);
    }

    @Test
    public void freshLaunch_requestsRecordAudioBeforeAnyForegroundServiceStart() {
        Activity activity = Robolectric.buildActivity(MainActivity.class).setup().get();

        ShadowActivity.PermissionsRequest request = shadowOf(activity).getLastRequestedPermission();
        assertNotNull("a fresh launch must record a runtime permission request", request);
        assertTrue("RECORD_AUDIO must be requested on a fresh launch",
                java.util.Arrays.asList(request.requestedPermissions)
                        .contains(Manifest.permission.RECORD_AUDIO));
        assertEquals(REQUEST_PERMISSIONS, request.requestCode);
        assertTrue("no foreground service may start before the permission result",
                shadowOf(activity).getAllStartedServices().isEmpty());
    }

    @Test
    public void deniedCallback_showsDeniedStatus_andStartsNoForegroundService() {
        Activity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        ShadowActivity.PermissionsRequest request = shadowOf(activity).getLastRequestedPermission();
        assertNotNull(request);

        deliverDenial(activity, request);

        assertEquals("the real denial callback must leave the UI in status_denied",
                app.getString(R.string.status_denied), statusOf(activity).toString());
        assertTrue("a denial must not start the microphone foreground service",
                shadowOf(activity).getAllStartedServices().isEmpty());
    }

    @Test
    public void deniedCallback_thenArmTap_stillStartsNoForegroundService() {
        Activity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        ShadowActivity.PermissionsRequest request = shadowOf(activity).getLastRequestedPermission();
        assertNotNull(request);
        deliverDenial(activity, request);

        // The user taps Arm again after the denial. Whatever the app does next (re-request or
        // stay disarmed), a disarmed app must not start the service.
        activity.findViewById(R.id.arm_button).performClick();

        assertTrue("no foreground service may start while RECORD_AUDIO is denied",
                shadowOf(activity).getAllStartedServices().isEmpty());
    }

    @Test
    public void service_withoutRecordAudio_refusesToGoForeground() {
        // Service-boundary half of "denial leaves the service disarmed", observed via ShadowService.
        LifelogForegroundService service = Robolectric.buildService(LifelogForegroundService.class)
                .create().startCommand(0, 0).get();

        assertNull("no foreground notification while RECORD_AUDIO is denied",
                shadowOf(service).getLastForegroundNotification());
        assertTrue("service must stop itself when RECORD_AUDIO is denied",
                shadowOf(service).isStoppedBySelf());
        assertFalse(shadowOf(service).isLastForegroundNotificationAttached());
    }
}
