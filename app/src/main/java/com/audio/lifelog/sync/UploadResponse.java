package com.audio.lifelog.sync;

/** Receiver response; only a 200 with status "verified" can unlock the Synced state. */
public final class UploadResponse {
    private final int statusCode;
    private final String status;
    private final String sha256;

    private UploadResponse(int statusCode, String status, String sha256) {
        this.statusCode = statusCode;
        this.status = status;
        this.sha256 = sha256;
    }

    public static UploadResponse of(int statusCode, String status, String sha256) {
        return new UploadResponse(statusCode, status, sha256);
    }

    public static UploadResponse httpError(int statusCode) {
        return new UploadResponse(statusCode, null, null);
    }

    public int statusCode() {
        return statusCode;
    }

    public String status() {
        return status;
    }

    public String sha256() {
        return sha256;
    }

    public boolean verified() {
        return statusCode == 200 && "verified".equalsIgnoreCase(status == null ? "" : status);
    }
}
