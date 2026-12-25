package com.audio.lifelog.settings;

import com.audio.lifelog.sync.LocalHostPolicy;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses and validates a zero-cloud Workstation pairing QR payload
 * ({@code {"url":..., "token":..., "cert_sha256":...}}).
 */
public final class PairingQrPayload {
    private static final Pattern URL_FIELD = Pattern.compile("\"url\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern TOKEN_FIELD = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern CERT_SHA256_FIELD =
            Pattern.compile("\"cert_sha256\"\\s*:\\s*\"([^\"]*)\"");

    private final WorkstationAddress address;
    private final String token;
    private final String certSha256;

    private PairingQrPayload(WorkstationAddress address, String token, String certSha256) {
        this.address = Objects.requireNonNull(address, "address");
        this.token = Objects.requireNonNull(token, "token");
        this.certSha256 = certSha256 == null ? "" : certSha256;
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
        Matcher certMatcher = CERT_SHA256_FIELD.matcher(trimmed);
        String certSha256 = certMatcher.find()
                ? certMatcher.group(1).trim().toLowerCase(Locale.ROOT)
                : "";
        if (!certSha256.isEmpty() && !isValidSha256Hex(certSha256)) {
            throw new IllegalArgumentException("QR payload has invalid 'cert_sha256' fingerprint");
        }
        WorkstationAddress address = WorkstationAddress.parse(url);
        if (!LocalHostPolicy.isAllowed(address.scheme(), address.host(), token)) {
            throw new IllegalArgumentException("QR endpoint rejected by transport security policy");
        }
        return new PairingQrPayload(address, token, certSha256);
    }

    private static boolean isValidSha256Hex(String value) {
        if (value.length() != 64) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) {
                return false;
            }
        }
        return true;
    }

    public WorkstationAddress address() {
        return address;
    }

    public String token() {
        return token;
    }

    public String certSha256() {
        return certSha256;
    }
}
