package com.audio.lifelog.settings;

import com.audio.lifelog.sync.LocalHostPolicy;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses and validates a zero-cloud Workstation pairing QR payload ({@code {"url":..., "token":...}}).
 */
public final class PairingQrPayload {
    private static final Pattern URL_FIELD = Pattern.compile("\"url\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern TOKEN_FIELD = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]*)\"");

    private final WorkstationAddress address;
    private final String token;

    private PairingQrPayload(WorkstationAddress address, String token) {
        this.address = Objects.requireNonNull(address, "address");
        this.token = Objects.requireNonNull(token, "token");
    }

    public static PairingQrPayload parse(String rawJson) {
        if (rawJson == null) {
            throw new IllegalArgumentException("QR payload must not be null");
        }
        String trimmed = rawJson.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            throw new IllegalArgumentException("QR payload must be a JSON object");
        }
        Matcher urlMatcher = URL_FIELD.matcher(trimmed);
        if (!urlMatcher.find()) {
            throw new IllegalArgumentException("QR payload missing 'url' field");
        }
        String url = urlMatcher.group(1);
        Matcher tokenMatcher = TOKEN_FIELD.matcher(trimmed);
        String token = tokenMatcher.find() ? tokenMatcher.group(1) : "";
        WorkstationAddress address = WorkstationAddress.parse(url);
        if (!LocalHostPolicy.isAllowed(address.scheme(), address.host(), token)) {
            throw new IllegalArgumentException("QR endpoint rejected by transport security policy");
        }
        return new PairingQrPayload(address, token);
    }

    public WorkstationAddress address() {
        return address;
    }

    public String token() {
        return token;
    }
}
