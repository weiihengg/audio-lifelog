package com.audio.lifelog.eventlog;

import android.app.Activity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;

import com.audio.lifelog.R;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.TriggerEventStore;
import com.audio.lifelog.haptics.UiHapticFeedback;

import java.util.ArrayList;
import java.util.List;

/**
 * In-app Event Log screen. It renders a read model derived solely from
 * {@link TriggerEventStore#entries()} — it never opens the JSONL file and never invents a row to
 * fill a gap. Export reuses the same snapshot and formatter, so the text has the same events and
 * ordering as the list on screen.
 */
public final class EventLogActivity extends Activity {
    private TriggerEventStore store;
    private EventLogFormatter formatter;
    private EventLogExportWriter exporter;
    private ArrayAdapter<EventRow> adapter;
    private List<EventEntry> snapshot = new ArrayList<>();
    private UiHapticFeedback haptics;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        haptics = UiHapticFeedback.from(this);
        setContentView(R.layout.activity_event_log);

        // The same shared owner the service uses: forApp caches one store per app context, so
        // viewing an append and producing one cannot involve two rewriting instances.
        store = TriggerEventStore.forApp(this);
        long days = TriggerEventStore.DEFAULT_MAX_AGE_MILLIS / (24L * 60 * 60 * 1000);
        formatter = new EventLogFormatter(TriggerEventStore.DEFAULT_MAX_ENTRIES, days);
        exporter = new EventLogExportWriter(getFilesDir());

        adapter = new ArrayAdapter<EventRow>(this, R.layout.event_log_row,
                R.id.row_timestamp, new ArrayList<>()) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View row = super.getView(position, convertView, parent);
                EventRow item = getItem(position);
                setRowText(row, R.id.row_timestamp, item.timestampLabel());
                setRowText(row, R.id.row_type, item.typeLabel());
                setRowField(row, R.id.row_state, item.stateChangeLabel());
                setRowField(row, R.id.row_reason, item.reasonLabel());
                setRowField(row, R.id.row_detail, item.detailLabel());
                View pip = row.findViewById(R.id.timeline_pip);
                if (pip != null) {
                    int colorRes = pipColorFor(item.typeLabel(), item.stateChangeLabel(), item.detailLabel());
                    pip.setBackgroundTintList(ColorStateList.valueOf(getColor(colorRes)));
                }
                return row;
            }
        };
        ((ListView) findViewById(R.id.event_list)).setAdapter(adapter);
        findViewById(R.id.export_button).setOnClickListener(v -> {
            if (haptics != null) {
                haptics.performClick();
            }
            onExportClicked();
        });

        refresh();
    }

    static int pipColorFor(com.audio.lifelog.events.EventType type, String detail) {
        if (type == null) {
            return R.color.lifelog_accent_disarmed;
        }
        String text = detail == null ? "" : detail.toUpperCase();
        switch (type) {
            case GUARD_REJECTION:
            case INTERRUPTION:
                return R.color.lifelog_accent_recording;
            case CHUNK_ROTATED:
                return R.color.lifelog_accent_synced;
            case BATTERY_CHANGED:
                return R.color.lifelog_accent_disarmed;
            case STATE_TRANSITION:
            default:
                if (text.contains("PAUSED") || text.contains("SUSPEND")
                        || text.contains("LIFT GRACE") || text.contains("ARMED")) {
                    return R.color.lifelog_accent_armed;
                }
                if (text.contains("TRIGGERED") || text.contains("RESUMED")
                        || text.contains("RECORDING") || text.contains("FINALIZED")) {
                    return R.color.lifelog_accent_synced;
                }
                return R.color.lifelog_accent_disarmed;
        }
    }

    private static int pipColorFor(String typeLabel, String stateChangeLabel, String detailLabel) {
        if (typeLabel == null) {
            return R.color.lifelog_accent_disarmed;
        }
        String upper = typeLabel.toUpperCase();
        String combined = (stateChangeLabel == null ? "" : stateChangeLabel) + " "
                + (detailLabel == null ? "" : detailLabel);
        if (upper.contains("REJECT") || upper.contains("INTERRUPT") || upper.contains("ERROR")) {
            return pipColorFor(com.audio.lifelog.events.EventType.GUARD_REJECTION, combined);
        }
        if (upper.contains("CHUNK") || upper.contains("ROTAT")) {
            return pipColorFor(com.audio.lifelog.events.EventType.CHUNK_ROTATED, combined);
        }
        if (upper.contains("BATTERY")) {
            return pipColorFor(com.audio.lifelog.events.EventType.BATTERY_CHANGED, combined);
        }
        if (upper.contains("TRANSITION") || upper.contains("STATE") || upper.contains("RECORD")) {
            return pipColorFor(com.audio.lifelog.events.EventType.STATE_TRANSITION, combined);
        }
        return R.color.lifelog_accent_disarmed;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter != null) {
            refresh(); // a producer may have appended while the screen was in the background
        }
    }

    /** Public seam: re-read through the store's bounded query and repaint the list. */
    public void refresh() {
        snapshot = store.entries();
        List<EventRow> rows = formatter.rows(snapshot);
        adapter.clear();
        adapter.addAll(rows);
        adapter.notifyDataSetChanged();
        ((TextView) findViewById(R.id.retention_caption)).setText(formatter.windowCaption());
        findViewById(R.id.empty_state).setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
    }

    /** Public seam: export the exact timeline currently on screen, then let the user inspect it. */
    public void onExportClicked() {
        refresh();
        String text = formatter.exportText(snapshot);
        exporter.write(text);
        ((TextView) findViewById(R.id.export_status)).setText(getString(
                R.string.export_status_done, snapshot.size(),
                EventLogExportWriter.EXPORT_FILE_NAME));
        new MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Lifelog_Dialog)
                .setTitle(R.string.export_title)
                .setMessage(text)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private static void setRowText(View row, int id, String value) {
        ((TextView) row.findViewById(id)).setText(value);
    }

    private static void setRowField(View row, int id, String value) {
        TextView view = row.findViewById(id);
        view.setText(value);
        view.setVisibility(value == null || value.isEmpty() ? View.GONE : View.VISIBLE);
    }
}
