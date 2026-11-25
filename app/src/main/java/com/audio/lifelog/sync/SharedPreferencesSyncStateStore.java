package com.audio.lifelog.sync;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * App-private, durable transfer state for the audit badges and pruning. One editor transaction
 * per part; a missing or corrupt field falls back to PENDING rather than claiming success.
 */
public final class SharedPreferencesSyncStateStore implements SyncStateStore {
    private static final String PREFS_NAME = "lifelog_sync_state";
    private static final String STATUS = ".status";
    private static final String DETAIL = ".detail";
    private static final String DIGEST = ".sha256";
    private static final String UPDATED = ".updated_at";

    private final SharedPreferences prefs;

    public SharedPreferencesSyncStateStore(Context context) {
        this.prefs = Objects.requireNonNull(context, "context").getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    @Override
    public SyncRecord get(String sessionId, int partNumber) {
        String key = key(sessionId, partNumber);
        String storedStatus = prefs.getString(key + STATUS, "");
        if (storedStatus == null || storedStatus.isEmpty()) {
            return SyncRecord.pending(sessionId, partNumber);
        }
        SyncStatus status;
        try {
            status = SyncStatus.valueOf(storedStatus);
        } catch (IllegalArgumentException e) {
            return SyncRecord.pending(sessionId, partNumber);
        }
        String detail = prefs.getString(key + DETAIL, "");
        String digest = prefs.getString(key + DIGEST, "");
        long updatedAt;
        try {
            updatedAt = prefs.getLong(key + UPDATED, 0L);
        } catch (ClassCastException e) {
            updatedAt = 0L;
        }
        if (status == SyncStatus.SYNCED
                && (digest == null || digest.isEmpty() || updatedAt <= 0L)) {
            // A verified claim without a digest or timestamp cannot authorise retention pruning.
            return SyncRecord.pending(sessionId, partNumber);
        }
        return new SyncRecord(sessionId, partNumber, status,
                detail == null ? "" : detail, digest == null ? "" : digest, updatedAt);
    }

    @Override
    public List<SyncRecord> all() {
        List<String> bases = new ArrayList<>();
        for (String key : prefs.getAll().keySet()) {
            if (key != null && key.endsWith(STATUS)) {
                bases.add(key.substring(0, key.length() - STATUS.length()));
            }
        }
        Collections.sort(bases);
        List<SyncRecord> records = new ArrayList<>(bases.size());
        for (String base : bases) {
            int partSeparator = base.lastIndexOf('#');
            if (partSeparator < 1) {
                continue;
            }
            try {
                records.add(get(base.substring(0, partSeparator),
                        Integer.parseInt(base.substring(partSeparator + 1))));
            } catch (IllegalArgumentException ignored) {
                // A foreign/corrupt key is not one of our parts; never fabricate a record.
            }
        }
        return records;
    }

    @Override
    public void put(SyncRecord record) {
        Objects.requireNonNull(record, "record");
        String key = key(record.sessionId(), record.partNumber());
        SharedPreferences.Editor editor = prefs.edit()
                .putString(key + STATUS, record.status().name())
                .putString(key + DETAIL, record.detail())
                .putString(key + DIGEST, record.audioSha256())
                .putLong(key + UPDATED, record.updatedAtMillis());
        if (!editor.commit()) {
            throw new IllegalStateException("Failed to persist sync state");
        }
    }

    private static String key(String sessionId, int partNumber) {
        return sessionId + "#" + partNumber;
    }
}
