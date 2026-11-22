package com.audio.lifelog.audiocapture;

/**
 * Single decision point for the audio engine. Speech capture settings are identical on both
 * paths; only the container/codec changes when the OEM has no Ogg/Opus encoder.
 */
public final class RecorderConfigurationPolicy {
    // Mirrors MediaRecorder.OutputFormat.OGG / MPEG_4.
    private static final int OUTPUT_FORMAT_OGG = 11;
    private static final int OUTPUT_FORMAT_MPEG_4 = 2;

    private static final int SAMPLE_RATE_HZ = 16_000;
    private static final int CHANNEL_COUNT = 1;
    private static final int BITRATE_BPS = 32_000;

    private RecorderConfigurationPolicy() {
    }

    public static RecorderConfiguration configure(EncoderCapability capability) {
        boolean opus = capability != null && capability.supportsOggOpus();
        return new RecorderConfiguration(
                RecorderConfiguration.AUDIO_SOURCE_VOICE_RECOGNITION,
                opus ? OUTPUT_FORMAT_OGG : OUTPUT_FORMAT_MPEG_4,
                opus ? RecorderConfiguration.AUDIO_ENCODER_OPUS
                        : RecorderConfiguration.AUDIO_ENCODER_AAC,
                SAMPLE_RATE_HZ, CHANNEL_COUNT, BITRATE_BPS);
    }
}
