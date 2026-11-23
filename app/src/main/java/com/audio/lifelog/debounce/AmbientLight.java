package com.audio.lifelog.debounce;

/** An ambient-light observation in lux, used by the face-up desk guard. */
public final class AmbientLight implements DomainEvent {
    private final double lux;

    private AmbientLight(double lux) {
        this.lux = lux;
    }

    public static AmbientLight sample(double lux) {
        return new AmbientLight(lux);
    }

    public double lux() {
        return lux;
    }
}
