package com.audio.lifelog.wifi;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;

import com.audio.lifelog.service.LifelogForegroundService;
import com.audio.lifelog.debounce.NetworkFilterEvent;
import com.audio.lifelog.debounce.SessionMetadata;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SettingsActivity;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;
import com.audio.lifelog.debounce.OrientationEvent;
import com.audio.lifelog.debounce.ProximityEvent;
import com.audio.lifelog.debounce.MotionVariance;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowConnectivityManager;
import org.robolectric.shadows.ShadowWifiInfo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, NOT device evidence. A real
 * {@link WifiNetworkObserver} registers a real {@link ConnectivityManager.NetworkCallback} against
 * Robolectric's connectivity shadow; a real {@code WifiInfo} supplies the SSID. The same producer
 * is created by the service from the stored settings record and feeds the public service dispatch
 * seam. No router, no location fix and no OS permission dialog is involved.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class WifiNetworkObserverTest {
    private Application app;
    private Activity contextActivity;
    private ShadowConnectivityManager connectivity;
    private WifiManager wifi;
    private SharedPreferencesSettingsRepository repository;
    private List<NetworkFilterEvent> emitted;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_WIFI_STATE);
        wifi = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
        shadowOf(wifi).setAccessWifiStatePermission(true);
        setSsid("Campus");
        connectivity = shadowOf((ConnectivityManager) app
                .getSystemService(Context.CONNECTIVITY_SERVICE));
        contextActivity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        repository = new SharedPreferencesSettingsRepository(app);
        emitted = new ArrayList<>();
    }

    @Test
    public void inactiveObserver_registersNoCallback_andRequestsNothing() {
        WifiNetworkObserver observer = new WifiNetworkObserver(contextActivity, emitted::add);

        assertFalse(observer.isActive());
        assertTrue(shadowOf(contextActivity).getLastRequestedPermission() == null);
        assertEquals(0, connectivity.getNetworkCallbacks().size());
        observer.setActive(false); // idempotent
        assertTrue(emitted.isEmpty());
    }

    @Test
    public void activeObserver_registersARealNetworkCallback_andPublishesCurrentSsid() {
        WifiNetworkObserver observer = new WifiNetworkObserver(contextActivity, emitted::add);
        observer.setActive(true);

        assertTrue(observer.isActive());
        assertEquals(1, connectivity.getNetworkCallbacks().size());
        assertEquals("Campus", emitted.get(0).ssid());
        assertNull("the producer never requests a permission; Settings is the sole requester",
                shadowOf(contextActivity).getLastRequestedPermission());

        ConnectivityManager.NetworkCallback registered = callback();
        observer.setActive(false);
        assertFalse(observer.isActive());
        assertTrue("deactivation unregisters the network callback",
                connectivity.getNetworkCallbacks().isEmpty());
        emitted.clear();
        registered.onAvailable(null);
        assertTrue("an inactive observer emits nothing", emitted.isEmpty());
    }

    @Test
    public void disconnectFromTheCallback_emitsOneDisconnect() {
        WifiNetworkObserver observer = new WifiNetworkObserver(contextActivity, emitted::add);
        observer.setActive(true);
        emitted.clear();

        callback().onLost(null);
        callback().onLost(null);

        assertEquals(1, emitted.size());
        assertFalse(emitted.get(0).isConnected());
        assertNull(emitted.get(0).ssid());
    }

    @Test
    public void ssidChangeThroughTheCallback_emitsOnlyWhenTheNetworkChanges() {
        WifiNetworkObserver observer = new WifiNetworkObserver(contextActivity, emitted::add);
        observer.setActive(true);
        emitted.clear();

        setSsid("Guest");
        callback().onCapabilitiesChanged(null, null);
        callback().onCapabilitiesChanged(null, null);

        assertEquals(1, emitted.size());
        assertEquals("Guest", emitted.get(0).ssid());
    }

    @Test
    public void locationDenied_reportsNoSsid_andRequestsNoPermission() {
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION);
        WifiNetworkObserver observer = new WifiNetworkObserver(contextActivity, emitted::add);
        observer.setActive(true);
        emitted.clear();

        callback().onAvailable(null);

        assertTrue("no SSID may be disclosed without location access",
                emitted.isEmpty() || !emitted.get(0).isConnected());
        assertNull(shadowOf(contextActivity).getLastRequestedPermission());
    }

    @Test
    public void filterOff_serviceHasNoObserver_andGuestNetworkCannotStopRecording() {
        repository.save(Settings.defaults());
        LifelogForegroundService service = armService();
        assertFalse(service.isWifiObserverActive());
        assertEquals(0, connectivity.getNetworkCallbacks().size());

        driveToRecording(service);
        service.dispatch(NetworkFilterEvent.connectedTo("Guest"));

        assertEquals(State.RECORDING, service.state());
    }

    @Test
    public void filterOn_serviceOwnsAnObserver_andRealDisconnectDisarmsAnIdleApp() {
        saveFilter(true);
        LifelogForegroundService service = armService();

        assertTrue(service.isWifiObserverActive());
        assertEquals(1, connectivity.getNetworkCallbacks().size());
        assertEquals(State.IDLE, service.state());

        callback().onLost(null);

        assertEquals(State.DISARMED, service.state());
        assertFalse("a disarmed app unregisters the network callback",
                service.isWifiObserverActive());
    }

    @Test
    public void filterOn_realSsidChangeSuspendsRecording_andFinalizesAtTheDebounceWindow() {
        saveFilter(true);
        LifelogForegroundService service = armService();
        driveToRecording(service);
        service.dispatch(TimerTick.at(14));

        setSsid("Guest");
        callback().onCapabilitiesChanged(null, null);

        assertEquals(State.SUSPENDED, service.state());
        assertNull("no capture boundary crossed mid-window", service.lastFinalizedSession());

        service.dispatch(TimerTick.at(44));
        assertEquals(State.IDLE, service.state());
        SessionMetadata metadata = service.lastFinalizedSession();
        assertNotNull(metadata);
        assertEquals(1, metadata.pauseCount());
        assertEquals("only the pre-disconnect segment is banked", 4, metadata.recordedSeconds());
        assertEquals(44, metadata.finalizedAtSecond());
    }

    @Test
    public void masterToggleOff_appliesImmediately_withoutRearmingOrLosingTheList() {
        saveFilter(true);
        LifelogForegroundService service = armService();
        driveToRecording(service);

        Settings off = Settings.defaults().toBuilder().allowedSsids(Arrays.asList("Campus")).build();
        repository.save(off);
        service.onStartCommand(new Intent(app, LifelogForegroundService.class)
                .setAction(LifelogForegroundService.ACTION_SETTINGS_CHANGED), 0, 0);

        assertFalse(service.domainSettings().wifiFilterEnabled());
        assertFalse(service.isWifiObserverActive());
        assertEquals(Arrays.asList("Campus"), service.domainSettings().allowedSsids());
        service.dispatch(NetworkFilterEvent.disconnected());
        assertEquals("restriction is off without an arm/disarm cycle",
                State.RECORDING, service.state());
    }

    // --- helpers -----------------------------------------------------------------------------

    private void saveFilter(boolean enabled) {
        repository.save(Settings.defaults().toBuilder()
                .wifiFilterEnabled(enabled)
                .allowedSsids(Arrays.asList("Campus"))
                .build());
    }

    private void setSsid(String rawSsid) {
        WifiInfo info = ShadowWifiInfo.newInstance();
        shadowOf(info).setSSID(rawSsid);
        shadowOf(wifi).setConnectionInfo(info);
    }

    private ConnectivityManager.NetworkCallback callback() {
        return connectivity.getNetworkCallbacks().iterator().next();
    }

    private LifelogForegroundService armService() {
        return Robolectric.buildService(LifelogForegroundService.class)
                .withIntent(new Intent(app, LifelogForegroundService.class)
                        .setAction(LifelogForegroundService.ACTION_ARM))
                .create().startCommand(0, 0).get();
    }

    private void driveToRecording(LifelogForegroundService service) {
        service.dispatch(TimerTick.at(10));
        service.dispatch(OrientationEvent.FACE_DOWN);
        service.dispatch(ProximityEvent.COVERED);
        service.dispatch(MotionVariance.sample(0.01, 3));
        assertEquals(State.RECORDING, service.state());
    }
}
