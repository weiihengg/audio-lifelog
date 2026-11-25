package com.audio.lifelog.offload;

/** The scheduling seam; the production adapter enqueues real WorkManager requests. */
public interface OffloadScheduler {
    void scheduleNightly(OffloadSchedule schedule);
}
