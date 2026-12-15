package com.audio.lifelog.offload;

/** Single place that installs the canonical nightly schedule; safe to call on every launch. */
public final class NightlyOffloadSetup {
    private NightlyOffloadSetup() {
    }

    public static void configure(OffloadScheduler scheduler) {
        scheduler.scheduleNightly(OffloadSchedule.nightly());
    }
}
