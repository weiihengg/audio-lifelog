package com.audio.lifelog.call;

/**
 * The three platform call states the lifecycle understands. {@link AndroidCallStateListener} maps
 * telephony constants onto these values before they cross the public seam; like a focus change, a
 * call state carries no timer and reuses the engine's existing decisions.
 */
public enum CallState {
    /** No active call. */
    IDLE,
    /** Incoming call alerting. */
    RINGING,
    /** Call in progress (incoming answered or outgoing). */
    OFFHOOK
}
