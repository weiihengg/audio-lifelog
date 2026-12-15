package com.audio.lifelog.audiocapture;

import java.time.ZoneId;

/** Time seam. The production adapter reads the wall clock; tests advance it deterministically. */
public interface RecordingClock {
    long nowEpochMillis();

    ZoneId zone();
}
