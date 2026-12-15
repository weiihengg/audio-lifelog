package com.audio.lifelog.focus;

/** The observable result of one focus event, for the event record. It is not a domain effect. */
public enum FocusOutcome {
    /** The engine emitted PAUSE for a session that was recording. */
    PAUSED,
    /** The engine emitted RESUME for the same suspended session and part. */
    RESUMED,
    /** The debounce window expired: the session was stopped and committed. */
    FINALIZED,
    /** No session was affected (idle, already suspended, or no matching focus change). */
    NONE
}
