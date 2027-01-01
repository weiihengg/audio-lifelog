package com.audio.lifelog.eventlog;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.EventType;
import com.audio.lifelog.events.Interruption;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Pure read-model transform over {@code TriggerEventStore.entries()}. Groups entries by local
 * calendar day, separates active/completed recording periods into {@link BlockKind#RECORDING}
 * blocks, and collapses contiguous non-recording events into compact {@link BlockKind#IDLE}
 * spans.
 *
 * <p>Never mutates the store and never drops, duplicates, or invents any {@link EventEntry}.
 */
public final class EventTimelineGrouper {
    private static final DateTimeFormatter TIME_HM =
            DateTimeFormatter.ofPattern("HH:mm", Locale.US);
    private static final DateTimeFormatter DAY_SHORT =
            DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US);
    private static final DateTimeFormatter DAY_WITH_YEAR =
            DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US);

    public enum BlockKind {
        RECORDING,
        IDLE
    }

    public enum RecordingOutcome {
        RECORDING_NOW("Recording now"),
        FINALIZED("Finalized"),
        INTERRUPTED("Interrupted");

        private final String label;

        RecordingOutcome(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public static final class TimelineBlock {
        private final String id;
        private final BlockKind kind;
        private final LocalDate day;
        private final long startUtc;
        private final long endUtc;
        private final long durationMillis;
        private final boolean openEnded;
        private final int chunkCount;
        private final RecordingOutcome outcome;
        private final int interruptionCount;
        private final int guardRejectionCount;
        private final List<EventEntry> events;
        private final String timeRangeLabel;
        private final String durationLabel;
        private final String summaryLabel;

        TimelineBlock(String id, BlockKind kind, LocalDate day, long startUtc, long endUtc,
                long nowMillis, boolean openEnded, int chunkCount, RecordingOutcome outcome,
                int interruptionCount, int guardRejectionCount, List<EventEntry> events,
                ZoneId zone) {
            this.id = id;
            this.kind = kind;
            this.day = day;
            this.startUtc = startUtc;
            this.endUtc = endUtc;
            this.openEnded = openEnded;
            this.chunkCount = chunkCount;
            this.outcome = outcome;
            this.interruptionCount = interruptionCount;
            this.guardRejectionCount = guardRejectionCount;
            this.events = Collections.unmodifiableList(new ArrayList<>(events));
            boolean isLiveRecording = openEnded && kind == BlockKind.RECORDING;
            long effectiveEndUtc = (isLiveRecording && nowMillis > endUtc) ? nowMillis : endUtc;
            this.durationMillis = Math.max(0L, effectiveEndUtc - startUtc);
            this.timeRangeLabel = formatTimeRange(startUtc, endUtc, isLiveRecording, zone);
            this.durationLabel = formatDuration(this.durationMillis);
            this.summaryLabel = buildSummaryLabel();
        }

        private String buildSummaryLabel() {
            int count = events.size();
            String eventWord = count == 1 ? "1 event" : count + " events";
            if (kind == BlockKind.RECORDING) {
                StringBuilder sb = new StringBuilder();
                if (outcome != null) {
                    sb.append(outcome.label());
                } else {
                    sb.append("Recording");
                }
                if (chunkCount > 0) {
                    sb.append(" · ").append(chunkCount)
                            .append(chunkCount == 1 ? " part" : " parts");
                }
                sb.append(" · ").append(eventWord);
                return sb.toString();
            }
            return "Observed idle · " + timeRangeLabel + " (" + durationLabel + ") · " + eventWord;
        }

        public String id() {
            return id;
        }

        public BlockKind kind() {
            return kind;
        }

        public LocalDate day() {
            return day;
        }

        public long startUtc() {
            return startUtc;
        }

        public long endUtc() {
            return endUtc;
        }

        public long durationMillis() {
            return durationMillis;
        }

        public boolean isOpenEnded() {
            return openEnded;
        }

        public int chunkCount() {
            return chunkCount;
        }

        public RecordingOutcome outcome() {
            return outcome;
        }

        public int interruptionCount() {
            return interruptionCount;
        }

        public int guardRejectionCount() {
            return guardRejectionCount;
        }

        /** Raw underlying events in chronological order (oldest-first). */
        public List<EventEntry> events() {
            return events;
        }

        public String timeRangeLabel() {
            return timeRangeLabel;
        }

        public String durationLabel() {
            return durationLabel;
        }

        public String summaryLabel() {
            return summaryLabel;
        }
    }

    public static final class DayGroup {
        private final LocalDate date;
        private final String label;
        private final int recordingCount;
        private final long totalIdleMillis;
        private final int interruptedCount;
        private final List<TimelineBlock> blocks;
        private final String summaryLabel;

        DayGroup(LocalDate date, String label, int recordingCount, long totalIdleMillis,
                int interruptedCount, List<TimelineBlock> blocks) {
            this.date = date;
            this.label = label;
            this.recordingCount = recordingCount;
            this.totalIdleMillis = totalIdleMillis;
            this.interruptedCount = interruptedCount;
            this.blocks = Collections.unmodifiableList(new ArrayList<>(blocks));
            this.summaryLabel = buildSummaryLabel();
        }

        private String buildSummaryLabel() {
            StringBuilder sb = new StringBuilder();
            sb.append(recordingCount).append(recordingCount == 1 ? " recording" : " recordings");
            if (totalIdleMillis > 0L) {
                sb.append(" · ").append(formatDuration(totalIdleMillis)).append(" observed idle");
            }
            if (interruptedCount > 0) {
                sb.append(" · ").append(interruptedCount).append(" interrupted");
            }
            return sb.toString();
        }

        public LocalDate date() {
            return date;
        }

        public String label() {
            return label;
        }

        public int recordingCount() {
            return recordingCount;
        }

        public long totalIdleMillis() {
            return totalIdleMillis;
        }

        public int interruptedCount() {
            return interruptedCount;
        }

        /** Blocks ordered newest-first. */
        public List<TimelineBlock> blocks() {
            return blocks;
        }

        public String summaryLabel() {
            return summaryLabel;
        }

        public int totalEventCount() {
            int total = 0;
            for (TimelineBlock block : blocks) {
                total += block.events().size();
            }
            return total;
        }
    }

    private static final class DraftBlock {
        final BlockKind kind;
        final LocalDate day;
        final List<EventEntry> events = new ArrayList<>();
        int chunkCount;
        int interruptionCount;
        int guardRejectionCount;
        RecordingOutcome outcome;
        boolean openEnded;

        DraftBlock(BlockKind kind, LocalDate day) {
            this.kind = kind;
            this.day = day;
        }

        void add(EventEntry entry) {
            events.add(entry);
            if (entry.eventType() == EventType.CHUNK_ROTATED) {
                chunkCount++;
            } else if (entry.eventType() == EventType.INTERRUPTION) {
                interruptionCount++;
            } else if (entry.eventType() == EventType.GUARD_REJECTION) {
                guardRejectionCount++;
            }
        }
    }

    private final Clock clock;
    private final ZoneId zone;
    private final LocalDate fixedToday;
    private final Long fixedNowMillis;

    public EventTimelineGrouper() {
        this(Clock.systemDefaultZone());
    }

    public EventTimelineGrouper(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.zone = clock.getZone();
        this.fixedToday = null;
        this.fixedNowMillis = null;
    }

    public EventTimelineGrouper(ZoneId zone) {
        this(Clock.system(Objects.requireNonNull(zone, "zone")));
    }

    public EventTimelineGrouper(ZoneId zone, LocalDate today) {
        this.clock = null;
        this.zone = Objects.requireNonNull(zone, "zone");
        this.fixedToday = Objects.requireNonNull(today, "today");
        this.fixedNowMillis = null;
    }

    public EventTimelineGrouper(ZoneId zone, LocalDate today, long nowUtcMillis) {
        this.clock = null;
        this.zone = Objects.requireNonNull(zone, "zone");
        this.fixedToday = Objects.requireNonNull(today, "today");
        this.fixedNowMillis = nowUtcMillis;
    }

    /**
     * Groups {@code fileOrder} events by local calendar day (newest day first), with blocks
     * inside each day ordered newest-first.
     *
     * <p>Cross-midnight sessions split at the first event recorded on the new local calendar day
     * (no synthetic midnight events are invented). Idle durations represent the observed span
     * between recorded non-recording events within each day. Open-ended active recordings compute
     * live duration up to {@code now} when a {@link Clock} or {@code nowUtcMillis} is supplied.
     */
    public List<DayGroup> group(List<EventEntry> fileOrder) {
        Objects.requireNonNull(fileOrder, "fileOrder");
        if (fileOrder.isEmpty()) {
            return Collections.emptyList();
        }

        Instant nowInstant = clock != null ? clock.instant() : null;
        LocalDate today = fixedToday != null ? fixedToday : nowInstant.atZone(zone).toLocalDate();
        long nowMillis = fixedNowMillis != null
                ? fixedNowMillis
                : (nowInstant != null ? nowInstant.toEpochMilli() : Long.MIN_VALUE);

        // Stable sort by timestamp ascending so out-of-order inputs group cleanly without
        // disturbing original ordering for ties.
        List<EventEntry> sorted = new ArrayList<>(fileOrder);
        sorted.sort(Comparator.comparingLong(EventEntry::timestampUtc));

        Map<LocalDate, List<DraftBlock>> byDay = new LinkedHashMap<>();
        List<DraftBlock> activeSessionDrafts = new ArrayList<>();
        DraftBlock current = null;
        boolean inRecording = false;
        boolean suspended = false;
        boolean unresumedInterruption = false;

        for (EventEntry entry : sorted) {
            LocalDate day = Instant.ofEpochMilli(entry.timestampUtc()).atZone(zone).toLocalDate();

            if (!inRecording && startsRecording(entry)) {
                current = null;
                inRecording = true;
                suspended = entry.toState() == State.SUSPENDED;
                unresumedInterruption = false;
                activeSessionDrafts.clear();
            }

            BlockKind targetKind = inRecording ? BlockKind.RECORDING : BlockKind.IDLE;
            if (current == null || current.kind != targetKind || !current.day.equals(day)) {
                current = new DraftBlock(targetKind, day);
                byDay.computeIfAbsent(day, k -> new ArrayList<>()).add(current);
                if (inRecording) {
                    activeSessionDrafts.add(current);
                }
            }

            current.add(entry);

            if (inRecording) {
                if (entry.eventType() == EventType.INTERRUPTION) {
                    Interruption kind = parseInterruption(entry.reason());
                    if (kind == Interruption.FOCUS_GAIN || kind == Interruption.CALL_ENDED) {
                        unresumedInterruption = false;
                    } else {
                        // Treat both known pause reasons and unknown future enum values
                        // conservatively so an unrecognized interruption is not misclassified as
                        // FINALIZED.
                        unresumedInterruption = true;
                    }
                } else if (entry.eventType() == EventType.STATE_TRANSITION) {
                    State to = entry.toState();
                    State from = entry.fromState();
                    if (to == State.SUSPENDED) {
                        suspended = true;
                    } else if (to == State.RECORDING) {
                        suspended = false;
                        unresumedInterruption = false;
                    } else if (to == State.FINALIZED) {
                        RecordingOutcome outcome = (suspended || unresumedInterruption)
                                ? RecordingOutcome.INTERRUPTED
                                : RecordingOutcome.FINALIZED;
                        finishSession(activeSessionDrafts, outcome, false);
                        inRecording = false;
                        suspended = false;
                        unresumedInterruption = false;
                        current = null;
                    } else if (to == State.IDLE || to == State.DISARMED) {
                        RecordingOutcome outcome = (from == State.RECORDING
                                || from == State.SUSPENDED
                                || suspended
                                || unresumedInterruption)
                                ? RecordingOutcome.INTERRUPTED
                                : RecordingOutcome.FINALIZED;
                        finishSession(activeSessionDrafts, outcome, false);
                        inRecording = false;
                        suspended = false;
                        unresumedInterruption = false;
                        current = null;
                    }
                }
            }
        }

        if (inRecording && !activeSessionDrafts.isEmpty()) {
            RecordingOutcome outcome = (suspended || unresumedInterruption)
                    ? RecordingOutcome.INTERRUPTED
                    : RecordingOutcome.RECORDING_NOW;
            finishSession(activeSessionDrafts, outcome, outcome == RecordingOutcome.RECORDING_NOW);
        }

        List<LocalDate> days = new ArrayList<>(byDay.keySet());
        days.sort(Comparator.reverseOrder());

        List<DayGroup> result = new ArrayList<>(days.size());
        for (LocalDate day : days) {
            List<DraftBlock> drafts = byDay.get(day);
            List<TimelineBlock> blocks = new ArrayList<>(drafts.size());
            int recordingCount = 0;
            int interruptedCount = 0;
            long totalIdleMillis = 0L;

            for (int i = drafts.size() - 1; i >= 0; i--) {
                DraftBlock d = drafts.get(i);
                long startUtc = d.events.get(0).timestampUtc();
                long endUtc = d.events.get(d.events.size() - 1).timestampUtc();
                String id = d.day + ":" + d.kind.name() + ":" + startUtc + ":" + endUtc + ":" + d.events.size();
                TimelineBlock block = new TimelineBlock(
                        id, d.kind, d.day, startUtc, endUtc, nowMillis, d.openEnded,
                        d.chunkCount, d.outcome, d.interruptionCount, d.guardRejectionCount,
                        d.events, zone);
                blocks.add(block);
                if (block.kind() == BlockKind.RECORDING) {
                    recordingCount++;
                    if (block.outcome() == RecordingOutcome.INTERRUPTED) {
                        interruptedCount++;
                    }
                } else {
                    totalIdleMillis += block.durationMillis();
                }
            }
            result.add(new DayGroup(day, formatDayLabel(day, today), recordingCount, totalIdleMillis,
                    interruptedCount, blocks));
        }
        return result;
    }

    private static boolean startsRecording(EventEntry entry) {
        if (entry.eventType() == EventType.CHUNK_ROTATED) {
            return true;
        }
        if (entry.eventType() == EventType.STATE_TRANSITION) {
            State to = entry.toState();
            State from = entry.fromState();
            return to == State.RECORDING
                    || to == State.SUSPENDED
                    || to == State.FINALIZED
                    || from == State.RECORDING;
        }
        return false;
    }

    private static void finishSession(List<DraftBlock> drafts, RecordingOutcome outcome,
            boolean openEnded) {
        for (int i = 0; i < drafts.size(); i++) {
            DraftBlock d = drafts.get(i);
            d.outcome = outcome;
            d.openEnded = openEnded && (i == drafts.size() - 1);
        }
        drafts.clear();
    }

    private static Interruption parseInterruption(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Enum.valueOf(Interruption.class, raw);
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }

    private static String formatDayLabel(LocalDate date, LocalDate today) {
        if (date.equals(today)) {
            return "Today";
        }
        if (date.equals(today.minusDays(1))) {
            return "Yesterday";
        }
        DateTimeFormatter fmt = date.getYear() == today.getYear() ? DAY_SHORT : DAY_WITH_YEAR;
        return fmt.format(date);
    }

    private static String formatTimeRange(long startUtc, long endUtc, boolean openEnded, ZoneId zone) {
        DateTimeFormatter fmt = TIME_HM.withZone(zone);
        String start = fmt.format(Instant.ofEpochMilli(startUtc));
        if (openEnded) {
            return start + " → now";
        }
        String end = fmt.format(Instant.ofEpochMilli(endUtc));
        if (start.equals(end) && startUtc == endUtc) {
            return start;
        }
        return start + " → " + end;
    }

    public static String formatDuration(long millis) {
        if (millis < 60_000L) {
            return "< 1m";
        }
        long totalMinutes = millis / 60_000L;
        long hours = totalMinutes / 60L;
        long minutes = totalMinutes % 60L;
        if (hours == 0L) {
            return minutes + "m";
        }
        if (minutes == 0L) {
            return hours + "h";
        }
        return hours + "h " + minutes + "m";
    }
}
