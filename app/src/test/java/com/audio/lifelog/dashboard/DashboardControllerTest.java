package com.audio.lifelog.dashboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.audiocapture.RecordingCodec;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.sync.SyncRecord;
import com.audio.lifelog.sync.SyncStateStore;
import com.audio.lifelog.sync.SyncStatus;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Confirmation seam and sync-status/button behaviour through the controller's public interface. */
public class DashboardControllerTest {
    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    private RecordingStore store;
    private FakeUi ui;
    private FakeMediaControl control;
    private FakeSyncStateStore syncState;
    private FakeSyncNowCommand syncNow;
    private DashboardController controller;

    @Before
    public void setUp() {
        store = new RecordingStore(filesDir.getRoot());
        ui = new FakeUi();
        control = new FakeMediaControl();
        syncState = new FakeSyncStateStore();
        syncNow = new FakeSyncNowCommand();
        controller = new DashboardController(store, new AuditPlayer(control, store),
                new SessionDeleter(store), ui, syncState, syncNow);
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
    public void prunedPart_showsAnHonestBadgeAndRefusesToPlayMissingAudio() throws Exception {
        FinalizedSession pruned = DashboardFixtures.pruned(store, "ses-pruned", 1);
        controller.refresh();

        assertEquals("Audio pruned", controller.badgeFor(pruned).text());
        assertEquals("Sync status: Synced; local audio pruned, metadata retained",
                controller.badgeFor(pruned).contentDescription());
        controller.select(pruned);
        controller.playSelected();

        assertEquals("no playback of removed audio", 0, control.starts);
        assertNull("no data source is opened for a pruned part", control.dataSource);
        assertTrue(ui.status, ui.status.contains("pruned"));
        assertTrue("the historical JSON is still offered for deletion",
                pruned.metadataFile().isFile());
    }

    @Test
    public void confirmingDeleteOfAPrunedPart_removesOnlyTheRemainingMetadata() throws Exception {
        FinalizedSession pruned = DashboardFixtures.pruned(store, "ses-pruned", 2);
        controller.refresh();
        controller.select(pruned);

        controller.requestDelete();
        ui.confirmationRunnable.run();

        assertFalse(pruned.metadataFile().exists());
        assertFalse(pruned.partFile().exists());
        assertTrue(ui.status, ui.status.contains("Deleted"));
        assertTrue(ui.emptyShown);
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

    @Test
    public void badge_mapsEachPartToItsRecordedTransferState() throws Exception {
        FinalizedSession pending = DashboardFixtures.finalized(store, "ses-b", 1, 60, 512, true);
        FinalizedSession synced = DashboardFixtures.finalized(store, "ses-b", 2, 60, 512, true);
        FinalizedSession failed = DashboardFixtures.finalized(store, "ses-b", 3, 60, 512, true);
        syncState.put(SyncRecord.synced("ses-b", 2, "digest", 11L));
        syncState.put(SyncRecord.failed("ses-b", 3, "TIMEOUT", 12L));

        controller.refresh();

        assertEquals(SyncStatus.PENDING, controller.syncStatusOf(pending));
        assertEquals(SyncStatus.SYNCED, controller.syncStatusOf(synced));
        assertEquals(SyncStatus.FAILED, controller.syncStatusOf(failed));
        assertEquals("Pending", SyncBadge.from(controller.syncStatusOf(pending)).text());
        assertEquals("Synced", SyncBadge.from(controller.syncStatusOf(synced)).text());
        assertEquals("Failed", SyncBadge.from(controller.syncStatusOf(failed)).text());
    }

    @Test
    public void badge_missingRecordIsPendingNeverSynced() throws Exception {
        FinalizedSession part = DashboardFixtures.finalized(store, "ses-new", 1, 60, 512, true);

        controller.refresh();

        assertEquals(SyncStatus.PENDING, controller.syncStatusOf(part));
        assertEquals("Sync status: Pending",
                SyncBadge.from(controller.syncStatusOf(part)).contentDescription());
    }

    @Test
    public void syncNow_startsOneCommandAndRefreshesBadgeFromResultWithoutRecreation() throws Exception {
        FinalizedSession part = DashboardFixtures.finalized(store, "ses-9", 1, 60, 512, true);
        controller.refresh();
        assertEquals(SyncStatus.PENDING, controller.syncStatusOf(part));

        controller.syncNow();
        assertEquals("one immediate offload per tap", 1, syncNow.starts);
        assertFalse("result has not arrived yet", ui.status.contains("Sync complete"));

        syncState.put(SyncRecord.synced("ses-9", 1, "digest", 13L));
        syncNow.finish();

        assertEquals("the same controller shows the recorded result", SyncStatus.SYNCED,
                controller.syncStatusOf(part));
        assertTrue(ui.status, ui.status.contains("complete"));
    }

    @Test
    public void syncNow_ignoresRepeatedTapWhileTheOffloadIsInFlight() throws Exception {
        DashboardFixtures.finalized(store, "ses-9", 1, 60, 512, true);

        controller.syncNow();
        controller.syncNow();

        assertEquals(1, syncNow.starts);
        syncNow.finish();
        controller.syncNow();
        assertEquals(2, syncNow.starts);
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

    /** In-memory transfer state: get/snapshot only, no production store behaviour is mocked. */
    static final class FakeSyncStateStore implements SyncStateStore {
        private final Map<String, SyncRecord> records = new HashMap<>();

        @Override
        public SyncRecord get(String sessionId, int partNumber) {
            SyncRecord record = records.get(sessionId + "#" + partNumber);
            return record == null ? SyncRecord.pending(sessionId, partNumber) : record;
        }

        @Override
        public List<SyncRecord> all() {
            return new ArrayList<>(records.values());
        }

        @Override
        public void put(SyncRecord record) {
            records.put(record.sessionId() + "#" + record.partNumber(), record);
        }
    }

    /** Records starts and lets the test deliver a result through the public callback seam. */
    static final class FakeSyncNowCommand implements SyncNowCommand {
        int starts;
        Runnable result;

        @Override
        public void start(Runnable onResult) {
            starts++;
            result = onResult;
        }

        void finish() {
            Runnable delivered = result;
            result = null;
            delivered.run();
        }
    }
}
