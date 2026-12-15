package com.audio.lifelog.debounce;

/**
 * Audio-focus input to the pure debounce engine. These are the three focus states the lifecycle
 * understands; platform focus constants are mapped to them before they cross this boundary.
 * Like a lift or a transit report, a focus event never carries its own timer: it reuses the
 * engine's existing pause, resume and finalize decisions.
 */
public enum AudioFocusEvent implements DomainEvent {
    GAIN,
    LOSS_TRANSIENT,
    LOSS
}
