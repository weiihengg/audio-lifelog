package com.audio.lifelog.ui;

import static org.junit.Assert.assertNotNull;

import android.view.LayoutInflater;
import android.view.View;

import com.audio.lifelog.R;
import com.audio.lifelog.eventlog.EventLogActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/**
 * Verifies the redesigned White & Black Event Log timeline layout, state pips, and preserved
 * View IDs.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class EventLogRedesignTest {

    @Test
    public void eventLog_displaysHeaderListAndExportButton() {
        EventLogActivity activity = Robolectric.buildActivity(EventLogActivity.class).create().get();

        assertNotNull(activity.findViewById(R.id.retention_caption));
        assertNotNull(activity.findViewById(R.id.empty_state));
        assertNotNull(activity.findViewById(R.id.event_list));
        assertNotNull(activity.findViewById(R.id.export_status));
        assertNotNull(activity.findViewById(R.id.export_button));
    }

    @Test
    public void eventLogRow_inflatesTimelinePipAndLine() {
        EventLogActivity activity = Robolectric.buildActivity(EventLogActivity.class).create().get();
        View row = LayoutInflater.from(activity).inflate(R.layout.event_log_row, null);

        assertNotNull(row.findViewById(R.id.timeline_pip));
        assertNotNull(row.findViewById(R.id.timeline_line));
        assertNotNull(row.findViewById(R.id.row_timestamp));
        assertNotNull(row.findViewById(R.id.row_type));
        assertNotNull(row.findViewById(R.id.row_state));
        assertNotNull(row.findViewById(R.id.row_reason));
        assertNotNull(row.findViewById(R.id.row_detail));
    }
}
