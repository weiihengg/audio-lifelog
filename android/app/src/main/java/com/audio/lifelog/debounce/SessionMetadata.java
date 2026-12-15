package com.audio.lifelog.debounce;

/** Immutable description of one finalized capture session. */
public final class SessionMetadata {
    private final String sessionId;
    private final long startedAtSecond;
    private final long finalizedAtSecond;
    private final int pauseCount;
    private final long recordedSeconds;

    public SessionMetadata(String sessionId, long startedAtSecond, long finalizedAtSecond,
            int pauseCount, long recordedSeconds) {
        this.sessionId = sessionId;
        this.startedAtSecond = startedAtSecond;
        this.finalizedAtSecond = finalizedAtSecond;
        this.pauseCount = pauseCount;
        this.recordedSeconds = recordedSeconds;
    }

    public String sessionId() {
        return sessionId;
    }

    public long startedAtSecond() {
        return startedAtSecond;
    }

    public long finalizedAtSecond() {
        return finalizedAtSecond;
    }

    public int pauseCount() {
        return pauseCount;
    }

    /** Time actually captured, excluding suspended intervals. */
    public long recordedSeconds() {
        return recordedSeconds;
    }

    @Override
    public String toString() {
        return "SessionMetadata{sessionId=" + sessionId + ", startedAt=" + startedAtSecond
                + ", finalizedAt=" + finalizedAtSecond + ", pauses=" + pauseCount
                + ", recordedSeconds=" + recordedSeconds + "}";
    }
}
