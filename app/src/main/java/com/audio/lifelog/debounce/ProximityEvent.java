package com.audio.lifelog.debounce;

/** Proximity state: {@link #COVERED} means the screen rests against an opaque surface. */
public enum ProximityEvent implements DomainEvent {
    COVERED,
    EXPOSED
}
