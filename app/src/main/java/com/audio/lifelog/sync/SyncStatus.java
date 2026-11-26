package com.audio.lifelog.sync;

/** Observable transfer state of one finalized part. Never inferred from a transport exception. */
public enum SyncStatus {
    PENDING,
    SYNCED,
    FAILED
}
