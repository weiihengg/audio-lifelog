package com.audio.lifelog.dashboard;

import com.audio.lifelog.audiocapture.MetadataJson;
import com.audio.lifelog.audiocapture.RecordingCodec;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.audiocapture.SessionContext;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the one authoritative store and returns only parts that have been finalized — a part
 * with no companion JSON is still open and must not appear in the audit list.
 */
public final class FinalizedSessionScanner {
    private final RecordingStore store;

    public FinalizedSessionScanner(RecordingStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    public List<FinalizedSession> scan() {
        File[] parts = store.directory().listFiles(
                (dir, name) -> name.endsWith(".opus") && new File(dir, name).isFile());
        if (parts == null) {
            return List.of();
        }
        List<FinalizedSession> result = new ArrayList<>();
        for (File part : parts) {
            File metadata = store.metadataFileFor(part);
            if (!metadata.isFile()) {
                continue; // not finalized yet
            }
            try {
                String json = new String(Files.readAllBytes(metadata.toPath()),
                        StandardCharsets.UTF_8);
                RecordingCodec codec = store.codecOf(metadata);
                result.add(new FinalizedSession(part, metadata,
                        MetadataJson.stringField(json, "sessionId"),
                        (int) numericField(json, "part"),
                        MetadataJson.stringField(json, "start"),
                        numericField(json, "duration"),
                        store.fileSizeBytes(part),
                        codec,
                        SessionContext.of(
                                MetadataJson.optionalStringField(json, "networkName"),
                                MetadataJson.optionalStringField(json, "orientationMode"),
                                MetadataJson.optionalStringField(json, "batteryImpact"))));
            } catch (IOException | IllegalArgumentException e) {
                // An unreadable/incomplete companion is not a finalized artifact; skip it.
            }
        }
        result.sort(Comparator.comparingLong(FinalizedSession::startEpochMillis).reversed()
                .thenComparing(FinalizedSession::sessionId)
                .thenComparingInt(FinalizedSession::partNumber));
        return result;
    }

    private static long numericField(String json, String key) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(-?\\d+)")
                .matcher(json);
        if (!matcher.find()) {
            throw new IllegalArgumentException("missing numeric field " + key);
        }
        return Long.parseLong(matcher.group(1));
    }
}
