package com.audio.lifelog.sync;

import java.io.File;
import java.util.Objects;

/** Everything the abstract client needs for one audio + metadata part upload. */
public final class UploadRequest {
    private final String scheme;
    private final String host;
    private final int port;
    private final String token;
    private final String sessionId;
    private final int partNumber;
    private final File audioFile;
    private final File metadataFile;
    private final String audioSha256;
    private final String metadataSha256;

    public UploadRequest(String host, int port, String token, String sessionId, int partNumber,
            File audioFile, File metadataFile, String audioSha256, String metadataSha256) {
        this("http", host, port, token, sessionId, partNumber, audioFile, metadataFile,
                audioSha256, metadataSha256);
    }

    public UploadRequest(String scheme, String host, int port, String token, String sessionId,
            int partNumber, File audioFile, File metadataFile, String audioSha256,
            String metadataSha256) {
        this.scheme = Objects.requireNonNull(scheme, "scheme");
        this.host = Objects.requireNonNull(host, "host");
        this.port = port;
        this.token = Objects.requireNonNull(token, "token");
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.partNumber = partNumber;
        this.audioFile = Objects.requireNonNull(audioFile, "audioFile");
        this.metadataFile = Objects.requireNonNull(metadataFile, "metadataFile");
        this.audioSha256 = Objects.requireNonNull(audioSha256, "audioSha256");
        this.metadataSha256 = Objects.requireNonNull(metadataSha256, "metadataSha256");
    }

    public String scheme() {
        return scheme;
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public String token() {
        return token;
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

    public String audioSha256() {
        return audioSha256;
    }

    public String metadataSha256() {
        return metadataSha256;
    }
}
