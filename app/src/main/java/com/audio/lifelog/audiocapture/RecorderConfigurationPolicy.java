package com.audio.lifelog.audiocapture;

/**
 * Single decision point for the audio engine. Speech capture settings are identical on both
 * paths; only the container/codec changes when no Opus encoder is discoverable. The name
 * "Opus encoder" is deliberate: Android exposes no public Ogg-muxing query, so Ogg support is
 * inferred from encoder presence and must be confirmed on a device before wiring (AUD-001-07).
 */
public final class RecorderConfigurationPolicy {
    private static final int SAMPLE_RATE_HZ = 16_000;
    private static final int CHANNEL_COUNT = 1;
    private static final int BITRATE_BPS = 32_000;

    private RecorderConfigurationPolicy() {
    }

    public static RecorderConfiguration configure(EncoderCapability capability) {
        boolean opus = capability != null && capability.hasOpusEncoder();
        return new RecorderConfiguration(
                RecorderConfiguration.AUDIO_SOURCE_VOICE_RECOGNITION,
                opus ? RecorderConfiguration.OUTPUT_FORMAT_OGG
                        : RecorderConfiguration.OUTPUT_FORMAT_MPEG_4,
                opus ? RecorderConfiguration.AUDIO_ENCODER_OPUS
                        : RecorderConfiguration.AUDIO_ENCODER_AAC,
                SAMPLE_RATE_HZ, CHANNEL_COUNT, BITRATE_BPS);
    }
}
