package com.audio.lifelog.debounce;

/**
 * Gravity-derived orientation. {@link #FACE_DOWN} means the screen normal points at the desk;
 * {@link #FACE_UP} means the screen faces up on a desk; {@link #LIFTED} is the phone-picked-up
 * signal that must pause audio immediately. Which orientation arms the trigger is decided by the
 * desk-trigger mode injected into the state machine, not by this event.
 */
public enum OrientationEvent implements DomainEvent {
    FACE_DOWN,
    FACE_UP,
    LIFTED
}
