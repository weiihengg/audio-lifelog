package com.audio.lifelog.settings;

import com.audio.lifelog.sync.LocalHostPolicy;

import java.net.URI;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Parses and strictly validates a zero-cloud Workstation pairing QR payload
 * ({@code {"url":..., "token":..., "cert_sha256":...}}).
 *
 * <p>Uses a strict dependency-free JSON object parser (no regex extraction) to reject duplicate
 * keys, nested objects, trailing garbage, oversized payloads, URL userinfo/query/fragment smuggling,
 * control characters, and missing tokens.
 */
public final class PairingQrPayload {
    public static final int MAX_PAYLOAD_LENGTH = 4096;
    public static final int MAX_TOKEN_LENGTH = 256;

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
        if (rawJson.length() > MAX_PAYLOAD_LENGTH) {
            throw new IllegalArgumentException("QR payload exceeds maximum allowed size");
        }
        Map<String, String> fields = parseFlatJsonObject(rawJson);

        String url = fields.get("url");
        if (url == null || url.trim().isEmpty()) {
            throw new IllegalArgumentException("QR payload missing 'url' field");
        }
        String trimmedUrl = url.trim();
        if (!trimmedUrl.regionMatches(true, 0, "http://", 0, 7)
                && !trimmedUrl.regionMatches(true, 0, "https://", 0, 8)) {
            throw new IllegalArgumentException("QR 'url' must start with http:// or https://");
        }

        URI uri;
        try {
            uri = URI.create(trimmedUrl);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("QR payload contains an invalid 'url'", e);
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("QR 'url' must not contain credentials");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("QR 'url' must not contain query or fragment parameters");
        }
        String path = uri.getRawPath();
        if (path != null && !path.isEmpty() && !"/".equals(path)) {
            throw new IllegalArgumentException("QR 'url' must not contain a path");
        }

        String token = fields.get("token");
        if (token == null || token.trim().isEmpty()) {
            throw new IllegalArgumentException("QR payload missing 'token' field");
        }
        String trimmedToken = token.trim();
        if (trimmedToken.length() > MAX_TOKEN_LENGTH || !isVisibleAscii(trimmedToken)) {
            throw new IllegalArgumentException("QR payload has invalid 'token' value");
        }

        String certSha256 = fields.containsKey("cert_sha256")
                ? fields.get("cert_sha256").trim().toLowerCase(Locale.ROOT)
                : "";
        if (!certSha256.isEmpty() && !isValidSha256Hex(certSha256)) {
            throw new IllegalArgumentException("QR payload has invalid 'cert_sha256' fingerprint");
        }

