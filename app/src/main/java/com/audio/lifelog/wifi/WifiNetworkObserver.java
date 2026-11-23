package com.audio.lifelog.wifi;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;

import com.audio.lifelog.debounce.NetworkFilterEvent;
import com.audio.lifelog.permissions.PermissionChecks;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * The real on-device source of Wi-Fi network events for the optional whitelist. It owns a
 * {@link ConnectivityManager.NetworkCallback} for Wi-Fi networks, reads only the connected SSID
 * through {@link WifiSsidReader}, and dispatches a {@link NetworkFilterEvent} into the supplied sink.
 * In production that sink is {@code LifelogForegroundService::dispatch} — the same public seam a
 * test uses. The domain owns the allow/disallow decision; this class makes none.
 *
 * <p>No INTERNET permission, cloud call, analytics or proprietary SDK is involved: this is a local
 * SSID lookup. The producer never requests a permission; fine location is needed to read an SSID on
 * API 31+, and is requested only by Settings at enable time. With no grant the observer reports a
 * disconnected network, so the app stays usable but cannot allow a network it cannot identify.
 *
 * <p>The service creates it only while the stored filter is on and activates it only while armed.
 * It emits on change (including loss of the network), so a steady whitelisted connection needs no
 * periodic re-assertion: the domain keeps that steady condition latched across session boundaries.
 */
public final class WifiNetworkObserver {
    private final Context context;
    private final ConnectivityManager connectivity;
    private final WifiSsidReader ssids;
    private final Consumer<NetworkFilterEvent> sink;
    private final ConnectivityManager.NetworkCallback callback =
            new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    publishCurrent();
                }

                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    // onAvailable can fire before WifiInfo has the SSID; a capability refresh is
                    // the normal second chance to read it. Emission is change-only.
                    publishCurrent();
                }

                @Override
                public void onLost(Network network) {
                    emit(NetworkFilterEvent.disconnected());
                }
            };

    private boolean active;
    private boolean hasPublished;
    private String lastSsid;

    public WifiNetworkObserver(Context context, Consumer<NetworkFilterEvent> sink) {
        this.context = Objects.requireNonNull(context, "context").getApplicationContext();
        this.sink = Objects.requireNonNull(sink, "sink");
        this.ssids = new WifiSsidReader(this.context);
        Object service = this.context.getSystemService(Context.CONNECTIVITY_SERVICE);
        this.connectivity = service instanceof ConnectivityManager
                ? (ConnectivityManager) service : null;
    }

    /** Idempotently registers or unregisters the on-device network callback. */
    public synchronized void setActive(boolean enabled) {
        if (enabled == active) {
            return;
        }
        if (!enabled) {
            unregister();
            active = false;
            hasPublished = false;
            lastSsid = null;
            return;
        }
        if (connectivity == null) {
            return; // a device without ConnectivityManager cannot observe networks
        }
        NetworkRequest request = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build();
        connectivity.registerNetworkCallback(request, callback);
        active = true;
        publishCurrent();
    }

    /** True only while a real network callback is registered. Observable, not a second gate. */
    public synchronized boolean isActive() {
        return active;
    }

    /** Re-reads the current SSID after the saved whitelist or the permission grant changes. */
    public synchronized void publishCurrent() {
        if (!active) {
            return;
        }
        String ssid = ssids.currentSsid(PermissionChecks.hasFineLocation(context));
        emit(ssid == null ? NetworkFilterEvent.disconnected()
                : NetworkFilterEvent.connectedTo(ssid));
    }

    private synchronized void emit(NetworkFilterEvent event) {
        if (hasPublished && Objects.equals(lastSsid, event.ssid())) {
            return;
        }
        hasPublished = true;
        lastSsid = event.ssid();
        sink.accept(event);
    }

    private void unregister() {
        if (connectivity != null) {
            connectivity.unregisterNetworkCallback(callback);
        }
    }
}
