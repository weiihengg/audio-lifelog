package com.audio.lifelog.audiocapture;

import static org.junit.Assert.assertEquals;

import android.media.MediaRecorder;

import org.junit.Test;

/**
 * [blocking] Recorder configuration, proven against the real Android SDK constant values at the
 * fake-capability seam. The nested MediaRecorder constants are compile-time ints, so this is a
 * plain JVM test: no MediaRecorder instance, no hardware and no Robolectric shadow is involved.
 */
public class RecorderConfigurationPolicyTest {

    @Test
    public void opusCapability_selectsVoiceRecognition16kHzMono32kbpsOggOpus() {
        RecorderConfiguration configuration =
                RecorderConfigurationPolicy.configure(new FakeEncoderCapability(true));

        assertEquals("speech-optimised hardware path must be selected",
                MediaRecorder.AudioSource.VOICE_RECOGNITION, configuration.audioSource());
        assertEquals("Ogg container required", MediaRecorder.OutputFormat.OGG,
                configuration.outputFormat());
        assertEquals("Opus encoder required", MediaRecorder.AudioEncoder.OPUS,
                configuration.audioEncoder());
        assertEquals(16000, configuration.sampleRateHz());
        assertEquals("mono", 1, configuration.channelCount());
        assertEquals("32 kbps", 32000, configuration.bitrateBps());
    }
}
