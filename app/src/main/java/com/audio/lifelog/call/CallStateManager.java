package com.audio.lifelog.call;

import com.audio.lifelog.debounce.AudioFocusEvent;
import com.audio.lifelog.events.EventClock;
import com.audio.lifelog.events.Interruption;
import com.audio.lifelog.focus.FocusDecisionSink;
import com.audio.lifelog.focus.FocusOutcome;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

/**
 * The production call manager. It owns no timer, state machine, recorder or file: it reads two
 * injected time seams, translates a call state into the SAME {@link AudioFocusEvent} input the
 * focus path uses, hands it to the one {@link FocusDecisionSink}, and appends one call entry (input
 * plus outcome) through the single event-store owner.
 *
 * <p><strong>Two time seams, deliberately separate:</strong> {@code eventClock} stamps the UTC
 * event record; {@code domainSeconds} is the SAME elapsed-realtime base as the runtime's
 * {@code TimerTick}s. Deriving debounce seconds from wall-clock epoch time would jump the domain
 * clock and corrupt expiry and session metadata (Critique 05 C5).
 *
 * <p><strong>Input de-duplication:</strong> a telephony stack may report RINGING then OFFHOOK for
 * one call, and may repeat a state callback. Only a start-to-end transition is forwarded, so one
 * call produces one start entry, one end entry and at most one pause, resume or finalization. The
 * underlying machine is idempotent as well; this flag only stops duplicate diagnostics.
 */
public final class CallStateManager {
    private static final Map<CallState, AudioFocusEvent> INPUTS =
            new EnumMap<>(CallState.class);
    private static final Map<CallState, Interruption> ENTRIES =
            new EnumMap<>(CallState.class);

    static {
        INPUTS.put(CallState.RINGING, AudioFocusEvent.LOSS_TRANSIENT);
        INPUTS.put(CallState.OFFHOOK, AudioFocusEvent.LOSS_TRANSIENT);
        INPUTS.put(CallState.IDLE, AudioFocusEvent.GAIN);
        ENTRIES.put(CallState.RINGING, Interruption.CALL_STARTED);
        ENTRIES.put(CallState.OFFHOOK, Interruption.CALL_STARTED);
        ENTRIES.put(CallState.IDLE, Interruption.CALL_ENDED);
    }

    private final EventClock eventClock;
    private final LongSupplier domainSeconds;
    private final BiConsumer<Interruption, String> callRecorder;
    private final FocusDecisionSink decisions;
    private boolean callActive;

    public CallStateManager(EventClock eventClock, LongSupplier domainSeconds,
            BiConsumer<Interruption, String> callRecorder, FocusDecisionSink decisions) {
        this.eventClock = Objects.requireNonNull(eventClock, "eventClock");
        this.domainSeconds = Objects.requireNonNull(domainSeconds, "domainSeconds");
        this.callRecorder = Objects.requireNonNull(callRecorder, "callRecorder");
        this.decisions = Objects.requireNonNull(decisions, "decisions");
    }

    /** Applies one call state and records its input and outcome in one immutable entry. */
    public synchronized FocusOutcome handle(CallState state) {
        Objects.requireNonNull(state, "state");
        if (state == CallState.IDLE) {
            if (!callActive) {
                return FocusOutcome.NONE;
            }
            callActive = false;
        } else {
            if (callActive) {
                return FocusOutcome.NONE;
            }
            callActive = true;
        }
        long nowMillis = eventClock.nowUtcMillis();
        FocusOutcome outcome = decisions.dispatchFocus(INPUTS.get(state),
                domainSeconds.getAsLong());
        callRecorder.accept(ENTRIES.get(state),
                state.name() + " at " + nowMillis + " -> " + outcome);
        return outcome;
    }

    /**
     * Forgets an in-flight call when the platform observer is detached on disarm or teardown, so a
     * later re-arm during the same call can observe its next state change afresh.
     */
    public synchronized void reset() {
        callActive = false;
    }
}
