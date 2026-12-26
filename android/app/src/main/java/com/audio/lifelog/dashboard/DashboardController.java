package com.audio.lifelog.dashboard;

import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.retention.RetentionPruner;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SettingsRepository;
import com.audio.lifelog.sync.SyncStateStore;
import com.audio.lifelog.sync.SyncStatus;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;

/**
 * Single owner of dashboard behaviour: scan → display, select → play, scrub, confirm → delete,
 * start one immediate offload, and pruned-audio cleanup on demand. The screen never touches files
 * or MediaPlayer itself, and no deletion happens until the UI invokes the confirmation callback.
 * Sync status is read from the durable transfer store, never inferred from a file name or a
 * transport exception. Cleanup delegates to the one retention pruner through the saved settings.
 */
public final class DashboardController {
    private static final String SELECT_FIRST = "Select a recorded session first";
    private static final String SYNC_REQUESTED = "Sync requested — badges update when the transfer completes";
    private static final String CLEANUP_NOTHING = "Cleanup complete — nothing eligible to remove";

    private final FinalizedSessionScanner scanner;
    private final AuditPlayer player;
    private final SessionDeleter deleter;
    private final DashboardUi ui;
    private final SyncStateStore syncState;
    private final SyncNowCommand syncNow;
    private final RetentionPruner pruner;
    private final SettingsRepository settings;
    private FinalizedSession selected;
    private DashboardUi.PlaybackState playbackState = DashboardUi.PlaybackState.IDLE;
    private boolean syncInFlight;

    public DashboardController(RecordingStore store, AuditPlayer player,
            SessionDeleter deleter, DashboardUi ui, SyncStateStore syncState,
            SyncNowCommand syncNow, RetentionPruner pruner, SettingsRepository settings) {
        this.scanner = new FinalizedSessionScanner(Objects.requireNonNull(store, "store"));
        this.player = Objects.requireNonNull(player, "player");
        this.deleter = Objects.requireNonNull(deleter, "deleter");
        this.ui = Objects.requireNonNull(ui, "ui");
        this.syncState = Objects.requireNonNull(syncState, "syncState");
        this.syncNow = Objects.requireNonNull(syncNow, "syncNow");
        this.pruner = Objects.requireNonNull(pruner, "pruner");
        this.settings = Objects.requireNonNull(settings, "settings");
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

    /**
     * One-tap cleanup of audio already safely sent. Uses the one retention pruner on demand with the
     * currently saved rule, then re-scans so the screen reports the pruned badge in place. A repeat
     * tap is harmless: the pruner reports zero removals and the status says so.
     *
     * @return the number of parts whose audio was removed by this tap
     */
    public synchronized int cleanUpNow() {
        Settings current = settings.load();
        try {
            int removed = pruner.pruneNow(current, syncState);
            refresh();
            selected = null; // a global pass may have removed the selected part's audio
            ui.showStatus(removed == 0 ? CLEANUP_NOTHING
                    : "Cleanup complete — removed audio from " + removed
                            + " part(s); metadata retained");
            return removed;
        } catch (UncheckedIOException | IllegalStateException aborted) {
            // The pruner aborts rather than let the stored fact disagree with disk. Say so, and
            // never offer a selection that may point at audio deleted earlier in this pass.
            refresh();
            selected = null;
            ui.showError("Cleanup incomplete — a companion could not be updated; "
                    + "the marker will be repaired on the next pass");
            ui.showPlaybackState(DashboardUi.PlaybackState.IDLE, null);
            return 0;
        }
    }

    public synchronized void select(FinalizedSession session) {
        FinalizedSession next = Objects.requireNonNull(session, "session");
        if (selected != null && player.isPlaying()) {
            player.stop();
        }
        selected = next;
        playbackState = DashboardUi.PlaybackState.IDLE;
        ui.showSelected(selected);
        ui.showPlaybackState(DashboardUi.PlaybackState.IDLE, null);
    }

    public synchronized void playSelected() {
        if (selected == null) {
            ui.showStatus(SELECT_FIRST);
            return;
        }
        if (selected.audioPruned()) {
            playbackState = DashboardUi.PlaybackState.ERROR;
            ui.showError("Audio pruned — metadata is kept, but no local audio remains on this device.");
            ui.showPlaybackState(DashboardUi.PlaybackState.ERROR, "Audio pruned");
            return;
        }
        try {
            player.play(selected);
            playbackState = DashboardUi.PlaybackState.PLAYING;
            publishPlayback();
            ui.showPlaybackState(DashboardUi.PlaybackState.PLAYING, null);
        } catch (IOException e) {
            playbackState = DashboardUi.PlaybackState.ERROR;
            ui.showError("Couldn't play this recording: " + e.getMessage());
            ui.showPlaybackState(DashboardUi.PlaybackState.ERROR, "Unavailable");
        }
    }

    public synchronized void pause() {
        player.pause();
        playbackState = DashboardUi.PlaybackState.PAUSED;
        publishPlayback();
        ui.showPlaybackState(DashboardUi.PlaybackState.PAUSED, null);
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
            if (playbackState == DashboardUi.PlaybackState.PLAYING && !player.isPlaying()) {
                playbackState = DashboardUi.PlaybackState.PAUSED;
                ui.showPlaybackState(DashboardUi.PlaybackState.PAUSED, null);
            }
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
        playbackState = DashboardUi.PlaybackState.IDLE;
        ui.showPlaybackState(DashboardUi.PlaybackState.IDLE, null);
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
