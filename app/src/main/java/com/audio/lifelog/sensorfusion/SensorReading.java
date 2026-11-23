package com.audio.lifelog.sensorfusion;

/**
 * One fused sensor tick: gravity Z, proximity distance, accelerometer magnitude and lateral
 * acceleration (sqrt(x^2 + y^2)), ambient light in lux, and the clock time of the sample.
 * Magnitude is sqrt(x^2 + y^2 + z^2) in m/s^2; proximity is distance in centimetres, where
 * {@code 0.0} is the NEAR/contact reading reported by the sensor. The four-argument factory keeps
 * the v0.0.1 face-down shape: no lateral or light source means zero for both, which cannot satisfy
 * a face-up guard but is ignored by face-down mode.
 */
public final class SensorReading {

    private final double timestampSeconds;
    private final double gravityZ;
    private final double proximityCm;
    private final double accelerationMagnitude;
    private final double lateralAcceleration;
    private final double ambientLux;

    private SensorReading(double timestampSeconds, double gravityZ, double proximityCm,
            double accelerationMagnitude, double lateralAcceleration, double ambientLux) {
        this.timestampSeconds = timestampSeconds;
        this.gravityZ = gravityZ;
        this.proximityCm = proximityCm;
        this.accelerationMagnitude = accelerationMagnitude;
        this.lateralAcceleration = lateralAcceleration;
        this.ambientLux = ambientLux;
    }

    public static SensorReading at(double timestampSeconds, double gravityZ, double proximityCm,
            double accelerationMagnitude) {
        return at(timestampSeconds, gravityZ, proximityCm, accelerationMagnitude, 0.0, 0.0);
    }

    public static SensorReading at(double timestampSeconds, double gravityZ, double proximityCm,
            double accelerationMagnitude, double lateralAcceleration, double ambientLux) {
        return new SensorReading(timestampSeconds, gravityZ, proximityCm, accelerationMagnitude,
                lateralAcceleration, ambientLux);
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

    public double lateralAcceleration() {
        return lateralAcceleration;
    }

    public double ambientLux() {
        return ambientLux;
    }

    @Override
    public String toString() {
        return "SensorReading{t=" + timestampSeconds + ", gZ=" + gravityZ + ", prox=" + proximityCm
                + ", |a|=" + accelerationMagnitude + ", lateral=" + lateralAcceleration
                + ", lux=" + ambientLux + '}';
    }
}
