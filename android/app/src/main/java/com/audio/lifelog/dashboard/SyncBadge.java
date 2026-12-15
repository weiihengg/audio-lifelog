package com.audio.lifelog.dashboard;

import com.audio.lifelog.sync.SyncStatus;

import java.util.Objects;

/**
 * The dashboard's whole badge vocabulary: one visible word and one accessible description for
 * each recorded transfer state. Nothing here infers status from a file or a transport exception.
 */
public final class SyncBadge {
    private final String text;
    private final String contentDescription;

    private SyncBadge(String text, String contentDescription) {
        this.text = text;
        this.contentDescription = contentDescription;
    }

    public static SyncBadge from(SyncStatus status) {
        Objects.requireNonNull(status, "status");
        switch (status) {
            case PENDING:
                return new SyncBadge("Pending", "Sync status: Pending");
            case SYNCED:
                return new SyncBadge("Synced", "Sync status: Synced");
            case FAILED:
                return new SyncBadge("Failed", "Sync status: Failed");
            default:
                throw new AssertionError(status);
        }
    }

    /** The historical state after retention pruning: never rendered as a still-present Synced part. */
    public static SyncBadge audioPruned() {
        return new SyncBadge("Audio pruned",
                "Sync status: Synced; local audio pruned, metadata retained");
    }

    public String text() {
        return text;
    }

    public String contentDescription() {
        return contentDescription;
    }
}
