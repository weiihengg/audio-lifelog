package com.audio.lifelog.audiocapture;

/**
 * Capability seam for the optional hardware Opus encoder. The production adapter answers from
 * the platform codec list; tests answer with a fake, so codec selection never needs a device.
 * Named for what is actually queried: Android exposes no public Ogg-muxing capability query, so
 * Ogg support is inferred from the presence of an Opus encoder and is not a confirmed fact.
 */
public interface EncoderCapability {
    /**
     * True when the platform exposes an Opus encoder that MediaRecorder might select. Ogg muxing
     * is inferred, not verified; device confirmation is required before AUD-001-07 wires capture.
     */
    boolean hasOpusEncoder();
}
