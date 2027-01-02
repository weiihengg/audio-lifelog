package com.audio.lifelog.sync;

import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.WorkstationAddress;

import java.util.Objects;

/**
 * Immutable snapshot of the phone-to-laptop link state. Never carries secrets (no token or key).
 */
public final class WorkstationLinkSnapshot {
    private final WorkstationLinkState state;
    private final String label;
    private final String detail;
    private final long updatedAtEpochMs;

    private WorkstationLinkSnapshot(
            WorkstationLinkState state,
            String label,
            String detail,
            long updatedAtEpochMs) {
        this.state = Objects.requireNonNull(state, "state");
        this.label = Objects.requireNonNull(label, "label");
        this.detail = detail == null ? "" : detail;
        this.updatedAtEpochMs = updatedAtEpochMs;
    }

    public static WorkstationLinkSnapshot unpaired() {
        return new WorkstationLinkSnapshot(
                WorkstationLinkState.UNPAIRED,
                "Laptop: Not paired",
                "Tap to set up pairing",
                0L);
    }

    public static WorkstationLinkSnapshot checking(long nowEpochMs) {
        return new WorkstationLinkSnapshot(
                WorkstationLinkState.CHECKING,
                "Laptop: Checking…",
                "Waiting for reply",
                nowEpochMs);
    }

    public static WorkstationLinkSnapshot connected(String detail, long nowEpochMs) {
        return new WorkstationLinkSnapshot(
                WorkstationLinkState.CONNECTED,
                "Laptop: Connected",
                detail,
                nowEpochMs);
    }

    public static WorkstationLinkSnapshot transferring(long nowEpochMs) {
        return new WorkstationLinkSnapshot(
                WorkstationLinkState.TRANSFERRING,
                "Laptop: Syncing…",
                "Transferring audio",
                nowEpochMs);
    }

    public static WorkstationLinkSnapshot offline(String detail, long nowEpochMs) {
        return new WorkstationLinkSnapshot(
                WorkstationLinkState.OFFLINE,
                "Laptop: Offline",
                detail,
                nowEpochMs);
    }

    public static boolean isPaired(Settings settings) {
        if (settings == null) {
            return false;
        }
        String token = settings.preSharedToken();
        if (token == null || token.trim().isEmpty()) {
            return false;
        }
        WorkstationAddress ws = settings.workstation();
        return ws != null && ws.host() != null && !ws.host().trim().isEmpty() && ws.port() > 0;
    }

    public static WorkstationLinkSnapshot fromSettings(
            Settings settings,
            WorkstationLinkSnapshot cached) {
        if (!isPaired(settings)) {
            return unpaired();
        }
        if (cached != null && cached.state() != WorkstationLinkState.UNPAIRED) {
            return cached;
        }
        return checking(0L);
    }

    public static WorkstationLinkSnapshot fromProbe(ProbeResult result, long nowEpochMs) {
        Objects.requireNonNull(result, "result");
        switch (result.status()) {
            case CONNECTED:
                return connected("v" + result.version() + " · " + result.latencyMs() + " ms", nowEpochMs);
            case UNAUTHORIZED:
                return offline("Couldn't pair · Check pairing key", nowEpochMs);
            case UNREACHABLE:
            default:
                return offline(result.reason(), nowEpochMs);
        }
    }

    public WorkstationLinkState state() {
        return state;
    }

    public String label() {
        return label;
    }

    public String detail() {
        return detail;
    }

    public long updatedAtEpochMs() {
        return updatedAtEpochMs;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof WorkstationLinkSnapshot)) {
            return false;
        }
        WorkstationLinkSnapshot that = (WorkstationLinkSnapshot) o;
        return updatedAtEpochMs == that.updatedAtEpochMs
                && state == that.state
                && label.equals(that.label)
                && detail.equals(that.detail);
    }

    @Override
    public int hashCode() {
        return Objects.hash(state, label, detail, updatedAtEpochMs);
    }
}
