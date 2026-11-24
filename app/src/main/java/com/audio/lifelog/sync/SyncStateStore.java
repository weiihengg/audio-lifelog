package com.audio.lifelog.sync;

/** Persistence seam for the badge/pruning state; a missing record means PENDING. */
public interface SyncStateStore {
    SyncRecord get(String sessionId, int partNumber);

    void put(SyncRecord record);
}
