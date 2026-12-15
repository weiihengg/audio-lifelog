package com.audio.lifelog.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.content.Intent;

import com.audio.lifelog.settings.ChunkDuration;
import com.audio.lifelog.settings.DebounceWindow;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.settings.RetentionPolicy;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;
import com.audio.lifelog.settings.SettingsRepository;
import com.audio.lifelog.settings.WorkstationAddress;
import com.audio.lifelog.testing.FileCreatingMediaRecorder;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.util.Arrays;

/**
 * ROBOLECTRIC FRAMEWORK EVIDENCE — JVM only, NOT device evidence. Every stored preference is
 * changed through the one repository, and the change is observed on the DOMAIN
 * side through the runtime's settings snapshot. No domain policy behaviour is exercised here:
 * wifi scanning, transit handling, sync and retention remain owned by tickets 02-09.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class SettingsDomainWiringTest {
    private SettingsRepository repository;

    @Before
    public void setUp() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
                Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS);
        repository = new SharedPreferencesSettingsRepository(RuntimeEnvironment.getApplication());
        FileCreatingMediaRecorder.resetCommands();
    }

    @Test
    public void deskTriggerModeChange_isVisibleInTheDomainSnapshot() {
        Settings domain = snapshotAfterSaving(Settings.defaults().toBuilder()
                .deskTriggerMode(DeskTriggerMode.FACE_UP_DESK).build());

        assertEquals(DeskTriggerMode.FACE_UP_DESK, domain.deskTriggerMode());
    }

    @Test
    public void wifiFilterChange_isVisibleInTheDomainSnapshot() {
        Settings domain = snapshotAfterSaving(Settings.defaults().toBuilder()
                .wifiFilterEnabled(true).build());

        assertTrue(domain.wifiFilterEnabled());
    }

    @Test
    public void allowedSsidsChange_isVisibleInTheDomainSnapshot() {
        Settings domain = snapshotAfterSaving(Settings.defaults().toBuilder()
                .allowedSsids(Arrays.asList("Campus", "Office")).build());

        assertEquals(Arrays.asList("Campus", "Office"), domain.allowedSsids());
    }

    @Test
    public void transitInhibitChange_isVisibleInTheDomainSnapshot() {
        Settings domain = snapshotAfterSaving(Settings.defaults().toBuilder()
                .transitInhibitEnabled(true).build());

        assertTrue(domain.transitInhibitEnabled());
    }

    @Test
    public void debounceWindowChange_isVisibleInTheDomainSnapshot() {
        Settings domain = snapshotAfterSaving(Settings.defaults().toBuilder()
                .debounceWindow(DebounceWindow.SECONDS_60).build());

        assertEquals(DebounceWindow.SECONDS_60, domain.debounceWindow());
        assertEquals(60L, domain.debounceSeconds());
    }

    @Test
    public void nightlySyncChange_isVisibleInTheDomainSnapshot() {
        Settings domain = snapshotAfterSaving(Settings.defaults().toBuilder()
                .nightlySyncEnabled(false).build());

        assertFalse(domain.nightlySyncEnabled());
    }

    @Test
    public void workstationChange_isVisibleInTheDomainSnapshot() {
        Settings domain = snapshotAfterSaving(Settings.defaults().toBuilder()
                .workstation(WorkstationAddress.manual("192.168.1.20", 8787)).build());

        assertFalse(domain.workstation().autoMdns());
        assertEquals("192.168.1.20", domain.workstation().host());
        assertEquals(8787, domain.workstation().port());
    }

    @Test
    public void retentionPolicyChange_isVisibleInTheDomainSnapshot() {
        Settings domain = snapshotAfterSaving(Settings.defaults().toBuilder()
                .retentionPolicy(RetentionPolicy.MANUAL_ONLY).build());

        assertEquals(RetentionPolicy.MANUAL_ONLY, domain.retentionPolicy());
    }

    @Test
    public void chunkLengthChange_isVisibleInTheDomainSnapshot() {
        Settings domain = snapshotAfterSaving(Settings.defaults().toBuilder()
                .chunkDuration(ChunkDuration.OFF).build());

        assertEquals(0, domain.chunkDurationMinutes());
    }

    @Test
    public void wifiAutoArmChange_isVisibleInTheDomainSnapshot() {
        Settings domain = snapshotAfterSaving(Settings.defaults().toBuilder()
                .wifiFilterEnabled(true)
                .wifiAutoArmOnRejoin(true)
                .build());

        assertTrue(domain.wifiAutoArmEffective());
    }

    @Test
    public void autoUpdateChange_isVisibleInTheDomainSnapshot() {
        Settings domain = snapshotAfterSaving(Settings.defaults().toBuilder()
                .autoCheckUpdatesOnLaunch(false).build());

        assertFalse(domain.autoCheckUpdatesOnLaunch());
    }

    @Test
    public void allThreeNewChangesTogether_areVisibleInOneDomainSnapshot() {
        Settings chosen = Settings.defaults().toBuilder()
                .chunkDuration(ChunkDuration.MINUTES_60)
                .wifiFilterEnabled(true)
                .wifiAutoArmOnRejoin(true)
                .autoCheckUpdatesOnLaunch(false)
                .build();

        Settings domain = snapshotAfterSaving(chosen);

        assertEquals(60, domain.chunkDurationMinutes());
        assertTrue(domain.wifiAutoArmEffective());
        assertFalse(domain.autoCheckUpdatesOnLaunch());
    }

    @Test
    public void allEightChangesTogether_areVisibleInOneDomainSnapshot() {
        Settings chosen = Settings.defaults().toBuilder()
                .deskTriggerMode(DeskTriggerMode.FACE_UP_DESK)
                .wifiFilterEnabled(true)
                .allowedSsids(Arrays.asList("Campus", "Office"))
                .transitInhibitEnabled(true)
                .debounceWindow(DebounceWindow.SECONDS_15)
                .nightlySyncEnabled(false)
                .workstation(WorkstationAddress.manual("10.0.0.4", 9000))
                .retentionPolicy(RetentionPolicy.MANUAL_ONLY)
                .build();

        Settings domain = snapshotAfterSaving(chosen);

        assertEquals(chosen.deskTriggerMode(), domain.deskTriggerMode());
        assertEquals(chosen.wifiFilterEnabled(), domain.wifiFilterEnabled());
        assertEquals(chosen.allowedSsids(), domain.allowedSsids());
        assertEquals(chosen.transitInhibitEnabled(), domain.transitInhibitEnabled());
        assertEquals(chosen.debounceWindow(), domain.debounceWindow());
        assertEquals(chosen.nightlySyncEnabled(), domain.nightlySyncEnabled());
        assertEquals(chosen.workstation().autoMdns(), domain.workstation().autoMdns());
        assertEquals(chosen.workstation().host(), domain.workstation().host());
        assertEquals(chosen.workstation().port(), domain.workstation().port());
        assertEquals(chosen.retentionPolicy(), domain.retentionPolicy());
    }

    // --- helpers -----------------------------------------------------------------------------

    /** Saves one canonical record, then observes what the domain received at the next arm. */
    private Settings snapshotAfterSaving(Settings chosen) {
        repository.save(chosen);
        LifelogForegroundService service = startArmed();
        assertEquals("the domain snapshot at creation must come from the single stored record",
                chosen.deskTriggerMode(), service.domainSettings().deskTriggerMode());
        service.onStartCommand(intent(LifelogForegroundService.ACTION_DISARM), 0, 1);
        service.onStartCommand(intent(LifelogForegroundService.ACTION_ARM), 0, 2);
        return service.domainSettings();
    }

    private static Intent intent(String action) {
        return new Intent(RuntimeEnvironment.getApplication(), LifelogForegroundService.class)
                .setAction(action);
    }

    private static LifelogForegroundService startArmed() {
        return Robolectric.buildService(LifelogForegroundService.class)
                .withIntent(intent(LifelogForegroundService.ACTION_ARM))
                .create().startCommand(0, 0).get();
    }
}
