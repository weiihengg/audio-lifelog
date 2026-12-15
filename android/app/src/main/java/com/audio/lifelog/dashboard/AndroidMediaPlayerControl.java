package com.audio.lifelog.dashboard;

import android.media.MediaPlayer;

/** Production adapter: the only class that touches android.media.MediaPlayer. */
public final class AndroidMediaPlayerControl implements MediaPlayerControl {
    private final MediaPlayer mediaPlayer;

    public AndroidMediaPlayerControl() {
        this.mediaPlayer = new MediaPlayer();
    }

    /** Framework handle, exposed so JVM framework observations can inspect its public shadow. */
    public MediaPlayer mediaPlayer() {
        return mediaPlayer;
    }

    @Override
    public void setDataSource(String path) throws java.io.IOException {
        mediaPlayer.setDataSource(path);
    }

    @Override
    public void prepare() throws java.io.IOException {
        mediaPlayer.prepare();
    }

    @Override
    public void start() {
        mediaPlayer.start();
    }

    @Override
    public void pause() {
        mediaPlayer.pause();
    }

    @Override
    public void seekTo(int milliSeconds) {
        mediaPlayer.seekTo(milliSeconds);
    }

    @Override
    public int getCurrentPosition() {
        return mediaPlayer.getCurrentPosition();
    }

    @Override
    public int getDuration() {
        return mediaPlayer.getDuration();
    }

    @Override
    public boolean isPlaying() {
        return mediaPlayer.isPlaying();
    }

    @Override
    public void reset() {
        mediaPlayer.reset();
    }

    @Override
    public void release() {
        mediaPlayer.release();
    }
}
