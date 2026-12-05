package com.audio.lifelog.settings;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

/**
 * Pure-JVM tests for QuietSchedule evaluation (same-day, overnight wrap, day-of-week, multiple).
 */
public class QuietScheduleEvaluatorTest {
    private static final ZoneId UTC = ZoneId.of("UTC");

    @Test
    public void sameDayWindow_matchesInsideAndExcludesOutside() {
        QuietSchedule commute = QuietSchedule.of(
                "commute", "Commute", 8, 30, 9, 15,
                EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY), true);

        // Monday 08:45 -> active
        assertTrue(QuietScheduleEvaluator.isQuietAt(
                Collections.singletonList(commute),
                ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 8, 45), UTC)));
        // Monday 09:15 (end exclusive) -> inactive
        assertFalse(QuietScheduleEvaluator.isQuietAt(
                Collections.singletonList(commute),
                ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 9, 15), UTC)));
        // Wednesday 08:45 -> inactive (wrong day)
        assertFalse(QuietScheduleEvaluator.isQuietAt(
                Collections.singletonList(commute),
                ZonedDateTime.of(LocalDateTime.of(2026, 12, 2, 8, 45), UTC)));
    }

    @Test
    public void overnightWindow_wrapsAcrossMidnightUsingStartDay() {
        // Friday 19:00 -> Saturday 06:00
        QuietSchedule fridayNight = QuietSchedule.of(
                "sleep", "Sleep", 19, 0, 6, 0,
                EnumSet.of(DayOfWeek.FRIDAY), true);

        // Friday 23:30 -> active
        assertTrue(QuietScheduleEvaluator.isQuietAt(
                Collections.singletonList(fridayNight),
                ZonedDateTime.of(LocalDateTime.of(2026, 12, 4, 23, 30), UTC)));
        // Saturday 05:59 -> still active from Friday night
        assertTrue(QuietScheduleEvaluator.isQuietAt(
                Collections.singletonList(fridayNight),
                ZonedDateTime.of(LocalDateTime.of(2026, 12, 5, 5, 59), UTC)));
        // Saturday 06:00 -> ended
        assertFalse(QuietScheduleEvaluator.isQuietAt(
                Collections.singletonList(fridayNight),
                ZonedDateTime.of(LocalDateTime.of(2026, 12, 5, 6, 0), UTC)));
        // Saturday 23:30 -> inactive (Saturday not in set)
        assertFalse(QuietScheduleEvaluator.isQuietAt(
                Collections.singletonList(fridayNight),
                ZonedDateTime.of(LocalDateTime.of(2026, 12, 5, 23, 30), UTC)));
    }

    @Test
    public void disabledAndMultipleSchedules_evaluateUnionOfEnabledOnly() {
        QuietSchedule disabledSleep = QuietSchedule.of(
                "s1", "Sleep", 22, 0, 7, 0, EnumSet.allOf(DayOfWeek.class), false);
        QuietSchedule lunch = QuietSchedule.of(
                "s2", "Lunch", 12, 0, 13, 0, EnumSet.allOf(DayOfWeek.class), true);
        List<QuietSchedule> list = Arrays.asList(disabledSleep, lunch);

        assertNull(QuietScheduleEvaluator.activeScheduleAt(
                list, ZonedDateTime.of(LocalDateTime.of(2026, 12, 2, 23, 0), UTC)));
        assertNotNull(QuietScheduleEvaluator.activeScheduleAt(
                list, ZonedDateTime.of(LocalDateTime.of(2026, 12, 2, 12, 30), UTC)));
    }
}
