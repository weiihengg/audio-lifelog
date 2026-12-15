package com.audio.lifelog.audiocapture;

import java.util.Objects;

/**
 * The three optional context tags carried alongside a finalized part: connected network name,
 * orientation mode used for the trigger, and battery impact. An empty field means "not captured" —
 * this value object never guesses a network, a posture or a battery figure.
 */
public final class SessionContext {
    private static final SessionContext MISSING = new SessionContext("", "", "");

    private final String networkName;
    private final String orientationMode;
    private final String batteryImpact;

    private SessionContext(String networkName, String orientationMode, String batteryImpact) {
        this.networkName = networkName;
        this.orientationMode = orientationMode;
        this.batteryImpact = batteryImpact;
    }

    public static SessionContext missing() {
        return MISSING;
    }

    /** Null and blank inputs are normalised to the honest "not captured" empty value. */
    public static SessionContext of(String networkName, String orientationMode,
            String batteryImpact) {
        return new SessionContext(clean(networkName), clean(orientationMode), clean(batteryImpact));
    }

    public String networkName() {
        return networkName;
    }

    public String orientationMode() {
        return orientationMode;
    }

    public String batteryImpact() {
        return batteryImpact;
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? "" : value;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof SessionContext)) {
            return false;
        }
        SessionContext that = (SessionContext) other;
        return networkName.equals(that.networkName)
                && orientationMode.equals(that.orientationMode)
                && batteryImpact.equals(that.batteryImpact);
    }

    @Override
    public int hashCode() {
        return Objects.hash(networkName, orientationMode, batteryImpact);
    }
}
