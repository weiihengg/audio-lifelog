package com.audio.lifelog.retention;

import com.audio.lifelog.audiocapture.MetadataJson;
import com.audio.lifelog.audiocapture.RecordingFileNaming;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.settings.RetentionPolicy;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.sync.SyncRecord;
import com.audio.lifelog.sync.SyncStateStore;
import com.audio.lifelog.sync.SyncStatus;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Local storage retention: a verified part becomes eligible once its recorded SYNCED timestamp is
 * at least as old as the chosen window. Only the audio is removed; the companion JSON stays as the
 * audit record and gains an explicit {@code audio_pruned: true} flag. PENDING and FAILED parts are
 * never touched. The pass is idempotent: it can be repeated at any time with any injected clock.
 */
public final class RetentionPruner {
    private final Clock clock;
    private final RecordingStore store;

    public RetentionPruner(Clock clock, RecordingStore store) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Prunes every eligible part. A corrupt companion is skipped, never guessed at; a failed
     * deletion or metadata write aborts the pass so the stored fact cannot disagree with disk.
     */
    public void prune(Settings settings, SyncStateStore stateStore) {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(stateStore, "stateStore");
        RetentionPolicy policy = settings.retentionPolicy();
        if (policy.hours() <= 0) {
            return; // MANUAL_ONLY
        }
        long thresholdMillis = Duration.ofHours(policy.hours()).toMillis();
        long now = clock.millis();

        Map<String, Long> syncedAt = new HashMap<>();
        for (SyncRecord record : stateStore.all()) {
            if (record.status() == SyncStatus.SYNCED && record.updatedAtMillis() > 0L) {
                syncedAt.put(key(record.sessionId(), record.partNumber()),
                        record.updatedAtMillis());
            }
        }

        File[] companions = store.directory().listFiles(
                (dir, name) -> name.endsWith(".json") && new File(dir, name).isFile());
        if (companions == null) {
            return;
        }
        for (File metadata : companions) {
            String json;
            String sessionId;
            int partNumber;
            try {
                json = new String(Files.readAllBytes(metadata.toPath()), StandardCharsets.UTF_8);
                sessionId = MetadataJson.stringField(json, "sessionId");
                partNumber = (int) MetadataJson.longField(json, "part");
            } catch (IOException | IllegalArgumentException e) {
                continue; // an incomplete or foreign record is not an audit fact we can act on
            }
            Long verifiedAt = syncedAt.get(key(sessionId, partNumber));
            if (verifiedAt == null || now - verifiedAt < thresholdMillis) {
                continue;
            }
            File part = new File(store.directory(),
                    RecordingFileNaming.partFileFor(metadata.getName()));
            if (part.isFile() && !part.delete() && part.exists()) {
                throw new IllegalStateException("cannot prune audio: " + part);
            }
            String flagged = MetadataJson.markAudioPruned(json);
            if (!flagged.equals(json)) {
                try {
                    store.writeMetadataAtomic(part, flagged);
                } catch (IOException e) {
                    throw new UncheckedIOException("cannot flag pruned metadata: " + metadata, e);
                }
            }
        }
    }

    private static String key(String sessionId, int partNumber) {
        return sessionId + "#" + partNumber;
    }
}
