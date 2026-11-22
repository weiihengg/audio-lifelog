package com.audio.lifelog.debounce;

/**
 * Canonical lifecycle for the desk trigger. ARMED is the arming transition
 * (DISARMED -> IDLE), not a state; FINALIZED is traversed on the way back to IDLE
 * when the 30-second debounce window expires.
 */
public enum State {
    DISARMED,
    IDLE,
    RECORDING,
    SUSPENDED,
    FINALIZED
}
