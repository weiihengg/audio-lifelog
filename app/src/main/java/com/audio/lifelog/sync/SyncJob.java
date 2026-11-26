package com.audio.lifelog.sync;

import java.io.File;
import java.util.Objects;

/** One finalized part to offload; a discovered target is supplied by mDNS in the next ticket. */
public final class SyncJob {
    private final String sessionId;
    private final int partNumber;
    private final File audioFile;
    private final File metadataFile;
    private final SyncTarget discoveredTarget;

    public SyncJob(String sessionId, int partNumber, File audioFile, File metadataFile,
            SyncTarget discoveredTarget) {
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.partNumber = partNumber;
        this.audioFile = Objects.requireNonNull(audioFile, "audioFile");
        this.metadataFile = Objects.requireNonNull(metadataFile, "metadataFile");
        this.discoveredTarget = discoveredTarget;
    }

    public String sessionId() {
        return sessionId;
    }

    public int partNumber() {
        return partNumber;
    }

    public File audioFile() {
        return audioFile;
    }

    public File metadataFile() {
        return metadataFile;
    }

    public SyncTarget discoveredTarget() {
        return discoveredTarget;
    }
}
