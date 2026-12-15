package com.audio.lifelog.audiocapture;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;

import com.audio.lifelog.permissions.PermissionChecks;
import com.audio.lifelog.wifi.WifiSsidReader;

import java.util.Objects;

/**
 * The one production source of record-time network and battery tags.
 *
 * <p><strong>Network name.</strong> The SSID is read through {@link WifiSsidReader}, the same reader
 * the live {@code WifiNetworkObserver} and the settings "add current network" action use. It is
 * queried only when fine location is <em>already</em> granted and Wi-Fi is enabled; this class never
 * calls {@code requestPermissions}. Location is declared as optional and is requested only by
 * Settings after the user enables the Wi-Fi filter and confirms the explanation, so with the filter
 * off no prompt can appear here. A denied grant yields {@link #SSID_NOT_AVAILABLE}; Wi-Fi off, no
 * Wi-Fi service, a disconnected network or the OS {@code <unknown ssid>} placeholder (which the
 * reader normalises to null on this app's API 31+ minimum) yields {@link #SSID_WIFI_NOT_CONNECTED}.
 * Neither case writes a blank string or a guessed name.
 *
 * <p><strong>Battery impact.</strong> The observable proxy is the charging state exposed by the
 * platform {@link BatteryManager#isCharging()} helper (API 23+; minSdk 31 here). Unit: charging
 * state, a two-valued categorical — {@link #CHARGING} when the device reports it is charging,
 * {@link #ON_BATTERY} otherwise. It is sampled at finalization; no drain figure is inferred or
 * invented. If the platform exposes no battery manager at all, {@link #BATTERY_NOT_AVAILABLE} is
 * persisted.
 *
 * <p>No device evidence is claimed by this class: on a device it is a local framework read with a
 * normal permission for battery state and an already-granted optional permission for SSID.
 */
public final class AndroidContextTagSource implements ContextTagSource {
    public static final String SSID_NOT_AVAILABLE = "Not available (permission not granted)";
    public static final String SSID_WIFI_NOT_CONNECTED = "Not available (Wi-Fi not connected)";
    public static final String BATTERY_NOT_AVAILABLE = "Not available (battery state unavailable)";
    public static final String CHARGING = "Charging (plugged in)";
    public static final String ON_BATTERY = "On battery (unplugged)";

    private final Context context;
    private final WifiSsidReader ssids;
    private final WifiManager wifi;
    private final BatteryManager battery;

    public AndroidContextTagSource(Context context) {
        this.context = Objects.requireNonNull(context, "context");
        this.ssids = new WifiSsidReader(this.context);
        Object wifiService = this.context.getSystemService(Context.WIFI_SERVICE);
        this.wifi = wifiService instanceof WifiManager ? (WifiManager) wifiService : null;
        Object batteryService = this.context.getSystemService(Context.BATTERY_SERVICE);
        this.battery = batteryService instanceof BatteryManager ? (BatteryManager) batteryService : null;
    }

    @Override
    public String networkName() {
        if (!PermissionChecks.hasFineLocation(context)) {
            return SSID_NOT_AVAILABLE;
        }
        // Wi-Fi must actually be enabled before a cached SSID is trusted as a connected network.
        if (wifi == null || !wifi.isWifiEnabled()) {
            return SSID_WIFI_NOT_CONNECTED;
        }
        String ssid = ssids.currentSsid(true);
        return ssid == null ? SSID_WIFI_NOT_CONNECTED : ssid;
    }

    @Override
    public String batteryImpact() {
        if (battery == null) {
            return BATTERY_NOT_AVAILABLE;
        }
        return battery.isCharging() ? CHARGING : ON_BATTERY;
    }
}
