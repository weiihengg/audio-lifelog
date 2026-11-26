package com.audio.lifelog.audiocapture;

/** Test double for the platform half of record-time context capture; no Android dependency. */
public final class FakeContextTagSource implements ContextTagSource {
    public static final String PERMISSION_SENTINEL = "Not available (permission not granted)";
    public static final String BATTERY_SENTINEL = "Not available (battery state unavailable)";

    /** The honest pair used by JVM wiring tests that do not assert context tags. */
    public static FakeContextTagSource unavailable() {
        return new FakeContextTagSource(PERMISSION_SENTINEL, BATTERY_SENTINEL);
    }

    private final String networkName;
    private final String batteryImpact;

    public FakeContextTagSource(String networkName, String batteryImpact) {
        this.networkName = networkName;
        this.batteryImpact = batteryImpact;
    }

    @Override
    public String networkName() {
        return networkName;
    }

    @Override
    public String batteryImpact() {
        return batteryImpact;
    }
}
