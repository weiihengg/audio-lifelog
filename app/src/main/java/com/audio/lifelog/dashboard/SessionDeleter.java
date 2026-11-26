package com.audio.lifelog.dashboard;

import com.audio.lifelog.audiocapture.RecordingStore;

import java.io.File;
import java.util.Objects;

/** Removes the part and its companion JSON, and nothing outside the app-private directory. */
public final class SessionDeleter {
    private final RecordingStore store;

    public SessionDeleter(RecordingStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    public Deletion delete(FinalizedSession session) {
        File part = Objects.requireNonNull(session, "session").partFile();
        if (!store.directory().equals(part.getParentFile())) {
            throw new IllegalArgumentException("outside " + store.directory() + ": " + part);
        }
        File metadata = store.metadataFileFor(part);
        boolean audioRemoved = session.audioPruned() || part.delete();
        boolean metadataRemoved = metadata.delete();
        return new Deletion(audioRemoved, metadataRemoved);
    }

    /** Outcome of one deletion; each side is reported so a partial failure is visible. */
    public static final class Deletion {
        private final boolean audioDeleted;
        private final boolean metadataDeleted;

        Deletion(boolean audioDeleted, boolean metadataDeleted) {
            this.audioDeleted = audioDeleted;
            this.metadataDeleted = metadataDeleted;
        }

        public boolean audioDeleted() {
            return audioDeleted;
        }

        public boolean metadataDeleted() {
            return metadataDeleted;
        }

        public boolean complete() {
            return audioDeleted && metadataDeleted;
        }
    }
}
