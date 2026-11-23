package com.audio.lifelog.settings;

import java.util.Objects;

/** Workstation discovery choice: local mDNS by default, with an explicit host/port override. */
public final class WorkstationAddress {
    private static final WorkstationAddress AUTO = new WorkstationAddress(true, "", 0);

    private final boolean autoMdns;
    private final String host;
    private final int port;

    private WorkstationAddress(boolean autoMdns, String host, int port) {
        this.autoMdns = autoMdns;
        this.host = host;
        this.port = port;
    }

    /** The default AUTO_MDNS mode (_lifelog._tcp.local), with no host or port override. */
    public static WorkstationAddress automatic() {
        return AUTO;
    }

    /** Manual mode chosen but no host/port entered yet; never used as a connection target. */
    public static WorkstationAddress manualUnconfigured() {
        return new WorkstationAddress(false, "", 0);
    }

    /**
     * A complete manual override. Validation lives here so no consumer can connect to a blank
     * host or an out-of-range port.
     */
    public static WorkstationAddress manual(String host, int port) {
        Objects.requireNonNull(host, "host");
        if (host.trim().isEmpty()) {
            throw new IllegalArgumentException("manual host must not be blank");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port must be in 1..65535: " + port);
        }
        return new WorkstationAddress(false, host.trim(), port);
    }

    public boolean autoMdns() {
        return autoMdns;
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }
}
