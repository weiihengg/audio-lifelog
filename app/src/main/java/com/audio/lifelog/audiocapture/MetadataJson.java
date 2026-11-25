package com.audio.lifelog.audiocapture;

import com.audio.lifelog.json.JsonText;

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
        field(json, "start", JsonText.quote(metadata.startIso()), true);
        field(json, "end", JsonText.quote(metadata.endIso()), false);
        field(json, "duration", Long.toString(metadata.durationSeconds()), false);
        field(json, "pauseCount", Integer.toString(metadata.pauseCount()), false);
        field(json, "fileSize", Long.toString(metadata.fileSizeBytes()), false);
        field(json, "sessionId", JsonText.quote(metadata.sessionId()), false);
        field(json, "part", Integer.toString(metadata.partNumber()), false);
        field(json, "codec", JsonText.quote(config.codecLabel()), false);
        field(json, "container", JsonText.quote(RecordingCodec.from(config).containerLabel()), false);
        field(json, "audioSource", JsonText.quote(config.audioSourceLabel()), false);
        field(json, "sampleRateHz", Integer.toString(config.sampleRateHz()), false);
        field(json, "channels", Integer.toString(config.channelCount()), false);
        field(json, "bitrateBps", Integer.toString(config.bitrateBps()), false);
        json.append("\n}\n");
        return json.toString();
    }

    /** Reads a quoted string field from a serialized record for the storage codec seam. */
    public static String stringField(String json, String key) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"")
                .matcher(json);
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

}
