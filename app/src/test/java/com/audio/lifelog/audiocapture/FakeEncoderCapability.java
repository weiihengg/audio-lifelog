package com.audio.lifelog.audiocapture;

/** Test double for OEM encoder availability; no Android runtime or hardware involved. */
final class FakeEncoderCapability implements EncoderCapability {
    private final boolean opusAvailable;

    FakeEncoderCapability(boolean opusAvailable) {
        this.opusAvailable = opusAvailable;
    }

    @Override
    public boolean supportsOggOpus() {
        return opusAvailable;
    }
}
