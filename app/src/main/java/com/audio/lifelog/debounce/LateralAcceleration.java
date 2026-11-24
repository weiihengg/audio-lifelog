package com.audio.lifelog.debounce;

/** Lateral acceleration sqrt(x^2 + y^2) in m/s^2, used by the face-up desk guard. */
public final class LateralAcceleration implements DomainEvent {
    private final double magnitude;

    private LateralAcceleration(double magnitude) {
        this.magnitude = magnitude;
    }

    public static LateralAcceleration sample(double magnitude) {
        return new LateralAcceleration(magnitude);
    }

    public double magnitude() {
        return magnitude;
    }
}
