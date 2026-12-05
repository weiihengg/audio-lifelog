package com.audio.lifelog.settings;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Objects;

/** Workstation discovery choice: local mDNS by default, with an explicit scheme/host/port override. */
public final class WorkstationAddress {
    private static final WorkstationAddress AUTO = new WorkstationAddress(true, "http", "", 0);

    private final boolean autoMdns;
    private final String scheme;
    private final String host;
    private final int port;

    private WorkstationAddress(boolean autoMdns, String scheme, String host, int port) {
        this.autoMdns = autoMdns;
        this.scheme = scheme;
        this.host = host;
        this.port = port;
    }

    /** The default AUTO_MDNS mode (_lifelog._tcp.local), with no host or port override. */
    public static WorkstationAddress automatic() {
        return AUTO;
    }

    /** Manual mode chosen but no host/port entered yet; never used as a connection target. */
    public static WorkstationAddress manualUnconfigured() {
        return new WorkstationAddress(false, "http", "", 0);
    }

    /**
     * A complete manual override defaulting to {@code http}. Validation lives here so no consumer
     * can connect to a blank host or an out-of-range port.
     */
    public static WorkstationAddress manual(String host, int port) {
        return manual("http", host, port);
    }

    /** A complete manual override with explicit scheme ({@code http} or {@code https}). */
    public static WorkstationAddress manual(String scheme, String host, int port) {
        Objects.requireNonNull(scheme, "scheme");
        Objects.requireNonNull(host, "host");
        String normalizedScheme = scheme.trim().toLowerCase(Locale.ROOT);
        if (!"http".equals(normalizedScheme) && !"https".equals(normalizedScheme)) {
            throw new IllegalArgumentException("scheme must be http or https: " + scheme);
        }
        String trimmedHost = host.trim();
        if (trimmedHost.isEmpty()) {
            throw new IllegalArgumentException("manual host must not be blank");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port must be in 1..65535: " + port);
        }
        return new WorkstationAddress(false, normalizedScheme, trimmedHost, port);
    }

    /**
     * Parses flexible user input such as {@code 100.64.1.2:8765}, {@code http://100.64.1.2:8765},
     * {@code host.ts.net:8765}, or {@code https://domain.example.com[:port]}.
     */
    public static WorkstationAddress parse(String rawInput) {
        if (rawInput == null || rawInput.trim().isEmpty()) {
            throw new IllegalArgumentException("workstation endpoint must not be blank");
        }
        String trimmed = rawInput.trim();
        String candidate = trimmed.contains("://") ? trimmed : "http://" + trimmed;
        URI uri;
        try {
            uri = new URI(candidate);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("invalid workstation endpoint: " + rawInput, e);
        }
        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new IllegalArgumentException("missing scheme: " + rawInput);
        }
        String normalizedScheme = scheme.toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        if (host == null || host.trim().isEmpty()) {
            throw new IllegalArgumentException("missing host: " + rawInput);
        }
        int port = uri.getPort();
        if (port == -1) {
            if ("https".equals(normalizedScheme)) {
                port = 443;
            } else {
                throw new IllegalArgumentException("port is required for http endpoint: " + rawInput);
            }
        }
        return manual(normalizedScheme, host, port);
    }

    public boolean autoMdns() {
        return autoMdns;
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

    public String toUrlString() {
        if (autoMdns || host.isEmpty() || port == 0) {
            return "";
        }
        String authority = host.indexOf(':') >= 0 && !host.startsWith("[") ? "[" + host + "]" : host;
        return scheme + "://" + authority + ":" + port;
    }
}
