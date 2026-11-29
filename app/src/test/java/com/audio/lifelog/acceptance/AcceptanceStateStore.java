package com.audio.lifelog.acceptance;

import com.audio.lifelog.sync.SyncRecord;
import com.audio.lifelog.sync.SyncStateStore;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One in-memory state-store double shared by the offload and badge stages, plus the fixed
 * recording time both stages use. Both are test plumbing at the existing public store seam.
 */
public final class AcceptanceStateStore implements SyncStateStore {
    public static final long START_MILLIS = Instant.parse("2026-11-22T13:45:06Z").toEpochMilli();

    private final Map<String, SyncRecord> records = new LinkedHashMap<>();

    private static String key(String sessionId, int partNumber) {
        return sessionId + "#" + partNumber;
    }

    @Override
    public SyncRecord get(String sessionId, int partNumber) {
        SyncRecord record = records.get(key(sessionId, partNumber));
        return record == null ? SyncRecord.pending(sessionId, partNumber) : record;
    }

    @Override
    public List<SyncRecord> all() {
        return new ArrayList<>(records.values());
    }

    @Override
    public void put(SyncRecord record) {
        records.put(key(record.sessionId(), record.partNumber()), record);
    }
}
