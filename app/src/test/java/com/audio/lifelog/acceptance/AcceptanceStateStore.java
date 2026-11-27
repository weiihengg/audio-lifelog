package com.audio.lifelog.acceptance;

import com.audio.lifelog.sync.SyncRecord;
import com.audio.lifelog.sync.SyncStateStore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One in-memory state-store double shared by the offload and cleanup stages. Both are test
 * plumbing at the existing public store seam; the records themselves are rebuilt from the real
 * JSON artifacts the joined scenario wrote.
 */
public final class AcceptanceStateStore implements SyncStateStore {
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
