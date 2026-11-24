package com.audio.lifelog.dashboard;

import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.sync.SyncStateStore;
import com.audio.lifelog.sync.SyncStatus;

import java.io.IOException;
import java.util.Objects;

/**
 * Single owner of dashboard behaviour: scan → display, select → play, scrub, confirm → delete,
 * and start one immediate offload. The screen never touches files or MediaPlayer itself, and no
 * deletion happens until the UI invokes the confirmation callback. Sync status is read from the
 * durable transfer store, never inferred from a file name or a transport exception.
 */
public final class DashboardController {
    private static final String SELECT_FIRST = "Select a recorded session first";
    private static final String SYNC_REQUESTED = "Sync requested — badges update when the transfer completes";

    private final FinalizedSessionScanner scanner;
    private final AuditPlayer player;
    private final SessionDeleter deleter;
    private final DashboardUi ui;
    private final SyncStateStore syncState;
    private final SyncNowCommand syncNow;
    private FinalizedSession selected;
    private boolean syncInFlight;

    public DashboardController(RecordingStore store, AuditPlayer player,
            SessionDeleter deleter, DashboardUi ui, SyncStateStore syncState,
            SyncNowCommand syncNow) {
        this.scanner = new FinalizedSessionScanner(Objects.requireNonNull(store, "store"));
        this.player = Objects.requireNonNull(player, "player");
        this.deleter = Objects.requireNonNull(deleter, "deleter");
        this.ui = Objects.requireNonNull(ui, "ui");
        this.syncState = Objects.requireNonNull(syncState, "syncState");
        this.syncNow = Objects.requireNonNull(syncNow, "syncNow");
    }

    public synchronized void refresh() {
        java.util.List<FinalizedSession> sessions = scanner.scan();
        if (sessions.isEmpty()) {
            ui.showEmptyState();
        } else {
            ui.showSessions(sessions);
        }
    }

    /** The recorded transfer state of one part; a missing record is PENDING, never a guess. */
    public synchronized SyncStatus syncStatusOf(FinalizedSession session) {
        Objects.requireNonNull(session, "session");
        return syncState.get(session.sessionId(), session.partNumber()).status();
    }

    /**
     * The badge shown for one row. A pruned historical record is never labelled simply "Synced",
     * because that would imply its audio is still on this device.
     */
    public synchronized SyncBadge badgeFor(FinalizedSession session) {
        Objects.requireNonNull(session, "session");
        return session.audioPruned() ? SyncBadge.audioPruned()
                : SyncBadge.from(syncStatusOf(session));
    }

    /**
     * Starts one immediate offload of every unsynced part. The command reports when its result is
     * observable; this same controller then re-reads the store, so badges change without a
     * screen recreation or an app restart. A second tap while in flight is ignored.
     */
    public synchronized void syncNow() {
        if (syncInFlight) {
            return;
        }
        syncInFlight = true;
        ui.showStatus(SYNC_REQUESTED);
        syncNow.start(() -> {
            synchronized (DashboardController.this) {
                syncInFlight = false;
                refresh();
                ui.showStatus("Sync complete — badges updated from transfer state");
            }
        });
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
        if (selected.audioPruned()) {
            ui.showStatus("Audio pruned — the metadata is retained but no local audio remains");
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
