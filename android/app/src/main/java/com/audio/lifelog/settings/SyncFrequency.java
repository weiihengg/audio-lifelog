package com.audio.lifelog.settings;

/** Auto-sync cadence for background Workstation offload. */
public enum SyncFrequency {
    OFF(0),
    DAILY(24),
    WEEKLY(24 * 7);

    private final int repeatIntervalHours;

    SyncFrequency(int repeatIntervalHours) {
        this.repeatIntervalHours = repeatIntervalHours;
    }

    public int repeatIntervalHours() {
        return repeatIntervalHours;
    }
}
