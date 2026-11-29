package com.audio.lifelog.json;

import java.util.Locale;

/** Shared JSON string escaping for the project's two local JSONL/metadata codecs. */
public final class JsonText {
    private JsonText() {
    }

    /** Returns a quoted JSON string literal, escaping control characters deterministically. */
    public static String quote(String value) {
        StringBuilder quoted = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '"':
                    quoted.append("\\\"");
                    break;
                case '\\':
                    quoted.append("\\\\");
                    break;
                case '\n':
                    quoted.append("\\n");
                    break;
                case '\r':
                    quoted.append("\\r");
                    break;
                case '\t':
                    quoted.append("\\t");
                    break;
                default:
                    if (ch < 0x20) {
                        quoted.append(String.format(Locale.US, "\\u%04x", (int) ch));
                    } else {
                        quoted.append(ch);
                    }
            }
        }
        return quoted.append('"').toString();
    }
}
