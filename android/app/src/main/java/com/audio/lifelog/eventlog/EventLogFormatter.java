package com.audio.lifelog.eventlog;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.EventType;
import com.audio.lifelog.events.GuardReason;
import com.audio.lifelog.events.Interruption;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The one read model behind both the Event Log screen and its text export. It takes entries
 * already returned by {@code TriggerEventStore.entries()} — never the file itself — and derives
 * plain-language rows newest-first. Viewer and export call it on the same snapshot, so they
 * cannot drift into two different timelines.
 *
 * <p>The retention figures are injected by the caller from the store's public bounds. They are
 * used only to state the log's policy; this class never claims that a prune actually occurred
 * and never invents an entry to fill a gap.
 */
public final class EventLogFormatter {
    private static final DateTimeFormatter LOCAL_SECOND =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z", Locale.US);
    private static final DateTimeFormatter LOCAL_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS z", Locale.US);

    private final int maxEntries;
    private final long maxAgeDays;
    private final ZoneId zone;

    public EventLogFormatter(int maxEntries, long maxAgeDays) {
        this(maxEntries, maxAgeDays, ZoneId.systemDefault());
    }

    public EventLogFormatter(int maxEntries, long maxAgeDays, ZoneId zone) {
        if (maxEntries <= 0 || maxAgeDays <= 0) {
            throw new IllegalArgumentException("bounds must be positive");
        }
        this.maxEntries = maxEntries;
        this.maxAgeDays = maxAgeDays;
        this.zone = Objects.requireNonNull(zone, "zone");
    }

    /** The same entries the store returned (oldest-first) become rows newest-first. */
    public List<EventRow> rows(List<EventEntry> fileOrder) {
        Objects.requireNonNull(fileOrder, "fileOrder");
        List<EventRow> rows = new ArrayList<>(fileOrder.size());
        for (int i = fileOrder.size() - 1; i >= 0; i--) {
            rows.add(rowFor(fileOrder.get(i)));
        }
        return rows;
    }

    /** A readable full timeline in exactly the order the viewer shows it. */
    public String exportText(List<EventEntry> fileOrder) {
        StringBuilder text = new StringBuilder();
        text.append("Audio Lifelog event log (Local time: ").append(zone.getId())
                .append(") — newest first").append('\n');
        text.append("Retention: ").append(retention()).append('\n');
        text.append("Events in this export: ").append(fileOrder.size()).append('\n');
        text.append('\n');
        List<EventRow> rows = rows(fileOrder);
        if (rows.isEmpty()) {
            text.append("(No events recorded.)").append('\n');
        } else {
            for (EventRow row : rows) {
                text.append(lineFor(row)).append('\n');
            }
        }
        return text.toString();
    }

    /** Factual caption for the screen: the bounded window, not a claim about actual pruning. */
    public String windowCaption() {
        return "Newest first · keeps last " + maxAgeDays
                + (maxAgeDays == 1 ? " day" : " days")
                + " (up to " + maxEntries + " events)";
    }

    private String retention() {
        return "up to " + maxEntries + " events or " + maxAgeDays
                + (maxAgeDays == 1 ? " day" : " days");
    }

    private static String lineFor(EventRow row) {
        StringBuilder line = new StringBuilder(row.timestampLabel())
                .append(" — ").append(row.typeLabel());
        appendIfPresent(line, row.stateChangeLabel());
        appendIfPresent(line, row.reasonLabel());
        appendIfPresent(line, row.detailLabel());
        return line.toString();
    }

    private static void appendIfPresent(StringBuilder line, String value) {
        if (value != null && !value.isEmpty()) {
            line.append(" — ").append(value);
        }
    }

    private EventRow rowFor(EventEntry entry) {
        Instant instant = Instant.ofEpochMilli(entry.timestampUtc());
        DateTimeFormatter fmt = (entry.timestampUtc() % 1000L == 0L ? LOCAL_SECOND : LOCAL_MILLIS)
                .withZone(zone);
        String timestamp = fmt.format(instant);
        return new EventRow(timestamp, typeLabel(entry), stateLabel(entry),
                reasonLabel(entry), detailLabel(entry));
    }

    private static String typeLabel(EventEntry entry) {
        switch (entry.eventType()) {
            case STATE_TRANSITION:
                return "State changed";
            case GUARD_REJECTION:
                return "Recording blocked";
            case INTERRUPTION:
                Interruption kind = interruptionOf(entry);
                return kind == Interruption.FOCUS_GAIN || kind == Interruption.CALL_ENDED
                        ? "Audio resumed" : "Audio interrupted";
            case CHUNK_ROTATED:
                return "Chunk rotated";
            case BATTERY_CHANGED:
                return "Battery level changed";
            default:
                return "Event recorded";
        }
    }

    private static String stateLabel(EventEntry entry) {
        switch (entry.eventType()) {
            case STATE_TRANSITION:
                if (entry.fromState() == null || entry.toState() == null) {
                    return "";
                }
                return stateName(entry.fromState()) + " → " + stateName(entry.toState());
            case GUARD_REJECTION:
                return entry.toState() == null ? "" : "While " + stateName(entry.toState());
            default:
                return "";
        }
    }

    private static String reasonLabel(EventEntry entry) {
        String raw = entry.reason();
        if (entry.eventType() == EventType.GUARD_REJECTION) {
            GuardReason guard = parse(raw, GuardReason.class);
            if (guard != null) {
                switch (guard) {
                    case LUX_TOO_LOW:
                        return "Ambient light too low";
                    case VARIANCE_TOO_HIGH:
                        return "Motion too strong";
                    case TRANSIT_DETECTED:
                        return "Transit detected";
                    case WIFI_NOT_ALLOWED:
                        return "Wi-Fi network not allowed";
                    default:
                        return raw;
                }
            }
        }
        if (entry.eventType() == EventType.INTERRUPTION) {
            Interruption kind = parse(raw, Interruption.class);
            if (kind != null) {
                switch (kind) {
                    case FOCUS_GAIN:
                        return "Microphone focus returned";
                    case FOCUS_LOSS_TRANSIENT:
                        return "Microphone paused for a call";
                    case FOCUS_LOSS:
                        return "Microphone focus lost";
                    case CALL_STARTED:
                        return "Phone call started";
                    case CALL_ENDED:
                        return "Phone call ended";
                    default:
                        return raw;
                }
            }
        }
        // A future reason is shown verbatim, never replaced by a guess.
        return raw == null ? "" : raw;
    }

    private static <E extends Enum<E>> E parse(String raw, Class<E> type) {
        if (raw == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, raw);
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }

    private static Interruption interruptionOf(EventEntry entry) {
        return parse(entry.reason(), Interruption.class);
    }

    private static String detailLabel(EventEntry entry) {
        if (entry.details() != null && !entry.details().isEmpty()) {
            return entry.details();
        }
        if (entry.eventType() == EventType.BATTERY_CHANGED && entry.batteryPct() != null) {
            return "Battery at " + entry.batteryPct() + "%";
        }
        return "";
    }

    private static String stateName(State state) {
        switch (state) {
            case DISARMED:
                return "Disarmed";
            case IDLE:
                return "Idle";
            case RECORDING:
                return "Recording";
            case SUSPENDED:
                return "Suspended";
            case FINALIZED:
                return "Finalized";
            default:
                return state.name();
        }
    }
}
