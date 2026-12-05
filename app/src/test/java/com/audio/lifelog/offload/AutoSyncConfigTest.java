package com.audio.lifelog.offload;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.work.Constraints;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;

import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;
import com.audio.lifelog.settings.SyncFrequency;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.time.DayOfWeek;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class AutoSyncConfigTest {
    @Test
    public void defaultsAreDailyWithChargingAndUnmeteredRequired() {
        Settings defaults = Settings.defaults();
        assertEquals(SyncFrequency.DAILY, defaults.syncFrequency());
        assertEquals(DayOfWeek.SUNDAY, defaults.weeklySyncDay());
        assertTrue(defaults.syncRequireCharging());
        assertTrue(defaults.syncRequireUnmetered());
    }

    @Test
    public void repositoryPersistsFrequencyDayAndConstraints() {
        SharedPreferencesSettingsRepository repo =
                new SharedPreferencesSettingsRepository(RuntimeEnvironment.getApplication());
        Settings updated = Settings.defaults().toBuilder()
                .syncFrequency(SyncFrequency.WEEKLY)
                .weeklySyncDay(DayOfWeek.WEDNESDAY)
                .syncRequireCharging(false)
                .syncRequireUnmetered(false)
                .build();
        repo.save(updated);

        Settings loaded = new SharedPreferencesSettingsRepository(RuntimeEnvironment.getApplication()).load();
        assertEquals(SyncFrequency.WEEKLY, loaded.syncFrequency());
        assertEquals(DayOfWeek.WEDNESDAY, loaded.weeklySyncDay());
        assertFalse(loaded.syncRequireCharging());
        assertFalse(loaded.syncRequireUnmetered());
    }

    @Test
    public void offloadScheduleMapsWeeklyAndRelaxedConstraintsToWorkManager() {
        Settings weeklyRelaxed = Settings.defaults().toBuilder()
                .syncFrequency(SyncFrequency.WEEKLY)
                .syncRequireCharging(false)
                .syncRequireUnmetered(false)
                .build();

        OffloadSchedule schedule = OffloadSchedule.fromSettings(weeklyRelaxed);
        assertEquals(7L * 24L * 60L * 60L * 1000L, schedule.intervalMillis());
        assertEquals(OffloadNetworkType.CONNECTED, schedule.networkType());
        assertFalse(schedule.requiresCharging());

        PeriodicWorkRequest req = WorkManagerOffloadScheduler.requestFor(schedule);
        Constraints constraints = req.getWorkSpec().constraints;
        assertEquals(NetworkType.CONNECTED, constraints.getRequiredNetworkType());
        assertFalse(constraints.requiresCharging());
    }

    @Test
    public void offloadScheduleReturnsNullWhenFrequencyIsOff() {
        Settings off = Settings.defaults().toBuilder()
                .syncFrequency(SyncFrequency.OFF)
                .build();
        assertNull(OffloadSchedule.fromSettings(off));
    }
}
