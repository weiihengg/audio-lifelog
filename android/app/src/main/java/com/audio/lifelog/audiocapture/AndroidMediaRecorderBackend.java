package com.audio.lifelog.audiocapture;

import android.annotation.SuppressLint;
import android.media.MediaRecorder;

import java.io.File;
import java.io.IOException;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * MediaRecorder adapter. One instance owns one open part at a time: {@link #start(File)} builds
 * and prepares a fresh recorder (a rolled-over part needs a new file), {@link #stop()} closes and
 * releases it. Device-only behaviour is deliberately not faked here.
 */
public final class AndroidMediaRecorderBackend implements RecorderBackend {
    private final Supplier<MediaRecorder> recorderFactory;
    private RecorderConfiguration configuration;
    private MediaRecorder recorder;

    public AndroidMediaRecorderBackend() {
        this(MediaRecorder::new);
    }

    /** Factory seam so a framework-shadow test can observe the real setter calls. */
    AndroidMediaRecorderBackend(Supplier<MediaRecorder> recorderFactory) {
        this.recorderFactory = Objects.requireNonNull(recorderFactory, "recorderFactory");
    }

    @Override
    public void configure(RecorderConfiguration configuration) {
        this.configuration = Objects.requireNonNull(configuration, "configuration");
    }

    /**
     * RecorderConfiguration keeps pure-Java integer mirrors of MediaRecorder constants so policy
     * tests run without the Android framework; RecorderConfigurationPolicyTest locks their values.
     */
    @SuppressLint("WrongConstant")
    @Override
    public void start(File outputFile) {
        if (configuration == null) {
            throw new IllegalStateException("configure() before start()");
        }
        MediaRecorder created = recorderFactory.get();
        created.setAudioSource(configuration.audioSource());
        created.setOutputFormat(configuration.outputFormat());
        created.setAudioEncoder(configuration.audioEncoder());
        created.setAudioSamplingRate(configuration.sampleRateHz());
        created.setAudioChannels(configuration.channelCount());
        created.setAudioEncodingBitRate(configuration.bitrateBps());
        created.setOutputFile(outputFile.getAbsolutePath());
        try {
            created.prepare();
        } catch (IOException e) {
            created.release();
            throw new IllegalStateException("cannot prepare recorder for " + outputFile, e);
        }
        created.start();
        recorder = created;
    }

    @Override
    public void pause() {
        if (recorder != null) {
            recorder.pause();
        }
    }

    @Override
    public void resume() {
        if (recorder != null) {
            recorder.resume();
        }
    }

    @Override
    public void stop() {
        if (recorder == null) {
            return;
        }
        try {
            recorder.stop();
        } finally {
            recorder.release();
            recorder = null;
        }
    }
}
