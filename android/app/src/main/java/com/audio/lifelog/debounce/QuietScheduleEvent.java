package com.audio.lifelog.debounce;

/** Domain event indicating whether a user-configured Quiet Schedule window is currently active. */
public enum QuietScheduleEvent implements DomainEvent {
    ACTIVE,
    INACTIVE
}
