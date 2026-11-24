package com.audio.lifelog.audiocapture;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * Facts about one finalized part. The file size is read from the filesystem after the backend
 * closes the file — the field the pure domain module cannot know (Task 2 build summary).
 */
public final class PartMetadata {
    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private final String sessionId;
    private final int partNumber;
    private final long startEpochMillis;
    private final long endEpochMillis;
    private final ZoneId zone;
    private final long durationSeconds;
    private final int pauseCount;
    private final long fileSizeBytes;
    private final RecorderConfiguration configuration;
    private final SessionContext context;

    public PartMetadata(String sessionId, int partNumber, long startEpochMillis,
            long endEpochMillis, ZoneId zone, long durationSeconds, int pauseCount,
            long fileSizeBytes, RecorderConfiguration configuration) {
        this(sessionId, partNumber, startEpochMillis, endEpochMillis, zone, durationSeconds,
                pauseCount, fileSizeBytes, configuration, SessionContext.missing());
    }

    public PartMetadata(String sessionId, int partNumber, long startEpochMillis,
            long endEpochMillis, ZoneId zone, long durationSeconds, int pauseCount,
            long fileSizeBytes, RecorderConfiguration configuration, SessionContext context) {
        this.sessionId = sessionId;
        this.partNumber = partNumber;
        this.startEpochMillis = startEpochMillis;
        this.endEpochMillis = endEpochMillis;
        this.zone = zone;
        this.durationSeconds = durationSeconds;
        this.pauseCount = pauseCount;
        this.fileSizeBytes = fileSizeBytes;
        this.configuration = configuration;
        this.context = Objects.requireNonNull(context, "context");
    }

    public String sessionId() {
        return sessionId;
    }

    public int partNumber() {
        return partNumber;
    }

    public long durationSeconds() {
        return durationSeconds;
    }

    public int pauseCount() {
        return pauseCount;
    }

    public long fileSizeBytes() {
        return fileSizeBytes;
    }

    public RecorderConfiguration configuration() {
        return configuration;
    }

    public SessionContext context() {
        return context;
    }

    public String startIso() {
        return Instant.ofEpochMilli(startEpochMillis).atZone(zone).format(ISO);
    }

    public String endIso() {
        return Instant.ofEpochMilli(endEpochMillis).atZone(zone).format(ISO);
    }
}
