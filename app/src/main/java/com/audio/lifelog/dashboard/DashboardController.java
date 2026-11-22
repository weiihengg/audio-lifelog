package com.audio.lifelog.dashboard;

import com.audio.lifelog.audiocapture.RecordingStore;

import java.io.IOException;
import java.util.Objects;

/**
 * Single owner of dashboard behaviour: scan → display, select → play, scrub, and confirm →
 * delete. The screen never touches files or MediaPlayer itself, and no deletion happens until
 * the UI invokes the confirmation callback.
 */
public final class DashboardController {
    private static final String SELECT_FIRST = "Select a recorded session first";

    private final FinalizedSessionScanner scanner;
    private final AuditPlayer player;
    private final SessionDeleter deleter;
    private final DashboardUi ui;
    private FinalizedSession selected;

    public DashboardController(RecordingStore store, AuditPlayer player,
            SessionDeleter deleter, DashboardUi ui) {
        this.scanner = new FinalizedSessionScanner(Objects.requireNonNull(store, "store"));
        this.player = Objects.requireNonNull(player, "player");
        this.deleter = Objects.requireNonNull(deleter, "deleter");
        this.ui = Objects.requireNonNull(ui, "ui");
    }

    public synchronized void refresh() {
        java.util.List<FinalizedSession> sessions = scanner.scan();
        if (sessions.isEmpty()) {
            ui.showEmptyState();
        } else {
            ui.showSessions(sessions);
        }
    }

    public synchronized void select(FinalizedSession session) {
        selected = Objects.requireNonNull(session, "session");
        ui.showSelected(selected);
    }

    public synchronized void playSelected() {
        if (selected == null) {
            ui.showStatus(SELECT_FIRST);
            return;
        }
        try {
            player.play(selected);
            publishPlayback();
        } catch (IOException e) {
            ui.showStatus("Playback failed: " + e.getMessage());
        }
    }

    public synchronized void pause() {
        player.pause();
        publishPlayback();
    }

    public synchronized int seekTo(int positionMs) {
        if (selected == null) {
            return 0;
        }
        int applied = player.seekTo(positionMs);
        publishPlayback();
        return applied;
    }

    /** Called by the screen's progress ticker so the scrub bar follows playback. */
    public synchronized void onProgressTick() {
        if (selected != null) {
            publishPlayback();
        }
    }

    public synchronized void requestDelete() {
        if (selected == null) {
            ui.showStatus(SELECT_FIRST);
            return;
        }
        FinalizedSession target = selected;
        ui.confirmDelete(target, () -> confirmDelete(target));
    }

    public synchronized void confirmDelete(FinalizedSession session) {
        player.stop();
        SessionDeleter.Deletion result = deleter.delete(session);
        ui.showStatus((result.complete() ? "Deleted " : "Incomplete delete of ")
                + session.sessionId() + " " + session.identityLabel());
        selected = null;
        refresh();
    }

    public synchronized void release() {
        player.release();
    }

    public synchronized int positionMs() {
        return selected == null ? 0 : player.currentPositionMs();
    }

    public synchronized int durationMs() {
        return selected == null ? 0 : player.durationMs();
    }

    public synchronized boolean isPlaying() {
        return selected != null && player.isPlaying();
    }

    private void publishPlayback() {
        ui.showPlayback(player.currentPositionMs(), player.durationMs(), player.selectedCodec());
    }
}
