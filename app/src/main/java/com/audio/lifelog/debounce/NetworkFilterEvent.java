package com.audio.lifelog.debounce;

import java.util.Objects;

/**
 * One observed network state injected into the pure domain. The vocabulary is deliberately
 * platform-free: an Android adapter reads the connected SSID and supplies either a name or a
 * disconnect; the domain owns the whitelist decision. No Wi-Fi hardware, location permission or
 * cloud lookup is involved here.
 */
public final class NetworkFilterEvent implements DomainEvent {
    private static final NetworkFilterEvent DISCONNECTED = new NetworkFilterEvent(null);

    private final String ssid;

    private NetworkFilterEvent(String ssid) {
        this.ssid = ssid;
    }

    /** A Wi-Fi network with the supplied (already normalized) SSID. */
    public static NetworkFilterEvent connectedTo(String ssid) {
        Objects.requireNonNull(ssid, "ssid");
        if (ssid.trim().isEmpty()) {
            throw new IllegalArgumentException("SSID must not be blank");
        }
        return new NetworkFilterEvent(ssid);
    }

    /** No Wi-Fi connection, or an SSID the platform would not disclose. */
    public static NetworkFilterEvent disconnected() {
        return DISCONNECTED;
    }

    /** Null exactly when there is no usable SSID. */
    public String ssid() {
        return ssid;
    }

    public boolean isConnected() {
        return ssid != null;
    }

    @Override
    public String toString() {
        return isConnected() ? "NetworkFilterEvent(" + ssid + ")"
                : "NetworkFilterEvent(disconnected)";
    }
}
