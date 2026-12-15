package com.audio.lifelog.integration;

import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.Transition;
import com.audio.lifelog.haptics.HapticCuePlayer;
import com.audio.lifelog.sensorfusion.SensorEventSource;
import com.audio.lifelog.sensorfusion.SensorFusionAdapter;
import com.audio.lifelog.settings.DeskTriggerMode;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Dry-run trigger diagnostic session used by Settings: wires real sensor fusion and the domain
 * state machine without any {@code AudioCaptureCoordinator}, firing the start haptic and marking
 * {@link #isPassed()} as soon as {@link State#RECORDING} is reached.
 */
public final class TriggerTestSession {
    private final DebounceStateMachine machine;
    private final SensorFusionAdapter fusion;
    private final HapticCuePlayer haptics;
    private final Consumer<LifelogStatusSnapshot> snapshotSink;
    private boolean passed;

    public TriggerTestSession(
            DeskTriggerMode mode,
            SensorEventSource source,
            HapticCuePlayer haptics,
            Consumer<LifelogStatusSnapshot> snapshotSink) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(source, "source");
        this.haptics = haptics;
        this.snapshotSink = Objects.requireNonNull(snapshotSink, "snapshotSink");
        this.machine = new DebounceStateMachine(30, mode);
        this.machine.onEvent(ArmEvent.ARM);
        this.fusion = new SensorFusionAdapter(source, machine, mode);
    }

    public synchronized void pump() {
        for (Transition transition : fusion.pump()) {
            if (!passed && transition.toState() == State.RECORDING) {
                passed = true;
                if (haptics != null) {
                    haptics.play(transition);
                }
            }
        }
        snapshotSink.accept(machine.statusSnapshot(
                fusion.stillnessSpanSeconds(),
                fusion.stillnessRequiredSeconds()));
    }

    public synchronized boolean isPassed() {
        return passed;
    }

    public synchronized LifelogStatusSnapshot snapshot() {
        return machine.statusSnapshot(
                fusion.stillnessSpanSeconds(),
                fusion.stillnessRequiredSeconds());
    }
}
