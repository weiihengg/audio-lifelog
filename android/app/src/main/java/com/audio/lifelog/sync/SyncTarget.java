package com.audio.lifelog.sync;

import com.audio.lifelog.settings.WorkstationAddress;

import java.util.Objects;

/** Concrete LAN destination for one upload; mDNS resolution is supplied by the next ticket. */
public final class SyncTarget {
    private static final SyncTarget UNRESOLVED = new SyncTarget("http", "", 0);

    private final String scheme;
    private final String host;
    private final int port;

    private SyncTarget(String scheme, String host, int port) {
        this.scheme = scheme;
        this.host = host;
        this.port = port;
    }

    public static SyncTarget of(String host, int port) {
        return of("http", host, port);
    }

    public static SyncTarget of(String scheme, String host, int port) {
        Objects.requireNonNull(scheme, "scheme");
        Objects.requireNonNull(host, "host");
        String normalizedScheme = scheme.trim().toLowerCase(java.util.Locale.ROOT);
        if (!"http".equals(normalizedScheme) && !"https".equals(normalizedScheme)) {
            throw new IllegalArgumentException("scheme must be http or https: " + scheme);
        }
        if (host.trim().isEmpty()) {
            throw new IllegalArgumentException("host must not be blank");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port must be in 1..65535: " + port);
        }
        return new SyncTarget(normalizedScheme, host.trim(), port);
    }

    public static SyncTarget unresolved() {
        return UNRESOLVED;
    }

    /** A complete manual override wins; AUTO_MDNS needs the worker's discovered address. */
    public static SyncTarget resolve(WorkstationAddress configured, SyncTarget discovered) {
        Objects.requireNonNull(configured, "configured");
        if (!configured.autoMdns()) {
            if (configured.host().isEmpty() || configured.port() == 0) {
                return UNRESOLVED;
            }
            return of(configured.scheme(), configured.host(), configured.port());
        }
        return discovered == null ? UNRESOLVED : discovered;
    }

    public String scheme() {
        return scheme;
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public boolean resolved() {
        return port != 0;
    }
}
