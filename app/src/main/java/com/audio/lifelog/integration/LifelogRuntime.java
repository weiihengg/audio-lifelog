package com.audio.lifelog.integration;

import com.audio.lifelog.audiocapture.AudioCaptureCoordinator;
import com.audio.lifelog.audiocapture.PartMetadata;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.DomainEvent;
import com.audio.lifelog.debounce.Effect;
import com.audio.lifelog.debounce.SessionMetadata;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.Transition;
import com.audio.lifelog.haptics.HapticCuePlayer;
import com.audio.lifelog.sensorfusion.SensorEventSource;
import com.audio.lifelog.sensorfusion.SensorFusionAdapter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * The single live wiring point for the v0.0.1 lifecycle. It takes the already-built domain,
 * fusion, audio and haptics modules at their public seams and applies every {@link Transition}
 * to the two live effect consumers (recorder and vibrator). Nothing here owns a threshold, a
 * clock or a state transition: those remain in their original modules.
 *
 * <p><strong>Threading contract:</strong> all public entry points are synchronized, so a sensor
 * callback and an arm/disarm command are serialized through one monitor. Effects are applied in
 * emission order before the next event is handled. Cancellation is the domain's DisarmEvent:
 * on service teardown the caller injects it so an open session is finalized exactly once.
 */
public final class LifelogRuntime {
    private final DebounceStateMachine machine;
    private final SensorFusionAdapter fusion;
    private final AudioCaptureCoordinator audio;
    private final HapticCuePlayer haptics;
    private final List<PartMetadata> finalizedParts = new ArrayList<>();

    private SessionMetadata lastFinalizedSession;

    public LifelogRuntime(DebounceStateMachine machine, SensorEventSource source,
            AudioCaptureCoordinator audio, HapticCuePlayer haptics) {
        this.machine = Objects.requireNonNull(machine, "machine");
        this.fusion = new SensorFusionAdapter(source, machine);
        this.audio = Objects.requireNonNull(audio, "audio");
        this.haptics = Objects.requireNonNull(haptics, "haptics");
    }

    /** The single input boundary for lifecycle commands and injected clock ticks. */
    public synchronized Transition dispatch(DomainEvent event) {
        Transition transition = machine.onEvent(event);
        apply(transition);
        return transition;
    }

    /** Drains one sensor cycle and applies every derived transition before returning. */
    public synchronized List<Transition> pumpSensors() {
        List<Transition> transitions = fusion.pump();
        for (Transition transition : transitions) {
            apply(transition);
        }
        return Collections.unmodifiableList(new ArrayList<>(transitions));
    }

    public synchronized State state() {
        return machine.state();
    }

    public synchronized String currentSessionId() {
        return machine.currentSessionId();
    }

    public synchronized SessionMetadata lastFinalizedSession() {
        return lastFinalizedSession;
    }

    /** Every part the audio module has closed, including 60-minute rollovers. */
    public synchronized List<PartMetadata> finalizedParts() {
        return Collections.unmodifiableList(new ArrayList<>(finalizedParts));
    }

    private void apply(Transition transition) {
        PartMetadata before = audio.lastPartMetadata();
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
        PartMetadata after = audio.lastPartMetadata();
        if (after != null && after != before) {
            finalizedParts.add(after);
        }
    }
}
