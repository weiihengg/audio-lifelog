package com.audio.lifelog.wifi;

import android.content.Context;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;

import java.util.Objects;

/**
 * The one place that turns Android's {@code WifiInfo} into a plain SSID string. Both the live
 * network observer and the settings screen's one-tap "add current network" action use it, so
 * quoting and placeholder handling cannot drift between display and guard decisions.
 *
 * <p>Reading an SSID on API 31+ requires fine location; this class never requests it. A missing
 * grant, a missing Wi-Fi service or an OS security exception all degrade to "no SSID", which the
 * domain treats as a disconnected/unknown network — never as an allowed one.
 */
public final class WifiSsidReader {
    private static final String UNKNOWN_SSID = "<unknown ssid>";

    private final WifiManager wifi;

    public WifiSsidReader(Context context) {
        Object service = Objects.requireNonNull(context, "context")
                .getSystemService(Context.WIFI_SERVICE);
        this.wifi = service instanceof WifiManager ? (WifiManager) service : null;
    }

    /**
     * @param locationGranted whether fine location is currently granted; checked by the caller so
     *                        the same reader serves both the settings screen and the observer
     * @return the normalized SSID, or null when none can be read
     */
    public String currentSsid(boolean locationGranted) {
        if (!locationGranted || wifi == null) {
            return null;
        }
        try {
            WifiInfo info = wifi.getConnectionInfo();
            return info == null ? null : normalize(info.getSSID());
        } catch (SecurityException denied) {
            return null;
        }
    }

    static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String ssid = raw.trim();
        if (ssid.length() >= 2 && ssid.startsWith("\"") && ssid.endsWith("\"")) {
            ssid = ssid.substring(1, ssid.length() - 1);
        }
        if (ssid.isEmpty() || UNKNOWN_SSID.equalsIgnoreCase(ssid)) {
            return null;
        }
        return ssid;
    }
}
