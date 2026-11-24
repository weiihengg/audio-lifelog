package com.audio.lifelog.sync;

import java.util.List;

/**
 * Persistence seam for the badge/pruning state; a missing record means PENDING. {@link #all()}
 * is the read-only enumeration the nightly worker needs to skip already-SYNCED parts.
 */
public interface SyncStateStore {
    SyncRecord get(String sessionId, int partNumber);

    /** Every persisted part, including FAILED ones; never fabricates PENDING placeholders. */
    List<SyncRecord> all();

    void put(SyncRecord record);
}
