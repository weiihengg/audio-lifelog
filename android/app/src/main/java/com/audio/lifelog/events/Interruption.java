package com.audio.lifelog.events;

/** An audio-focus or telephony interruption that affects capture. */
public enum Interruption {
    FOCUS_GAIN,
    FOCUS_LOSS_TRANSIENT,
    FOCUS_LOSS,
    CALL_STARTED,
    CALL_ENDED
}
