package com.audio.lifelog.debounce;

/**
 * Gravity-derived orientation. {@link #FACE_DOWN} means the screen normal points at the desk;
 * {@link #LIFTED} is the phone-picked-up signal that must pause audio immediately.
 */
public enum OrientationEvent implements DomainEvent {
    FACE_DOWN,
    LIFTED
}
