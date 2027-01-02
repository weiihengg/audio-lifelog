package com.audio.lifelog.eventlog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.EventType;
import com.audio.lifelog.events.GuardReason;
import com.audio.lifelog.events.Interruption;

import org.junit.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Pure JVM specification of {@link EventTimelineGrouper} — zero dropped events, day grouping, chunking. */
public class EventTimelineGrouperTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 31);
    private final EventTimelineGrouper grouper = new EventTimelineGrouper(ZoneOffset.UTC, TODAY);

    private static long utc(String iso) {
        return Instant.parse(iso).toEpochMilli();
    }

    private static EventEntry transition(long t, State from, State to) {
        return new EventEntry(t, EventType.STATE_TRANSITION, from, to, null, null, null);
    }

    private static EventEntry guard(long t, GuardReason reason, String details) {
        return new EventEntry(t, EventType.GUARD_REJECTION, null, State.IDLE,
                reason.name(), null, details);
    }

    private static EventEntry interruption(long t, Interruption kind) {
        return new EventEntry(t, EventType.INTERRUPTION, null, null, kind.name(), null, null);
    }

    private static EventEntry chunk(long t, String detail) {
        return new EventEntry(t, EventType.CHUNK_ROTATED, null, null, null, null, detail);
    }

    private static EventEntry battery(long t, int pct) {
        return new EventEntry(t, EventType.BATTERY_CHANGED, null, null, null, pct, null);
    }

    private static int countRawEvents(List<EventTimelineGrouper.DayGroup> days) {
        int total = 0;
        for (EventTimelineGrouper.DayGroup day : days) {
            for (EventTimelineGrouper.TimelineBlock block : day.blocks()) {
                total += block.events().size();
            }
        }
        return total;
    }

    @Test
    public void emptyStore_producesNoDayGroups() {
        List<EventTimelineGrouper.DayGroup> groups = grouper.group(Collections.emptyList());
        assertTrue(groups.isEmpty());
    }

    @Test
    public void singleEvent_producesSingleDayAndSingleIdleSpanWithZeroDroppedEvents() {
        EventEntry e = transition(utc("2026-12-31T09:15:00Z"), State.DISARMED, State.IDLE);
        List<EventTimelineGrouper.DayGroup> groups = grouper.group(Collections.singletonList(e));

        assertEquals(1, groups.size());
        assertEquals("Today", groups.get(0).label());
        assertEquals(1, groups.get(0).blocks().size());
        EventTimelineGrouper.TimelineBlock block = groups.get(0).blocks().get(0);
        assertEquals(EventTimelineGrouper.BlockKind.IDLE, block.kind());
        assertEquals(1, block.events().size());
        assertEquals(0L, block.durationMillis());
        assertEquals(1, countRawEvents(groups));
    }

    @Test
    public void twentyConsecutiveIdleEvents_collapseIntoSingleIdleSpan() {
        long base = utc("2026-12-31T09:00:00Z");
        List<EventEntry> entries = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            entries.add(guard(base + i * 60_000L, GuardReason.VARIANCE_TOO_HIGH, "pickup " + i));
        }

        List<EventTimelineGrouper.DayGroup> groups = grouper.group(entries);

        assertEquals(1, groups.size());
        EventTimelineGrouper.DayGroup day = groups.get(0);
        assertEquals(1, day.blocks().size());
        EventTimelineGrouper.TimelineBlock span = day.blocks().get(0);
        assertEquals(EventTimelineGrouper.BlockKind.IDLE, span.kind());
        assertEquals(20, span.events().size());
        assertEquals(base, span.startUtc());
        assertEquals(base + 19 * 60_000L, span.endUtc());
        assertEquals(19 * 60_000L, span.durationMillis());
        assertEquals(0, day.recordingCount());
        assertEquals(19 * 60_000L, day.totalIdleMillis());
        assertNull(span.outcome());
        assertEquals(20, countRawEvents(groups));
    }

    @Test
    public void idleRecordingIdle_separatesIntoThreeDistinctBlocksNewestFirst() {
        List<EventEntry> entries = Arrays.asList(
                transition(utc("2026-12-31T09:00:00Z"), State.DISARMED, State.IDLE),
                guard(utc("2026-12-31T09:30:00Z"), GuardReason.LUX_TOO_LOW, "pocket"),
                transition(utc("2026-12-31T10:00:00Z"), State.IDLE, State.RECORDING),
                chunk(utc("2026-12-31T10:30:00Z"), "ses-1 part 2"),
                transition(utc("2026-12-31T11:00:00Z"), State.RECORDING, State.FINALIZED),
                battery(utc("2026-12-31T11:15:00Z"), 80),
                guard(utc("2026-12-31T12:00:00Z"), GuardReason.TRANSIT_DETECTED, "walking")
        );

        List<EventTimelineGrouper.DayGroup> groups = grouper.group(entries);

        assertEquals(1, groups.size());
        EventTimelineGrouper.DayGroup day = groups.get(0);
        assertEquals(3, day.blocks().size());
        assertEquals(1, day.recordingCount());
        assertEquals(7, countRawEvents(groups));

        // Newest block first: trailing Idle -> Recording -> leading Idle
        EventTimelineGrouper.TimelineBlock newestIdle = day.blocks().get(0);
        EventTimelineGrouper.TimelineBlock recording = day.blocks().get(1);
        EventTimelineGrouper.TimelineBlock oldestIdle = day.blocks().get(2);

        assertEquals(EventTimelineGrouper.BlockKind.IDLE, newestIdle.kind());
        assertEquals(2, newestIdle.events().size());
        assertEquals(45 * 60_000L, newestIdle.durationMillis());

        assertEquals(EventTimelineGrouper.BlockKind.RECORDING, recording.kind());
        assertEquals(3, recording.events().size());
        assertEquals(1, recording.chunkCount());
        assertEquals(60 * 60_000L, recording.durationMillis());
        assertEquals(EventTimelineGrouper.RecordingOutcome.FINALIZED, recording.outcome());
        assertFalse(recording.isOpenEnded());

        assertEquals(EventTimelineGrouper.BlockKind.IDLE, oldestIdle.kind());
        assertEquals(2, oldestIdle.events().size());
        assertEquals(30 * 60_000L, oldestIdle.durationMillis());
    }

    @Test
    public void inProgressRecording_markedRecordingNowAndOpenEnded() {
        List<EventEntry> entries = Arrays.asList(
                transition(utc("2026-12-31T14:00:00Z"), State.IDLE, State.RECORDING),
                chunk(utc("2026-12-31T14:30:00Z"), "ses-2 part 2")
        );

        List<EventTimelineGrouper.DayGroup> groups = grouper.group(entries);

        assertEquals(1, groups.size());
        EventTimelineGrouper.TimelineBlock rec = groups.get(0).blocks().get(0);
        assertEquals(EventTimelineGrouper.BlockKind.RECORDING, rec.kind());
        assertEquals(EventTimelineGrouper.RecordingOutcome.RECORDING_NOW, rec.outcome());
        assertTrue(rec.isOpenEnded());
        assertEquals(1, rec.chunkCount());
        assertEquals(2, rec.events().size());
    }

    @Test
    public void interruptedRecording_setsInterruptedOutcomeAndDaySummaryCount() {
        List<EventEntry> entries = Arrays.asList(
                transition(utc("2026-12-31T15:00:00Z"), State.IDLE, State.RECORDING),
                interruption(utc("2026-12-31T15:10:00Z"), Interruption.CALL_STARTED),
                transition(utc("2026-12-31T15:10:01Z"), State.RECORDING, State.SUSPENDED)
        );

        List<EventTimelineGrouper.DayGroup> groups = grouper.group(entries);

        assertEquals(1, groups.size());
        EventTimelineGrouper.DayGroup day = groups.get(0);
        assertEquals(1, day.recordingCount());
        assertEquals(1, day.interruptedCount());
        assertTrue(day.summaryLabel(), day.summaryLabel().contains("1 interrupted"));

        EventTimelineGrouper.TimelineBlock rec = day.blocks().get(0);
        assertEquals(EventTimelineGrouper.RecordingOutcome.INTERRUPTED, rec.outcome());
        assertEquals(3, rec.events().size());
    }

    @Test
    public void splitsSpansCleanlyAcrossMidnightBoundary() {
        List<EventEntry> entries = Arrays.asList(
                transition(utc("2026-12-30T23:45:00Z"), State.IDLE, State.RECORDING),
                chunk(utc("2026-12-31T00:15:00Z"), "ses-midnight part 2"),
                transition(utc("2026-12-31T00:30:00Z"), State.RECORDING, State.FINALIZED)
        );

        List<EventTimelineGrouper.DayGroup> groups = grouper.group(entries);

        assertEquals(2, groups.size());
        assertEquals("Today", groups.get(0).label());
        assertEquals("Yesterday", groups.get(1).label());

        assertEquals(EventTimelineGrouper.BlockKind.RECORDING, groups.get(0).blocks().get(0).kind());
        assertEquals(2, groups.get(0).blocks().get(0).events().size());
        assertEquals(utc("2026-12-31T00:15:00Z"), groups.get(0).blocks().get(0).startUtc());
        assertEquals(utc("2026-12-31T00:30:00Z"), groups.get(0).blocks().get(0).endUtc());
        assertEquals(EventTimelineGrouper.RecordingOutcome.FINALIZED,
                groups.get(0).blocks().get(0).outcome());

        assertEquals(EventTimelineGrouper.BlockKind.RECORDING, groups.get(1).blocks().get(0).kind());
        assertEquals(1, groups.get(1).blocks().get(0).events().size());
        assertEquals(utc("2026-12-30T23:45:00Z"), groups.get(1).blocks().get(0).startUtc());
        assertEquals(utc("2026-12-30T23:45:00Z"), groups.get(1).blocks().get(0).endUtc());
        assertEquals(3, countRawEvents(groups));
    }

    @Test
    public void olderDay_usesFormattedDateLabel() {
        EventEntry older = transition(utc("2026-12-29T08:00:00Z"), State.DISARMED, State.IDLE);
        List<EventTimelineGrouper.DayGroup> groups = grouper.group(Collections.singletonList(older));

        assertEquals(1, groups.size());
        assertEquals("Tue, Dec 29", groups.get(0).label());
    }

    @Test
    public void outOfOrderTimestamps_sortedSafelyWithoutDroppingEvents() {
        List<EventEntry> outOfOrder = Arrays.asList(
                transition(utc("2026-12-31T11:00:00Z"), State.RECORDING, State.FINALIZED),
                transition(utc("2026-12-31T09:00:00Z"), State.DISARMED, State.IDLE),
                transition(utc("2026-12-31T10:00:00Z"), State.IDLE, State.RECORDING)
        );

        List<EventTimelineGrouper.DayGroup> groups = grouper.group(outOfOrder);

        assertEquals(1, groups.size());
        assertEquals(2, groups.get(0).blocks().size());
        assertEquals(EventTimelineGrouper.BlockKind.RECORDING, groups.get(0).blocks().get(0).kind());
        assertEquals(EventTimelineGrouper.BlockKind.IDLE, groups.get(0).blocks().get(1).kind());
        assertEquals(3, countRawEvents(groups));
    }

    @Test
    public void duplicateRapidTransitions_preservedVerbatim() {
        long t = utc("2026-12-31T10:00:00Z");
        List<EventEntry> entries = Arrays.asList(
                transition(t, State.IDLE, State.RECORDING),
                transition(t, State.RECORDING, State.SUSPENDED),
                transition(t, State.SUSPENDED, State.RECORDING),
                transition(t, State.RECORDING, State.FINALIZED)
        );

        List<EventTimelineGrouper.DayGroup> groups = grouper.group(entries);

        assertEquals(1, groups.size());
        assertEquals(1, groups.get(0).blocks().size());
        assertEquals(4, groups.get(0).blocks().get(0).events().size());
        assertEquals(4, countRawEvents(groups));
    }

    @Test
    public void summaryLabels_arePlainEnglishWithCountsAndDuration() {
        List<EventEntry> entries = Arrays.asList(
                guard(utc("2026-12-31T09:15:00Z"), GuardReason.LUX_TOO_LOW, null),
                guard(utc("2026-12-31T11:42:00Z"), GuardReason.VARIANCE_TOO_HIGH, null),
                transition(utc("2026-12-31T12:00:00Z"), State.IDLE, State.RECORDING),
                transition(utc("2026-12-31T12:30:00Z"), State.RECORDING, State.FINALIZED)
        );

        EventTimelineGrouper.DayGroup day = grouper.group(entries).get(0);
        assertTrue(day.summaryLabel(), day.summaryLabel().contains("1 recording"));
        assertTrue(day.summaryLabel(), day.summaryLabel().contains("2h 27m standby"));

        EventTimelineGrouper.TimelineBlock rec = day.blocks().get(0);
        EventTimelineGrouper.TimelineBlock idle = day.blocks().get(1);
        assertTrue(rec.summaryLabel(), rec.summaryLabel().contains("Finalized"));
        assertTrue(idle.summaryLabel(), idle.summaryLabel().contains("Standby"));
        assertTrue(idle.summaryLabel(), idle.summaryLabel().contains("09:15 → 11:42"));
        assertTrue(idle.summaryLabel(), idle.summaryLabel().contains("2h 27m"));
        assertTrue(idle.summaryLabel(), idle.summaryLabel().replace('\u00A0', ' ').contains("2 events"));
        assertNotNull(rec.id());
        assertNotNull(idle.id());
    }

    @Test
    public void recordingSummary_usesPlainEnglishPartLabel() {
        List<EventEntry> entries = Arrays.asList(
                transition(utc("2026-12-31T10:00:00Z"), State.IDLE, State.RECORDING),
                chunk(utc("2026-12-31T10:30:00Z"), "ses-1 part 2"),
                chunk(utc("2026-12-31T11:00:00Z"), "ses-1 part 3"),
                transition(utc("2026-12-31T11:30:00Z"), State.RECORDING, State.FINALIZED)
        );
        EventTimelineGrouper.TimelineBlock rec = grouper.group(entries).get(0).blocks().get(0);
        assertEquals(2, rec.chunkCount());
        assertTrue(rec.summaryLabel(), rec.summaryLabel().replace('\u00A0', ' ').contains("2 parts"));
        assertFalse(rec.summaryLabel(), rec.summaryLabel().contains("chunk"));
    }

    @Test
    public void clockBasedGrouper_updatesDayLabelsAcrossLocalMidnight() {
        final Instant[] now = {Instant.parse("2026-12-31T23:59:00Z")};
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now[0];
            }
        };
        EventTimelineGrouper liveGrouper = new EventTimelineGrouper(mutableClock);
        EventEntry lateEvent = transition(utc("2026-12-31T23:50:00Z"), State.DISARMED, State.IDLE);

        List<EventTimelineGrouper.DayGroup> beforeMidnight = liveGrouper.group(
                Collections.singletonList(lateEvent));
        assertEquals("Today", beforeMidnight.get(0).label());

        now[0] = Instant.parse("2027-01-01T00:05:00Z");
        EventEntry newDayEvent = transition(utc("2027-01-01T00:02:00Z"), State.IDLE, State.DISARMED);
        List<EventTimelineGrouper.DayGroup> afterMidnight = liveGrouper.group(
                Arrays.asList(lateEvent, newDayEvent));
        assertEquals(2, afterMidnight.size());
        assertEquals("Today", afterMidnight.get(0).label());
        assertEquals(LocalDate.of(2027, 1, 1), afterMidnight.get(0).date());
        assertEquals("Yesterday", afterMidnight.get(1).label());
        assertEquals(LocalDate.of(2026, 12, 31), afterMidnight.get(1).date());
    }

    @Test
    public void openEndedRecording_computesLiveDurationUpToNow() {
        List<EventEntry> entries = Arrays.asList(
                transition(utc("2026-12-31T14:00:00Z"), State.IDLE, State.RECORDING),
                chunk(utc("2026-12-31T14:30:00Z"), "ses-2 part 2")
        );
        Clock clock = Clock.fixed(Instant.parse("2026-12-31T15:15:00Z"), ZoneOffset.UTC);
        EventTimelineGrouper liveGrouper = new EventTimelineGrouper(clock);

        EventTimelineGrouper.TimelineBlock rec = liveGrouper.group(entries).get(0).blocks().get(0);
        assertTrue(rec.isOpenEnded());
        assertEquals(EventTimelineGrouper.RecordingOutcome.RECORDING_NOW, rec.outcome());
        assertEquals("14:00 → now", rec.timeRangeLabel());
        assertEquals(75 * 60_000L, rec.durationMillis());
        assertEquals("1h 15m", rec.durationLabel());
        assertEquals(utc("2026-12-31T14:30:00Z"), rec.endUtc());
    }

    @Test
    public void observedIdleBounds_excludeUnobservedTimeBeforeFirstAndAfterLastEvent() {
        List<EventEntry> entries = Arrays.asList(
                guard(utc("2026-12-31T09:00:00Z"), GuardReason.LUX_TOO_LOW, null),
                guard(utc("2026-12-31T09:20:00Z"), GuardReason.LUX_TOO_LOW, null)
        );
        Clock clock = Clock.fixed(Instant.parse("2026-12-31T18:00:00Z"), ZoneOffset.UTC);
        EventTimelineGrouper.DayGroup day = new EventTimelineGrouper(clock).group(entries).get(0);

        assertEquals(20 * 60_000L, day.totalIdleMillis());
        assertTrue(day.summaryLabel(), day.summaryLabel().contains("20m standby"));
    }

    @Test
    public void dstTransitionAndNonUtcTimezone_groupByLocalCalendarDay() {
        ZoneId ny = ZoneId.of("America/New_York");
        Clock clock = Clock.fixed(Instant.parse("2026-11-01T15:00:00Z"), ny);
        EventTimelineGrouper nyGrouper = new EventTimelineGrouper(clock);

        // 2026-11-01T02:00:00Z is 2026-10-31 22:00 EDT (previous local day).
        // 2026-11-01T05:30:00Z (01:30 EDT) and 2026-11-01T06:30:00Z (01:30 EST after fallback)
        // are both on 2026-11-01 in America/New_York, separated by 1 real hour.
        List<EventEntry> entries = Arrays.asList(
                guard(utc("2026-11-01T02:00:00Z"), GuardReason.LUX_TOO_LOW, "late-edt"),
                guard(utc("2026-11-01T05:30:00Z"), GuardReason.LUX_TOO_LOW, "before-fallback"),
                guard(utc("2026-11-01T06:30:00Z"), GuardReason.LUX_TOO_LOW, "after-fallback")
        );

        List<EventTimelineGrouper.DayGroup> groups = nyGrouper.group(entries);
        assertEquals(2, groups.size());
        assertEquals(LocalDate.of(2026, 11, 1), groups.get(0).date());
        assertEquals("Today", groups.get(0).label());
        assertEquals(60 * 60_000L, groups.get(0).totalIdleMillis());
        assertEquals(LocalDate.of(2026, 10, 31), groups.get(1).date());
        assertEquals("Yesterday", groups.get(1).label());
    }

    @Test
    public void zeroDurationBlock_formatsLessThanOneMinuteAndSingleTimestamp() {
        EventEntry single = transition(utc("2026-12-31T10:00:00Z"), State.DISARMED, State.IDLE);
        EventTimelineGrouper.TimelineBlock block = grouper.group(
                Collections.singletonList(single)).get(0).blocks().get(0);

        assertEquals(0L, block.durationMillis());
        assertEquals("< 1m", block.durationLabel());
        assertEquals("10:00", block.timeRangeLabel());
    }

    @Test
    public void formatDuration_boundaries() {
        assertEquals("< 1m", EventTimelineGrouper.formatDuration(0L));
        assertEquals("< 1m", EventTimelineGrouper.formatDuration(59_999L));
        assertEquals("1m", EventTimelineGrouper.formatDuration(60_000L));
        assertEquals("59m", EventTimelineGrouper.formatDuration(3_599_999L));
        assertEquals("1h", EventTimelineGrouper.formatDuration(3_600_000L));
        assertEquals("1h 1m", EventTimelineGrouper.formatDuration(3_660_000L));
        assertEquals("1h 30m", EventTimelineGrouper.formatDuration(5_400_000L));
    }

    @Test
    public void unknownInterruptionReason_conservativelyMarksInterrupted() {
        List<EventEntry> entries = Arrays.asList(
                transition(utc("2026-12-31T10:00:00Z"), State.IDLE, State.RECORDING),
                new EventEntry(utc("2026-12-31T10:05:00Z"), EventType.INTERRUPTION,
                        null, null, "FUTURE_THERMAL_THROTTLE", null, null),
                transition(utc("2026-12-31T10:06:00Z"), State.RECORDING, State.FINALIZED)
        );
        EventTimelineGrouper.TimelineBlock rec = grouper.group(entries).get(0).blocks().get(0);
        assertEquals(EventTimelineGrouper.RecordingOutcome.INTERRUPTED, rec.outcome());
    }
}
