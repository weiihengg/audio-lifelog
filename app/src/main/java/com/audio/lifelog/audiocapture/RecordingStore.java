package com.audio.lifelog.audiocapture;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.ZoneId;
import java.util.Objects;

/**
 * Owns the one allowed output directory: {@code filesDir/lifelog_recordings}. Every path is
 * derived from that directory; no public/media path is reachable through this module.
 *
 * <p><strong>Naming contract (v0.0.1):</strong> Filename extension follows the v0.0.1 naming
 * contract; codec and container are authoritative in metadata. Consumers must not infer codec
 * from extension. Part files are always {@code *.opus} — including the AAC-LC/MPEG-4 fallback —
 * so {@link #codecOf(PartMetadata)} is the public seam for downstream codec decisions.
 */
public final class RecordingStore {
    public static final String DIRECTORY_NAME = "lifelog_recordings";

    private final File directory;

    public RecordingStore(File filesDir) {
        File root = Objects.requireNonNull(filesDir, "filesDir");
        this.directory = new File(root, DIRECTORY_NAME);
        if (directory.exists() && !directory.isDirectory()) {
            throw new IllegalStateException("not a directory: " + directory);
        }
        if (!directory.exists() && !directory.mkdirs()) {
            throw new IllegalStateException("cannot create " + directory);
        }
    }

    /** The single app-private directory; exposed so callers can audit it. */
    public File directory() {
        return directory;
    }

    public File partFile(long startEpochMillis, String sessionId, int partNumber, ZoneId zone) {
        return new File(directory,
                RecordingFileNaming.forPart(startEpochMillis, sessionId, partNumber, zone));
    }

    public File metadataFileFor(File partFile) {
        requireInside(partFile);
        return new File(directory, RecordingFileNaming.metadataFileFor(partFile.getName()));
    }

    /**
     * Authoritative codec and container of a finalized part, from its in-memory metadata. The
     * class Javadoc states the naming contract this seam exists to enforce.
     *
     * @param metadata the finalized part's metadata; never {@code null}
     * @return {@link RecordingCodec#OPUS_OGG} or {@link RecordingCodec#AAC_LC_MPEG4}
     * @throws IllegalStateException if the applied configuration is not a supported pair
     */
    public RecordingCodec codecOf(PartMetadata metadata) {
        Objects.requireNonNull(metadata, "metadata");
        return RecordingCodec.from(metadata.configuration());
    }

    /**
     * Authoritative codec and container for a consumer holding only the companion JSON file —
     * the on-disk form of the seam used by AUD-001-08/09 and playback. Never inspects the part
     * filename or its extension.
     *
     * @param metadataFile a companion JSON inside this store's directory
     * @return the codec and container persisted in that file
     * @throws IOException if the file cannot be read
     */
    public RecordingCodec codecOf(File metadataFile) throws IOException {
        requireInside(metadataFile);
        String json = new String(Files.readAllBytes(metadataFile.toPath()), StandardCharsets.UTF_8);
        return RecordingCodec.fromPersistedLabels(
                MetadataJson.stringField(json, "codec"),
                MetadataJson.stringField(json, "container"));
    }

    /** Reads the size only after the backend has closed the part. */
    public long fileSizeBytes(File partFile) throws IOException {
        requireInside(partFile);
        return Files.size(partFile.toPath());
    }

    /**
     * Writes to a temporary file in the same directory, fsyncs, then atomically renames over the
     * target. A reader therefore sees either the old complete JSON or the new complete JSON.
     */
    public void writeMetadataAtomic(File partFile, String json) throws IOException {
        File target = metadataFileFor(partFile);
        Path temporary = Files.createTempFile(directory.toPath(), ".metadata-", ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temporary.toFile())) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.getFD().sync();
            }
            try {
                Files.move(temporary, target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private void requireInside(File file) {
        if (!directory.equals(file.getParentFile())) {
            throw new IllegalArgumentException("outside " + directory + ": " + file);
        }
    }
}
