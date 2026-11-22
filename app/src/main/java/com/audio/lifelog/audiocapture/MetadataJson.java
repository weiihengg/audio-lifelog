package com.audio.lifelog.audiocapture;

/** Minimal JSON writer: no Android dependency, deterministic field order, valid escaped strings. */
public final class MetadataJson {
    private MetadataJson() {
    }

    public static String serialize(PartMetadata metadata) {
        RecorderConfiguration config = metadata.configuration();
        StringBuilder json = new StringBuilder(256);
        json.append("{\n");
        field(json, "start", quote(metadata.startIso()), true);
        field(json, "end", quote(metadata.endIso()), false);
        field(json, "duration", Long.toString(metadata.durationSeconds()), false);
        field(json, "pauseCount", Integer.toString(metadata.pauseCount()), false);
        field(json, "fileSize", Long.toString(metadata.fileSizeBytes()), false);
        field(json, "sessionId", quote(metadata.sessionId()), false);
        field(json, "part", Integer.toString(metadata.partNumber()), false);
        field(json, "codec", quote(config.codecLabel()), false);
        field(json, "audioSource", quote(config.audioSourceLabel()), false);
        field(json, "sampleRateHz", Integer.toString(config.sampleRateHz()), false);
        field(json, "channels", Integer.toString(config.channelCount()), false);
        field(json, "bitrateBps", Integer.toString(config.bitrateBps()), false);
        json.append("\n}\n");
        return json.toString();
    }

    private static void field(StringBuilder json, String key, String value, boolean first) {
        if (!first) {
            json.append(",\n");
        }
        json.append("  \"").append(key).append("\": ").append(value);
    }

    private static String quote(String value) {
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
                        quoted.append(String.format(java.util.Locale.US, "\\u%04x", (int) ch));
                    } else {
                        quoted.append(ch);
                    }
            }
        }
        return quoted.append('"').toString();
    }
}
