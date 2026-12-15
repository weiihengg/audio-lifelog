package com.audio.lifelog.settings;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Workstation discovery choice: local mDNS by default, with an explicit scheme/host/port override. */
public final class WorkstationAddress {
    public static final int DEFAULT_HTTP_PORT = 8765;
    public static final int DEFAULT_HTTPS_PORT = 443;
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
     * A complete manual override. Validation lives here so no consumer can connect to a blank
     * host or an out-of-range port.
     */
    public static WorkstationAddress manual(String host, int port) {
        return manual("http", host, port);
    }

    public static WorkstationAddress manual(String scheme, String host, int port) {
        Objects.requireNonNull(scheme, "scheme");
        Objects.requireNonNull(host, "host");
        String normalizedScheme = scheme.trim().toLowerCase(Locale.ROOT);
        if (!"http".equals(normalizedScheme) && !"https".equals(normalizedScheme)) {
            throw new IllegalArgumentException("scheme must be http or https: " + scheme);
        }
        if (host.trim().isEmpty()) {
            throw new IllegalArgumentException("manual host must not be blank");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port must be in 1..65535: " + port);
        }
        return new WorkstationAddress(false, normalizedScheme, host.trim(), port);
    }

    /**
     * Parses flexible user input such as {@code 100.64.0.1:8765}, {@code http://my-mac.ts.net:8765},
     * or {@code https://lifelog.example.com}.
     */
    public static WorkstationAddress parse(String rawInput) {
        Objects.requireNonNull(rawInput, "rawInput");
        String trimmed = rawInput.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Workstation address must not be blank");
        }
        String withScheme = trimmed.contains("://") ? trimmed : "http://" + trimmed;
        URI uri = URI.create(withScheme);
        String scheme = uri.getScheme() == null ? "http" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        if (host == null || host.trim().isEmpty()) {
            throw new IllegalArgumentException("Invalid workstation host in: " + rawInput);
        }
        int port = uri.getPort();
        if (port == -1) {
            port = "https".equals(scheme) ? DEFAULT_HTTPS_PORT : DEFAULT_HTTP_PORT;
        }
        return manual(scheme, host, port);
    }

    /** Pairing payload decoded from the Desktop Workstation QR code. */
    public static final class PairingPayload {
        public final WorkstationAddress address;
        public final String token;

        public PairingPayload(WorkstationAddress address, String token) {
            this.address = address;
            this.token = token;
        }
    }

    public static PairingPayload parsePairingQr(String jsonPayload) {
        Objects.requireNonNull(jsonPayload, "jsonPayload");
        String trimmed = jsonPayload.trim();
        String url = extractJsonStringField(trimmed, "url");
        String token = extractJsonStringField(trimmed, "token");
        if (url.isEmpty() || token.isEmpty()) {
            throw new IllegalArgumentException("QR payload must include non-empty url and token");
        }
        return new PairingPayload(parse(url), token);
    }

    private static String extractJsonStringField(String json, String key) {
        Pattern pattern = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"");
        Matcher matcher = pattern.matcher(json);
        return matcher.find() ? matcher.group(1).trim() : "";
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
}
