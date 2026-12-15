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
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.net.ConnectivityManager;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;

import com.audio.lifelog.service.LifelogForegroundService;
import com.audio.lifelog.service.WifiRejoinAutoArmer;
import com.audio.lifelog.debounce.NetworkFilterEvent;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.TriggerEventStore;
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
import org.robolectric.shadows.ShadowConnectivityManager;
import org.robolectric.shadows.ShadowSensor;
import org.robolectric.shadows.ShadowSensorManager;
import org.robolectric.shadows.ShadowWifiInfo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, NOT device evidence. The PRODUCTION
 * {@link WifiNetworkObserver} delivers SSIDs through the service's public dispatch seam; the
 * service's arm path establishes real (shadowed) sensor listeners and a foreground notice, and
 * ticket 02's one store supplies the timeline. No router, location fix, OS dialog or real
 * connectivity change is involved. "Rejoin" here means an emitted change-only observer event.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class WifiRejoinAutoArmFrameworkTest {
    private static final int NOTIFICATION_ID = 1;

    private Application app;
    private Activity contextActivity;
    private WifiManager wifi;
    private ShadowConnectivityManager connectivity;
    private SharedPreferencesSettingsRepository repository;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_WIFI_STATE);
        wifi = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
        shadowOf(wifi).setAccessWifiStatePermission(true);
        connectivity = shadowOf((ConnectivityManager) app
                .getSystemService(Context.CONNECTIVITY_SERVICE));
        contextActivity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        repository = new SharedPreferencesSettingsRepository(app);
        setSsid("Campus");
        // Robolectric's SensorManager starts empty; register fake posture sensors so the ordinary
        // arm path has something to listen to. This is harness setup, not an app behaviour claim.
        ShadowSensorManager sensors = shadowOf(
                (SensorManager) app.getSystemService(Context.SENSOR_SERVICE));
        for (int type : new int[] {Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GRAVITY,
                Sensor.TYPE_PROXIMITY, Sensor.TYPE_LIGHT}) {
            sensors.addSensor(ShadowSensor.newInstance(type));
        }
    }

    @Test
    public void toggleOff_disarmStopsService_andInjectedWhitelistedEventChangesNothing() {
        save(true, false);
        LifelogForegroundService service = armService();
        disarm(service);

        assertTrue(shadowOf(service).isStoppedBySelf());
        assertFalse(service.isWifiObserverActive());
        assertEquals(0, connectivity.getNetworkCallbacks().size());

        service.dispatch(NetworkFilterEvent.connectedTo("Campus"));

        assertEquals(State.DISARMED, service.state());
        assertTrue("no attempt may be recorded while the toggle is off",
                autoArmEntries().isEmpty());
        assertNull("auto-arm must not request a permission of its own",
                shadowOf(contextActivity).getLastRequestedPermission());
    }

    @Test
    public void optedIn_disarmKeepsTheOneObserverButNoSensorOrNotice() {
        save(true, true);
        LifelogForegroundService service = armService();
        disarm(service);

        assertEquals(State.DISARMED, service.state());
        assertFalse("the service stays alive only to watch for a rejoin",
                shadowOf(service).isStoppedBySelf());
        assertTrue(service.isWifiObserverActive());
        assertEquals("no second network monitor", 1, connectivity.getNetworkCallbacks().size());
        assertFalse(service.isSensorListenerRegistered());
        assertNull("the disarmed service must not leave a notice", postedNotification());
    }

    @Test
    public void optedIn_realObserverRejoin_autoArmsOnce_throughTheOrdinaryArmPath() {
        save(true, true);
        LifelogForegroundService service = armService();
        disarm(service);

        setSsid("Office");
        callback().onAvailable(null);

        assertEquals(State.IDLE, service.state());
        assertTrue(service.isSensorListenerRegistered());
        assertNotNull("the ordinary arm path re-posts the foreground notice",
                postedNotification());
        assertEquals("still exactly one network callback",
                1, connectivity.getNetworkCallbacks().size());
        assertFalse(shadowOf(service).isStoppedBySelf());
        List<EventEntry> entries = autoArmEntries();
        assertEquals("one attempt and one outcome", 2, entries.size());
        assertTrue(entries.get(0).details().contains("Office"));
        assertEquals(State.IDLE, entries.get(1).toState());

        callback().onCapabilitiesChanged(null, null);
        assertEquals(State.IDLE, service.state());
        assertEquals("a second event never invents another arm", 2, autoArmEntries().size());
    }

    @Test
    public void optedIn_nonWhitelistedRejoinThroughRealObserver_neverAutoArms() {
        save(true, true);
        LifelogForegroundService service = armService();
        disarm(service);

        setSsid("Guest");
        callback().onAvailable(null);

        assertEquals(State.DISARMED, service.state());
        assertFalse(service.isSensorListenerRegistered());
        assertTrue(autoArmEntries().isEmpty());
        assertNull(shadowOf(contextActivity).getLastRequestedPermission());
    }

    @Test
    public void filterOffWithStoredToggle_noObserverAndNoAutoArm() {
        repository.save(Settings.defaults().toBuilder()
                .wifiFilterEnabled(false)
                .allowedSsids(Arrays.asList("Campus"))
                .wifiAutoArmOnRejoin(true)
                .build());
        LifelogForegroundService service = armService();
        disarm(service);

        assertTrue(shadowOf(service).isStoppedBySelf());
        assertFalse(service.isWifiObserverActive());
        assertEquals(0, connectivity.getNetworkCallbacks().size());
        service.dispatch(NetworkFilterEvent.connectedTo("Campus"));
        assertEquals(State.DISARMED, service.state());
        assertTrue(autoArmEntries().isEmpty());
    }

    @Test
    public void toggleOnlyChange_reachesARunningService_withoutAnArmCycle() {
        save(true, false);
        LifelogForegroundService service = armService();
        assertFalse(service.domainSettings().wifiAutoArmEffective());

        save(true, true);
        service.onStartCommand(intent(LifelogForegroundService.ACTION_SETTINGS_CHANGED), 0, 2);

        assertTrue("the live snapshot must see a toggle-only save",
                service.domainSettings().wifiAutoArmEffective());
        disarm(service);
        assertFalse(shadowOf(service).isStoppedBySelf());
        assertTrue(service.isWifiObserverActive());
        assertEquals("the live observer is reused, not duplicated",
                1, connectivity.getNetworkCallbacks().size());
    }

    // --- helpers -----------------------------------------------------------------------------

    private void save(boolean filter, boolean autoArm) {
        repository.save(Settings.defaults().toBuilder()
                .wifiFilterEnabled(filter)
                .allowedSsids(Arrays.asList("Campus", "Office"))
                .wifiAutoArmOnRejoin(autoArm)
                .build());
    }

    private void setSsid(String rawSsid) {
        WifiInfo info = ShadowWifiInfo.newInstance();
        // The shadow wraps a bare SSID in Android's quoted form; the production reader strips it.
        shadowOf(info).setSSID(rawSsid);
        shadowOf(wifi).setConnectionInfo(info);
    }

    private ConnectivityManager.NetworkCallback callback() {
        return connectivity.getNetworkCallbacks().iterator().next();
    }

    private Intent intent(String action) {
        return new Intent(app, LifelogForegroundService.class).setAction(action);
    }

    private LifelogForegroundService armService() {
        return Robolectric.buildService(LifelogForegroundService.class)
                .withIntent(intent(LifelogForegroundService.ACTION_ARM))
                .create().startCommand(0, 0).get();
    }

    private void disarm(LifelogForegroundService service) {
        service.onStartCommand(intent(LifelogForegroundService.ACTION_DISARM), 0, 1);
    }

    private Notification postedNotification() {
        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        return shadowOf(manager).getNotification(NOTIFICATION_ID);
    }

    private List<EventEntry> autoArmEntries() {
        List<EventEntry> matches = new ArrayList<>();
        for (EventEntry entry : TriggerEventStore.forApp(app).entries()) {
            if (entry.details() != null
                    && entry.details().contains(WifiRejoinAutoArmer.EVENT_MARKER)) {
                matches.add(entry);
            }
        }
        return matches;
    }
}
