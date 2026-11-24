package com.audio.lifelog.audiocapture;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
        field(json, "container", quote(RecordingCodec.from(config).containerLabel()), false);
        field(json, "audioSource", quote(config.audioSourceLabel()), false);
        field(json, "sampleRateHz", Integer.toString(config.sampleRateHz()), false);
        field(json, "channels", Integer.toString(config.channelCount()), false);
        field(json, "bitrateBps", Integer.toString(config.bitrateBps()), false);
        SessionContext context = metadata.context();
        field(json, "networkName", quote(context.networkName()), false);
        field(json, "orientationMode", quote(context.orientationMode()), false);
        field(json, "batteryImpact", quote(context.batteryImpact()), false);
        json.append("\n}\n");
        return json.toString();
    }

    /** Reads a quoted string field from a serialized record for the storage codec seam. */
    public static String stringField(String json, String key) {
        return requireField(patternFor(key).matcher(json), key);
    }

    /** Reads a numeric field; used by consumers that need identity and age, never codec inference. */
    public static long longField(String json, String key) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(-?\\d+)")
                .matcher(json);
        if (!matcher.find()) {
            throw new IllegalArgumentException("missing numeric field " + key);
        }
        return Long.parseLong(matcher.group(1));
    }

    /** True only when the companion record explicitly says its local audio has been pruned. */
    public static boolean audioPruned(String json) {
        return Pattern.compile("\"audio_pruned\"\\s*:\\s*true").matcher(json).find();
    }

    /**
     * Adds the explicit pruned flag without dropping any recorded fact. An already-flagged record
     * is returned byte-for-byte so a second pruning pass never rewrites the audit JSON.
     */
    public static String markAudioPruned(String json) {
        if (audioPruned(json)) {
            return json;
        }
        if (Pattern.compile("\"audio_pruned\"\\s*:\\s*false").matcher(json).find()) {
            return json.replaceFirst("(\"audio_pruned\"\\s*:\\s*)false", "$1true");
        }
        String trimmed = json.stripTrailing();
        int closing = trimmed.lastIndexOf('}');
        if (closing < 0) {
            throw new IllegalArgumentException("not a metadata record");
        }
        return trimmed.substring(0, closing) + ",\n  \"audio_pruned\": true\n}\n";
    }

    /**
     * Reads an optional quoted string field. Returns {@code null} when the record predates the
     * field or omits it, so callers can say "not captured" instead of inventing a value.
     */
    public static String optionalStringField(String json, String key) {
        Matcher matcher = patternFor(key).matcher(json);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static Pattern patternFor(String key) {
        return Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"");
    }

    private static String requireField(Matcher matcher, String key) {
        if (!matcher.find()) {
            throw new IllegalArgumentException("missing string field " + key);
        }
        return matcher.group(1);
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
