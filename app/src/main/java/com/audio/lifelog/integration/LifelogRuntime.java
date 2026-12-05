package com.audio.lifelog.integration;

import com.audio.lifelog.audiocapture.AudioCaptureCoordinator;
import com.audio.lifelog.debounce.AudioFocusEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.DisarmEvent;
import com.audio.lifelog.debounce.DomainEvent;
import com.audio.lifelog.debounce.Effect;
import com.audio.lifelog.debounce.RecorderCommand;
import com.audio.lifelog.debounce.SessionMetadata;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.debounce.Transition;
import com.audio.lifelog.events.TriggerEventStore;
import com.audio.lifelog.focus.FocusDecisionSink;
import com.audio.lifelog.focus.FocusOutcome;
import com.audio.lifelog.haptics.HapticCuePlayer;
import com.audio.lifelog.sensorfusion.SensorEventSource;
import com.audio.lifelog.sensorfusion.SensorFusionAdapter;
import com.audio.lifelog.settings.Settings;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * The single live wiring point for the v0.0.1 lifecycle. It takes the already-built domain,
 * fusion, audio and haptics modules at their public seams, applies every {@link Transition} to
 * the two live effect consumers (recorder and vibrator), and hands the resulting state to ONE
 * registered fan-out sink. Nothing here owns a threshold, a clock or a state transition: those
 * remain in their original modules.
 *
 * <p><strong>Behaviour-only external seam:</strong> the entry points return {@code void}. Callers
 * observe commands, files, haptic patterns and notification state at the output adapters; a
 * consumed domain {@link Transition} never crosses this boundary for a caller to re-read.
 *
 * <p><strong>Single owner:</strong> {@link #finalizeOpenSession(long)} is the only close-out
 * protocol (tick, then domain disarm), used by both the disarm intent and service teardown. The
 * sink registered at construction is the only state-change fan-out: every command and every
 * sensor batch calls it exactly once, after effects have been applied.
 *
 * <p><strong>Threading contract:</strong> all public entry points are synchronized, so a sensor
 * callback and an arm/disarm command are serialized through one monitor. Effects are applied in
 * emission order before the next event is handled.
 */
public final class LifelogRuntime implements FocusDecisionSink {
    private Settings settings;
    private final DebounceStateMachine machine;
    private final SensorFusionAdapter fusion;
    private final AudioCaptureCoordinator audio;
    private final HapticCuePlayer haptics;
    private final Consumer<State> stateSink;
    private final TriggerEventStore eventStore;

    private SessionMetadata lastFinalizedSession;

    /**
     * Convenience for pure-domain callers that have no persisted preferences; pair it with a
     * default-window machine so the snapshot and the machine agree. The production path always
     * supplies the loaded record through the constructor below.
     *
     * @param stateSink the single state-change fan-out; receives the state after every command
     *                  and every drained sensor batch, with effects already applied
     */
    public LifelogRuntime(DebounceStateMachine machine, SensorEventSource source,
            AudioCaptureCoordinator audio, HapticCuePlayer haptics, Consumer<State> stateSink) {
        this(Settings.defaults(), machine, source, audio, haptics, stateSink);
    }

    /**
     * @param settings the one canonical immutable settings record; the domain receives all eight
     *                 preferences through this snapshot, so no preference needs a second reader
     *                 or a second set of defaults
     * @param stateSink the single state-change fan-out; receives the state after every command
     *                  and every drained sensor batch, with effects already applied
     */
    public LifelogRuntime(Settings settings, DebounceStateMachine machine, SensorEventSource source,
            AudioCaptureCoordinator audio, HapticCuePlayer haptics, Consumer<State> stateSink) {
        this(settings, machine, source, audio, haptics, stateSink, null);
    }

    public LifelogRuntime(Settings settings, DebounceStateMachine machine, SensorEventSource source,
            AudioCaptureCoordinator audio, HapticCuePlayer haptics, Consumer<State> stateSink,
            TriggerEventStore eventStore) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.machine = Objects.requireNonNull(machine, "machine");
        this.fusion = new SensorFusionAdapter(source, machine, settings.deskTriggerMode());
        this.audio = Objects.requireNonNull(audio, "audio");
        this.haptics = Objects.requireNonNull(haptics, "haptics");
        this.stateSink = Objects.requireNonNull(stateSink, "stateSink");
        this.eventStore = eventStore;
    }

    /**
     * The domain-side view of the single settings record. All eight preferences are read here
     * from the one immutable snapshot; no second class restates their defaults or behaviour.
     */
    public synchronized Settings settings() {
        return settings;
    }

    public synchronized boolean isInLiftGrace() {
        return machine.isInLiftGrace();
    }

    public synchronized long liftGraceRemainingSeconds() {
        return machine.liftGraceRemainingSeconds();
    }

    public synchronized void onQuietScheduleActive(boolean active) {
        if (machine.isQuietScheduleActive() == active) {
            return;
        }
        apply(machine.onEvent(active
                ? com.audio.lifelog.debounce.QuietScheduleEvent.ACTIVE
                : com.audio.lifelog.debounce.QuietScheduleEvent.INACTIVE));
    }

    public synchronized void applyQuietSchedules(Settings latestSettings) {
        this.settings = this.settings.toBuilder()
                .quietSchedules(latestSettings.quietSchedules())
                .build();
    }

    /**
     * Applies a newly saved settings record's Wi-Fi policy to this live session: the master
     * filter, its whitelist and the rejoin opt-in are the one record's Wi-Fi half. The repository
     * remains the only owner of the values; only this half is copied in, while the arm-time
     * snapshot of every other preference is kept intact so no in-flight window or posture rule
     * changes mid-session. The domain snapshot stays exactly what is enforced.
     */
    public synchronized void applyWifiFilter(Settings stored) {
        Objects.requireNonNull(stored, "stored");
        Settings applied = settings.toBuilder()
                .wifiFilterEnabled(stored.wifiFilterEnabled())
                .allowedSsids(stored.allowedSsids())
                .wifiAutoArmOnRejoin(stored.wifiAutoArmOnRejoin())
                .build();
        this.settings = applied;
        machine.applyWifiFilter(applied);
    }

    /** The single input boundary for lifecycle commands and injected clock ticks. */
    public synchronized void dispatch(DomainEvent event) {
        Transition transition = machine.onEvent(event);
        apply(transition);
        stateSink.accept(machine.state());
    }

    /**
     * The single focus decision path: the SAME injected clock supplies a debounce tick before the
     * focus event, so expiry is decided by the existing timer branch and a late gain sees an idle
     * session. No second timer or pause/resume logic is introduced. The returned outcome is a
     * derived result for the event record, not a consumed domain transition.
     */
    @Override
    public synchronized FocusOutcome dispatchFocus(AudioFocusEvent event, long nowSeconds) {
        Objects.requireNonNull(event, "event");
        Transition expiry = machine.onEvent(TimerTick.at(nowSeconds));
        apply(expiry);
        Transition focus = machine.onEvent(event);
        apply(focus);
        stateSink.accept(machine.state());
        return outcomeOf(expiry, focus);
    }

    private static FocusOutcome outcomeOf(Transition expiry, Transition focus) {
        List<RecorderCommand> focusCommands = focus.recorderCommands();
        if (focusCommands.contains(RecorderCommand.PAUSE)) {
            return FocusOutcome.PAUSED;
        }
        if (focusCommands.contains(RecorderCommand.RESUME)) {
            return FocusOutcome.RESUMED;
        }
        if (expiry.recorderCommands().contains(RecorderCommand.STOP)
                || focusCommands.contains(RecorderCommand.STOP)) {
            return FocusOutcome.FINALIZED;
        }
        return FocusOutcome.NONE;
    }

    /** Drains one sensor cycle, applying every derived transition before fanning out once. */
    public synchronized void pumpSensors() {
        for (Transition transition : fusion.pump()) {
            apply(transition);
        }
        stateSink.accept(machine.state());
    }

    /** The one close-out protocol shared by the disarm intent and service teardown. */
    public synchronized void finalizeOpenSession(long nowSeconds) {
        dispatch(TimerTick.at(nowSeconds));
        dispatch(DisarmEvent.DISARM);
    }

    // Read model for status/tile callers. It describes the runtime's own last finalized record;
    // it is not a consumed domain effect and carries no behaviour the caller could re-apply.
    public synchronized State state() {
        return machine.state();
    }

    public synchronized SessionMetadata lastFinalizedSession() {
        return lastFinalizedSession;
    }

    public synchronized LifelogStatusSnapshot statusSnapshot() {
        return machine.statusSnapshot(
                fusion.stillnessSpanSeconds(),
                fusion.stillnessRequiredSeconds());
    }

    private void apply(Transition transition) {
        if (eventStore != null) {
            if (transition.fromState() != transition.toState()) {
                eventStore.recordTransition(
                        transition.fromState(), transition.toState(), transition.detail());
            } else if (transition.toState() == State.IDLE
                    && transition.guardRejection() != null) {
                eventStore.recordGuardRejection(
                        transition.guardRejection(), State.IDLE, transition.guardDetail());
            }
        }
        for (Effect effect : transition.effects()) {
            if (effect instanceof Effect.RecorderCommandEmitted) {
                Effect.RecorderCommandEmitted command = (Effect.RecorderCommandEmitted) effect;
                audio.handle(command.command(), command.sessionId());
            } else if (effect instanceof Effect.MetadataWritten) {
                lastFinalizedSession = ((Effect.MetadataWritten) effect).metadata();
            }
        }
        // The player iterates all cues in emission order; a transition with no cues is silent.
        haptics.play(transition);
        // Tick/poll obligations of the audio module are settled here, once per event: the clock
        // can roll a part over without any domain command, and the closed part must be recorded.
        audio.onClockTick();
    }
}
