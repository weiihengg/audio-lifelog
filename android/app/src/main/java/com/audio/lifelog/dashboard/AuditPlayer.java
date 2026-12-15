package com.audio.lifelog.dashboard;

import com.audio.lifelog.audiocapture.RecordingCodec;
import com.audio.lifelog.audiocapture.RecordingStore;

import java.io.IOException;
import java.util.Objects;

/**
 * Playback and scrubbing for one finalized part. The codec is selected through
 * {@link RecordingStore#codecOf(java.io.File)} — the on-disk companion JSON is authoritative;
 * the {@code .opus} suffix is only a naming convention and is never used to choose a decoder.
 * The part is opened by filesystem path (not a MediaStore Uri) so no extension-based probing
 * can override the recorded container.
 */
public final class AuditPlayer {
    private final MediaPlayerControl control;
    private final RecordingStore store;
    private RecordingCodec selectedCodec;

    public AuditPlayer(MediaPlayerControl control, RecordingStore store) {
        this.control = Objects.requireNonNull(control, "control");
        this.store = Objects.requireNonNull(store, "store");
    }

    public void play(FinalizedSession session) throws IOException {
        selectedCodec = store.codecOf(session.metadataFile());
        control.reset();
        control.setDataSource(session.partFile().getAbsolutePath());
        control.prepare();
        control.start();
    }

    /** The codec actually selected for the current part, from metadata. */
    public RecordingCodec selectedCodec() {
        return selectedCodec;
    }

    /** Clamps a scrub to the decoder's duration and returns the position actually applied. */
    public int seekTo(int positionMs) {
        int duration = control.getDuration();
        int target = Math.max(0, Math.min(positionMs, duration));
        control.seekTo(target);
        return target;
    }

    public int currentPositionMs() {
        return control.getCurrentPosition();
    }

    public int durationMs() {
        return control.getDuration();
    }

    public boolean isPlaying() {
        return control.isPlaying();
    }

    public void pause() {
        control.pause();
    }

    public void stop() {
        control.reset();
        selectedCodec = null;
    }

    public void release() {
        control.release();
    }
}
