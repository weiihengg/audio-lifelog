package com.audio.lifelog.sync;

/**
 * Receiver response; only a 200 with status "verified" that echoes BOTH computed digests can
 * unlock the Synced state. A missing echo is reported as null so the coordinator fails closed.
 */
public final class UploadResponse {
    private final int statusCode;
    private final String status;
    private final String sha256;
    private final String metadataSha256;

    private UploadResponse(int statusCode, String status, String sha256, String metadataSha256) {
        this.statusCode = statusCode;
        this.status = status;
        this.sha256 = sha256;
        this.metadataSha256 = metadataSha256;
    }

    public static UploadResponse of(int statusCode, String status, String sha256,
            String metadataSha256) {
        return new UploadResponse(statusCode, status, sha256, metadataSha256);
    }

    public static UploadResponse httpError(int statusCode) {
        return new UploadResponse(statusCode, null, null, null);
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

    public String metadataSha256() {
        return metadataSha256;
    }

    public boolean verified() {
        return statusCode == 200 && "verified".equalsIgnoreCase(status == null ? "" : status);
    }
}
