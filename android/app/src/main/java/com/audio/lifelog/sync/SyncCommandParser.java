package com.audio.lifelog.sync;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Strict, dependency-free JSON parser for {@code GET /api/v1/phone/sync-command}.
 * Rejects malformed JSON, unknown actions, non-array {@code session_ids}, and unsafe session IDs.
 */
public final class SyncCommandParser {
    private static final int MAX_SESSION_IDS = 5_000;
    private static final int MAX_SESSION_ID_LEN = 128;
    private static final int MAX_INPUT_CHARS = 1024 * 1024; // 1 MiB cap against hostile responses

    private final String input;
    private int pos;

    private SyncCommandParser(String input) {
        this.input = input;
        this.pos = 0;
    }

    public static SyncCommand parse(String json) {
        if (json == null) {
            throw new IllegalArgumentException("sync command JSON is null");
        }
        if (json.length() > MAX_INPUT_CHARS) {
            throw new IllegalArgumentException("sync command JSON exceeds maximum length");
        }
        SyncCommandParser parser = new SyncCommandParser(json);
        SyncCommand cmd = parser.parseObject();
        parser.skipWhitespace();
        if (parser.pos != parser.input.length()) {
            throw new IllegalArgumentException("trailing content at index " + parser.pos);
        }
        return cmd;
    }

    private SyncCommand parseObject() {
        skipWhitespace();
        expect('{');
        String action = null;
        List<String> sessionIds = Collections.emptyList();

        skipWhitespace();
        if (peek('}')) {
            pos++;
            throw new IllegalArgumentException("missing required 'action' field");
        }

        while (true) {
            skipWhitespace();
            String key = parseString();
            skipWhitespace();
            expect(':');
            skipWhitespace();
            if ("action".equals(key)) {
                action = parseString();
            } else if ("session_ids".equals(key)) {
                sessionIds = parseStringArray();
            } else {
                throw new IllegalArgumentException("unexpected field: " + key);
            }
            skipWhitespace();
            if (peek('}')) {
                pos++;
                break;
            }
            expect(',');
        }

        if (action == null) {
            throw new IllegalArgumentException("missing required 'action' field");
        }
        return new SyncCommand(action, sessionIds);
    }

    private List<String> parseStringArray() {
        expect('[');
        skipWhitespace();
        if (peek(']')) {
            pos++;
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<>();
        while (true) {
            skipWhitespace();
            String id = parseString();
            validateSessionId(id);
            if (out.size() >= MAX_SESSION_IDS) {
                throw new IllegalArgumentException("too many session_ids");
            }
            out.add(id);
            skipWhitespace();
            if (peek(']')) {
                pos++;
                return out;
            }
            expect(',');
        }
    }

    private static void validateSessionId(String id) {
        if (id.isEmpty() || id.length() > MAX_SESSION_ID_LEN) {
            throw new IllegalArgumentException("invalid session_id length");
        }
        if (id.startsWith(".") || id.contains("..") || id.indexOf('/') >= 0 || id.indexOf('\\') >= 0) {
            throw new IllegalArgumentException("unsafe session_id: " + id);
        }
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            boolean safe = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.';
            if (!safe) {
                throw new IllegalArgumentException("unsafe character in session_id");
            }
        }
    }

    private String parseString() {
        expect('"');
        StringBuilder sb = new StringBuilder();
        while (pos < input.length()) {
            char c = input.charAt(pos++);
            if (c == '"') {
                return sb.toString();
            }
            if (c == '\\') {
                if (pos >= input.length()) {
                    throw new IllegalArgumentException("unterminated escape sequence");
                }
                char esc = input.charAt(pos++);
                switch (esc) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        if (pos + 4 > input.length()) {
                            throw new IllegalArgumentException("truncated unicode escape");
                        }
                        String hex = input.substring(pos, pos + 4);
                        try {
                            sb.append((char) Integer.parseInt(hex, 16));
                        } catch (NumberFormatException e) {
                            throw new IllegalArgumentException("invalid unicode escape: \\u" + hex, e);
                        }
                        pos += 4;
                        break;
                    default:
                        throw new IllegalArgumentException("invalid escape: \\" + esc);
                }
            } else if (c < 0x20) {
                throw new IllegalArgumentException("unescaped control character in string");
            } else {
                sb.append(c);
            }
        }
        throw new IllegalArgumentException("unterminated string");
    }

    private void skipWhitespace() {
        while (pos < input.length()) {
            char c = input.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                pos++;
            } else {
                break;
            }
        }
    }

    private boolean peek(char expected) {
        return pos < input.length() && input.charAt(pos) == expected;
    }

    private void expect(char expected) {
        if (pos >= input.length() || input.charAt(pos) != expected) {
            throw new IllegalArgumentException(
                    "expected '" + expected + "' at index " + pos);
        }
        pos++;
    }
}
