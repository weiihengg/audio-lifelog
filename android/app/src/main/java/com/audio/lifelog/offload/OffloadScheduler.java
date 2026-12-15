package com.audio.lifelog.offload;

/** The scheduling seam; the production adapter enqueues real WorkManager requests. */
public interface OffloadScheduler {
    void scheduleNightly(OffloadSchedule schedule);

    default void cancelNightly(String workName) {
        // Optional for test fakes that only observe scheduleNightly.
    }
}
