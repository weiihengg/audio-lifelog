package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.pm.PackageManager;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.util.Arrays;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, not device evidence. Two repository instances
 * over the same app-private SharedPreferences file stand in for two process lifetimes; the
 * observable seam is {@link SettingsRepository#load()}, never a private preference key.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class SharedPreferencesSettingsRepositoryTest {
    private Context app;
    private SettingsRepository repository;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        repository = new SharedPreferencesSettingsRepository(app);
    }

    @Test
    public void freshInstall_returnsTheTicketDefaults() {
        assertSettingsEquals(Settings.defaults(), repository.load());
        assertFalse("a fresh install must not enable the transit guard (ticket criterion 4)",
                repository.load().transitInhibitEnabled());
    }

    @Test
    public void savedSettings_areReadByANewRepositoryInstance_afterRestart() {
        Settings chosen = Settings.defaults().toBuilder()
                .deskTriggerMode(DeskTriggerMode.FACE_UP_DESK)
                .wifiFilterEnabled(true)
                .allowedSsids(Arrays.asList("Campus", "Office"))
                .transitInhibitEnabled(false)
                .debounceWindow(DebounceWindow.SECONDS_60)
                .nightlySyncEnabled(false)
                .workstation(WorkstationAddress.manual("192.168.1.20", 8787))
                .retentionPolicy(RetentionPolicy.MANUAL_ONLY)
                .build();

        repository.save(chosen);
        SettingsRepository afterRestart = new SharedPreferencesSettingsRepository(app);

        assertSettingsEquals(chosen, afterRestart.load());
    }

    @Test
    public void savingAgain_replacesTheWholeRecord_withoutStaleFields() {
        repository.save(Settings.defaults().toBuilder()
                .wifiFilterEnabled(true)
                .allowedSsids(Arrays.asList("Guest"))
                .workstation(WorkstationAddress.manual("10.0.0.4", 9000))
                .build());

        repository.save(Settings.defaults());

        Settings reloaded = new SharedPreferencesSettingsRepository(app).load();
        assertSettingsEquals(Settings.defaults(), reloaded);
    }

    @Test(expected = NullPointerException.class)
    public void saveRejectsNull() {
        repository.save(null);
    }

    /**
     * Ticket 03 replaces the rule stated verbatim in ticket 01 criterion 4:
     * "With the Wi-Fi filter and transit guard disabled by default, desk recording works with no network and no location or activity permission request."
     * The permission is now declared so it CAN be requested, but requested only after the user
     * enables the guard and confirms the explanation. {@link com.audio.lifelog.permissions.TransitGuardFrameworkTest}
     * observes that no runtime request happens while the guard is off. Declaration is not a
     * request, and no network/location permission was added.
     */
    @Test
    public void manifestDeclaresActivityRecognitionButNoNetworkOrLocationPermission() throws PackageManager.NameNotFoundException {
        String[] requested = ((Application) app).getPackageManager()
                .getPackageInfo(app.getPackageName(), 0).requestedPermissions;
        for (String permission : requested) {
            assertTrue("unexpected sensitive permission: " + permission,
                    !permission.endsWith("INTERNET")
                            && !permission.endsWith("ACCESS_FINE_LOCATION")
                            && !permission.endsWith("ACCESS_COARSE_LOCATION"));
        }
        // Guard the positive side too: the app still declares the microphone permission it needs,
        // and now declares the optional motion permission it may request only when opted in.
        assertTrue(Arrays.asList(requested).contains("android.permission.RECORD_AUDIO"));
        assertTrue("the optional guard needs a declared permission to request on enable",
                Arrays.asList(requested).contains("android.permission.ACTIVITY_RECOGNITION"));
    }

    private static void assertSettingsEquals(Settings expected, Settings actual) {
        assertEquals(expected.deskTriggerMode(), actual.deskTriggerMode());
        assertEquals(expected.wifiFilterEnabled(), actual.wifiFilterEnabled());
        assertEquals(expected.allowedSsids(), actual.allowedSsids());
        assertEquals(expected.transitInhibitEnabled(), actual.transitInhibitEnabled());
        assertEquals(expected.debounceWindow(), actual.debounceWindow());
        assertEquals(expected.nightlySyncEnabled(), actual.nightlySyncEnabled());
        assertEquals(expected.workstation().autoMdns(), actual.workstation().autoMdns());
        assertEquals(expected.workstation().host(), actual.workstation().host());
        assertEquals(expected.workstation().port(), actual.workstation().port());
        assertEquals(expected.retentionPolicy(), actual.retentionPolicy());
    }
}
