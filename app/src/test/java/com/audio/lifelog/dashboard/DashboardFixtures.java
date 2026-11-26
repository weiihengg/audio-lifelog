package com.audio.lifelog.dashboard;

import com.audio.lifelog.audiocapture.MetadataJson;
import com.audio.lifelog.audiocapture.PartMetadata;
import com.audio.lifelog.audiocapture.RecorderConfiguration;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.audiocapture.SessionContext;

import java.io.File;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneOffset;

/** Builds genuine finalized artifacts on disk so every seam reads real files and metadata. */
final class DashboardFixtures {
    static final long START = Instant.parse("2026-11-22T13:45:06Z").toEpochMilli();

    private DashboardFixtures() {
    }

    static FinalizedSession finalized(RecordingStore store, String sessionId, int part,
            long durationSeconds, int sizeBytes, boolean opus) throws Exception {
        return finalized(store, START, sessionId, part, durationSeconds, sizeBytes, opus, 0);
    }

    static FinalizedSession finalized(RecordingStore store, long start, String sessionId, int part,
            long durationSeconds, int sizeBytes, boolean opus, int pauseCount) throws Exception {
        return write(store, start, sessionId, part, durationSeconds, sizeBytes, opus, pauseCount,
                SessionContext.missing());
    }

    /** A finalized part whose companion JSON carries the three optional context tags. */
    static FinalizedSession finalizedWithContext(RecordingStore store, String sessionId, int part,
            SessionContext context) throws Exception {
        return write(store, START, sessionId, part, 60, 512, true, 0, context);
    }

    /** A historical record: audio pruned, companion JSON still present and explicitly flagged. */
    static FinalizedSession pruned(RecordingStore store, String sessionId, int part)
            throws Exception {
        FinalizedSession session = finalized(store, sessionId, part, 60, 512, true);
        String json = new String(Files.readAllBytes(session.metadataFile().toPath()),
                java.nio.charset.StandardCharsets.UTF_8);
        store.writeMetadataAtomic(session.partFile(), MetadataJson.markAudioPruned(json));
        Files.delete(session.partFile().toPath());
        return new FinalizedSessionScanner(store).scan().stream()
                .filter(s -> s.sessionId().equals(sessionId) && s.partNumber() == part)
                .findFirst().orElseThrow();
    }

    private static FinalizedSession write(RecordingStore store, long start, String sessionId,
            int part, long durationSeconds, int sizeBytes, boolean opus, int pauseCount,
            SessionContext context) throws Exception {
        File partFile = store.partFile(start, sessionId, part, ZoneOffset.UTC);
        Files.write(partFile.toPath(), new byte[sizeBytes]);
        RecorderConfiguration configuration = new RecorderConfiguration(
                RecorderConfiguration.AUDIO_SOURCE_VOICE_RECOGNITION,
                opus ? RecorderConfiguration.OUTPUT_FORMAT_OGG
                        : RecorderConfiguration.OUTPUT_FORMAT_MPEG_4,
                opus ? RecorderConfiguration.AUDIO_ENCODER_OPUS
                        : RecorderConfiguration.AUDIO_ENCODER_AAC,
                16000, 1, 32000);
        PartMetadata metadata = new PartMetadata(sessionId, part, start,
                start + durationSeconds * 1000, ZoneOffset.UTC, durationSeconds, pauseCount,
                sizeBytes, configuration, context);
        store.writeMetadataAtomic(partFile, MetadataJson.serialize(metadata));
        return new FinalizedSessionScanner(store).scan().stream()
                .filter(s -> s.sessionId().equals(sessionId) && s.partNumber() == part)
                .findFirst().orElseThrow();
    }
}
