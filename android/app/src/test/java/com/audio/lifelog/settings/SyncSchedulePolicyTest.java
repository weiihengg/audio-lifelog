package com.audio.lifelog.settings;

import org.junit.Test;

import java.time.DayOfWeek;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SyncSchedulePolicyTest {
    @Test
    public void offDisablesScheduling() {
        SyncSchedulePolicy policy = new SyncSchedulePolicy(
                SyncFrequency.OFF, DayOfWeek.MONDAY, false, false);
        assertFalse(policy.isEnabled());
        assertEquals(0, policy.repeatIntervalHours());
    }

    @Test
    public void dailyAndWeeklyIntervalsWithIndependentConstraints() {
        SyncSchedulePolicy daily = new SyncSchedulePolicy(
                SyncFrequency.DAILY, DayOfWeek.SUNDAY, false, true);
        assertTrue(daily.isEnabled());
        assertEquals(24, daily.repeatIntervalHours());
        assertFalse(daily.requireCharging);
        assertTrue(daily.requireUnmetered);

        SyncSchedulePolicy weekly = new SyncSchedulePolicy(
                SyncFrequency.WEEKLY, DayOfWeek.FRIDAY, true, false);
        assertTrue(weekly.isEnabled());
        assertEquals(168, weekly.repeatIntervalHours());
        assertEquals(DayOfWeek.FRIDAY, weekly.weeklySyncDay);
        assertTrue(weekly.requireCharging);
        assertFalse(weekly.requireUnmetered);
    }
}
