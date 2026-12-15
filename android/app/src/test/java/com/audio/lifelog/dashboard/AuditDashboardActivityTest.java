package com.audio.lifelog.dashboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Looper;
import android.view.View;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.audio.lifelog.R;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.audiocapture.SessionContext;
import com.audio.lifelog.retention.RetentionPruner;
import com.audio.lifelog.settings.RetentionPolicy;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;
import com.audio.lifelog.sync.SharedPreferencesSyncStateStore;
import com.audio.lifelog.sync.SyncRecord;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowMediaPlayer;
import org.robolectric.shadows.util.DataSource;

import java.io.File;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

/** JVM framework observation of the real screen wiring — not a rendering or touch claim. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class AuditDashboardActivityTest {
    @Rule
    public TemporaryFolder unusedFolder = new TemporaryFolder();

    private RecordingStore store;

    @Before
    public void setUp() {
        store = new RecordingStore(RuntimeEnvironment.getApplication().getFilesDir());
        File[] existing = store.directory().listFiles();
        if (existing != null) {
            for (File file : existing) {
                assertTrue(file.delete());
            }
        }
        // The transfer state is durable SharedPreferences; clear it so each row starts PENDING.
        RuntimeEnvironment.getApplication()
                .getSharedPreferences("lifelog_sync_state", android.content.Context.MODE_PRIVATE)
                .edit().clear().commit();
        TestActivity.command = null;
    }

    private Activity launch() {
        return Robolectric.buildActivity(AuditDashboardActivity.class).setup().get();
    }

    private static String textOf(View view) {
        if (view instanceof TextView) {
            return ((TextView) view).getText().toString();
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < group.getChildCount(); i++) {
                text.append(textOf(group.getChildAt(i))).append(' ');
            }
            return text.toString();
        }
        return "";
    }

    @Test
    public void freshInstall_showsEmptyStateAndNoRows() {
        Activity activity = launch();

        assertEquals(View.VISIBLE, activity.findViewById(R.id.empty_state).getVisibility());
        assertEquals(activity.getString(R.string.empty_sessions),
                ((TextView) activity.findViewById(R.id.empty_state)).getText().toString());
        ListView list = activity.findViewById(R.id.session_list);
        assertEquals(0, list.getAdapter().getCount());
    }

    @Test
    public void finalizedPart_rowShowsTimestampDurationAndSize() throws Exception {
        DashboardFixtures.finalized(store, "ses-7", 1, 3600, 4096, true);

        Activity activity = launch();
        ListView list = activity.findViewById(R.id.session_list);

        assertEquals(1, list.getAdapter().getCount());
        String row = textOf(list.getAdapter().getView(0, null, list));
        assertTrue(row, row.contains("2026-11-22T13:45:06Z"));
        assertTrue(row, row.contains("3600 s"));
        assertTrue(row, row.contains("4096 B"));
        assertTrue(row, row.contains("opus/ogg"));
        assertEquals(View.GONE, activity.findViewById(R.id.empty_state).getVisibility());
    }

    @Test
    public void prunedSession_rowSaysAudioPrunedAndNeverClaimsPlayback() throws Exception {
        DashboardFixtures.pruned(store, "ses-pruned", 1);

        Activity activity = launch();
        ListView list = activity.findViewById(R.id.session_list);

        assertEquals(1, list.getAdapter().getCount());
        String row = rowContaining(list, "ses-pruned");
        assertTrue(row, row.contains("Audio pruned"));
        assertTrue(row, row.contains("audio pruned"));
        assertFalse(row, row.contains("4096 B"));
        list.performItemClick(list.getAdapter().getView(0, null, list), 0,
                list.getAdapter().getItemId(0));
        activity.findViewById(R.id.play_button).performClick();
        assertTrue(((TextView) activity.findViewById(R.id.dashboard_status)).getText().toString()
                .contains("pruned"));
    }

    @Test
    public void selectingRowAndScrubbing_updatesTheOnScreenPosition() throws Exception {
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-7", 1, 90, 512, true);
        ShadowMediaPlayer.addMediaInfo(
                DataSource.toDataSource(session.partFile().getAbsolutePath()),
                new ShadowMediaPlayer.MediaInfo(90_000, 0));
        Activity activity = launch();
        ListView list = activity.findViewById(R.id.session_list);
        View row = list.getAdapter().getView(0, null, list);
        list.performItemClick(row, 0, list.getAdapter().getItemId(0));

        String selected = ((TextView) activity.findViewById(R.id.selected_label)).getText()
                .toString();
        assertTrue(selected, selected.contains("ses-7"));
        assertTrue(selected, selected.contains("part01"));

        SeekBar scrub = activity.findViewById(R.id.scrub_seek);
        assertFalse("scrub waits for a prepared part", scrub.isEnabled());
        activity.findViewById(R.id.play_button).performClick();

        assertTrue("scrub bar starts at zero", scrub.getProgress() == 0);
        ((AuditDashboardActivity) activity).onUserScrub(30_000);
        String position = ((TextView) activity.findViewById(R.id.position_label)).getText()
                .toString();
        assertTrue(position, position.contains("30"));
        assertEquals("the scrub control itself moves to the requested position", 30_000,
                scrub.getProgress());
        assertTrue("selection is still the tapped part",
                ((TextView) activity.findViewById(R.id.selected_label)).getText().toString()
                        .contains(session.sessionId()));
    }

    @Test
    public void deleteAfterConfirmation_removesAudioAndJsonAndShowsEmptyState() throws Exception {
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-7", 1, 60, 512, true);
        Activity activity = launch();
        ListView list = activity.findViewById(R.id.session_list);
        list.performItemClick(list.getAdapter().getView(0, null, list), 0,
                list.getAdapter().getItemId(0));

        activity.findViewById(R.id.delete_button).performClick();
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull("a confirmation must be shown", dialog);
        assertTrue(dialog.isShowing());
        assertTrue("nothing deleted before confirmation", session.partFile().isFile());

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();

        assertFalse(session.partFile().exists());
        assertFalse(session.metadataFile().exists());
        assertEquals(View.VISIBLE, activity.findViewById(R.id.empty_state).getVisibility());
    }

    @Test
    public void cancellingDelete_keepsBothArtifacts() throws Exception {
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-7", 1, 60, 512, true);
        Activity activity = launch();
        ListView list = activity.findViewById(R.id.session_list);
        list.performItemClick(list.getAdapter().getView(0, null, list), 0,
                list.getAdapter().getItemId(0));

        activity.findViewById(R.id.delete_button).performClick();
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();

        assertTrue(session.partFile().isFile());
        assertTrue(session.metadataFile().isFile());
    }

    @Test
    public void eachRowShowsTheRecordedBadgeAndMissingRecordIsPending() throws Exception {
        SharedPreferencesSyncStateStore state =
                new SharedPreferencesSyncStateStore(RuntimeEnvironment.getApplication());
        DashboardFixtures.finalized(store, "ses-pending", 1, 60, 512, true);
        DashboardFixtures.finalized(store, "ses-synced", 1, 60, 512, true);
        DashboardFixtures.finalized(store, "ses-failed", 1, 60, 512, true);
        state.put(SyncRecord.synced("ses-synced", 1, "digest", 10L));
        state.put(SyncRecord.failed("ses-failed", 1, "TIMEOUT", 11L));

        Activity activity = launch();
        ListView list = activity.findViewById(R.id.session_list);
        String pending = rowContaining(list, "ses-pending");
        String synced = rowContaining(list, "ses-synced");
        String failed = rowContaining(list, "ses-failed");

        assertTrue(pending, pending.contains("Pending"));
        assertTrue(synced, synced.contains("Synced"));
        assertTrue(failed, failed.contains("Failed"));
        android.view.View badge = viewContaining(list, "ses-pending")
                .findViewById(R.id.row_sync_badge);
        assertEquals("Sync status: Pending", badge.getContentDescription().toString());
    }

    @Test
    public void selectedSessionShowsCapturedContextOrAnHonestNotCapturedLabel() throws Exception {
        DashboardFixtures.finalizedWithContext(store, "ses-ctx", 1,
                SessionContext.of("Studio_5G", "FACE_UP", "3 percent over 4 hours"));
        Activity activity = launch();
        ListView list = activity.findViewById(R.id.session_list);
        list.performItemClick(list.getAdapter().getView(0, null, list), 0,
                list.getAdapter().getItemId(0));
        String captured = ((TextView) activity.findViewById(R.id.selected_context))
                .getText().toString();
        assertTrue(captured, captured.contains("Studio_5G"));
        assertTrue(captured, captured.contains("FACE_UP"));
        assertTrue(captured, captured.contains("3 percent over 4 hours"));

        DashboardFixtures.finalized(store, "ses-plain", 2, 60, 512, true);
        activity = launch();
        list = activity.findViewById(R.id.session_list);
        android.view.View plainRow = viewContaining(list, "ses-plain");
        list.performItemClick(plainRow, positionOf(list, "ses-plain"),
                list.getAdapter().getItemId(positionOf(list, "ses-plain")));
        String missing = ((TextView) activity.findViewById(R.id.selected_context))
                .getText().toString();
        assertTrue(missing, missing.contains("Not captured"));
        assertFalse(missing, missing.contains("Studio_5G"));
    }

    @Test
    public void syncNowButton_startsTheInjectedCommandAndRefreshesTheBadgeInPlace() throws Exception {
        DashboardFixtures.finalized(store, "ses-9", 1, 60, 512, true);
        TestActivity.command = onResult -> {
            new SharedPreferencesSyncStateStore(RuntimeEnvironment.getApplication())
                    .put(SyncRecord.synced("ses-9", 1, "digest", 12L));
            onResult.run();
        };

        Activity activity = Robolectric.buildActivity(TestActivity.class).setup().get();
        ListView list = activity.findViewById(R.id.session_list);
        assertTrue(textOf(list.getAdapter().getView(0, null, list)).contains("Pending"));

        activity.findViewById(R.id.sync_now_button).performClick();

        assertTrue(textOf(list.getAdapter().getView(0, null, list)).contains("Synced"));
        assertTrue(((TextView) activity.findViewById(R.id.dashboard_status)).getText().toString()
                .contains("complete"));
    }

    @Test
    public void cleanupNowButton_removesOnlySentAudioAndShowsThePrunedRowHonestly() throws Exception {
        long now = Instant.parse("2026-11-26T12:00:00Z").toEpochMilli();
        CleanupTestActivity.clock = Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC);
        TestActivity.command = onResult -> { }; // unused by this tap, but the controller owns one seam
        new SharedPreferencesSettingsRepository(RuntimeEnvironment.getApplication()).save(
                Settings.defaults().toBuilder()
                        .retentionPolicy(RetentionPolicy.MANUAL_ONLY).build());
        FinalizedSession sent = DashboardFixtures.finalized(store, "ui-sent", 1, 60, 512, true);
        FinalizedSession pending = DashboardFixtures.finalized(store, "ui-pending", 1, 60, 512, true);
        new SharedPreferencesSyncStateStore(RuntimeEnvironment.getApplication())
                .put(SyncRecord.synced("ui-sent", 1, "digest", now - 3_600_000L));

        Activity activity = Robolectric.buildActivity(CleanupTestActivity.class).setup().get();
        activity.findViewById(R.id.cleanup_now_button).performClick();

        assertFalse("sent audio removed by the on-screen button", sent.partFile().isFile());
        assertTrue("unsynced audio untouched", pending.partFile().isFile());
        assertTrue("companion retained", sent.metadataFile().isFile());
        String status = ((TextView) activity.findViewById(R.id.dashboard_status))
                .getText().toString();
        assertTrue(status, status.contains("Cleanup complete"));
        ListView list = activity.findViewById(R.id.session_list);
        assertTrue(rowContaining(list, "ui-sent").contains("Audio pruned"));
        assertTrue(rowContaining(list, "ui-pending").contains("Pending"));
    }

    private static String rowContaining(ListView list, String sessionId) {
        return textOf(viewContaining(list, sessionId));
    }

    private static android.view.View viewContaining(ListView list, String sessionId) {
        for (int i = 0; i < list.getAdapter().getCount(); i++) {
            android.view.View row = list.getAdapter().getView(i, null, list);
            if (textOf(row).contains(sessionId)) {
                return row;
            }
        }
        throw new AssertionError("no row for " + sessionId);
    }

    private static int positionOf(ListView list, String sessionId) {
        for (int i = 0; i < list.getAdapter().getCount(); i++) {
            if (textOf(list.getAdapter().getView(i, null, list)).contains(sessionId)) {
                return i;
            }
        }
        throw new AssertionError("no row for " + sessionId);
    }

    /** A protected factory is the screen's only injected seam; production wiring is unchanged. */
    public static class TestActivity extends AuditDashboardActivity {
        static SyncNowCommand command;

        @Override
        protected SyncNowCommand createSyncNowCommand() {
            return command;
        }
    }

    /** Fixed-clock seam for the cleanup button; no wall-clock wait or device needed. */
    public static final class CleanupTestActivity extends TestActivity {
        static Clock clock;

        @Override
        protected RetentionPruner createRetentionPruner(RecordingStore store) {
            return new RetentionPruner(clock, store);
        }
    }
}
