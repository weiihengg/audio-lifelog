package com.audio.lifelog.debounce;

/** A clock event carrying the current time in whole seconds from the host's clock. */
public final class TimerTick implements DomainEvent {
    private final long seconds;

    private TimerTick(long seconds) {
        this.seconds = seconds;
    }

    public static TimerTick at(long seconds) {
        return new TimerTick(seconds);
    }

    public long seconds() {
        return seconds;
    }
}
