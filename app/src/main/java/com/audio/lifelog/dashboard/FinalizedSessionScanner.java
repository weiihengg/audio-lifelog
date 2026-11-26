package com.audio.lifelog.dashboard;

import com.audio.lifelog.audiocapture.MetadataJson;
import com.audio.lifelog.audiocapture.RecordingCodec;
import com.audio.lifelog.audiocapture.RecordingFileNaming;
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

/**
 * Reads the one authoritative store and returns only parts that have been finalized — a part
 * with no companion JSON is still open and must not appear in the audit list.
 */
public final class FinalizedSessionScanner {
    private final RecordingStore store;

    public FinalizedSessionScanner(RecordingStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Reads the one authoritative store. Companions are the source of truth: metadata with no part
     * file is shown only when it explicitly says its audio was pruned; an open part has no companion
     * yet and stays hidden.
     */
    public List<FinalizedSession> scan() {
        File[] companions = store.directory().listFiles(
                (dir, name) -> name.endsWith(".json") && new File(dir, name).isFile());
        if (companions == null) {
            return List.of();
        }
        List<FinalizedSession> result = new ArrayList<>();
        for (File metadata : companions) {
            try {
                String json = new String(Files.readAllBytes(metadata.toPath()),
                        StandardCharsets.UTF_8);
                File part = new File(store.directory(),
                        RecordingFileNaming.partFileFor(metadata.getName()));
                boolean pruned = MetadataJson.audioPruned(json);
                if (!part.isFile() && !pruned) {
                    continue; // not finalized, or audio removed without a pruned record
                }
                RecordingCodec codec = store.codecOf(metadata);
                result.add(new FinalizedSession(part, metadata,
                        MetadataJson.stringField(json, "sessionId"),
                        (int) MetadataJson.longField(json, "part"),
                        MetadataJson.stringField(json, "start"),
                        MetadataJson.longField(json, "duration"),
                        part.isFile() ? store.fileSizeBytes(part) : 0L,
                        codec,
                        SessionContext.of(
                                MetadataJson.optionalStringField(json, "networkName"),
                                MetadataJson.optionalStringField(json, "orientationMode"),
                                MetadataJson.optionalStringField(json, "batteryImpact")),
                        pruned));
            } catch (IOException | IllegalArgumentException e) {
                // An unreadable/incomplete companion is not a finalized artifact; skip it.
            }
        }
        result.sort(Comparator.comparingLong(FinalizedSession::startEpochMillis).reversed()
                .thenComparing(FinalizedSession::sessionId)
                .thenComparingInt(FinalizedSession::partNumber));
        return result;
    }
}
