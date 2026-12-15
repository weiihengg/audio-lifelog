package com.audio.lifelog.ui;

import static org.junit.Assert.assertNotNull;

import android.view.LayoutInflater;
import android.view.View;

import com.audio.lifelog.R;
import com.audio.lifelog.dashboard.AuditDashboardActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/**
 * Verifies the redesigned White & Black Audit Dashboard, docked playback deck, and session row
 * card inflation while preserving every existing View ID contract.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class AuditDashboardRedesignTest {

    @Test
    public void dashboard_displaysPlaybackDeckAndAllPreservedControls() {
        AuditDashboardActivity activity = Robolectric.buildActivity(AuditDashboardActivity.class)
                .create().get();

        assertNotNull(activity.findViewById(R.id.dashboard_status));
        assertNotNull(activity.findViewById(R.id.empty_state));
        assertNotNull(activity.findViewById(R.id.session_list));
        assertNotNull(activity.findViewById(R.id.playback_deck));
        assertNotNull(activity.findViewById(R.id.selected_label));
        assertNotNull(activity.findViewById(R.id.selected_context));
        assertNotNull(activity.findViewById(R.id.sync_now_button));
        assertNotNull(activity.findViewById(R.id.cleanup_now_button));
        assertNotNull(activity.findViewById(R.id.scrub_seek));
        assertNotNull(activity.findViewById(R.id.position_label));
        assertNotNull(activity.findViewById(R.id.play_button));
        assertNotNull(activity.findViewById(R.id.pause_button));
        assertNotNull(activity.findViewById(R.id.delete_button));
    }

    @Test
    public void sessionRow_inflatesAsCardWithBadgeAndDetails() {
        AuditDashboardActivity activity = Robolectric.buildActivity(AuditDashboardActivity.class)
                .create().get();
        View row = LayoutInflater.from(activity).inflate(R.layout.session_row, null);

        assertNotNull(row.findViewById(R.id.row_identity));
        assertNotNull(row.findViewById(R.id.row_sync_badge));
        assertNotNull(row.findViewById(R.id.row_details));
    }
}
