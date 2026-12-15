package com.audio.lifelog.sync;

import java.util.Objects;

/** Immutable transfer-state record for one session part. */
public final class SyncRecord {
    private final String sessionId;
    private final int partNumber;
    private final SyncStatus status;
    private final String detail;
    private final String audioSha256;
    private final long updatedAtMillis;

    public SyncRecord(String sessionId, int partNumber, SyncStatus status, String detail,
            String audioSha256, long updatedAtMillis) {
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.partNumber = partNumber;
        this.status = Objects.requireNonNull(status, "status");
        this.detail = Objects.requireNonNull(detail, "detail");
        this.audioSha256 = Objects.requireNonNull(audioSha256, "audioSha256");
        this.updatedAtMillis = updatedAtMillis;
    }

    public static SyncRecord pending(String sessionId, int partNumber) {
        return new SyncRecord(sessionId, partNumber, SyncStatus.PENDING, "", "", 0L);
    }

    public static SyncRecord synced(String sessionId, int partNumber, String audioSha256,
            long updatedAtMillis) {
        return new SyncRecord(sessionId, partNumber, SyncStatus.SYNCED, "VERIFIED",
                audioSha256, updatedAtMillis);
    }

    public static SyncRecord failed(String sessionId, int partNumber, String detail,
            long updatedAtMillis) {
        return new SyncRecord(sessionId, partNumber, SyncStatus.FAILED, detail, "",
                updatedAtMillis);
    }

    public String sessionId() {
        return sessionId;
    }

    public int partNumber() {
        return partNumber;
    }

    public SyncStatus status() {
        return status;
    }

    public String detail() {
        return detail;
    }

    public String audioSha256() {
        return audioSha256;
    }

    public long updatedAtMillis() {
        return updatedAtMillis;
    }
}
