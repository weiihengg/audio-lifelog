package com.audio.lifelog.audiocapture;

import java.io.File;

/**
 * Recorder seam. One instance handles one part at a time; {@link #start(File)} opens a new part,
 * {@link #stop()} closes and flushes it. The Android adapter maps these directly to MediaRecorder;
 * tests substitute a fake writer so no hardware or framework is involved.
 */
public interface RecorderBackend {
    void configure(RecorderConfiguration configuration);

    void start(File outputFile);

    void pause();

    void resume();

    void stop();
}
