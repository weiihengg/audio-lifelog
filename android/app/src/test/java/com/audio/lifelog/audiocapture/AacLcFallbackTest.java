package com.audio.lifelog.audiocapture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import android.media.MediaRecorder;

import org.junit.Test;

/**
 * AAC-LC fallback proven at the fake-capability seam. No device, no MediaRecorder instance and
 * no hardware codec list is involved: only the policy's public output is observed.
 *
 * <p>Device-only and therefore NOT claimed here: that a real OEM reports Opus availability
 * accurately, that an OEM without an Opus encoder really produces a decodable AAC-LC stream, and
 * that Ogg muxing works on any device where an Opus encoder is discovered. See the build summary.
 */
public class AacLcFallbackTest {

    @Test
    public void noOpusEncoder_selectsAacLcInMpeg4AtSpeechSettings() {
        RecorderConfiguration config =
                RecorderConfigurationPolicy.configure(new FakeEncoderCapability(false));

        assertEquals("speech source must not change on the fallback path",
                MediaRecorder.AudioSource.VOICE_RECOGNITION, config.audioSource());
        assertEquals("AAC-LC is carried by MPEG-4",
                MediaRecorder.OutputFormat.MPEG_4, config.outputFormat());
        assertEquals("AAC-LC encoder", MediaRecorder.AudioEncoder.AAC, config.audioEncoder());
        assertEquals(16_000, config.sampleRateHz());
        assertEquals(1, config.channelCount());
        assertEquals(32_000, config.bitrateBps());
    }

    @Test
    public void fallbackConfiguration_mapsToTheAacLcRecordingCodec() {
        RecorderConfiguration config =
                RecorderConfigurationPolicy.configure(new FakeEncoderCapability(false));

        assertEquals(RecordingCodec.AAC_LC_MPEG4, RecordingCodec.from(config));
        assertEquals("aac-lc", config.codecLabel());
        assertEquals("aac-lc", RecordingCodec.from(config).codecLabel());
        assertEquals("mpeg-4", RecordingCodec.from(config).containerLabel());
    }

    @Test
    public void missingCapability_failsSafeToAacLc() {
        RecorderConfiguration config = RecorderConfigurationPolicy.configure(null);

        assertEquals(RecordingCodec.AAC_LC_MPEG4, RecordingCodec.from(config));
    }

    @Test
    public void opusAndFallbackPathsShareEverySettingExceptContainerAndEncoder() {
        RecorderConfiguration opus =
                RecorderConfigurationPolicy.configure(new FakeEncoderCapability(true));
        RecorderConfiguration fallback =
                RecorderConfigurationPolicy.configure(new FakeEncoderCapability(false));

        assertEquals(opus.audioSource(), fallback.audioSource());
        assertEquals(opus.sampleRateHz(), fallback.sampleRateHz());
        assertEquals(opus.channelCount(), fallback.channelCount());
        assertEquals(opus.bitrateBps(), fallback.bitrateBps());
        assertNotEquals("the two paths must genuinely differ", opus.outputFormat(),
                fallback.outputFormat());
        assertNotEquals("the two paths must genuinely differ", opus.audioEncoder(),
                fallback.audioEncoder());
        assertEquals(RecordingCodec.OPUS_OGG, RecordingCodec.from(opus));
        assertEquals(RecordingCodec.AAC_LC_MPEG4, RecordingCodec.from(fallback));
    }
}
