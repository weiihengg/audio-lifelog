package com.audio.lifelog.debounce;

import com.audio.lifelog.calibration.CalibrationThresholds;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Pure domain engine for the desk-trigger debounce. The pause/finalize window is injected at
 * construction (30 s by default); it has no Android dependencies,
 * no clock of its own and no file I/O: time arrives in {@link TimerTick} events and every
 * recorder/haptic/metadata decision leaves as an observable {@link Transition}. Arming
 * ({@link ArmEvent}) and disarming ({@link DisarmEvent}) are domain decisions too: callers inject
 * the events, never a parallel "is armed" flag of their own.
 */
public final class DebounceStateMachine {

    /** A replacement must arrive strictly before this many seconds of suspension. */
    static final long DEBOUNCE_SECONDS = 30;

    private final long debounceSeconds;
    private State state = State.DISARMED;
    private long nowSeconds;
    private String currentSessionId;
    private long sessionStartSecond;
    private long segmentStartSecond;
    private long recordedSeconds;
    private int pauseCount;
    private long suspendedAtSecond;
    private boolean faceDown;
    private boolean covered;
    private boolean still;
    private int sessionCounter;

    /** The v0.0.1 behaviour: a 30-second window unless the user has chosen another. */
    public DebounceStateMachine() {
        this(DEBOUNCE_SECONDS);
    }

    /**
     * @param debounceSeconds the user-selected pause/finalize window (15, 30 or 60 s); the
     *                        settings repository is the only persistent owner of this value
     */
    public DebounceStateMachine(long debounceSeconds) {
        if (debounceSeconds <= 0) {
            throw new IllegalArgumentException("debounce window must be positive: " + debounceSeconds);
        }
        this.debounceSeconds = debounceSeconds;
    }

    public State state() {
        return state;
    }

    /** Null unless a capture session is currently open (recording or suspended). */
    public String currentSessionId() {
        return currentSessionId;
    }

    /** The single public input boundary. */
    public Transition onEvent(DomainEvent event) {
        Objects.requireNonNull(event, "event");
        Recording recording = new Recording(state);

        if (event instanceof ArmEvent) {
            if (state == State.DISARMED) {
                recording.enter(State.IDLE);
            }
        } else if (event instanceof DisarmEvent) {
            // Disarming is defined here, once, for every caller (Activity, tile, service):
            // finalize an open session through the same path as the timeout, then go dormant.
            if (state != State.DISARMED) {
                if (currentSessionId != null) {
                    finalizeSession(recording, State.DISARMED);
                } else {
                    recording.enter(State.DISARMED);
                    clearSession();
                }
            }
        } else if (event instanceof TimerTick) {
            nowSeconds = Math.max(nowSeconds, ((TimerTick) event).seconds());
            if (state == State.SUSPENDED && nowSeconds - suspendedAtSecond >= debounceSeconds) {
                finalizeSession(recording, State.IDLE);
            }
        } else if (event instanceof OrientationEvent) {
            OrientationEvent orientation = (OrientationEvent) event;
            faceDown = orientation == OrientationEvent.FACE_DOWN;
            // Losing face-down (or proximity) is the lift signal; losing stillness alone is not.
            onPostureSignal(faceDown, true, recording);
        } else if (event instanceof ProximityEvent) {
            ProximityEvent proximity = (ProximityEvent) event;
            covered = proximity == ProximityEvent.COVERED;
            onPostureSignal(covered, true, recording);
        } else if (event instanceof MotionVariance) {
            MotionVariance sample = (MotionVariance) event;
            // Thresholds come from the single owner; see CalibrationThresholds.
            still = sample.variance() < CalibrationThresholds.STILLNESS_VARIANCE_LIMIT
                    && sample.windowSeconds()
                            >= CalibrationThresholds.STILLNESS_WINDOW_SECONDS;
            onPostureSignal(still, false, recording);
        }

        return recording.finish(state);
    }

    private void onPostureSignal(boolean placementConfirmed, boolean absenceIsLift,
            Recording recording) {
        if (placementConfirmed) {
            evaluateTrigger(recording);
        } else if (absenceIsLift && state == State.RECORDING) {
            suspendRecording(recording);
        }
    }

    /** A fresh placement (IDLE) and a replacement (SUSPENDED) share the three-way trigger. */
    private void evaluateTrigger(Recording recording) {
        if ((state != State.IDLE && state != State.SUSPENDED)
                || !faceDown || !covered || !still) {
            return;
        }
        if (state == State.SUSPENDED) {
            resumeRecording(recording);
        } else {
            startRecording(recording);
        }
    }

    private void suspendRecording(Recording recording) {
        recordedSeconds += nowSeconds - segmentStartSecond;
        pauseCount++;
        suspendedAtSecond = nowSeconds;
        // A lifted phone is neither covered nor still on a desk: require a fresh three-way
        // trigger before resuming, so a stale flag cannot resume the session by itself.
        clearTrigger();
        recording.enter(State.SUSPENDED);
        recording.emit(new Effect.RecorderCommandEmitted(RecorderCommand.PAUSE, currentSessionId));
    }

    private void resumeRecording(Recording recording) {
        segmentStartSecond = nowSeconds;
        recording.enter(State.RECORDING);
        recording.emit(new Effect.RecorderCommandEmitted(RecorderCommand.RESUME, currentSessionId));
        recording.emit(new Effect.HapticCueEmitted(HapticCue.SINGLE_PULSE));
    }

    /** Finalizes the open session, then continues to {@code afterFinalize} (IDLE or DISARMED). */
    private void finalizeSession(Recording recording, State afterFinalize) {
        // A capture interrupted while still face-down has not banked its open segment yet; a
        // suspended one banked that segment on lift. Count the open segment exactly once.
        if (state == State.RECORDING) {
            recordedSeconds += nowSeconds - segmentStartSecond;
        }
        SessionMetadata metadata = new SessionMetadata(currentSessionId, sessionStartSecond,
                nowSeconds, pauseCount, recordedSeconds);
        recording.enter(State.FINALIZED);
        recording.emit(new Effect.RecorderCommandEmitted(RecorderCommand.STOP, currentSessionId));
        recording.emit(new Effect.HapticCueEmitted(HapticCue.LONG_BUZZ));
        recording.emit(new Effect.MetadataWritten(metadata));
        recording.enter(afterFinalize);
        clearSession();
    }

    private void startRecording(Recording recording) {
        currentSessionId = "ses-" + (++sessionCounter);
        sessionStartSecond = nowSeconds;
        segmentStartSecond = nowSeconds;
        recordedSeconds = 0;
        pauseCount = 0;
        recording.enter(State.RECORDING);
        recording.emit(new Effect.RecorderCommandEmitted(RecorderCommand.START, currentSessionId));
        recording.emit(new Effect.HapticCueEmitted(HapticCue.DOUBLE_PULSE));
    }

    private void clearTrigger() {
        faceDown = false;
        covered = false;
        still = false;
    }

    private void clearSession() {
        currentSessionId = null;
        clearTrigger();
        pauseCount = 0;
        recordedSeconds = 0;
    }

    /** Accumulates states entered and effects emitted while handling one event. */
    private final class Recording {
        private final State from;
        private final List<State> visited = new ArrayList<>();
        private final List<Effect> effects = new ArrayList<>();

        Recording(State from) {
            this.from = from;
        }

        void enter(State next) {
            state = next;
            visited.add(next);
        }

        void emit(Effect effect) {
            effects.add(effect);
        }

        Transition finish(State currentState) {
            return new Transition(from, currentState, visited, effects);
        }
    }
}
