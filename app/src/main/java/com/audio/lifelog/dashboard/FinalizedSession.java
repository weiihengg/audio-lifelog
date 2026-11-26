package com.audio.lifelog.dashboard;

import com.audio.lifelog.audiocapture.RecordingCodec;
import com.audio.lifelog.audiocapture.SessionContext;

import java.io.File;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;

/**
 * One finalized recording artifact: the companion JSON written when a part closed, plus its part
 * file while that audio remains local. A pruned row keeps the JSON and records the pruned flag;
 * every displayed fact is derived from those two files, never from a second in-memory cache.
 *
 * <p>v0.0.1 writes per-part metadata only (there is no session aggregate file), so a rolled
 * session appears as one row per part. The part number is shown to make that explicit.
 */
public final class FinalizedSession {
    private final File partFile;
    private final File metadataFile;
    private final String sessionId;
    private final int partNumber;
    private final String startIso;
    private final long startEpochMillis;
    private final long durationSeconds;
    private final long sizeBytes;
    private final RecordingCodec codec;
    private final SessionContext context;
    private final boolean audioPruned;

    FinalizedSession(File partFile, File metadataFile, String sessionId, int partNumber,
            String startIso, long durationSeconds, long sizeBytes, RecordingCodec codec) {
        this(partFile, metadataFile, sessionId, partNumber, startIso, durationSeconds, sizeBytes,
                codec, SessionContext.missing(), false);
    }

    FinalizedSession(File partFile, File metadataFile, String sessionId, int partNumber,
            String startIso, long durationSeconds, long sizeBytes, RecordingCodec codec,
            SessionContext context) {
        this(partFile, metadataFile, sessionId, partNumber, startIso, durationSeconds, sizeBytes,
                codec, context, false);
    }

    FinalizedSession(File partFile, File metadataFile, String sessionId, int partNumber,
            String startIso, long durationSeconds, long sizeBytes, RecordingCodec codec,
            SessionContext context, boolean audioPruned) {
        this.partFile = Objects.requireNonNull(partFile, "partFile");
        this.metadataFile = Objects.requireNonNull(metadataFile, "metadataFile");
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.partNumber = partNumber;
        this.startIso = Objects.requireNonNull(startIso, "startIso");
        this.startEpochMillis = OffsetDateTime.parse(startIso).toInstant().toEpochMilli();
        this.durationSeconds = durationSeconds;
        this.sizeBytes = sizeBytes;
        this.codec = Objects.requireNonNull(codec, "codec");
        this.context = Objects.requireNonNull(context, "context");
        this.audioPruned = audioPruned;
    }

    public File partFile() {
        return partFile;
    }

    public File metadataFile() {
        return metadataFile;
    }

    public String sessionId() {
        return sessionId;
    }

    public int partNumber() {
        return partNumber;
    }

    /** ISO start timestamp persisted by the recorder, shown verbatim in the list. */
    public String startIso() {
        return startIso;
    }

    public long startEpochMillis() {
        return startEpochMillis;
    }

    public long durationSeconds() {
        return durationSeconds;
    }

    /** Real byte length of the part file on disk, not a cached number. */
    public long sizeBytes() {
        return sizeBytes;
    }

    /** Authoritative codec/container from {@code RecordingStore.codecOf}, never the suffix. */
    public RecordingCodec codec() {
        return codec;
    }

    /** Optional context captured with the part; empty fields mean "not captured". */
    public SessionContext context() {
        return context;
    }

    /** True when the companion JSON explicitly records that the local audio was pruned. */
    public boolean audioPruned() {
        return audioPruned;
    }

    public String networkName() {
        return context.networkName();
    }

    public String orientationMode() {
        return context.orientationMode();
    }

    public String batteryImpact() {
        return context.batteryImpact();
    }

    public String timestampLabel() {
        return startIso;
    }

    public String durationLabel() {
        return durationSeconds + " s";
    }

    /** A pruned row has no local bytes to report; never shows the old size as if audio remained. */
    public String sizeLabel() {
        return audioPruned ? "audio pruned" : sizeBytes + " B";
    }

    public String identityLabel() {
        return sessionId + " / part" + String.format(java.util.Locale.US, "%02d", partNumber);
    }

    @Override
    public String toString() {
        return identityLabel() + " " + timestampLabel() + " " + durationLabel() + " "
                + sizeLabel();
    }
}
