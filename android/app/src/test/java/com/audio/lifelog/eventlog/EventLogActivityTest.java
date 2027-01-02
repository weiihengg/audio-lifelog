package com.audio.lifelog.eventlog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.audio.lifelog.testing.TestDialogs;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;

import com.audio.lifelog.ui.MainActivity;
import com.audio.lifelog.R;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.BatteryLevelSource;
import com.audio.lifelog.events.EventClock;
import com.audio.lifelog.events.GuardReason;
import com.audio.lifelog.events.Interruption;
import com.audio.lifelog.events.TriggerEventStore;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, NOT device evidence. Real widgets in the real
 * EventLogActivity are driven through public widget APIs; events are injected only through the
 * ticket 02 store's public append methods. Robolectric neither rasterises views nor renders an
 * actual share sheet.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class EventLogActivityTest {
    private File filesDir;
    private EventLogExportWriter writer;

    @Before
    public void setUp() {
        filesDir = RuntimeEnvironment.getApplication().getFilesDir();
        writer = new EventLogExportWriter(filesDir);
        if (writer.destination().exists()) {
            assertTrue(writer.destination().delete());
        }
        TriggerEventStore store = TriggerEventStore.forApp(RuntimeEnvironment.getApplication());
        if (store.file().exists()) {
            assertTrue(store.file().delete());
        }
    }

    /** A clock advanced by the test, so injected events get distinct real stored timestamps. */
    private static final class StepClock implements EventClock {
        private long now = System.currentTimeMillis() - 10_000L;

        @Override
        public long nowUtcMillis() {
            return now;
        }

        void advance() {
            now += 1_000L;
        }
    }

    private void injectThreeEvents() {
        StepClock clock = new StepClock();
        BatteryLevelSource battery = () -> 50;
        TriggerEventStore store = new TriggerEventStore(filesDir, clock, battery, 2000,
                TriggerEventStore.DEFAULT_MAX_AGE_MILLIS);
        store.recordTransition(State.DISARMED, State.IDLE, null);
        clock.advance();
        store.recordGuardRejection(GuardReason.LUX_TOO_LOW, State.IDLE, "desk surface");
        clock.advance();
        store.recordInterruption(Interruption.CALL_STARTED, null);
    }

    private Activity launch() {
        return Robolectric.buildActivity(EventLogActivity.class).setup().get();
    }

    private static String textOf(View view) {
        if (view instanceof TextView) {
            return ((TextView) view).getText().toString();
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < group.getChildCount(); i++) {
                text.append(textOf(group.getChildAt(i))).append(' ');
            }
            return text.toString();
        }
        return "";
    }

    private static String rowText(Activity activity, int position) {
        ListView list = activity.findViewById(R.id.event_list);
        return textOf(list.getAdapter().getView(position, null, list));
    }

    @Test
    public void freshInstall_showsEmptyStateAndRetentionCaptionWithoutPlaceholderRows() {
        Activity activity = launch();

        assertEquals(View.VISIBLE, activity.findViewById(R.id.empty_state).getVisibility());
        assertEquals(activity.getString(R.string.empty_events),
                ((TextView) activity.findViewById(R.id.empty_state)).getText().toString());
        assertEquals(0, ((ListView) activity.findViewById(R.id.event_list))
                .getAdapter().getCount());
        String caption = ((TextView) activity.findViewById(R.id.retention_caption))
                .getText().toString();
        assertTrue(caption, caption.contains("2000"));
        assertTrue(caption, caption.contains("7 days"));
        assertNull("the viewer must not request a permission",
                Shadows.shadowOf(activity).getLastRequestedPermission());
    }

    @Test
    public void forApp_sharesOneOwnerBetweenTheProducerAndTheViewer() {
        android.content.Context app = RuntimeEnvironment.getApplication();
        TriggerEventStore owner = TriggerEventStore.forApp(app);

        assertSame("every producer and viewer must get the same owner", owner,
                TriggerEventStore.forApp(app));
        owner.recordChunkRotated("ses-7", 2);

        Activity activity = launch();
        ListView list = activity.findViewById(R.id.event_list);
        // Day header + 1 Recording block (collapsed by default)
        assertEquals(2, list.getAdapter().getCount());
        assertEquals(EventLogActivity.VIEW_TYPE_DAY_HEADER, list.getAdapter().getItemViewType(0));
        assertEquals(EventLogActivity.VIEW_TYPE_RECORDING_BLOCK, list.getAdapter().getItemViewType(1));
        assertTrue(rowText(activity, 1).contains("Recording"));
        assertTrue(rowText(activity, 1).replace('\u00A0', ' ').contains("1 part"));

        // Expand recording block to inspect exact raw event
        list.performItemClick(list.getAdapter().getView(1, null, list), 1, 1);
        assertEquals(3, list.getAdapter().getCount());
        assertEquals(EventLogActivity.VIEW_TYPE_RAW_EVENT, list.getAdapter().getItemViewType(2));
        String row = rowText(activity, 2);
        assertTrue(row, row.contains("Chunk rotated"));
        assertTrue(row, row.contains("ses-7 part 2"));
    }

    @Test
    public void injectedEvents_collapseIntoIdleSpanAndExpandToPlainLanguageRows() {
        injectThreeEvents();

        Activity activity = launch();
        ListView list = activity.findViewById(R.id.event_list);

        // Day header + 1 collapsed Idle span (3 non-recording events)
        assertEquals(2, list.getAdapter().getCount());
        assertEquals(View.GONE, activity.findViewById(R.id.empty_state).getVisibility());
        assertEquals(EventLogActivity.VIEW_TYPE_DAY_HEADER, list.getAdapter().getItemViewType(0));
        assertEquals(EventLogActivity.VIEW_TYPE_IDLE_SPAN, list.getAdapter().getItemViewType(1));

        String header = rowText(activity, 0);
        assertTrue(header, header.contains("Today"));
        assertTrue(header, header.contains("0 recordings"));

        View spanView = list.getAdapter().getView(1, null, list);
        String spanText = textOf(spanView);
        assertTrue(spanText, spanText.contains("Standby"));
        assertTrue(spanText, spanText.replace('\u00A0', ' ').contains("3 events"));
        TextView symbolView = spanView.findViewById(R.id.idle_span_symbol);
        assertEquals(activity.getString(R.string.event_log_idle_symbol),
                symbolView.getText().toString());
        assertNotNull(spanView.getContentDescription());
        assertTrue(spanView.getContentDescription().toString().contains("Collapsed"));

        // Tap Idle span to expand raw events
        list.performItemClick(spanView, 1, 1);
        assertEquals(5, list.getAdapter().getCount());

        String newest = rowText(activity, 2);
        assertTrue(newest, newest.contains("Phone call started"));
        assertTrue(newest, newest.contains("Audio interrupted"));
        String middle = rowText(activity, 3);
        assertTrue(middle, middle.contains("Ambient light too low"));
        assertTrue(middle, middle.contains("While Idle"));
        assertTrue(middle, middle.contains("desk surface"));
        String oldest = rowText(activity, 4);
        assertTrue(oldest, oldest.contains("Disarmed → Idle"));
        assertTrue(oldest, oldest.contains("State changed"));

        assertTrue("every row carries a human-readable local timestamp",
                newest.matches("(?s).*\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}.*"));
        assertTrue("newest row must sort before the oldest one",
                newest.compareTo(oldest) > 0);

        // Tap Idle span again to collapse
        list.performItemClick(list.getAdapter().getView(1, null, list), 1, 1);
        assertEquals(2, list.getAdapter().getCount());
    }

    @Test
    public void recordingAndIdleBlocks_useDistinctViewTypesAndTalkBackDescriptions() {
        StepClock clock = new StepClock();
        BatteryLevelSource battery = () -> 50;
        TriggerEventStore store = new TriggerEventStore(filesDir, clock, battery, 2000,
                TriggerEventStore.DEFAULT_MAX_AGE_MILLIS);
        store.recordGuardRejection(GuardReason.VARIANCE_TOO_HIGH, State.IDLE, "desk pickup");
        clock.advance();
        store.recordTransition(State.IDLE, State.RECORDING, null);
        clock.advance();
        store.recordTransition(State.RECORDING, State.FINALIZED, null);

        Activity activity = launch();
        ListView list = activity.findViewById(R.id.event_list);

        // Day header + Recording block (newest) + Idle span (oldest)
        assertEquals(3, list.getAdapter().getCount());
        assertEquals(EventLogActivity.VIEW_TYPE_DAY_HEADER, list.getAdapter().getItemViewType(0));
        assertEquals(EventLogActivity.VIEW_TYPE_RECORDING_BLOCK, list.getAdapter().getItemViewType(1));
        assertEquals(EventLogActivity.VIEW_TYPE_IDLE_SPAN, list.getAdapter().getItemViewType(2));

        View recView = list.getAdapter().getView(1, null, list);
        View idleView = list.getAdapter().getView(2, null, list);
        assertTrue(recView.getContentDescription().toString().contains("Recording"));
        assertTrue(recView.getContentDescription().toString().contains("Finalized"));
        assertTrue(idleView.getContentDescription().toString().contains("Standby"));
        assertTrue(rowText(activity, 0).contains("1 recording"));
    }

    @Test
    public void exportAction_writesTheVisibleTimelineAndShowsTheSameTextInApp() throws Exception {
        injectThreeEvents();
        Activity activity = launch();

        activity.findViewById(R.id.export_button).performClick();

        File export = writer.destination();
        assertTrue("export must be written to app-private storage", export.isFile());
        String text = new String(Files.readAllBytes(export.toPath()), StandardCharsets.UTF_8);
        assertTrue(text, text.contains("Events in this export: 3"));
        assertTrue(text, text.contains("Ambient light too low"));
        assertTrue(text, text.indexOf("Phone call started")
                < text.indexOf("Ambient light too low"));
        assertTrue(text, text.indexOf("Ambient light too low")
                < text.indexOf("Disarmed → Idle"));

        AlertDialog dialog = TestDialogs.latest();
        assertNotNull("the export is inspectable without leaving the app", dialog);
        assertTrue(dialog.isShowing());
        String status = ((TextView) activity.findViewById(R.id.export_status)).getText().toString();
        assertTrue(status, status.contains("3"));
        assertNull("export must not request a permission",
                Shadows.shadowOf(activity).getLastRequestedPermission());
    }

    @Test
    public void exportingAnEmptyLog_isHonestAndCreatesNoPlaceholderEvents() throws Exception {
        Activity activity = launch();

        activity.findViewById(R.id.export_button).performClick();

        String text = new String(Files.readAllBytes(writer.destination().toPath()),
                StandardCharsets.UTF_8);
        assertTrue(text, text.contains("Events in this export: 0"));
        assertTrue(text, text.contains("(No events recorded.)"));
        assertFalse(text, text.contains("State changed"));
    }

    @Test
    public void mainScreenEventLogButton_startsTheViewer() {
        Activity main = Robolectric.buildActivity(MainActivity.class).create().get();

        main.findViewById(R.id.event_log_button).performClick();

        boolean found = false;
        android.content.Intent started;
        while ((started = Shadows.shadowOf(main).getNextStartedActivity()) != null) {
            if (started.getComponent() != null && EventLogActivity.class.getName()
                    .equals(started.getComponent().getClassName())) {
                found = true;
            }
        }
        assertTrue("the main screen must start the event log viewer", found);
    }

    @Test
    public void refreshAcrossMidnight_updatesStaleTodayLabelToYesterday() {
        long eventTime = Instant.parse("2026-12-31T23:55:00Z").toEpochMilli();
        EventClock eventClock = () -> eventTime;
        TriggerEventStore store = new TriggerEventStore(filesDir, eventClock, () -> 50, 2000,
                TriggerEventStore.DEFAULT_MAX_AGE_MILLIS);
        store.recordGuardRejection(GuardReason.LUX_TOO_LOW, State.IDLE, "desk");

        EventLogActivity activity = Robolectric.buildActivity(EventLogActivity.class).setup().get();
        activity.setClock(Clock.fixed(Instant.parse("2026-12-31T23:59:00Z"), ZoneOffset.UTC));
        activity.refresh();
        assertTrue(rowText(activity, 0), rowText(activity, 0).contains("Today"));

        activity.setClock(Clock.fixed(Instant.parse("2027-01-01T00:05:00Z"), ZoneOffset.UTC));
        activity.refresh();
        assertTrue(rowText(activity, 0), rowText(activity, 0).contains("Yesterday"));
        assertFalse(rowText(activity, 0), rowText(activity, 0).contains("Today"));
    }

    @Test
    public void pipColorFor_isLocaleSafeUnderTurkishLocale() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("tr", "TR"));
            // Under Turkish locale, 'i'.toUpperCase() produces 'İ' (U+0130), not 'I',
            // which breaks "finalized" and "interruption" matching without Locale.ROOT.
            assertEquals(R.color.lifelog_accent_synced,
                    EventLogActivity.pipColorFor(
                            com.audio.lifelog.events.EventType.STATE_TRANSITION, "finalized"));
            assertEquals(R.color.lifelog_accent_recording,
                    EventLogActivity.pipColorFor("interruption", "", "audio focus lost"));
        } finally {
            Locale.setDefault(previous);
        }
    }
}
