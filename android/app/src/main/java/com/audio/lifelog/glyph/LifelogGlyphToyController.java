package com.audio.lifelog.glyph;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.integration.LifelogStatusSnapshot;

import java.util.Arrays;
import java.util.Objects;

/**
 * Pure JVM controller for the Nothing OS Glyph Toy Service contract.
 * Maps {@code EVENT_CHANGE} (long press), {@code EVENT_AOD} (Flip-to-Glyph AOD),
 * brightness preferences, and {@link LifelogStatusSnapshot} updates to hardware PWM
 * frames without duplicating any permission or state-machine logic.
 * <p>
 * Deduplicates identical consecutive frames to avoid unnecessary binder IPC and
 * battery wakeups, and exposes {@link #clearDisplay()} separately from {@link #release()}
 * so unbind/rebind cycles never permanently kill the underlying hardware sink.
 */
public final class LifelogGlyphToyController {
    public static final String EVENT_CHANGE = "change";
    public static final String EVENT_ACTION_DOWN = "action_down";
    public static final String EVENT_AOD = "aod";

    public interface ArmDisarmPort {
        void arm();

        void disarm();
    }

    /** Transition direction emitted when entering or leaving {@link State#RECORDING}. */
    public enum TransitionKind {
        NONE,
        WATER_DROP_START,
        WATER_DROP_STOP
    }

    private final GlyphHardwareSink sink;
    private final ArmDisarmPort commands;
    private State currentState = State.DISARMED;
    private boolean aodMode;
    private int brightnessPercent = GlyphMatrixRenderer.DEFAULT_BRIGHTNESS_PERCENT;
    private int[] lastSentFrame;

    public LifelogGlyphToyController(GlyphHardwareSink sink, ArmDisarmPort commands) {
        this.sink = Objects.requireNonNull(sink, "sink");
        this.commands = Objects.requireNonNull(commands, "commands");
    }

    public boolean isAodMode() {
        return aodMode;
    }

    public State currentState() {
        return currentState;
    }

    public int brightnessPercent() {
        return brightnessPercent;
    }

    public void setBrightnessPercent(int brightnessPercent) {
        this.brightnessPercent = GlyphMatrixRenderer.clampBrightnessPercent(brightnessPercent);
    }

    /**
     * Updates state from the latest snapshot and pushes a frame only if it changed.
     * Returns whether a start or stop water-drop ripple transition should be played.
     */
    public TransitionKind onSnapshot(LifelogStatusSnapshot snapshot, double phaseSeconds) {
        State previous = this.currentState;
        State next = snapshot == null ? State.DISARMED : snapshot.state();
        this.currentState = next;
        TransitionKind transition = TransitionKind.NONE;
        if (previous != State.RECORDING && next == State.RECORDING) {
            transition = TransitionKind.WATER_DROP_START;
        } else if (previous == State.RECORDING && next != State.RECORDING) {
            transition = TransitionKind.WATER_DROP_STOP;
        }
        if (transition == TransitionKind.NONE) {
            pushCurrentFrame(phaseSeconds);
        }
        return transition;
    }

    /** Advances the active state frame (used by the calm 3-second outer-ring snake tick). */
    public void onTick(double phaseSeconds) {
        pushCurrentFrame(phaseSeconds);
    }

    /** Pushes one transient water-drop ripple frame during a start/stop transition. */
    public void onTransitionFrame(double progress, boolean outward) {
        if (!sink.isSupported()) {
            return;
        }
        int size = sink.matrixSize();
        int[] frame = GlyphMatrixRenderer.renderWaterDropRipple(
                size, progress, outward, aodMode, brightnessPercent);
        sendIfChanged(frame, size);
    }

    public void onGlyphEvent(String eventName, double phaseSeconds) {
        if (eventName == null) {
            return;
        }
        switch (eventName) {
            case EVENT_CHANGE:
                if (currentState == State.DISARMED) {
                    commands.arm();
                } else {
                    commands.disarm();
                }
                break;
            case EVENT_AOD:
                aodMode = true;
                pushCurrentFrame(phaseSeconds);
                break;
            case EVENT_ACTION_DOWN:
                aodMode = false;
                pushCurrentFrame(phaseSeconds);
                break;
            default:
                break;
        }
    }

    /** Turns off LEDs and resets the frame cache while keeping the sink reusable across rebinds. */
    public void clearDisplay() {
        lastSentFrame = null;
        if (sink.isSupported()) {
            sink.clear();
        }
    }

    public void release() {
        lastSentFrame = null;
        sink.close();
    }

    private void pushCurrentFrame(double phaseSeconds) {
        if (!sink.isSupported()) {
            return;
        }
        int size = sink.matrixSize();
        int[] frame = GlyphMatrixRenderer.renderPwmFrame(
                currentState, size, phaseSeconds, aodMode, brightnessPercent);
        sendIfChanged(frame, size);
    }

    private void sendIfChanged(int[] frame, int size) {
        if (lastSentFrame != null && Arrays.equals(lastSentFrame, frame)) {
            return;
        }
        lastSentFrame = frame.clone();
        sink.showFrame(frame, size);
    }
}
