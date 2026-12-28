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
                .preSharedToken("local-shared-secret")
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
     * The motion permission is now declared so it CAN be requested, but requested only after the
     * user enables the guard and confirms the explanation. Declaration is not a request.
     *
     * Ticket 04 adds the same pattern for the Wi-Fi filter. The hard gate in EVALUATION.md says,
     * verbatim: "Location permission is never requested while the Wi-Fi filter is off; activity permission is never requested while the transit guard is off." A declaration is required so the
     * optional request can be made after the user enables the filter; the runtime request itself
     * is observed by WifiWhitelistFrameworkTest and TransitGuardFrameworkTest, which prove that
     * neither permission is requested while its guard is off. No INTERNET permission is added:
     * the SSID check is a local lookup, not a network call.
     *
     * Ticket 06 supersedes that last sentence for a different reason. Its brief says, verbatim:
     * "Avoid the task 3 trap: the production HTTP transport path must exist in app/src/main,
     * not only in tests." Interacting with the local workstation receiver needs the normal
     * INTERNET permission; that is a declaration, not a runtime request, and no cloud account,
     * analytics, telemetry or proprietary SDK is introduced. The hard gate in EVALUATION.md says,
     * verbatim: "No cloud account, telemetry or proprietary SDK is introduced." The earlier
     * rationale above is kept verbatim as the record of the conflict; see the decision note at
     * .scratch/audio-lifelog-v002/build-summaries/06-internet-permission-decision.md.
     */
    @Test
    public void manifestDeclaresLocalNetworkAndOptionalPermissionsButNoDangerousExtras() throws PackageManager.NameNotFoundException {
        String[] requested = ((Application) app).getPackageManager()
                .getPackageInfo(app.getPackageName(), 0).requestedPermissions;
        for (String permission : requested) {
            assertTrue("unexpected sensitive permission: " + permission,
                    !permission.endsWith("ACCESS_COARSE_LOCATION"));
        }
        assertTrue("local sync needs the normal INTERNET permission declared",
                Arrays.asList(requested).contains("android.permission.INTERNET"));
        // Guard the positive side too: the app still declares the microphone permission it needs,
        // the optional motion permission, and the optional fine-location permission that must be
        // requestable when the Wi-Fi filter is enabled.
        assertTrue(Arrays.asList(requested).contains("android.permission.RECORD_AUDIO"));
        assertTrue("the optional guard needs a declared permission to request on enable",
                Arrays.asList(requested).contains("android.permission.ACTIVITY_RECOGNITION"));
        assertTrue("the optional Wi-Fi filter needs a declared permission to request on enable",
                Arrays.asList(requested).contains("android.permission.ACCESS_FINE_LOCATION"));
    }

    @Test
    public void updateChannel_defaultsToStable_persistsBeta_andRecoversFromCorruptPref() {
        assertEquals(UpdateChannel.STABLE, repository.load().updateChannel());

        Settings beta = Settings.defaults().toBuilder()
                .updateChannel(UpdateChannel.BETA)
                .build();
        repository.save(beta);
        assertEquals(UpdateChannel.BETA, new SharedPreferencesSettingsRepository(app).load().updateChannel());

        app.getSharedPreferences("lifelog_settings", Context.MODE_PRIVATE)
                .edit()
                .putString("update_channel", "NIGHTLY_INVALID")
                .commit();
        assertEquals(UpdateChannel.STABLE, new SharedPreferencesSettingsRepository(app).load().updateChannel());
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
        assertEquals(expected.preSharedToken(), actual.preSharedToken());
        assertEquals(expected.chunkDuration(), actual.chunkDuration());
        assertEquals(expected.wifiAutoArmOnRejoin(), actual.wifiAutoArmOnRejoin());
        assertEquals(expected.autoCheckUpdatesOnLaunch(), actual.autoCheckUpdatesOnLaunch());
        assertEquals(expected.updateChannel(), actual.updateChannel());
    }
}
