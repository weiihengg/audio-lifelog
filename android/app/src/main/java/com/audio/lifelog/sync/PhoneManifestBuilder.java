package com.audio.lifelog.sync;

import com.audio.lifelog.dashboard.FinalizedSession;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Pure-Java seam that serializes local recording metadata for {@code POST /api/v1/phone/manifest}.
 * Never reads audio file bytes so discovery stays fast and battery-friendly.
 */
public final class PhoneManifestBuilder {

    /** Lightweight metadata-only entry sent in the phone manifest payload. */
    public static final class Entry {
        private final String sessionId;
        private final String displayName;
        private final long recordedAtMs;
        private final Long durationMs;
        private final long sizeBytes;
        private final String sha256;

        public Entry(String sessionId, String displayName, long recordedAtMs, Long durationMs,
                long sizeBytes, String sha256) {
            this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
            this.displayName = displayName == null || displayName.trim().isEmpty()
                    ? sessionId : displayName.trim();
            this.recordedAtMs = recordedAtMs;
            this.durationMs = durationMs;
            this.sizeBytes = Math.max(0L, sizeBytes);
            String trimmedSha = sha256 == null ? "" : sha256.trim().toLowerCase(java.util.Locale.US);
            this.sha256 = trimmedSha.isEmpty() ? null : trimmedSha;
        }

        public String sessionId() {
            return sessionId;
        }

        public String displayName() {
            return displayName;
        }

        public long recordedAtMs() {
            return recordedAtMs;
        }

        public Long durationMs() {
            return durationMs;
        }

        public long sizeBytes() {
            return sizeBytes;
        }

        public String sha256() {
            return sha256;
        }
    }

    private PhoneManifestBuilder() {
    }

    /**
     * Converts finalized local sessions into metadata-only entries, skipping rows whose audio
     * has already been pruned on the phone. Never opens or hashes audio files.
     */
    public static List<Entry> fromSessions(List<FinalizedSession> sessions) {
        if (sessions == null || sessions.isEmpty()) {
            return Collections.emptyList();
        }
        List<Entry> out = new ArrayList<>();
        for (FinalizedSession s : sessions) {
            if (s == null || s.audioPruned()) {
                continue;
            }
            Long durationMs = s.durationSeconds() >= 0L ? s.durationSeconds() * 1000L : null;
            out.add(new Entry(
                    s.sessionId(),
                    s.identityLabel(),
                    s.startEpochMillis(),
                    durationMs,
                    s.sizeBytes(),
                    null));
        }
        return out;
    }

    /** Builds the {@code {"recordings":[...]}} JSON body expected by the Desktop receiver. */
    public static String buildJsonFromSessions(List<FinalizedSession> sessions) {
        return buildJson(fromSessions(sessions));
    }

    /** Builds the {@code {"recordings":[...]}} JSON body with strict JSON string escaping. */
    public static String buildJson(List<Entry> entries) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"recordings\":[");
        if (entries != null) {
            boolean first = true;
            for (Entry e : entries) {
                if (e == null) {
                    continue;
                }
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append('{');
                appendJsonField(sb, "session_id", e.sessionId()).append(',');
                appendJsonField(sb, "display_name", e.displayName()).append(',');
                sb.append("\"recorded_at_ms\":").append(e.recordedAtMs()).append(',');
                if (e.durationMs() != null) {
                    sb.append("\"duration_ms\":").append(e.durationMs()).append(',');
                }
                sb.append("\"size_bytes\":").append(e.sizeBytes());
                if (e.sha256() != null) {
                    sb.append(',');
                    appendJsonField(sb, "sha256", e.sha256());
                }
                sb.append('}');
            }
        }
        sb.append("]}");
        return sb.toString();
    }

    private static StringBuilder appendJsonField(StringBuilder sb, String key, String value) {
        sb.append('"').append(escapeJson(key)).append("\":\"").append(escapeJson(value)).append('"');
        return sb;
    }

    static String escapeJson(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\b':
                    sb.append("\\b");
                    break;
                case '\f':
                    sb.append("\\f");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format(java.util.Locale.US, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                    break;
            }
        }
        return sb.toString();
    }
}
