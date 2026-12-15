package com.audio.lifelog.dashboard;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Deterministic in-memory MediaPlayerControl for public-seam observations. */
final class FakeMediaControl implements MediaPlayerControl {
    String dataSource;
    int prepares;
    int starts;
    int pauses;
    int resets;
    int releases;
    int durationMs;
    int positionMs;
    boolean playing;
    boolean preparedBeforeStart;
    boolean failPrepare;
    final List<Integer> seeks = new ArrayList<>();

    @Override
    public void setDataSource(String path) {
        dataSource = path;
    }

    @Override
    public void prepare() throws IOException {
        if (failPrepare) {
            throw new IOException("unsupported or corrupt part");
        }
        prepares++;
    }

    @Override
    public void start() {
        preparedBeforeStart = prepares > 0;
        playing = true;
        starts++;
    }

    @Override
    public void pause() {
        playing = false;
        pauses++;
    }

    @Override
    public void seekTo(int milliSeconds) {
        seeks.add(milliSeconds);
        positionMs = milliSeconds;
    }

    @Override
    public int getCurrentPosition() {
        return positionMs;
    }

    @Override
    public int getDuration() {
        return durationMs;
    }

    @Override
    public boolean isPlaying() {
        return playing;
    }

    @Override
    public void reset() {
        playing = false;
        positionMs = 0;
        resets++;
    }

    @Override
    public void release() {
        releases++;
    }
}
