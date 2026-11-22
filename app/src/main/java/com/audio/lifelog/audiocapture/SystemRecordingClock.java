package com.audio.lifelog.audiocapture;

import java.time.ZoneId;

/** Wall-clock adapter for the recorder module; the module itself never reads the system time. */
public final class SystemRecordingClock implements RecordingClock {
    @Override
    public long nowEpochMillis() {
        return System.currentTimeMillis();
    }

    @Override
    public ZoneId zone() {
        return ZoneId.systemDefault();
    }
}
