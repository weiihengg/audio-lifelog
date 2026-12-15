package com.audio.lifelog.integration;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.settings.DeskTriggerMode;

import java.util.Objects;

/**
 * Immutable live status snapshot published by the foreground service for the Main Control Hub
 * and diagnostic surfaces.
 */
public final class LifelogStatusSnapshot {
    private final State state;
    private final DeskTriggerMode deskMode;
    private final boolean wifiFilterEnabled;
    private final boolean wifiAllowed;
    private final boolean transitInhibitEnabled;
    private final boolean inTransit;
    private final String postureLabel;
    private final boolean postureReady;
    private final boolean stillnessReady;
    private final double stillnessSeconds;
    private final double stillnessRequiredSeconds;

    public LifelogStatusSnapshot(
            State state,
            DeskTriggerMode deskMode,
            boolean wifiFilterEnabled,
            boolean wifiAllowed,
            boolean transitInhibitEnabled,
            boolean inTransit,
            String postureLabel,
            boolean postureReady,
            boolean stillnessReady,
            double stillnessSeconds,
            double stillnessRequiredSeconds) {
        this.state = Objects.requireNonNull(state, "state");
        this.deskMode = Objects.requireNonNull(deskMode, "deskMode");
        this.wifiFilterEnabled = wifiFilterEnabled;
        this.wifiAllowed = wifiAllowed;
        this.transitInhibitEnabled = transitInhibitEnabled;
        this.inTransit = inTransit;
        this.postureLabel = Objects.requireNonNull(postureLabel, "postureLabel");
        this.postureReady = postureReady;
        this.stillnessReady = stillnessReady;
        this.stillnessSeconds = stillnessSeconds;
        this.stillnessRequiredSeconds = stillnessRequiredSeconds;
    }

    public static LifelogStatusSnapshot disarmed(DeskTriggerMode deskMode) {
        return new LifelogStatusSnapshot(
                State.DISARMED,
                deskMode,
                false, true,
                false, false,
                "Inactive", false,
                false, 0.0, 3.0);
    }

    public State state() {
        return state;
    }

    public DeskTriggerMode deskMode() {
        return deskMode;
    }

    public boolean wifiFilterEnabled() {
        return wifiFilterEnabled;
    }

    public boolean wifiAllowed() {
        return wifiAllowed;
    }

    public boolean transitInhibitEnabled() {
        return transitInhibitEnabled;
    }

    public boolean inTransit() {
        return inTransit;
    }

    public String postureLabel() {
        return postureLabel;
    }

    public boolean postureReady() {
        return postureReady;
    }

    public boolean stillnessReady() {
        return stillnessReady;
    }

    public double stillnessSeconds() {
        return stillnessSeconds;
    }

    public double stillnessRequiredSeconds() {
        return stillnessRequiredSeconds;
    }
}
