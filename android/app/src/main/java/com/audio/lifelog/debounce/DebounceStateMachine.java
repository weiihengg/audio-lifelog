package com.audio.lifelog.debounce;

import com.audio.lifelog.calibration.CalibrationThresholds;
import com.audio.lifelog.events.GuardReason;
import com.audio.lifelog.integration.LifelogStatusSnapshot;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.settings.Settings;

import java.util.ArrayList;
import java.util.Collections;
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
    // Face-up desk rules (Build_v0.0.2 §3). Face-down limits stay with their single owner,
    // CalibrationThresholds; these are the new face-up-only values.
    static final double FACE_UP_LATERAL_LIMIT = 3.5;
    static final double FACE_UP_LIGHT_MIN_LUX = 10.0;
    static final double FACE_UP_VARIANCE_LIMIT = 0.03;
    static final long FACE_UP_STILLNESS_WINDOW_SECONDS = 4;

    private final long debounceSeconds;
    private final long liftGraceSeconds;
    private final DeskTriggerMode mode;
    private final boolean transitInhibitEnabled;
    private State state = State.DISARMED;
    private long nowSeconds;
    private String currentSessionId;
    private long sessionStartSecond;
    private long segmentStartSecond;
    private long recordedSeconds;
    private int pauseCount;
    private long suspendedAtSecond;
    private boolean inLiftGrace;
    private long liftGraceStartedAtSecond;
    /** True only while the open suspension was caused by audio focus, not a lift/transit guard. */
    private boolean focusSuspended;
    private boolean faceDown;
    private boolean faceUp;
    private boolean covered;
    private boolean still;
    private boolean lightAdequate;
    private boolean lateralWithinLimit;
    /**
     * Last injected activity classification. It blocks placement only while a session can be
     * started or resumed; finalization clears it with the session so a source that reports only
     * on change and goes quiet after a trip cannot latch the guard on forever.
     */
    private boolean inTransit;
    /**
     * The optional Wi-Fi guard is inert at its default. The whitelist and its on/off choice come
     * from the one settings record; this machine never restates or persists either one.
     */
    private boolean wifiFilterEnabled;
    private List<String> allowedSsids = Collections.emptyList();
    /**
     * Latched from the last observed network. Unlike an activity classification this is a steady
     * condition, so finalization deliberately does not clear it: a still-whitelisted network must
     * not silently stop allowing desk capture after a session boundary. A new network event
     * replaces the latch, and enabling/changing the filter requires a fresh confirmation.
     */
    private boolean networkAllowed;
    private boolean quietScheduleActive;
    private int sessionCounter;

    /**
     * The production constructor: the whole canonical settings record supplies every policy this
     * machine enforces, so no preference is read from a second defaults-bearing class.
     */
    public DebounceStateMachine(Settings settings) {
        this(settings.debounceSeconds(), settings.deskTriggerMode(),
                settings.transitInhibitEnabled(), settings.liftGraceSeconds(),
                settings.wifiFilterEnabled(), settings.allowedSsids());
    }

    /** The v0.0.1 behaviour: face-down only, 30 s window, transit guard off. */
    public DebounceStateMachine() {
        this(DEBOUNCE_SECONDS, DeskTriggerMode.FACE_DOWN_ONLY, false);
    }

    /**
     * @param debounceSeconds the user-selected pause/finalize window (15, 30 or 60 s); the
     *                        settings repository is the only persistent owner of this value
     */
    public DebounceStateMachine(long debounceSeconds) {
        this(debounceSeconds, DeskTriggerMode.FACE_DOWN_ONLY, false);
    }

    /**
     * @param debounceSeconds the window from the one settings record; it governs face-up sessions
     *                        exactly as it governs face-down sessions
     * @param mode the desk-trigger mode from that same settings record; the single owner of the
     *             face-up on/off choice, never duplicated in a second settings copy
     */
    public DebounceStateMachine(long debounceSeconds, DeskTriggerMode mode) {
        this(debounceSeconds, mode, false);
    }

    /**
     * @param debounceSeconds the one settings record's pause/finalize window
     * @param mode the one settings record's desk-trigger mode
     * @param transitInhibitEnabled the one settings record's transit-guard choice. When false,
     *                              activity events are inert; the default constructors pass false
     *                              so every pre-guard caller keeps its exact behaviour.
     */
    public DebounceStateMachine(long debounceSeconds, DeskTriggerMode mode,
            boolean transitInhibitEnabled) {
        this(debounceSeconds, mode, transitInhibitEnabled, 0L, false, Collections.emptyList());
    }

    public DebounceStateMachine(long debounceSeconds, DeskTriggerMode mode,
            boolean transitInhibitEnabled, long liftGraceSeconds) {
        this(debounceSeconds, mode, transitInhibitEnabled, liftGraceSeconds,
                false, Collections.emptyList());
    }

    private DebounceStateMachine(long debounceSeconds, DeskTriggerMode mode,
            boolean transitInhibitEnabled, long liftGraceSeconds, boolean wifiFilterEnabled,
            List<String> allowedSsids) {
        if (debounceSeconds <= 0) {
            throw new IllegalArgumentException("debounce window must be positive: " + debounceSeconds);
        }
        if (liftGraceSeconds < 0) {
            throw new IllegalArgumentException("lift grace must be non-negative: " + liftGraceSeconds);
        }
        this.debounceSeconds = debounceSeconds;
        this.liftGraceSeconds = liftGraceSeconds;
        this.mode = Objects.requireNonNull(mode, "mode");
        this.transitInhibitEnabled = transitInhibitEnabled;
        this.wifiFilterEnabled = wifiFilterEnabled;
        this.allowedSsids = List.copyOf(Objects.requireNonNull(allowedSsids, "allowedSsids"));
    }

    public boolean isInLiftGrace() {
        return inLiftGrace && state == State.RECORDING;
    }

    public long liftGraceRemainingSeconds() {
        if (!isInLiftGrace()) {
            return 0L;
        }
        return Math.max(0L, liftGraceSeconds - (nowSeconds - liftGraceStartedAtSecond));
    }

    public boolean isQuietScheduleActive() {
        return quietScheduleActive;
    }

    public State state() {
        return state;
    }

    /** Builds an immutable status snapshot for live UI & notification observability. */
    public LifelogStatusSnapshot statusSnapshot(double stillnessSeconds,
            double stillnessRequiredSeconds) {
        String postureLabel;
        boolean postureReady;
        if (faceDown && covered) {
            postureLabel = "Face-down";
            postureReady = mode != DeskTriggerMode.FACE_UP_DESK;
        } else if (faceUp && !covered && lightAdequate && lateralWithinLimit) {
            postureLabel = "Face-up";
            postureReady = mode != DeskTriggerMode.FACE_DOWN_ONLY;
        } else if (faceUp && !covered) {
            postureLabel = lightAdequate ? "Face-up" : "Face-up (low light)";
            postureReady = false;
        } else if (faceDown) {
            postureLabel = "Face-down (uncovered)";
            postureReady = false;
        } else {
            postureLabel = "Lifted / Waiting";
            postureReady = false;
        }
        return new LifelogStatusSnapshot(
                state,
                mode,
                wifiFilterEnabled,
                networkAllowed,
                transitInhibitEnabled,
                inTransit,
                postureLabel,
                postureReady,
                still,
                stillnessSeconds,
                stillnessRequiredSeconds);
    }

    /** Null unless a capture session is currently open (recording or suspended). */
    public String currentSessionId() {
        return currentSessionId;
    }

    /** The whitelist this machine is enforcing, from the one settings record. */
    public List<String> allowedSsids() {
        return allowedSsids;
    }

    /**
     * Applies the Wi-Fi half of a changed settings record to a live session. Only the restriction
     * and its list are swapped: the arm-time snapshot still owns the debounce, posture and transit
     * policies, whose in-flight values must not change mid-session. Re-enabling requires a fresh
     * network report before capture is allowed again.
     */
    public void applyWifiFilter(Settings settings) {
        Objects.requireNonNull(settings, "settings");
        this.wifiFilterEnabled = settings.wifiFilterEnabled();
        this.allowedSsids = List.copyOf(settings.allowedSsids());
        this.networkAllowed = false;
    }

    /** The single public input boundary. */
    public Transition onEvent(DomainEvent event) {
        Objects.requireNonNull(event, "event");
        Recording recording = new Recording(state);

        if (event instanceof ArmEvent) {
            if (state == State.DISARMED) {
                recording.enter(State.IDLE);
                recording.detail("Armed (" + modeLabel(mode) + ")");
            }
        } else if (event instanceof DisarmEvent) {
            // Disarming is defined here, once, for every caller (Activity, tile, service):
            // finalize an open session through the same path as the timeout, then go dormant.
            if (state != State.DISARMED) {
                if (currentSessionId != null) {
                    finalizeSession(recording, State.DISARMED);
                } else {
                    recording.enter(State.DISARMED);
                    recording.detail("Disarmed");
                    clearSession();
                }
            }
        } else if (event instanceof TimerTick) {
            nowSeconds = Math.max(nowSeconds, ((TimerTick) event).seconds());
            if (state == State.RECORDING && inLiftGrace
                    && nowSeconds - liftGraceStartedAtSecond >= liftGraceSeconds) {
                inLiftGrace = false;
                suspendRecording(recording, false);
            } else if (state == State.SUSPENDED && nowSeconds - suspendedAtSecond >= debounceSeconds) {
                finalizeSession(recording, State.IDLE);
            }
        } else if (event instanceof OrientationEvent) {
            OrientationEvent orientation = (OrientationEvent) event;
            faceDown = orientation == OrientationEvent.FACE_DOWN;
            faceUp = orientation == OrientationEvent.FACE_UP;
            // Losing the mode's armed orientation (or its proximity state) is the lift signal;
            // losing stillness, light or lateral calm alone is not: a brief shadow or tap is not a
            // lift. Flipping to the other flat orientation is still a lift, in either mode.
            boolean armedOrientation = mode == DeskTriggerMode.FACE_UP_OR_DOWN
                    ? (faceDown || faceUp)
                    : (mode == DeskTriggerMode.FACE_UP_DESK ? faceUp : faceDown);
            onPostureSignal(armedOrientation, true, recording);
        } else if (event instanceof ProximityEvent) {
            ProximityEvent proximity = (ProximityEvent) event;
            covered = proximity == ProximityEvent.COVERED;
            // Face-down rests against a surface; face-up needs an unblocked sensor.
            boolean proximityOk;
            if (mode == DeskTriggerMode.FACE_UP_OR_DOWN) {
                proximityOk = faceDown ? covered : !covered;
            } else {
                proximityOk = mode == DeskTriggerMode.FACE_UP_DESK ? !covered : covered;
            }
            onPostureSignal(proximityOk, true, recording);
        } else if (event instanceof MotionVariance) {
            MotionVariance sample = (MotionVariance) event;
            boolean useFaceUpBounds = mode == DeskTriggerMode.FACE_UP_DESK
                    || (mode == DeskTriggerMode.FACE_UP_OR_DOWN && faceUp);
            double varianceLimit = useFaceUpBounds
                    ? FACE_UP_VARIANCE_LIMIT : CalibrationThresholds.STILLNESS_VARIANCE_LIMIT;
            double windowSeconds = useFaceUpBounds
                    ? FACE_UP_STILLNESS_WINDOW_SECONDS
                    : CalibrationThresholds.STILLNESS_WINDOW_SECONDS;
            still = sample.variance() < varianceLimit && sample.windowSeconds() >= windowSeconds;
            onPostureSignal(still, false, recording);
        } else if (event instanceof AmbientLight) {
            lightAdequate = ((AmbientLight) event).lux() >= FACE_UP_LIGHT_MIN_LUX;
            onPostureSignal(lightAdequate, false, recording);
        } else if (event instanceof LateralAcceleration) {
            lateralWithinLimit = ((LateralAcceleration) event).magnitude() <= FACE_UP_LATERAL_LIMIT;
            onPostureSignal(lateralWithinLimit, false, recording);
        } else if (event instanceof ActivityEvent) {
            if (transitInhibitEnabled) {
                ActivityEvent activity = (ActivityEvent) event;
                boolean nowInTransit = activity.meansInTransit();
                // Transit suspends an active session immediately even when every posture guard
                // still looks flat (bag, cupholder, pocket). A repeated event while already
                // suspended only refreshes the classification; it must not restart the window.
                if (nowInTransit && state == State.RECORDING) {
                    suspendRecording(recording, false, "Transit detected");
                }
                if (nowInTransit && state == State.IDLE) {
                    recording.guardRejection(GuardReason.TRANSIT_DETECTED,
                            "Activity: " + activity.kind().name());
                }
                inTransit = nowInTransit;
            }
            // With the guard off the whole branch is inert: no state change, no effect emitted.
        } else if (event instanceof AudioFocusEvent) {
            // Focus uses exactly the pause/resume/finalize paths a lift uses. The runtime applies
            // the debounce tick first, so a gain arriving after expiry sees an idle machine.
            onAudioFocus((AudioFocusEvent) event, recording);
        } else if (event instanceof NetworkFilterEvent) {
            if (wifiFilterEnabled) {
                NetworkFilterEvent network = (NetworkFilterEvent) event;
                boolean allowed = network.isConnected()
                        && allowedSsids.contains(network.ssid());
                networkAllowed = allowed;
                if (!allowed) {
                    // Losing an allowed network is a safety event, not a posture signal: an idle
                    // app disarms, an active session follows the same PAUSE/finalize window as a
                    // lift. A session already suspended stays suspended until the window expires.
                    if (state == State.RECORDING) {
                        suspendRecording(recording, false, "Wi-Fi network not allowed");
                    } else if (state == State.IDLE) {
                        recording.enter(State.DISARMED);
                        recording.detail("Disarmed (Wi-Fi left whitelist)");
                        recording.guardRejection(GuardReason.WIFI_NOT_ALLOWED,
                                network.isConnected() ? network.ssid() : "disconnected");
                        clearSession();
                    }
                } else {
                    // A phone already resting flat on the desk may start as soon as the
                    // whitelisted network is confirmed; no new posture event is required.
                    evaluateTrigger(recording);
                }
            }
            // With the guard off every network event is inert, including a disconnect.
        } else if (event instanceof QuietScheduleEvent) {
            QuietScheduleEvent scheduleEvent = (QuietScheduleEvent) event;
            boolean active = scheduleEvent == QuietScheduleEvent.ACTIVE;
            quietScheduleActive = active;
            if (active) {
                if (state == State.RECORDING || state == State.SUSPENDED) {
                    finalizeSession(recording, State.IDLE);
                    recording.detail("Finalized: Quiet Schedule active");
                }
            } else {
                evaluateTrigger(recording);
            }
        }

        return recording.finish(state);
    }

    private void onPostureSignal(boolean placementConfirmed, boolean absenceIsLift,
            Recording recording) {
        if (state == State.RECORDING) {
            if (deskPostureHeld()) {
                inLiftGrace = false;
            } else if (absenceIsLift) {
                if (liftGraceSeconds > 0) {
                    if (!inLiftGrace) {
                        inLiftGrace = true;
                        liftGraceStartedAtSecond = nowSeconds;
                        recording.detail("Lift Grace (" + liftGraceSeconds + "s)");
                    }
                } else {
                    suspendRecording(recording, false);
                }
            }
            return;
        }
        if (placementConfirmed) {
            evaluateTrigger(recording);
        }
    }

    private boolean deskPostureHeld() {
        if (mode == DeskTriggerMode.FACE_UP_OR_DOWN) {
            return (faceDown && covered) || (faceUp && !covered);
        }
        if (mode == DeskTriggerMode.FACE_UP_DESK) {
            return faceUp && !covered;
        }
        return faceDown && covered;
    }

    /**
     * Focus loss is a suspension of the same session; focus gain is the replacement that resumes
     * it. Only a focus-caused suspension may be resumed by a gain: a phone lifted off the desk or
     * a trip must still satisfy its own guards before a session can continue.
     */
    private void onAudioFocus(AudioFocusEvent focus, Recording recording) {
        switch (focus) {
            case LOSS_TRANSIENT:
            case LOSS:
                if (state == State.RECORDING) {
                    suspendRecording(recording, true);
                }
                break;
            case GAIN:
                if (state == State.SUSPENDED && focusSuspended) {
                    resumeRecording(recording);
                }
                break;
            default:
                throw new AssertionError(focus);
        }
    }

    /** A fresh placement (IDLE) and a replacement (SUSPENDED) share the mode's trigger guards. */
    private void evaluateTrigger(Recording recording) {
        if ((state != State.IDLE && state != State.SUSPENDED)
                || !placementConfirmed()) {
            return;
        }
        if (state == State.SUSPENDED) {
            resumeRecording(recording);
        } else {
            startRecording(recording);
        }
    }

    /** Face-down and face-up are alternative rule sets, selected by the one settings mode. */
    private boolean placementConfirmed() {
        if (quietScheduleActive) {
            return false;
        }
        // Network is checked before either posture rule set: without a confirmed whitelisted
        // network no posture can open a session while the optional guard is on.
        if (wifiFilterEnabled && !networkAllowed) {
            return false;
        }
        // Transit is checked before either posture rule set: a moving phone resting flat in a
        // bag or cupholder must never satisfy a placement guard while the user enabled the guard.
        if (transitInhibitEnabled && inTransit) {
            return false;
        }
        if (mode == DeskTriggerMode.FACE_UP_OR_DOWN) {
            return (faceDown && covered && still)
                    || (faceUp && lateralWithinLimit && !covered && lightAdequate && still);
        }
        if (mode == DeskTriggerMode.FACE_UP_DESK) {
            return faceUp && lateralWithinLimit && !covered && lightAdequate && still;
        }
        return faceDown && covered && still;
    }

    private void suspendRecording(Recording recording, boolean fromFocus) {
        suspendRecording(recording, fromFocus,
                fromFocus ? "Audio focus / call interruption" : "Phone lifted / posture lost");
    }

    private void suspendRecording(Recording recording, boolean fromFocus, String reason) {
        inLiftGrace = false;
        recordedSeconds += nowSeconds - segmentStartSecond;
        pauseCount++;
        suspendedAtSecond = nowSeconds;
        focusSuspended = fromFocus;
        // A suspension invalidates the posture latch: neither a lift nor a focus loss leaves a
        // fresh three-way trigger, so a stale flag cannot resume the session by itself. A focus
        // gain resumes through the dedicated focusSuspended flag instead of that latch.
        clearTrigger();
        recording.enter(State.SUSPENDED);
        recording.detail("Paused: " + reason);
        recording.emit(new Effect.RecorderCommandEmitted(RecorderCommand.PAUSE, currentSessionId));
        recording.emit(new Effect.HapticCueEmitted(HapticCue.SUSPEND_DETENT));
    }

    private void resumeRecording(Recording recording) {
        boolean wasFocus = focusSuspended;
        focusSuspended = false;
        segmentStartSecond = nowSeconds;
        recording.enter(State.RECORDING);
        recording.detail(wasFocus
                ? "Resumed: Audio focus returned"
                : "Resumed: " + (faceDown ? "Face-down on desk" : "Face-up on desk"));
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
        recording.detail("Finalized " + currentSessionId + " (" + recordedSeconds
                + "s recorded, " + pauseCount + (pauseCount == 1 ? " pause)" : " pauses)"));
        // The session boundary also resets the last activity classification: a source that goes
        // quiet after a trip must not leave the next desk session blocked. A producer that is
        // still in transit re-asserts its classification and re-latches the guard.
        inTransit = false;
        clearSession();
    }

    private void startRecording(Recording recording) {
        currentSessionId = "ses-" + (++sessionCounter);
        sessionStartSecond = nowSeconds;
        segmentStartSecond = nowSeconds;
        recordedSeconds = 0;
        pauseCount = 0;
        recording.enter(State.RECORDING);
        recording.detail("Triggered: " + (faceDown ? "Face-down on desk" : "Face-up on desk"));
        recording.emit(new Effect.RecorderCommandEmitted(RecorderCommand.START, currentSessionId));
        recording.emit(new Effect.HapticCueEmitted(HapticCue.DOUBLE_PULSE));
    }

    private static String modeLabel(DeskTriggerMode mode) {
        switch (mode) {
            case FACE_DOWN_ONLY:
                return "Face-Down Only";
            case FACE_UP_DESK:
                return "Face-Up Desk";
            case FACE_UP_OR_DOWN:
            default:
                return "Face-Up or Face-Down";
        }
    }

    private void clearTrigger() {
        faceDown = false;
        faceUp = false;
        covered = false;
        still = false;
        lightAdequate = false;
        lateralWithinLimit = false;
    }

    private void clearSession() {
        currentSessionId = null;
        clearTrigger();
        inLiftGrace = false;
        focusSuspended = false;
        pauseCount = 0;
        recordedSeconds = 0;
    }

    /** Accumulates states entered and effects emitted while handling one event. */
    private final class Recording {
        private final State from;
        private final List<State> visited = new ArrayList<>();
        private final List<Effect> effects = new ArrayList<>();
        private String detail;
        private GuardReason guardRejection;
        private String guardDetail;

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

        void detail(String value) {
            this.detail = value;
        }

        void guardRejection(GuardReason reason, String details) {
            this.guardRejection = reason;
            this.guardDetail = details;
        }

        Transition finish(State currentState) {
            return new Transition(from, currentState, visited, effects,
                    detail, guardRejection, guardDetail);
        }
    }
}
