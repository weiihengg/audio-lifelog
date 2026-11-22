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
}
