package com.audio.lifelog.audiocapture;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * The on-disk naming contract: LIFELOG_&lt;YYYYMMDD_HHMMSS&gt;_&lt;session&gt;_part&lt;NN&gt;.opus.
 *
 * <p>The {@code .opus} suffix is fixed by the v0.0.1 contract and carries no codec information:
 * the AAC-LC/MPEG-4 fallback is named identically. Codec and container live in metadata — see
 * {@link RecordingStore} and {@link RecordingCodec}.
 */
public final class RecordingFileNaming {
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US);

    private RecordingFileNaming() {
    }

    public static String forPart(long startEpochMillis, String sessionId, int partNumber,
            ZoneId zone) {
        String stamp = Instant.ofEpochMilli(startEpochMillis).atZone(zone).format(STAMP);
        return "LIFELOG_" + stamp + "_" + safeSessionId(sessionId)
                + String.format(Locale.US, "_part%02d.opus", partNumber);
    }

    /** Companion metadata keeps the part's basename so the two files are unmistakably paired. */
    public static String metadataFileFor(String partFileName) {
        if (!partFileName.endsWith(".opus")) {
            throw new IllegalArgumentException("not a lifelog part: " + partFileName);
        }
        return partFileName.substring(0, partFileName.length() - ".opus".length()) + ".json";
    }

    /** Exact inverse of {@link #metadataFileFor(String)} for readers of the audit record. */
    public static String partFileFor(String metadataFileName) {
        if (!metadataFileName.endsWith(".json")) {
            throw new IllegalArgumentException("not a lifelog metadata file: " + metadataFileName);
        }
        return metadataFileName.substring(0, metadataFileName.length() - ".json".length())
                + ".opus";
    }

    /** Session ids come from the domain, but a filename must never become a path. */
    private static String safeSessionId(String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) {
            return "unknown";
        }
        return sessionId.replaceAll("[^A-Za-z0-9_-]", "_");
    }
}
