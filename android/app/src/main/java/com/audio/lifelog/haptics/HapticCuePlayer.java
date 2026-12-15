package com.audio.lifelog.haptics;

import com.audio.lifelog.debounce.HapticCue;
import com.audio.lifelog.debounce.Transition;

import java.util.Objects;

/**
 * The single translation point from domain haptic cues to vibrator timing patterns. The domain
 * decides *when* a cue is warranted; this module decides *how* it feels and hands the pattern to
 * the {@link VibratorOutput} seam. A transition with no haptic effects (DISARMED, false trigger,
 * duplicate event, pause) produces no vibration at all.
 */
public final class HapticCuePlayer {
    // Android waveform convention: element 0 is the initial wait, then alternating on/off ms.
    private static final long[] DOUBLE_PULSE = {0, 120, 120, 120};
    private static final long[] SINGLE_PULSE = {0, 120};
    private static final long[] SUSPEND_DETENT = {0, 40, 45, 70, 50, 35};
    private static final long[] LONG_BUZZ = {0, 600};

    private final VibratorOutput output;

    public HapticCuePlayer(VibratorOutput output) {
        this.output = Objects.requireNonNull(output, "output");
    }

    /** Plays one vibration per haptic cue in the transition, in emission order. */
    public void play(Transition transition) {
        Objects.requireNonNull(transition, "transition");
        for (HapticCue cue : transition.hapticCues()) {
            play(cue);
        }
    }

    private void play(HapticCue cue) {
        output.playTactileCue(cue, patternFor(cue));
    }

    private static long[] patternFor(HapticCue cue) {
        switch (cue) {
            case DOUBLE_PULSE:
                return DOUBLE_PULSE.clone();
            case SINGLE_PULSE:
                return SINGLE_PULSE.clone();
            case SUSPEND_DETENT:
                return SUSPEND_DETENT.clone();
            case LONG_BUZZ:
                return LONG_BUZZ.clone();
            default:
                throw new IllegalArgumentException("Unknown haptic cue: " + cue);
        }
    }
}
