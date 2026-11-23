package com.audio.lifelog.audiocapture;

import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

import android.media.MediaRecorder;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowMediaRecorder;

import java.io.File;

/**
 * FRAMEWORK OBSERVATION — NOT on-device evidence. Robolectric's shadow records the setters the
 * real adapter calls; it does not encode audio, query a hardware codec or touch the microphone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class AndroidMediaRecorderAdapterTest {

    @Test
    public void opusConfiguration_isAppliedToTheFrameworkRecorder() {
        MediaRecorder[] created = new MediaRecorder[1];
        AndroidMediaRecorderBackend backend =
                new AndroidMediaRecorderBackend(() -> created[0] = new MediaRecorder());
        backend.configure(RecorderConfigurationPolicy.configure(new FakeEncoderCapability(true)));
        File output = new File(RuntimeEnvironment.getApplication().getFilesDir(), "probe.opus");

        backend.start(output);
        ShadowMediaRecorder shadow = shadowOf(created[0]);

        assertEquals(MediaRecorder.AudioSource.VOICE_RECOGNITION, shadow.getAudioSource());
        assertEquals(MediaRecorder.OutputFormat.OGG, shadow.getOutputFormat());
        assertEquals(MediaRecorder.AudioEncoder.OPUS, shadow.getAudioEncoder());
        assertEquals(16000, shadow.getAudioSamplingRate());
        assertEquals(1, shadow.getAudioChannels());
        assertEquals(32000, shadow.getAudioEncodingBitRate());
        assertEquals(output.getAbsolutePath(), shadow.getOutputPath());
        backend.stop();
    }

    @Test
    public void fallbackConfiguration_isAppliedToTheFrameworkRecorder() {
        MediaRecorder[] created = new MediaRecorder[1];
        AndroidMediaRecorderBackend backend =
                new AndroidMediaRecorderBackend(() -> created[0] = new MediaRecorder());
        backend.configure(RecorderConfigurationPolicy.configure(new FakeEncoderCapability(false)));
        File output = new File(RuntimeEnvironment.getApplication().getFilesDir(), "probe.opus");

        backend.start(output);
        ShadowMediaRecorder shadow = shadowOf(created[0]);

        assertEquals(MediaRecorder.AudioSource.VOICE_RECOGNITION, shadow.getAudioSource());
        assertEquals(MediaRecorder.OutputFormat.MPEG_4, shadow.getOutputFormat());
        assertEquals(MediaRecorder.AudioEncoder.AAC, shadow.getAudioEncoder());
        assertEquals(16000, shadow.getAudioSamplingRate());
        assertEquals(1, shadow.getAudioChannels());
        assertEquals(32000, shadow.getAudioEncodingBitRate());
        backend.stop();
    }
}