        WorkstationAddress address = WorkstationAddress.parse(trimmedUrl);
        if (!LocalHostPolicy.isAllowed(address.scheme(), address.host(), trimmedToken)) {
            throw new IllegalArgumentException("QR endpoint rejected by transport security policy");
        }
        return new PairingQrPayload(address, trimmedToken, certSha256);
    }

    private static boolean isVisibleAscii(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            // RFC 9110 HTTP header token safety: printable visible ASCII only (0x21..0x7E).
            if (c < 0x21 || c > 0x7E) {
                return false;
            }
        }
        return true;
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

    /**
     * Parses a strict flat JSON object mapping string keys to string values. Rejects duplicate keys,
     * nested objects/arrays, unquoted keys, non-string values, invalid escapes, and trailing data.
     */
    static Map<String, String> parseFlatJsonObject(String input) {
        JsonCursor cursor = new JsonCursor(input);
        cursor.skipWhitespace();
        cursor.expect('{');
        cursor.skipWhitespace();

        Map<String, String> result = new HashMap<>();
        if (cursor.peek() == '}') {
            cursor.pos++;
            cursor.skipWhitespace();
            if (!cursor.isAtEnd()) {
                throw new IllegalArgumentException("QR payload has trailing characters after JSON object");
            }
            return result;
        }

        while (true) {
            cursor.skipWhitespace();
            String key = cursor.readString();
            if (result.containsKey(key)) {
                throw new IllegalArgumentException("QR payload contains duplicate key '" + key + "'");
            }
            cursor.skipWhitespace();
            cursor.expect(':');
            cursor.skipWhitespace();
            String value = cursor.readString();
            result.put(key, value);
            cursor.skipWhitespace();
            if (cursor.isAtEnd()) {
                throw new IllegalArgumentException("QR payload JSON object is unterminated");
            }
            char next = cursor.peek();
            if (next == ',') {
                cursor.pos++;
                continue;
            }
            if (next == '}') {
                cursor.pos++;
                break;
            }
            throw new IllegalArgumentException("QR payload must be a valid JSON object");
        }

        cursor.skipWhitespace();
        if (!cursor.isAtEnd()) {
            throw new IllegalArgumentException("QR payload has trailing characters after JSON object");
        }
        return result;
    }

    private static final class JsonCursor {
        private final String s;
        private int pos;

        private JsonCursor(String s) {
            this.s = s;
        }

        boolean isAtEnd() {
            return pos >= s.length();
        }

        char peek() {
            if (isAtEnd()) {
                throw new IllegalArgumentException("Unexpected end of QR JSON payload");
            }
            return s.charAt(pos);
        }

        void skipWhitespace() {
            while (!isAtEnd()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        void expect(char expected) {
            if (isAtEnd() || s.charAt(pos) != expected) {
                throw new IllegalArgumentException("QR payload must be a JSON object");
            }
            pos++;
        }

        String readString() {
            if (isAtEnd() || s.charAt(pos) != '"') {
                throw new IllegalArgumentException("QR payload keys and values must be JSON strings");
            }
            pos++;
            StringBuilder out = new StringBuilder();
            while (!isAtEnd()) {
                char c = s.charAt(pos++);
                if (c == '"') {
                    return out.toString();
                }
                if (c < 0x20) {
                    throw new IllegalArgumentException("QR payload contains unescaped control character");
                }
                if (c == '\\') {
                    if (isAtEnd()) {
                        throw new IllegalArgumentException("Unterminated escape sequence in QR JSON");
                    }
                    char esc = s.charAt(pos++);
                    switch (esc) {
                        case '"':
                        case '\\':
                        case '/':
                            out.append(esc);
                            break;
                        case 'b':
                            out.append('\b');
                            break;
                        case 'f':
                            out.append('\f');
                            break;
                        case 'n':
                            out.append('\n');
                            break;
                        case 'r':
                            out.append('\r');
                            break;
                        case 't':
                            out.append('\t');
                            break;
                        case 'u':
                            if (pos + 4 > s.length()) {
                                throw new IllegalArgumentException("Invalid unicode escape in QR JSON");
                            }
                            int codeUnit = parseHexCodeUnit(s.substring(pos, pos + 4));
                            pos += 4;
                            if (Character.isHighSurrogate((char) codeUnit)) {
                                if (pos + 6 > s.length()
                                        || s.charAt(pos) != '\\'
                                        || s.charAt(pos + 1) != 'u') {
                                    throw new IllegalArgumentException("Unpaired surrogate in QR JSON");
                                }
                                int low = parseHexCodeUnit(s.substring(pos + 2, pos + 6));
                                if (!Character.isLowSurrogate((char) low)) {
                                    throw new IllegalArgumentException("Unpaired surrogate in QR JSON");
                                }
                                pos += 6;
                                out.append((char) codeUnit).append((char) low);
                            } else if (Character.isLowSurrogate((char) codeUnit)) {
                                throw new IllegalArgumentException("Unpaired surrogate in QR JSON");
                            } else {
                                out.append((char) codeUnit);
                            }
                            break;
                        default:
                            throw new IllegalArgumentException("Unsupported escape sequence in QR JSON");
                    }
                } else {
                    out.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated string in QR JSON payload");
        }
    }

    private static int parseHexCodeUnit(String hex) {
        for (int i = 0; i < hex.length(); i++) {
            char h = hex.charAt(i);
            boolean valid = (h >= '0' && h <= '9')
                    || (h >= 'a' && h <= 'f')
                    || (h >= 'A' && h <= 'F');
            if (!valid) {
                throw new IllegalArgumentException("Invalid unicode escape in QR JSON");
            }
        }
        return Integer.parseInt(hex, 16);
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
