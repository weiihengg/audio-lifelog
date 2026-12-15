package com.audio.lifelog.settings;

import java.time.DayOfWeek;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Objects;

/**
 * Pure-JVM evaluator for {@link QuietSchedule} lists, handling overnight wraps and day-of-week sets.
 */
public final class QuietScheduleEvaluator {

    private QuietScheduleEvaluator() {
    }

    public static boolean isQuietAt(List<QuietSchedule> schedules, ZonedDateTime now) {
        return activeScheduleAt(schedules, now) != null;
    }

    public static QuietSchedule activeScheduleAt(List<QuietSchedule> schedules, ZonedDateTime now) {
        Objects.requireNonNull(schedules, "schedules");
        Objects.requireNonNull(now, "now");
        int minute = now.getHour() * 60 + now.getMinute();
        DayOfWeek today = now.getDayOfWeek();
        DayOfWeek yesterday = now.minusDays(1).getDayOfWeek();
        for (QuietSchedule schedule : schedules) {
            if (isScheduleActive(schedule, minute, today, yesterday)) {
                return schedule;
            }
        }
        return null;
    }

    private static boolean isScheduleActive(QuietSchedule schedule, int minute,
            DayOfWeek today, DayOfWeek yesterday) {
        if (!schedule.enabled() || schedule.days().isEmpty()) {
            return false;
        }
        int start = schedule.startMinuteOfDay();
        int end = schedule.endMinuteOfDay();
        if (start == end) {
            return false;
        }
        if (start < end) {
            return schedule.days().contains(today) && minute >= start && minute < end;
        }
        // Overnight wrap (e.g., 19:00 -> 06:00): evening half belongs to today, morning half to yesterday.
        return (schedule.days().contains(today) && minute >= start)
                || (schedule.days().contains(yesterday) && minute < end);
    }
}
