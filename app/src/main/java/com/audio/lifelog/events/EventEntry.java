package com.audio.lifelog.events;

import com.audio.lifelog.debounce.State;

/**
 * One immutable entry in the on-device timeline. Nullable fields carry "not relevant" for an
 * event kind; {@code batteryPct} is null when the platform supplied no reading.
 */
public final class EventEntry {
    private final long timestampUtc;
    private final EventType eventType;
    private final State fromState;
    private final State toState;
    private final String reason;
    private final Integer batteryPct;
    private final String details;

    public EventEntry(long timestampUtc, EventType eventType, State fromState, State toState,
            String reason, Integer batteryPct, String details) {
        this.timestampUtc = timestampUtc;
        this.eventType = eventType;
        this.fromState = fromState;
        this.toState = toState;
        this.reason = reason;
        this.batteryPct = batteryPct;
        this.details = details;
    }

    public long timestampUtc() {
        return timestampUtc;
    }

    public EventType eventType() {
        return eventType;
    }

    public State fromState() {
        return fromState;
    }

    public State toState() {
        return toState;
    }

    public String reason() {
        return reason;
    }

    public Integer batteryPct() {
        return batteryPct;
    }

    public String details() {
        return details;
    }
}
