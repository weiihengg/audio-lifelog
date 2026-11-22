package com.audio.lifelog.dashboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.audiocapture.RecordingCodec;
import com.audio.lifelog.audiocapture.RecordingStore;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.ArrayList;
import java.util.List;

/** Confirmation seam: nothing is deleted on request; both artifacts go only on confirmation. */
public class DashboardControllerTest {
    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    private RecordingStore store;
    private FakeUi ui;
    private FakeMediaControl control;
    private DashboardController controller;

    @Before
    public void setUp() {
        store = new RecordingStore(filesDir.getRoot());
        ui = new FakeUi();
        control = new FakeMediaControl();
        controller = new DashboardController(store, new AuditPlayer(control, store),
                new SessionDeleter(store), ui);
    }

    @Test
    public void refresh_showsEveryFinalizedSessionWithTimestampDurationAndSize() throws Exception {
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-7", 1, 3600, 4096, true);

        controller.refresh();

        assertEquals(1, ui.sessions.size());
        FinalizedSession shown = ui.sessions.get(0);
        assertEquals("2026-11-22T13:45:06Z", shown.timestampLabel());
        assertEquals("3600 s", shown.durationLabel());
        assertEquals("4096 B", shown.sizeLabel());
        assertEquals(RecordingCodec.OPUS_OGG, shown.codec());
        assertEquals(session.partFile(), shown.partFile());
        assertFalse(ui.emptyShown);
    }

    @Test
    public void requestDelete_doesNotTouchFilesUntilConfirmed() throws Exception {
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-7", 1, 60, 512, true);
        controller.refresh();
        controller.select(session);

        controller.requestDelete();

        assertNotNull("a confirmation must be shown", ui.pendingConfirmation);
        assertTrue("no deletion before the user confirms", session.partFile().isFile());
        assertTrue(session.metadataFile().isFile());

        ui.confirmationRunnable.run();
        assertFalse(session.partFile().exists());
        assertFalse(session.metadataFile().exists());
    }

    @Test
    public void confirmDelete_stopsPlaybackAndRefreshesToEmptyState() throws Exception {
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-7", 1, 90, 512, true);
        control.durationMs = 90_000;
        controller.refresh();
        controller.select(session);
        controller.playSelected();
        assertTrue(control.playing);

        controller.requestDelete();
        ui.confirmationRunnable.run();

        assertFalse(control.playing);
        assertTrue(ui.emptyShown);
        assertTrue(ui.status.contains("ses-7"));
        assertFalse(session.partFile().exists());
        assertFalse(session.metadataFile().exists());
    }

    @Test
    public void seekTo_updatesPositionAndCodecFromMetadata() throws Exception {
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-aac", 1, 90, 512, false);
        control.durationMs = 90_000;
        controller.select(session);
        controller.playSelected();

        controller.seekTo(60_000);
        control.positionMs = 60_000;
        controller.onProgressTick();

        assertEquals(List.of(60_000), control.seeks);
        assertEquals(60_000, ui.progressPosition);
        assertEquals(90_000, ui.progressDuration);
        assertEquals(RecordingCodec.AAC_LC_MPEG4, ui.progressCodec);
    }

    @Test
    public void freshStore_refreshRendersEmptyState() {
        controller.refresh();
        assertTrue(ui.emptyShown);
        assertTrue(ui.sessions.isEmpty());
    }

    private static final class FakeUi implements DashboardUi {
        final List<FinalizedSession> sessions = new ArrayList<>();
        boolean emptyShown;
        String status = "";
        Runnable confirmationRunnable;
        FinalizedSession pendingConfirmation;
        int progressPosition;
        int progressDuration;
        RecordingCodec progressCodec;

        @Override
        public void showSessions(List<FinalizedSession> sessions) {
            this.sessions.clear();
            this.sessions.addAll(sessions);
            emptyShown = false;
        }

        @Override
        public void showEmptyState() {
            emptyShown = true;
            sessions.clear();
        }

        @Override
        public void showSelected(FinalizedSession session) {
        }

        @Override
        public void showPlayback(int positionMs, int durationMs, RecordingCodec codec) {
            progressPosition = positionMs;
            progressDuration = durationMs;
            progressCodec = codec;
        }

        @Override
        public void showStatus(String message) {
            status = message;
        }

        @Override
        public void confirmDelete(FinalizedSession session, Runnable onConfirmed) {
            pendingConfirmation = session;
            confirmationRunnable = onConfirmed;
        }
    }
}
