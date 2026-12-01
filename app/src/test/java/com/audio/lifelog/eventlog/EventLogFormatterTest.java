package com.audio.lifelog.eventlog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.EventType;
import com.audio.lifelog.events.GuardReason;
import com.audio.lifelog.events.Interruption;

import org.junit.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Pure JVM specification of the viewer/export read model — no Android, no device. */
public class EventLogFormatterTest {
    private static final long T0 = Instant.parse("2026-11-25T10:15:30Z").toEpochMilli();
    private static final long T1 = T0 + 1_000L;
    private static final long T2 = T0 + 2_000L;
    private static final long T3 = T0 + 3_000L;

    private final EventLogFormatter formatter = new EventLogFormatter(2000, 7, ZoneOffset.UTC);

    private static EventEntry entry(long time, EventType type, State from, State to,
            String reason, Integer battery, String details) {
        return new EventEntry(time, type, from, to, reason, battery, details);
    }

    @Test
    public void rows_areNewestFirstWithPlainLanguageFields() {
        List<EventEntry> fileOrder = Arrays.asList(
                entry(T0, EventType.STATE_TRANSITION, State.DISARMED, State.IDLE, null, null, null),
                entry(T1, EventType.GUARD_REJECTION, null, State.IDLE,
                        GuardReason.LUX_TOO_LOW.name(), null, "desk surface"),
                entry(T2, EventType.INTERRUPTION, null, null,
                        Interruption.CALL_STARTED.name(), null, null));

        List<EventRow> rows = formatter.rows(fileOrder);

        assertEquals(3, rows.size());
        assertTrue(rows.get(0).timestampLabel(),
                rows.get(0).timestampLabel().startsWith("2026-11-25 10:15:32"));
        assertEquals("Audio interrupted", rows.get(0).typeLabel());
        assertEquals("Phone call started", rows.get(0).reasonLabel());
        assertTrue(rows.get(1).timestampLabel(),
                rows.get(1).timestampLabel().startsWith("2026-11-25 10:15:31"));
        assertEquals("Recording blocked", rows.get(1).typeLabel());
        assertEquals("While Idle", rows.get(1).stateChangeLabel());
        assertEquals("Ambient light too low", rows.get(1).reasonLabel());
        assertEquals("desk surface", rows.get(1).detailLabel());
        assertTrue(rows.get(2).timestampLabel(),
                rows.get(2).timestampLabel().startsWith("2026-11-25 10:15:30"));
        assertEquals("State changed", rows.get(2).typeLabel());
        assertEquals("Disarmed → Idle", rows.get(2).stateChangeLabel());
    }

    @Test
    public void everyGuardReasonAndInterruptionLabel_isPlainLanguageNotAnEnumName() {
        for (GuardReason reason : GuardReason.values()) {
            EventRow row = formatter.rows(Collections.singletonList(
                    entry(T0, EventType.GUARD_REJECTION, null, State.IDLE,
                            reason.name(), null, null))).get(0);
            assertFalse("raw enum leaked for " + reason,
                    reason.name().equals(row.reasonLabel()));
            assertTrue("missing plain-language reason for " + reason,
                    row.reasonLabel() != null && !row.reasonLabel().isEmpty());
        }
        for (Interruption kind : Interruption.values()) {
            EventRow row = formatter.rows(Collections.singletonList(
                    entry(T0, EventType.INTERRUPTION, null, null,
                            kind.name(), null, null))).get(0);
            assertFalse("raw enum leaked for " + kind,
                    kind.name().equals(row.reasonLabel()));
            assertTrue("missing plain-language reason for " + kind,
                    row.reasonLabel() != null && !row.reasonLabel().isEmpty());
        }
    }

    @Test
    public void batteryAndChunkRotation_showTheirDetailInPlainLanguage() {
        List<EventRow> rows = formatter.rows(Arrays.asList(
                entry(T0, EventType.BATTERY_CHANGED, null, null, null, 63, null),
                entry(T1, EventType.CHUNK_ROTATED, null, null, null, null, "ses-7 part 2")));

        assertEquals("Battery at 63%", rows.get(1).detailLabel());
        assertEquals("Battery level changed", rows.get(1).typeLabel());
        assertEquals("Chunk rotated", rows.get(0).typeLabel());
        assertEquals("ses-7 part 2", rows.get(0).detailLabel());
    }

