package com.audio.lifelog.debounce;

import java.util.Objects;

/**
 * One activity-recognition result injected into the pure domain. The vocabulary mirrors the
 * still / walking / running / on-bicycle / in-vehicle values an activity-recognition source can
 * report, but this type has no dependency on Google Play Services, an Android SDK or a sensor.
 * Tests supply the values directly; the classification policy lives in {@link #meansInTransit()}.
 */
public final class ActivityEvent implements DomainEvent {

    /** The activity kinds relevant to the transit guard. */
    public enum Kind {
        STILL,
        WALKING,
        RUNNING,
        ON_BICYCLE,
        IN_VEHICLE,
        UNKNOWN
    }

    private final Kind kind;

    private ActivityEvent(Kind kind) {
        this.kind = Objects.requireNonNull(kind, "kind");
    }

    public static ActivityEvent of(Kind kind) {
        return new ActivityEvent(kind);
    }

    public Kind kind() {
        return kind;
    }

    /**
     * Walking, running, cycling and riding in a vehicle all inhibit desk capture. STILL and
     * UNKNOWN do not: an unclassified reading is not evidence of transit, and treating it as
     * transit would silently block ordinary desk recording whenever recognition is uncertain.
     */
    public boolean meansInTransit() {
        return kind == Kind.WALKING || kind == Kind.RUNNING
                || kind == Kind.ON_BICYCLE || kind == Kind.IN_VEHICLE;
    }

    @Override
    public String toString() {
        return "ActivityEvent(" + kind + ")";
    }
}
