package com.audio.lifelog.offload;

import com.audio.lifelog.settings.Settings;

/** Single place that installs or updates the periodic offload schedule; safe to call on launch. */
public final class NightlyOffloadSetup {
    private NightlyOffloadSetup() {
    }

    public static void configure(OffloadScheduler scheduler) {
        scheduler.scheduleNightly(OffloadSchedule.nightly());
    }

    public static void configure(OffloadScheduler scheduler, Settings settings) {
        OffloadSchedule schedule = OffloadSchedule.fromSettings(settings);
        if (schedule == null) {
            scheduler.cancelNightly(OffloadSchedule.NIGHTLY_WORK_NAME);
        } else {
            scheduler.scheduleNightly(schedule);
        }
    }
}
