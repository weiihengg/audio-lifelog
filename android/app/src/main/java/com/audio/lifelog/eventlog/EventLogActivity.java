package com.audio.lifelog.eventlog;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;

import com.audio.lifelog.R;
import com.audio.lifelog.eventlog.EventTimelineGrouper.BlockKind;
import com.audio.lifelog.eventlog.EventTimelineGrouper.DayGroup;
import com.audio.lifelog.eventlog.EventTimelineGrouper.RecordingOutcome;
import com.audio.lifelog.eventlog.EventTimelineGrouper.TimelineBlock;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.EventType;
import com.audio.lifelog.events.TriggerEventStore;
import com.audio.lifelog.haptics.UiHapticFeedback;
import com.audio.lifelog.ui.LifelogDialogs;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * In-app Event Log screen. It renders a read model derived solely from
 * {@link TriggerEventStore#entries()} via {@link EventTimelineGrouper} — it never opens the JSONL
 * file, never deletes raw events, and never invents a row to fill a gap. Export reuses the same
 * snapshot and {@link EventLogFormatter}, so the exported text has the exact underlying events.
 */
public final class EventLogActivity extends Activity {
    static final int VIEW_TYPE_DAY_HEADER = 0;
    static final int VIEW_TYPE_RECORDING_BLOCK = 1;
    static final int VIEW_TYPE_IDLE_SPAN = 2;
    static final int VIEW_TYPE_RAW_EVENT = 3;

    private static final class TimelineItem {
        final int viewType;
        final DayGroup day;
        final TimelineBlock block;
        final EventRow row;

        private TimelineItem(int viewType, DayGroup day, TimelineBlock block, EventRow row) {
            this.viewType = viewType;
            this.day = day;
            this.block = block;
            this.row = row;
        }

        static TimelineItem dayHeader(DayGroup day) {
            return new TimelineItem(VIEW_TYPE_DAY_HEADER, day, null, null);
        }

        static TimelineItem block(TimelineBlock block) {
            int type = block.kind() == BlockKind.RECORDING
                    ? VIEW_TYPE_RECORDING_BLOCK : VIEW_TYPE_IDLE_SPAN;
            return new TimelineItem(type, null, block, null);
        }

        static TimelineItem rawEvent(EventRow row) {
            return new TimelineItem(VIEW_TYPE_RAW_EVENT, null, null, row);
        }
    }

    private TriggerEventStore store;
    private EventLogFormatter formatter;
    private Clock clock;
    private EventTimelineGrouper grouper;
    private EventLogExportWriter exporter;
    private TimelineAdapter adapter;
    private List<EventEntry> snapshot = new ArrayList<>();
    private List<DayGroup> dayGroups = new ArrayList<>();
    private final Set<String> expandedBlockIds = new HashSet<>();
    private UiHapticFeedback haptics;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        haptics = UiHapticFeedback.from(this);
        setContentView(R.layout.activity_event_log);
        if (savedInstanceState != null) {
            ArrayList<String> savedExpanded = savedInstanceState.getStringArrayList("expandedBlockIds");
            if (savedExpanded != null) {
                expandedBlockIds.addAll(savedExpanded);
            }
        }
        View backButton = findViewById(R.id.back_button);
        if (backButton != null) {
            backButton.setOnClickListener(v -> {
                if (haptics != null) {
                    haptics.performClick();
                }
                finish();
            });
        }

        // The same shared owner the service uses: forApp caches one store per app context, so
        // viewing an append and producing one cannot involve two rewriting instances.
        store = TriggerEventStore.forApp(this);
        long days = TriggerEventStore.DEFAULT_MAX_AGE_MILLIS / (24L * 60 * 60 * 1000);
        formatter = new EventLogFormatter(TriggerEventStore.DEFAULT_MAX_ENTRIES, days);
        grouper = new EventTimelineGrouper();
        exporter = new EventLogExportWriter(getFilesDir());

        adapter = new TimelineAdapter();
        ListView listView = findViewById(R.id.event_list);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> toggleItem(position));

        findViewById(R.id.export_button).setOnClickListener(v -> {
            if (haptics != null) {
                haptics.performClick();
            }
            onExportClicked();
        });

        refresh();
    }

    private void toggleItem(int position) {
        if (position < 0 || position >= adapter.items.size()) {
            return;
        }
        TimelineItem item = adapter.items.get(position);
        if (item.block == null) {
            return;
        }
        if (haptics != null) {
            haptics.performClick();
        }
        String blockId = item.block.id();
        if (!expandedBlockIds.add(blockId)) {
            expandedBlockIds.remove(blockId);
        }
        rebuildItems();
    }

    private void rebuildItems() {
        List<TimelineItem> items = new ArrayList<>();
        for (DayGroup day : dayGroups) {
            items.add(TimelineItem.dayHeader(day));
            for (TimelineBlock block : day.blocks()) {
                items.add(TimelineItem.block(block));
                if (expandedBlockIds.contains(block.id())) {
                    List<EventRow> rows = formatter.rows(block.events());
                    for (EventRow row : rows) {
                        items.add(TimelineItem.rawEvent(row));
                    }
                }
            }
        }
        adapter.setItems(items);
    }

    static int pipColorFor(EventType type, String detail) {
        if (type == null) {
            return R.color.lifelog_accent_disarmed;
        }
        String text = detail == null ? "" : detail.toUpperCase(Locale.ROOT);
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

    static int pipColorFor(String typeLabel, String stateChangeLabel, String detailLabel) {
        if (typeLabel == null) {
            return R.color.lifelog_accent_disarmed;
        }
        String upper = typeLabel.toUpperCase(Locale.ROOT);
        String combined = (stateChangeLabel == null ? "" : stateChangeLabel) + " "
                + (detailLabel == null ? "" : detailLabel);
        if (upper.contains("REJECT") || upper.contains("INTERRUPT") || upper.contains("ERROR")) {
            return pipColorFor(EventType.GUARD_REJECTION, combined);
        }
        if (upper.contains("CHUNK") || upper.contains("ROTAT")) {
            return pipColorFor(EventType.CHUNK_ROTATED, combined);
        }
        if (upper.contains("BATTERY")) {
            return pipColorFor(EventType.BATTERY_CHANGED, combined);
        }
        if (upper.contains("TRANSITION") || upper.contains("STATE") || upper.contains("RECORD")) {
            return pipColorFor(EventType.STATE_TRANSITION, combined);
        }
        return R.color.lifelog_accent_disarmed;
    }

    private static int recordingAccentColor(RecordingOutcome outcome) {
        if (outcome == null) {
            return R.color.lifelog_accent_synced;
        }
        switch (outcome) {
            case RECORDING_NOW:
                return R.color.lifelog_accent_recording;
            case INTERRUPTED:
                return R.color.lifelog_accent_armed;
            case FINALIZED:
            default:
                return R.color.lifelog_accent_synced;
        }
    }

    private static String recordingSymbol(RecordingOutcome outcome) {
        if (outcome == null) {
            return "●";
        }
        switch (outcome) {
            case RECORDING_NOW:
                return "●";
            case INTERRUPTED:
                return "!";
            case FINALIZED:
            default:
                return "✓";
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putStringArrayList("expandedBlockIds", new ArrayList<>(expandedBlockIds));
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter != null) {
            refresh(); // a producer may have appended while the screen was in the background
        }
    }

    /** Package-private clock seam for deterministic midnight-rollover and live-duration tests. */
    void setClock(Clock clock) {
        this.clock = clock;
    }

    /** Public seam: re-read through the store's bounded query and repaint the grouped timeline. */
    public void refresh() {
        Instant now = clock != null ? clock.instant() : Instant.now();
        ZoneId zone = clock != null ? clock.getZone() : ZoneId.systemDefault();
        grouper = new EventTimelineGrouper(Clock.fixed(now, zone));
        snapshot = store.entries();
        dayGroups = grouper.group(snapshot);
        rebuildItems();
        ((TextView) findViewById(R.id.retention_caption)).setText(formatter.windowCaption());
        findViewById(R.id.empty_state).setVisibility(dayGroups.isEmpty() ? View.VISIBLE : View.GONE);
    }

    /** Public seam: export the exact underlying store snapshot, then let the user inspect it. */
    public void onExportClicked() {
        refresh();
        String text = formatter.exportText(snapshot);
        exporter.write(text);
        TextView exportStatus = findViewById(R.id.export_status);
        exportStatus.setText(getString(
                R.string.export_status_done, snapshot.size(),
                EventLogExportWriter.EXPORT_FILE_NAME));
        exportStatus.setVisibility(View.VISIBLE);
        LifelogDialogs.builder(this)
                .setTitle(R.string.export_title)
                .setMessage(text)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private final class TimelineAdapter extends BaseAdapter {
        private final LayoutInflater inflater = LayoutInflater.from(EventLogActivity.this);
        private final List<TimelineItem> items = new ArrayList<>();
        private final int rawIndentPx = Math.round(16 * getResources().getDisplayMetrics().density);

        void setItems(List<TimelineItem> newItems) {
            items.clear();
            items.addAll(newItems);
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public int getViewTypeCount() {
            return 4;
        }

        @Override
        public int getItemViewType(int position) {
            return items.get(position).viewType;
        }

        @Override
        public boolean isEnabled(int position) {
            return items.get(position).block != null;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            TimelineItem item = items.get(position);
            switch (item.viewType) {
                case VIEW_TYPE_DAY_HEADER:
                    return bindDayHeader(item.day, convertView, parent);
                case VIEW_TYPE_RECORDING_BLOCK:
                    return bindRecordingBlock(item.block, convertView, parent);
                case VIEW_TYPE_IDLE_SPAN:
                    return bindIdleSpan(item.block, convertView, parent);
                case VIEW_TYPE_RAW_EVENT:
                default:
                    return bindRawEvent(item.row, convertView, parent);
            }
        }

        private View bindDayHeader(DayGroup day, View convertView, ViewGroup parent) {
            View view = convertView != null ? convertView
                    : inflater.inflate(R.layout.event_log_day_header, parent, false);
            setRowText(view, R.id.day_header_label, day.label());
            setRowText(view, R.id.day_header_summary, day.summaryLabel());
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            view.setContentDescription(getString(R.string.event_log_day_cd,
                    day.label(), day.summaryLabel()));
            return view;
        }

        private View bindRecordingBlock(TimelineBlock block, View convertView, ViewGroup parent) {
            View view = convertView != null ? convertView
                    : inflater.inflate(R.layout.event_log_recording_block, parent, false);
            boolean expanded = expandedBlockIds.contains(block.id());
            int accentColor = getColor(recordingAccentColor(block.outcome()));

            View rail = view.findViewById(R.id.recording_rail);
            if (rail != null) {
                rail.setBackgroundColor(accentColor);
            }
            TextView symbol = view.findViewById(R.id.recording_status_symbol);
            if (symbol != null) {
                symbol.setText(recordingSymbol(block.outcome()));
                symbol.setTextColor(accentColor);
            }
            setRowText(view, R.id.recording_duration, block.durationLabel());
            setRowText(view, R.id.recording_time_range, block.timeRangeLabel());
            setRowText(view, R.id.recording_summary, block.summaryLabel());
            View chevron = view.findViewById(R.id.recording_chevron);
            if (chevron != null) {
                chevron.setRotation(expanded ? 0f : -90f);
            }

            String hint = getString(expanded
                    ? R.string.event_log_collapse_hint : R.string.event_log_expand_hint);
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            view.setContentDescription(getString(R.string.event_log_recording_cd,
                    block.timeRangeLabel(), block.durationLabel(), block.summaryLabel(), hint));
            return view;
        }

        private View bindIdleSpan(TimelineBlock block, View convertView, ViewGroup parent) {
            View view = convertView != null ? convertView
                    : inflater.inflate(R.layout.event_log_idle_span, parent, false);
            boolean expanded = expandedBlockIds.contains(block.id());
            setRowText(view, R.id.idle_span_symbol, getString(R.string.event_log_idle_symbol));
            setRowText(view, R.id.idle_span_summary, block.summaryLabel());
            View chevron = view.findViewById(R.id.idle_span_chevron);
            if (chevron != null) {
                chevron.setRotation(expanded ? 0f : -90f);
            }

            String hint = getString(expanded
                    ? R.string.event_log_collapse_hint : R.string.event_log_expand_hint);
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            view.setContentDescription(getString(R.string.event_log_idle_cd,
                    block.summaryLabel(), hint));
            return view;
        }

        private View bindRawEvent(EventRow item, View convertView, ViewGroup parent) {
            View row = convertView != null ? convertView
                    : inflater.inflate(R.layout.event_log_row, parent, false);
            row.setPaddingRelative(rawIndentPx, row.getPaddingTop(),
                    row.getPaddingEnd(), row.getPaddingBottom());
            setRowText(row, R.id.row_timestamp, item.timestampLabel());
            setRowText(row, R.id.row_type, item.typeLabel());
            setRowField(row, R.id.row_state, item.stateChangeLabel());
            setRowField(row, R.id.row_reason, item.reasonLabel());
            setRowField(row, R.id.row_detail, item.detailLabel());
            View pip = row.findViewById(R.id.timeline_pip);
            if (pip != null) {
                int colorRes = pipColorFor(item.typeLabel(), item.stateChangeLabel(),
                        item.detailLabel());
                pip.setBackgroundTintList(ColorStateList.valueOf(getColor(colorRes)));
            }
            return row;
        }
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
