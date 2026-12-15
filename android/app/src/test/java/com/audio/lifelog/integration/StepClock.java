package com.audio.lifelog.integration;

import com.audio.lifelog.audiocapture.RecordingClock;

import java.time.ZoneId;

/** Deterministic recording clock; the harness advances it with each scripted sensor reading. */
final class StepClock implements RecordingClock {
    private long nowEpochMillis;
    private final ZoneId zone;

    StepClock(long nowEpochMillis, ZoneId zone) {
        this.nowEpochMillis = nowEpochMillis;
        this.zone = zone;
    }

    void setEpochMillis(long nowEpochMillis) {
        this.nowEpochMillis = nowEpochMillis;
    }

    @Override
    public long nowEpochMillis() {
        return nowEpochMillis;
    }

    @Override
    public ZoneId zone() {
        return zone;
    }
}
