package com.audio.lifelog.focus;

import com.audio.lifelog.debounce.AudioFocusEvent;
import com.audio.lifelog.events.EventClock;
import com.audio.lifelog.events.Interruption;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

/**
 * The production focus manager. It owns no timer, no state machine and no file: it reads two
 * injected time sources, hands the focus change to the runtime's existing debounce decisions, and
 * appends one interruption entry (input plus outcome) through the single event-store owner.
 *
 * <p><strong>Two time seams, deliberately separate:</strong> {@code eventClock} stamps the UTC
 * event record; {@code domainSeconds} is the SAME base as the runtime's {@code TimerTick}s (the
 * service supplies elapsed-realtime seconds since service start). Using wall-clock epoch seconds
 * for the domain would jump the debounce clock by ~1.7e9 seconds and corrupt session metadata.
 *
 * <p><strong>Seam:</strong> tests submit public {@link AudioFocusEvent} values here with both
 * clocks controlled; {@link AndroidAudioFocusListener} is the thin platform adapter that maps
 * real focus constants onto this same entry point. Both use the same runtime, so no second
 * pause/resume/finalize implementation can appear.
 */
public final class AudioFocusManager {
    private static final Map<AudioFocusEvent, Interruption> INTERRUPTIONS =
            new EnumMap<>(AudioFocusEvent.class);

    static {
        INTERRUPTIONS.put(AudioFocusEvent.GAIN, Interruption.FOCUS_GAIN);
        INTERRUPTIONS.put(AudioFocusEvent.LOSS_TRANSIENT, Interruption.FOCUS_LOSS_TRANSIENT);
        INTERRUPTIONS.put(AudioFocusEvent.LOSS, Interruption.FOCUS_LOSS);
    }

    private final EventClock eventClock;
    private final LongSupplier domainSeconds;
    private final BiConsumer<Interruption, String> interruptionRecorder;
    private final FocusDecisionSink decisions;

    public AudioFocusManager(EventClock eventClock, LongSupplier domainSeconds,
            BiConsumer<Interruption, String> interruptionRecorder, FocusDecisionSink decisions) {
        this.eventClock = Objects.requireNonNull(eventClock, "eventClock");
        this.domainSeconds = Objects.requireNonNull(domainSeconds, "domainSeconds");
        this.interruptionRecorder = Objects.requireNonNull(interruptionRecorder,
                "interruptionRecorder");
        this.decisions = Objects.requireNonNull(decisions, "decisions");
    }

    /** Applies one focus change and records its input and outcome in one immutable entry. */
    public FocusOutcome handle(AudioFocusEvent event) {
        Objects.requireNonNull(event, "event");
        long nowMillis = eventClock.nowUtcMillis();
        FocusOutcome outcome = decisions.dispatchFocus(event, domainSeconds.getAsLong());
        interruptionRecorder.accept(INTERRUPTIONS.get(event),
                event.name() + " at " + nowMillis + " -> " + outcome);
        return outcome;
    }
}
