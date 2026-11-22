package com.audio.lifelog.audiocapture;

/**
 * Capability seam for the optional hardware Opus encoder. The production adapter answers from
 * the platform codec list; tests answer with a fake, so codec selection never needs a device.
 */
public interface EncoderCapability {
    /** True only when the OEM exposes an Ogg/Opus encoder that MediaRecorder can select. */
    boolean supportsOggOpus();
}
