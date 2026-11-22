package com.audio.lifelog.audiocapture;

import java.time.ZoneId;

/** Simulated clock: the rollover test advances time without sleeping or touching the device. */
final class FakeRecordingClock implements RecordingClock {
    private long nowEpochMillis;
    private final ZoneId zone;

    FakeRecordingClock(long nowEpochMillis, ZoneId zone) {
        this.nowEpochMillis = nowEpochMillis;
        this.zone = zone;
    }

    @Override
    public long nowEpochMillis() {
        return nowEpochMillis;
    }

    @Override
    public ZoneId zone() {
        return zone;
    }

    void advanceBy(long millis) {
        nowEpochMillis += millis;
    }
}
