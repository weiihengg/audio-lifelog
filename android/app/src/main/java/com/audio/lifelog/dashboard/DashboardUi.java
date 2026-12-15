package com.audio.lifelog.dashboard;

import com.audio.lifelog.audiocapture.RecordingCodec;

import java.util.List;

/** Everything the dashboard controller asks of a screen. The real Activity implements it. */
public interface DashboardUi {
    void showSessions(List<FinalizedSession> sessions);

    void showEmptyState();

    void showSelected(FinalizedSession session);

    void showPlayback(int positionMs, int durationMs, RecordingCodec codec);

    void showStatus(String message);

    /** The callback must be invoked only when the user confirms the delete. */
    void confirmDelete(FinalizedSession session, Runnable onConfirmed);
}
