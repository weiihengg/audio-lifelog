package com.audio.lifelog.sensorfusion;

/**
 * One fused sensor tick: gravity Z, proximity distance, accelerometer magnitude and the clock
 * time of the sample. Magnitude is {@code sqrt(x^2 + y^2 + z^2)} in m/s^2; proximity is distance
 * in centimetres, where {@code 0.0} is the NEAR/contact reading reported by the sensor.
 */
public final class SensorReading {

    private final double timestampSeconds;
    private final double gravityZ;
    private final double proximityCm;
    private final double accelerationMagnitude;

    private SensorReading(double timestampSeconds, double gravityZ, double proximityCm,
            double accelerationMagnitude) {
        this.timestampSeconds = timestampSeconds;
        this.gravityZ = gravityZ;
        this.proximityCm = proximityCm;
        this.accelerationMagnitude = accelerationMagnitude;
    }

    public static SensorReading at(double timestampSeconds, double gravityZ, double proximityCm,
            double accelerationMagnitude) {
        return new SensorReading(timestampSeconds, gravityZ, proximityCm, accelerationMagnitude);
    }

    public double timestampSeconds() {
        return timestampSeconds;
    }

    public double gravityZ() {
        return gravityZ;
    }

    public double proximityCm() {
        return proximityCm;
    }

    public double accelerationMagnitude() {
        return accelerationMagnitude;
    }

    @Override
    public String toString() {
        return "SensorReading{t=" + timestampSeconds + ", gZ=" + gravityZ + ", prox=" + proximityCm
                + ", |a|=" + accelerationMagnitude + '}';
    }
}
