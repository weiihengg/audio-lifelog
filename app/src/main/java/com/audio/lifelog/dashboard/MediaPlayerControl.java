package com.audio.lifelog.dashboard;

import java.io.IOException;

/** The narrow framework boundary the audit player needs for playback and scrubbing. */
public interface MediaPlayerControl {
    void setDataSource(String path) throws IOException;

    void prepare() throws IOException;

    void start();

    void pause();

    void seekTo(int milliSeconds);

    int getCurrentPosition();

    int getDuration();

    boolean isPlaying();

    void reset();

    void release();
}
