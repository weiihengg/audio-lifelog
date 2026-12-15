package com.audio.lifelog.audiocapture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;

import com.audio.lifelog.service.LifelogForegroundService;
import com.audio.lifelog.debounce.AmbientLight;
import com.audio.lifelog.debounce.LateralAcceleration;
import com.audio.lifelog.debounce.MotionVariance;
import com.audio.lifelog.debounce.OrientationEvent;
import com.audio.lifelog.debounce.ProximityEvent;
import com.audio.lifelog.debounce.RecorderCommand;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SettingsActivity;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowBatteryManager;
import org.robolectric.shadows.ShadowWifiInfo;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZoneOffset;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, NOT device evidence. The production
 * {@link AndroidContextTagSource} is exercised through the real coordinator and, in the
 * end-to-end case, the real foreground service; the companion JSON is read back from the service's
 * own files directory. Wi-Fi, location permission and the battery sticky intent are Robolectric
 * shadows (Wi-Fi, location permission, charging state): no router, OS dialog, battery hardware,
 * emulator or device is involved.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class AndroidContextTagSourceTest {
    @Rule
    public TemporaryFolder files = new TemporaryFolder();

    private Application app;
    private Activity contextActivity;
    private WifiManager wifi;
    private SharedPreferencesSettingsRepository repository;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_WIFI_STATE);
        wifi = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
        shadowOf(wifi).setAccessWifiStatePermission(true);
        setWifiEnabled(true);
        setSsid("Campus");
        setCharging(true);
        repository = new SharedPreferencesSettingsRepository(app);
        contextActivity = Robolectric.buildActivity(SettingsActivity.class).create().get();
    }

    @Test
    public void realServiceRecording_persistsTriggerModeSsidAndChargingLabel() throws Exception {
        repository.save(Settings.defaults());

        LifelogForegroundService service = Robolectric.buildService(LifelogForegroundService.class)
                .withIntent(new Intent(app, LifelogForegroundService.class)
                        .setAction(LifelogForegroundService.ACTION_ARM))
                .create().startCommand(0, 0).get();
        driveToRecording(service);
        service.onStartCommand(new Intent(app, LifelogForegroundService.class)
                .setAction(LifelogForegroundService.ACTION_DISARM), 0, 0);

        String json = onlyCompanionJson(new File(app.getFilesDir(), RecordingStore.DIRECTORY_NAME));
        assertEquals("FACE_UP_OR_DOWN", MetadataJson.optionalStringField(json, "orientationMode"));
        assertEquals("Campus", MetadataJson.optionalStringField(json, "networkName"));
        assertEquals(AndroidContextTagSource.CHARGING,
                MetadataJson.optionalStringField(json, "batteryImpact"));
    }

    @Test
    public void filterOff_locationNotGranted_persistsSentinelAndRequestsNoPermission()
            throws Exception {
        Settings off = Settings.defaults(); // wifiFilterEnabled() == false
        repository.save(off);
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION);
        setCharging(false);

        FakeRecordingClock clock = new FakeRecordingClock(
                java.time.Instant.parse("2026-11-24T12:00:00Z").toEpochMilli(), ZoneOffset.UTC);
        AudioCaptureCoordinator coordinator = new AudioCaptureCoordinator(
                new RecordingStore(files.getRoot()), new FakeRecorderBackend(),
                RecorderConfigurationPolicy.configure(new FakeEncoderCapability(true)),
                clock, off.deskTriggerMode(), new AndroidContextTagSource(contextActivity),
                off.chunkDuration(), (session, part) -> { });
        coordinator.handle(RecorderCommand.START, "ses-off");
        clock.advanceBy(60_000L);
        coordinator.handle(RecorderCommand.STOP, "ses-off");

        String json = onlyCompanionJson(new File(files.getRoot(), RecordingStore.DIRECTORY_NAME));
        assertEquals(AndroidContextTagSource.SSID_NOT_AVAILABLE,
                MetadataJson.optionalStringField(json, "networkName"));
        assertEquals("FACE_UP_OR_DOWN", MetadataJson.optionalStringField(json, "orientationMode"));
        assertEquals(AndroidContextTagSource.ON_BATTERY,
                MetadataJson.optionalStringField(json, "batteryImpact"));
        assertNull("the capture path must never request location while the filter is off",
                shadowOf(contextActivity).getLastRequestedPermission());
    }

    @Test
    public void grantedLocation_readsSsidThroughTheExistingWifiReader() {
        assertEquals("Campus", new AndroidContextTagSource(contextActivity).networkName());
    }

    @Test
    public void grantedLocationButNoConnectedWifi_usesExplicitSentinelNotBlank() {
        setSsid("<unknown ssid>");

        assertEquals(AndroidContextTagSource.SSID_WIFI_NOT_CONNECTED,
                new AndroidContextTagSource(contextActivity).networkName());
    }

    @Test
    public void wifiDisabledWithCachedSsid_usesExplicitSentinelNotBlank() {
        setWifiEnabled(false);

        assertEquals(AndroidContextTagSource.SSID_WIFI_NOT_CONNECTED,
                new AndroidContextTagSource(contextActivity).networkName());
    }

    @Test
    public void faceUpSettings_reachTheCompanionJsonThroughTheRealService() throws Exception {
        repository.save(Settings.defaults().toBuilder()
                .deskTriggerMode(DeskTriggerMode.FACE_UP_DESK)
                .build());
        LifelogForegroundService service = Robolectric.buildService(LifelogForegroundService.class)
                .withIntent(new Intent(app, LifelogForegroundService.class)
                        .setAction(LifelogForegroundService.ACTION_ARM))
                .create().startCommand(0, 0).get();
        driveFaceUpToRecording(service);
        service.onStartCommand(new Intent(app, LifelogForegroundService.class)
                .setAction(LifelogForegroundService.ACTION_DISARM), 0, 0);

        String json = onlyCompanionJson(new File(app.getFilesDir(), RecordingStore.DIRECTORY_NAME));
        assertEquals("FACE_UP_DESK", MetadataJson.optionalStringField(json, "orientationMode"));
        assertEquals("Campus", MetadataJson.optionalStringField(json, "networkName"));
        assertEquals(AndroidContextTagSource.CHARGING,
                MetadataJson.optionalStringField(json, "batteryImpact"));
    }

    @Test
    public void batteryImpact_usesDocumentedChargingStateAsItsUnit() {
        AndroidContextTagSource source = new AndroidContextTagSource(contextActivity);

        setCharging(true);
        assertEquals(AndroidContextTagSource.CHARGING, source.batteryImpact());
        setCharging(false);
        assertEquals(AndroidContextTagSource.ON_BATTERY, source.batteryImpact());
    }

    // --- helpers -----------------------------------------------------------------------------

    private void driveToRecording(LifelogForegroundService service) {
        service.dispatch(TimerTick.at(10));
        service.dispatch(OrientationEvent.FACE_DOWN);
        service.dispatch(ProximityEvent.COVERED);
        service.dispatch(MotionVariance.sample(0.01, 3));
        assertEquals(State.RECORDING, service.state());
    }

    private void driveFaceUpToRecording(LifelogForegroundService service) {
        service.dispatch(TimerTick.at(10));
        service.dispatch(OrientationEvent.FACE_UP);
        service.dispatch(ProximityEvent.EXPOSED);
        service.dispatch(AmbientLight.sample(100.0));
        service.dispatch(LateralAcceleration.sample(0.1));
        service.dispatch(MotionVariance.sample(0.01, 4));
        assertEquals(State.RECORDING, service.state());
    }

    @SuppressWarnings("deprecation")
    private void setWifiEnabled(boolean enabled) {
        wifi.setWifiEnabled(enabled);
    }

    private void setSsid(String rawSsid) {
        WifiInfo info = ShadowWifiInfo.newInstance();
        shadowOf(info).setSSID(rawSsid);
        shadowOf(wifi).setConnectionInfo(info);
    }

    private void setCharging(boolean charging) {
        ShadowBatteryManager shadow = shadowOf(
                (android.os.BatteryManager) app.getSystemService(Context.BATTERY_SERVICE));
        shadow.setIsCharging(charging);
    }

    private String onlyCompanionJson(File directory) throws Exception {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".json"));
        assertNotNull(directory.toString(), files);
        assertEquals("exactly one finalized part", 1, files.length);
        return new String(Files.readAllBytes(files[0].toPath()), StandardCharsets.UTF_8);
    }
}