    @Test
    public void timestampsKeepMillisecondPrecisionSoSubSecondOrderIsVisible() {
        long base = Instant.parse("2026-11-25T10:15:30Z").toEpochMilli();
        List<EventRow> rows = formatter.rows(Arrays.asList(
                entry(base, EventType.STATE_TRANSITION, State.DISARMED, State.IDLE, null, null, null),
                entry(base + 1, EventType.STATE_TRANSITION, State.IDLE, State.RECORDING,
                        null, null, null)));

        assertTrue(rows.get(0).timestampLabel(),
                rows.get(0).timestampLabel().startsWith("2026-11-25 10:15:30.001"));
        assertTrue(rows.get(1).timestampLabel(),
                rows.get(1).timestampLabel().startsWith("2026-11-25 10:15:30"));
    }

    @Test
    public void localTimezoneFormatting_convertsUtcToDeviceZone() {
        EventLogFormatter klFormatter = new EventLogFormatter(2000, 7, ZoneId.of("Asia/Kuala_Lumpur"));
        List<EventRow> rows = klFormatter.rows(Collections.singletonList(
                entry(T0, EventType.STATE_TRANSITION, State.DISARMED, State.IDLE, null, null, null)));
        assertTrue(rows.get(0).timestampLabel(),
                rows.get(0).timestampLabel().startsWith("2026-11-25 18:15:30"));
    }

    @Test
    public void emptyLog_hasNoRowsAndAnHonestHeaderOnlyExport() {
        List<EventRow> rows = formatter.rows(new ArrayList<>());
        String text = formatter.exportText(new ArrayList<>());

        assertTrue(rows.isEmpty());
        assertTrue(text, text.contains("Events in this export: 0"));
        assertTrue(text, text.contains("(No events recorded.)"));
        assertFalse("no placeholder event may be invented", text.contains("State changed"));
    }

    @Test
    public void exportText_usesTheSameEventsAndOrderingAsTheVisibleRows() {
        List<EventEntry> fileOrder = Arrays.asList(
                entry(T0, EventType.STATE_TRANSITION, State.DISARMED, State.IDLE, null, null, null),
                entry(T1, EventType.GUARD_REJECTION, null, State.IDLE,
                        GuardReason.VARIANCE_TOO_HIGH.name(), null, null),
                entry(T2, EventType.INTERRUPTION, null, null,
                        Interruption.FOCUS_GAIN.name(), null, null),
                entry(T3, EventType.BATTERY_CHANGED, null, null, null, 42, null));
        List<EventRow> rows = formatter.rows(fileOrder);
        String text = formatter.exportText(fileOrder);

        assertTrue(text, text.contains("Audio Lifelog event log (Local time:"));
        assertTrue(text, text.contains("Events in this export: 4"));
        int cursor = 0;
        for (EventRow row : rows) {
            int at = text.indexOf(row.timestampLabel(), cursor);
            assertTrue("row absent or out of order: " + row.timestampLabel(), at >= cursor);
            assertTrue("type absent from export: " + row.typeLabel(),
                    text.indexOf(row.typeLabel(), at) > at);
            if (!row.reasonLabel().isEmpty()) {
                assertTrue("reason absent from export: " + row.reasonLabel(),
                        text.indexOf(row.reasonLabel(), at) > at);
            }
            cursor = at + row.timestampLabel().length();
        }
        assertTrue("oldest event must not lead the export",
                text.indexOf("2026-11-25 10:15:33")
                        < text.indexOf("2026-11-25 10:15:30"));
    }

    @Test
    public void retentionCaption_statesTheBoundsTheViewerActuallyHonours() {
        assertTrue(formatter.windowCaption().contains("2000"));
        assertTrue(formatter.windowCaption().contains("7 days"));

        EventLogFormatter smaller = new EventLogFormatter(10, 1);
        assertTrue(smaller.windowCaption().contains("10"));
        assertTrue(smaller.windowCaption().contains("1 day"));
        assertTrue(smaller.exportText(new ArrayList<>()).contains("up to 10 events or 1 day"));
    }
}
