package com.audio.lifelog.glyph;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.integration.LifelogStatusSnapshot;

import java.util.Objects;

/**
 * Pure JVM controller for the Nothing OS Glyph Toy Service contract.
 * Maps {@code EVENT_CHANGE} (long press), {@code EVENT_AOD} (Flip-to-Glyph AOD),
 * and {@link LifelogStatusSnapshot} updates to hardware PWM frames without duplicating
 * any permission or state-machine logic.
 */
public final class LifelogGlyphToyController {
    public static final String EVENT_CHANGE = "change";
    public static final String EVENT_ACTION_DOWN = "action_down";
    public static final String EVENT_AOD = "aod";

    public interface ArmDisarmPort {
        void arm();

        void disarm();
    }

    private final GlyphHardwareSink sink;
    private final ArmDisarmPort commands;
    private State currentState = State.DISARMED;
    private boolean aodMode;

    public LifelogGlyphToyController(GlyphHardwareSink sink, ArmDisarmPort commands) {
        this.sink = Objects.requireNonNull(sink, "sink");
        this.commands = Objects.requireNonNull(commands, "commands");
    }

    public boolean isAodMode() {
        return aodMode;
    }

    public void onSnapshot(LifelogStatusSnapshot snapshot, double phaseSeconds) {
        this.currentState = snapshot == null ? State.DISARMED : snapshot.state();
        pushCurrentFrame(phaseSeconds);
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

    private void pushCurrentFrame(double phaseSeconds) {
        if (!sink.isSupported()) {
            return;
        }
        int size = sink.matrixSize();
        int[] frame = GlyphMatrixRenderer.renderPwmFrame(currentState, size, phaseSeconds, aodMode);
        sink.showFrame(frame, size);
    }

    public void release() {
        sink.close();
    }
}
