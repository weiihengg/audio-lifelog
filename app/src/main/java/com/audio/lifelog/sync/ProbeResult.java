package com.audio.lifelog.sync;

import java.util.Objects;

/** Result of a lightweight {@code GET /health} Connection Probe to a Workstation. */
public final class ProbeResult {
    public enum Status {
        CONNECTED,
        UNAUTHORIZED,
        UNREACHABLE
    }

    private final Status status;
    private final String version;
    private final long latencyMs;
    private final String reason;

    private ProbeResult(Status status, String version, long latencyMs, String reason) {
        this.status = Objects.requireNonNull(status, "status");
        this.version = version;
        this.latencyMs = latencyMs;
        this.reason = reason;
    }

    public static ProbeResult connected(String version, long latencyMs) {
        String ver = (version == null || version.trim().isEmpty()) ? "unknown" : version.trim();
        return new ProbeResult(Status.CONNECTED, ver, Math.max(0L, latencyMs), "");
    }

    public static ProbeResult unauthorized() {
        return new ProbeResult(Status.UNAUTHORIZED, "", 0L, "Unauthorized");
    }

    public static ProbeResult unreachable(String reason) {
        String msg = (reason == null || reason.trim().isEmpty()) ? "Unreachable" : reason.trim();
        return new ProbeResult(Status.UNREACHABLE, "", 0L, msg);
    }

    public Status status() {
        return status;
    }

    public String version() {
        return version;
    }

    public long latencyMs() {
        return latencyMs;
    }

    public String reason() {
        return reason;
    }

    public String formatSummary() {
        switch (status) {
            case CONNECTED:
                return "Connected \u00b7 v" + version + " (" + latencyMs + " ms)";
            case UNAUTHORIZED:
                return "Unauthorized";
            case UNREACHABLE:
            default:
                return "Unreachable: " + reason;
        }
    }
}
