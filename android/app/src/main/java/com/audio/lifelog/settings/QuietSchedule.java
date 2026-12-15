package com.audio.lifelog.settings;

import java.time.DayOfWeek;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable user-configured Quiet Schedule window (for sleep, commute, or focus hours).
 */
public final class QuietSchedule {
    private final String id;
    private final String label;
    private final int startMinuteOfDay;
    private final int endMinuteOfDay;
    private final Set<DayOfWeek> days;
    private final boolean enabled;

    private QuietSchedule(String id, String label, int startMinuteOfDay, int endMinuteOfDay,
            Set<DayOfWeek> days, boolean enabled) {
        this.id = Objects.requireNonNull(id, "id");
        this.label = Objects.requireNonNull(label, "label");
        if (startMinuteOfDay < 0 || startMinuteOfDay >= 1440) {
            throw new IllegalArgumentException("startMinuteOfDay out of range: " + startMinuteOfDay);
        }
        if (endMinuteOfDay < 0 || endMinuteOfDay >= 1440) {
            throw new IllegalArgumentException("endMinuteOfDay out of range: " + endMinuteOfDay);
        }
        this.startMinuteOfDay = startMinuteOfDay;
        this.endMinuteOfDay = endMinuteOfDay;
        this.days = days.isEmpty()
                ? Collections.emptySet()
                : Collections.unmodifiableSet(EnumSet.copyOf(days));
        this.enabled = enabled;
    }

    public static QuietSchedule of(String id, String label, int startHour, int startMinute,
            int endHour, int endMinute, Set<DayOfWeek> days, boolean enabled) {
        return new QuietSchedule(id, label, startHour * 60 + startMinute,
                endHour * 60 + endMinute, Objects.requireNonNull(days, "days"), enabled);
    }

    public static QuietSchedule ofMinutes(String id, String label, int startMinuteOfDay,
            int endMinuteOfDay, Set<DayOfWeek> days, boolean enabled) {
        return new QuietSchedule(id, label, startMinuteOfDay, endMinuteOfDay,
                Objects.requireNonNull(days, "days"), enabled);
    }

    public String id() {
        return id;
    }

    public String label() {
        return label;
    }

    public int startMinuteOfDay() {
        return startMinuteOfDay;
    }

    public int endMinuteOfDay() {
        return endMinuteOfDay;
    }

    public Set<DayOfWeek> days() {
        return days;
    }

    public boolean enabled() {
        return enabled;
    }

    public QuietSchedule withEnabled(boolean enabled) {
        return new QuietSchedule(id, label, startMinuteOfDay, endMinuteOfDay, days, enabled);
    }

    public String timeRangeLabel() {
        return String.format(Locale.US, "%02d:%02d - %02d:%02d",
                startMinuteOfDay / 60, startMinuteOfDay % 60,
                endMinuteOfDay / 60, endMinuteOfDay % 60);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof QuietSchedule)) return false;
        QuietSchedule that = (QuietSchedule) o;
        return startMinuteOfDay == that.startMinuteOfDay
                && endMinuteOfDay == that.endMinuteOfDay
                && enabled == that.enabled
                && id.equals(that.id)
                && label.equals(that.label)
                && days.equals(that.days);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, label, startMinuteOfDay, endMinuteOfDay, days, enabled);
    }
}
