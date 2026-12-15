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
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.wifi.WifiManager;
import android.os.Looper;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;

import com.audio.lifelog.service.LifelogForegroundService;
import com.audio.lifelog.R;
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
import org.robolectric.shadows.ShadowWifiInfo;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, NOT device evidence. Drives the real Settings
 * widgets, rationale dialog, permission callback and one-tap Wi-Fi action through public framework
 * shadows and reads persistence through a fresh repository. Robolectric renders no OS permission
 * dialog and supplies no real Wi-Fi router; the SSID comes from a framework shadow.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class WifiWhitelistFrameworkTest {
    private static final int REQUEST_WIFI_LOCATION = 8;

    private Application app;
    private WifiManager wifi;
    private SharedPreferencesSettingsRepository repository;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION);
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACCESS_WIFI_STATE);
        wifi = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
        shadowOf(wifi).setAccessWifiStatePermission(true);
        repository = new SharedPreferencesSettingsRepository(app);
    }

    @Test
    public void freshSettings_filterOffWithEmptyList_neverRequestsLocation() {
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();

        assertNull("opening Settings must request nothing",
                shadowOf(activity).getLastRequestedPermission());
        assertFalse(box(activity).isChecked());
        assertEquals("", text(activity));
        assertTrue(repository.load().allowedSsids().isEmpty());
        assertFalse(repository.load().wifiFilterEnabled());
    }

    @Test
    public void enablingFilter_showsContextualExplanation_beforeAnyRequest() {
        Activity activity = openSettings();

        box(activity).setChecked(true);

        assertNull("a rationale must be shown before the OS request",
                shadowOf(activity).getLastRequestedPermission());
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull("enabling the filter must explain why location is needed", dialog);
        assertTrue(dialog.isShowing());
        assertEquals(app.getString(R.string.wifi_permission_title), shadowOf(dialog).getTitle());
        assertEquals(app.getString(R.string.wifi_permission_message),
                shadowOf(dialog).getMessage().toString());
        assertFalse("the filter is not enabled until permission is granted",
                repository.load().wifiFilterEnabled());
    }

    @Test
    public void confirmingExplanation_requestsOnlyFineLocation() {
        Activity activity = enableAndShowRationale();

        click(ShadowAlertDialog.getLatestAlertDialog(), AlertDialog.BUTTON_POSITIVE);

        ShadowActivity.PermissionsRequest request = shadowOf(activity).getLastRequestedPermission();
        assertNotNull("confirming the rationale must make exactly one runtime request", request);
        assertEquals(REQUEST_WIFI_LOCATION, request.requestCode);
        assertEquals(1, request.requestedPermissions.length);
        assertEquals(Manifest.permission.ACCESS_FINE_LOCATION, request.requestedPermissions[0]);
    }

    @Test
    public void cancelingExplanation_leavesFilterOff_andRequestsNothing() {
        Activity activity = enableAndShowRationale();

        click(ShadowAlertDialog.getLatestAlertDialog(), AlertDialog.BUTTON_NEGATIVE);

        assertNull("canceling the explanation must not request a permission",
                shadowOf(activity).getLastRequestedPermission());
        assertFalse(box(activity).isChecked());
        assertFalse(repository.load().wifiFilterEnabled());
    }

    @Test
    public void denyingLocation_leavesFilterOff_butKeepsTheSavedWhitelist() {
        repository.save(Settings.defaults().toBuilder()
                .allowedSsids(Arrays.asList("Campus", "Office")).build());
        Activity activity = enableConfirmAndGetRequest();
        deliverResult(activity, request(activity), PackageManager.PERMISSION_DENIED);

        assertFalse(repository.load().wifiFilterEnabled());
        assertFalse("a denied filter must render as off", box(activity).isChecked());
        assertEquals(Arrays.asList("Campus", "Office"), repository.load().allowedSsids());
        CompoundButton nightly = (CompoundButton) activity.findViewById(R.id.nightly_sync_toggle);
        nightly.setChecked(false);
        assertFalse("the rest of Settings stays usable without location",
                repository.load().nightlySyncEnabled());
    }

    @Test
    public void grantingLocation_persistsTheEnabledFilter() {
        Activity activity = enableConfirmAndGetRequest();
        deliverResult(activity, request(activity), PackageManager.PERMISSION_GRANTED);

        assertTrue(repository.load().wifiFilterEnabled());
        assertTrue(box(activity).isChecked());
        assertEquals("fine location must now be granted for this package",
                PackageManager.PERMISSION_GRANTED,
                app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
    }

    @Test
    public void disablingFilter_neverRequestsAndPreservesTheSavedList() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION);
        Activity activity = openSettings();
        box(activity).setChecked(true); // already granted: no rationale, no request
        assertTrue(repository.load().wifiFilterEnabled());

        box(activity).setChecked(false);

        assertNull("turning the filter off must never request anything",
                shadowOf(activity).getLastRequestedPermission());
        assertFalse(repository.load().wifiFilterEnabled());
    }

    @Test
    public void oneTapAddCurrentNetwork_appendsTheReadSsidOnce() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION);
        Activity activity = openSettings();
        setSsid("Campus");

        addCurrentNetwork(activity);
        addCurrentNetwork(activity);

        assertEquals("Campus", text(activity));
        assertEquals(Collections.singletonList("Campus"), repository.load().allowedSsids());
        assertNull("a local SSID lookup requests no new permission",
                shadowOf(activity).getLastRequestedPermission());
    }

    @Test
    public void oneTapAddCurrentNetwork_appendsToAnExistingWhitelist() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION);
        ((EditText) openSettings().findViewById(R.id.allowed_ssids_input)).setText("Office");
        Activity activity = openSettings();
        setSsid("Campus");

        addCurrentNetwork(activity);

        assertEquals(Arrays.asList("Office", "Campus"), repository.load().allowedSsids());
    }

    @Test
    public void oneTapAddCurrentNetwork_withNoReadableSsid_addsNoPlaceholder() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION);
        Activity activity = openSettings();
        clearSsid();

        addCurrentNetwork(activity);

        assertTrue("an unknown SSID must never be whitelisted",
                repository.load().allowedSsids().isEmpty());
        assertEquals("", text(activity));
        assertNotNull("the user is told why nothing was added",
                ShadowAlertDialog.getLatestAlertDialog());
        assertEquals(app.getString(R.string.wifi_ssid_unavailable_message),
                shadowOf(ShadowAlertDialog.getLatestAlertDialog()).getMessage().toString());
    }

    @Test
    public void savingAFilterChange_notifiesTheRunningService() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION);
        Activity activity = openSettings();

        box(activity).setChecked(true);
        box(activity).setChecked(false);

        boolean notified = false;
        for (Intent started : shadowOf(activity).getAllStartedServices()) {
            notified |= LifelogForegroundService.ACTION_SETTINGS_CHANGED.equals(started.getAction());
        }
        assertTrue("an armed session must see the master toggle without a re-arm", notified);
    }

    // --- helpers -----------------------------------------------------------------------------

    private Activity openSettings() {
        return Robolectric.buildActivity(SettingsActivity.class).create().get();
    }

    private Activity enableAndShowRationale() {
        Activity activity = openSettings();
        box(activity).setChecked(true);
        return activity;
    }

    private Activity enableConfirmAndGetRequest() {
        Activity activity = enableAndShowRationale();
        click(ShadowAlertDialog.getLatestAlertDialog(), AlertDialog.BUTTON_POSITIVE);
        assertNotNull(shadowOf(activity).getLastRequestedPermission());
        return activity;
    }

    private ShadowActivity.PermissionsRequest request(Activity activity) {
        return shadowOf(activity).getLastRequestedPermission();
    }

    private void click(AlertDialog dialog, int which) {
        dialog.getButton(which).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void deliverResult(Activity activity, ShadowActivity.PermissionsRequest r, int outcome) {
        int[] grantResults = new int[r.requestedPermissions.length];
        Arrays.fill(grantResults, outcome);
        if (outcome == PackageManager.PERMISSION_GRANTED) {
            shadowOf(app).grantPermissions(r.requestedPermissions);
        } else {
            shadowOf(app).denyPermissions(r.requestedPermissions);
        }
        activity.onRequestPermissionsResult(r.requestCode, r.requestedPermissions, grantResults);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void setSsid(String ssid) {
        android.net.wifi.WifiInfo info = ShadowWifiInfo.newInstance();
        shadowOf(info).setSSID(ssid);
        shadowOf(wifi).setConnectionInfo(info);
    }

    private void clearSsid() {
        shadowOf(wifi).setConnectionInfo(null);
    }

    private void addCurrentNetwork(Activity activity) {
        ((Button) activity.findViewById(R.id.add_current_ssid_button)).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static CompoundButton box(Activity activity) {
        return (CompoundButton) activity.findViewById(R.id.wifi_filter_toggle);
    }

    private static String text(Activity activity) {
        return ((EditText) activity.findViewById(R.id.allowed_ssids_input)).getText().toString();
    }
}
