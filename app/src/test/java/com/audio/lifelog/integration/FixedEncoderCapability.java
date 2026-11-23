package com.audio.lifelog.integration;

import com.audio.lifelog.audiocapture.EncoderCapability;

/** Fixed codec capability for the harness; no Android codec list involved. */
final class FixedEncoderCapability implements EncoderCapability {
    private final boolean opus;

    FixedEncoderCapability(boolean opus) {
        this.opus = opus;
    }

    @Override
    public boolean hasOpusEncoder() {
        return opus;
    }
}
