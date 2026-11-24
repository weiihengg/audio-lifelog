package com.audio.lifelog.offload;

/** Scheduling seam for the one-time offload; returns the enqueued request's id. */
public interface ManualSyncScheduler {
    String scheduleOneTime(ManualSyncSchedule schedule);
}
