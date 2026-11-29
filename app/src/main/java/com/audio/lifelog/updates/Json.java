package com.audio.lifelog.updates;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small strict JSON reader for the two documents the update check consumes: the GitHub release
 * response and its version.json asset. It deliberately supports only the JSON shapes those
 * documents use, so malformed input is rejected rather than silently defaulted. No Android
 * framework class is involved, which keeps the UpdateChecker seam a pure JVM module.
 */
public final class Json {
    private final String source;
    private int index;

    private Json(String source) {
        this.source = source;
    }

    public static Object parse(String source) {
        if (source == null) {
            throw new IllegalArgumentException("JSON text is null");
        }
        Json reader = new Json(source);
        Object value = reader.readValue();
        reader.skipWhitespace();
        if (reader.index != reader.source.length()) {
            throw reader.fail("trailing content");
        }
        return value;
    }

    public static Map<String, Object> asObject(Object value, String label) {
        if (!(value instanceof Map)) {
            throw new IllegalArgumentException(label + " must be a JSON object");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> object = (Map<String, Object>) value;
        return object;
    }

    public static List<Object> asArray(Object value, String label) {
        if (!(value instanceof List)) {
            throw new IllegalArgumentException(label + " must be a JSON array");
        }
        @SuppressWarnings("unchecked")
        List<Object> array = (List<Object>) value;
        return array;
    }

    /** Reads a required non-empty string field; absent, empty or wrong-typed values are rejected. */
    public static String requiredString(Map<String, Object> object, String key) {
        Object value = object.get(key);
        if (!(value instanceof String) || ((String) value).isEmpty()) {
            throw new IllegalArgumentException(key + " must be a non-empty string");
        }
        return (String) value;
    }

    /** Reads a required integer field. Decimal and exponential numbers are not version codes. */
    public static long requiredInteger(Map<String, Object> object, String key) {
        Object value = object.get(key);
        if (!(value instanceof Long)) {
            throw new IllegalArgumentException(key + " must be an integer");
        }
        return (Long) value;
    }

    private Object readValue() {
        skipWhitespace();
        if (index >= source.length()) {
            throw fail("unexpected end of JSON");
        }
        char c = source.charAt(index);
        switch (c) {
            case '{':
                return readObject();
            case '[':
                return readArray();
            case '"':
                return readString();
            case 't':
                readKeyword("true");
                return Boolean.TRUE;
            case 'f':
                readKeyword("false");
                return Boolean.FALSE;
            case 'n':
                readKeyword("null");
                return null;
            default:
                if (c == '-' || (c >= '0' && c <= '9')) {
                    return readNumber();
                }
                throw fail("unexpected character '" + c + "'");
        }
    }

    private Map<String, Object> readObject() {
        expect('{');
        Map<String, Object> object = new LinkedHashMap<>();
        skipWhitespace();
        if (consume('}')) {
            return object;
        }
        while (true) {
            skipWhitespace();
            if (index >= source.length() || source.charAt(index) != '"') {
                throw fail("expected object key");
            }
            String key = readString();
            skipWhitespace();
            expect(':');
            object.put(key, readValue());
            skipWhitespace();
            if (consume('}')) {
                return object;
            }
            expect(',');
        }
    }

    private List<Object> readArray() {
        expect('[');
        List<Object> array = new ArrayList<>();
        skipWhitespace();
        if (consume(']')) {
            return array;
        }
        while (true) {
            array.add(readValue());
            skipWhitespace();
            if (consume(']')) {
                return array;
            }
            expect(',');
        }
    }

    private String readString() {
        expect('"');
        StringBuilder out = new StringBuilder();
        while (index < source.length()) {
            char c = source.charAt(index++);
            if (c == '"') {
                return out.toString();
            }
            if (c == '\\') {
                if (index >= source.length()) {
                    throw fail("unterminated escape");
                }
                char escaped = source.charAt(index++);
                switch (escaped) {
                    case '"': out.append('"'); break;
                    case '\\': out.append('\\'); break;
                    case '/': out.append('/'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'n': out.append('\n'); break;
                    case 'r': out.append('\r'); break;
                    case 't': out.append('\t'); break;
                    case 'u': out.append(readUnicodeEscape()); break;
                    default: throw fail("invalid escape '\\" + escaped + "'");
                }
            } else if (c < 0x20) {
                throw fail("unescaped control character in string");
            } else {
                out.append(c);
            }
        }
        throw fail("unterminated string");
    }

    private char readUnicodeEscape() {
        if (index + 4 > source.length()) {
            throw fail("truncated unicode escape");
        }
        String hex = source.substring(index, index + 4);
        index += 4;
        try {
            return (char) Integer.parseInt(hex, 16);
        } catch (NumberFormatException e) {
            throw fail("invalid unicode escape");
        }
    }

    private Object readNumber() {
        int start = index;
        if (consume('-')) {
            // negative sign consumed
        }
        while (index < source.length() && Character.isDigit(source.charAt(index))) {
            index++;
        }
        boolean integral = true;
        if (index < source.length() && (source.charAt(index) == '.'
                || source.charAt(index) == 'e' || source.charAt(index) == 'E')) {
            integral = false;
            while (index < source.length()
                    && (Character.isDigit(source.charAt(index))
                        || source.charAt(index) == '.' || source.charAt(index) == 'e'
                        || source.charAt(index) == 'E' || source.charAt(index) == '+'
                        || source.charAt(index) == '-')) {
                index++;
            }
        }
        String text = source.substring(start, index);
        try {
            return integral ? (Object) Long.valueOf(text) : (Object) Double.valueOf(text);
        } catch (NumberFormatException e) {
            throw fail("invalid number '" + text + "'");
        }
    }

    private void readKeyword(String keyword) {
        if (!source.startsWith(keyword, index)) {
            throw fail("expected " + keyword);
        }
        index += keyword.length();
    }

    private void skipWhitespace() {
        while (index < source.length()) {
            char c = source.charAt(index);
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                index++;
            } else {
                break;
            }
        }
    }

    private void expect(char expected) {
        if (!consume(expected)) {
            throw fail("expected '" + expected + "'");
        }
    }

    private boolean consume(char expected) {
        if (index < source.length() && source.charAt(index) == expected) {
            index++;
            return true;
        }
        return false;
    }

    private IllegalArgumentException fail(String message) {
        return new IllegalArgumentException(message + " at offset " + index);
    }
}
