package com.audio.lifelog.events;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.json.JsonText;

import java.util.HashMap;
import java.util.Map;

/** Deterministic single-line JSON codec for one {@link EventEntry}; no Android dependency. */
final class EventJsonLine {
    private EventJsonLine() {
    }

    static String write(EventEntry entry) {
        StringBuilder json = new StringBuilder(192).append('{');
        field(json, "timestampUtc", Long.toString(entry.timestampUtc()), true);
        field(json, "eventType", quoteOrNull(nameOrNull(entry.eventType())), false);
        field(json, "fromState", quoteOrNull(nameOrNull(entry.fromState())), false);
        field(json, "toState", quoteOrNull(nameOrNull(entry.toState())), false);
        field(json, "reason", quoteOrNull(entry.reason()), false);
        field(json, "batteryPct", entry.batteryPct() == null
                ? "null" : Integer.toString(entry.batteryPct()), false);
        field(json, "details", quoteOrNull(entry.details()), false);
        return json.append('}').toString();
    }

    static EventEntry read(String line) {
        Cursor cursor = new Cursor(line);
        Map<String, Object> fields = new HashMap<>();
        cursor.expect('{');
        cursor.skipWhitespace();
        if (cursor.peek() != '}') {
            while (true) {
                cursor.skipWhitespace();
                String key = cursor.readQuoted();
                cursor.skipWhitespace();
                cursor.expect(':');
                cursor.skipWhitespace();
                if (cursor.peek() == '"') {
                    fields.put(key, cursor.readQuoted());
                } else if (cursor.consumes("null")) {
                    fields.put(key, null);
                } else {
                    fields.put(key, Long.valueOf(cursor.readNumber()));
                }
                cursor.skipWhitespace();
                char separator = cursor.next();
                if (separator == '}') {
                    break;
                }
                if (separator != ',') {
                    throw new IllegalArgumentException("malformed event line: " + line);
                }
            }
        } else {
            cursor.next();
        }
        cursor.skipWhitespace();
        if (cursor.hasNext()) {
            throw new IllegalArgumentException("trailing content in event line: " + line);
        }
        long timestamp = numberField(fields, "timestampUtc");
        EventType type = EventType.valueOf(stringField(fields, "eventType"));
        Long battery = numberFieldOrNull(fields, "batteryPct");
        return new EventEntry(timestamp, type, stateField(fields.get("fromState")),
                stateField(fields.get("toState")), (String) fields.get("reason"),
                battery == null ? null : battery.intValue(), (String) fields.get("details"));
    }

    private static State stateField(Object value) {
        return value == null ? null : State.valueOf((String) value);
    }

    private static String stringField(Map<String, Object> fields, String key) {
        Object value = fields.get(key);
        if (!(value instanceof String)) {
            throw new IllegalArgumentException("missing string field " + key);
        }
        return (String) value;
    }

    private static long numberField(Map<String, Object> fields, String key) {
        Long value = numberFieldOrNull(fields, key);
        if (value == null) {
            throw new IllegalArgumentException("missing number field " + key);
        }
        return value;
    }

    private static Long numberFieldOrNull(Map<String, Object> fields, String key) {
        Object value = fields.get(key);
        return value instanceof Long ? (Long) value : null;
    }

    private static String nameOrNull(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static String quoteOrNull(String value) {
        return value == null ? null : JsonText.quote(value);
    }

    private static void field(StringBuilder json, String key, String value, boolean first) {
        if (!first) {
            json.append(',');
        }
        json.append('"').append(key).append("\":");
        json.append(value);
    }

    /** Minimal cursor over our own single-line form, including its escape sequence. */
    private static final class Cursor {
        private final String text;
        private int index;

        Cursor(String text) {
            this.text = text;
        }

        boolean hasNext() {
            return index < text.length();
        }

        char peek() {
            if (!hasNext()) {
                throw new IllegalArgumentException("truncated event line: " + text);
            }
            return text.charAt(index);
        }

        char next() {
            char ch = peek();
            index++;
            return ch;
        }

        void expect(char expected) {
            if (next() != expected) {
                throw new IllegalArgumentException("expected " + expected + " in: " + text);
            }
        }

        void skipWhitespace() {
            while (hasNext() && Character.isWhitespace(text.charAt(index))) {
                index++;
            }
        }

        boolean consumes(String token) {
            if (!text.startsWith(token, index)) {
                return false;
            }
            index += token.length();
            return true;
        }

        String readQuoted() {
            expect('"');
            StringBuilder value = new StringBuilder();
            while (true) {
                char ch = next();
                if (ch == '"') {
                    return value.toString();
                }
                if (ch != '\\') {
                    value.append(ch);
                    continue;
                }
                char escaped = next();
                switch (escaped) {
                    case 'n':
                        value.append('\n');
                        break;
                    case 'r':
                        value.append('\r');
                        break;
                    case 't':
                        value.append('\t');
                        break;
                    case 'u':
                        if (index + 4 > text.length()) {
                            throw new IllegalArgumentException("truncated escape in: " + text);
                        }
                        value.append((char) Integer.parseInt(text.substring(index, index + 4), 16));
                        index += 4;
                        break;
                    default:
                        value.append(escaped);
                }
            }
        }

        long readNumber() {
            int start = index;
            while (hasNext() && (Character.isDigit(peek()) || peek() == '-')) {
                index++;
            }
            if (start == index) {
                throw new IllegalArgumentException("expected number in: " + text);
            }
            return Long.parseLong(text.substring(start, index));
        }
    }
}
