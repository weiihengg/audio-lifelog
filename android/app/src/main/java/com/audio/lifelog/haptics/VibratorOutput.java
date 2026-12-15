package com.audio.lifelog.haptics;

import com.audio.lifelog.debounce.HapticCue;

/**
 * Hardware seam for tactile confirmation. Implementations play one Android-style timing pattern
 * or, on hardware supporting API 31+ linear actuator primitives, synthesize an escalating
 * tactile composition for the cue.
 */
public interface VibratorOutput {
    void vibrate(long[] pattern);

    /**
     * Plays a high-fidelity tactile cue if supported by the underlying hardware, falling back to
     * {@link #vibrate(long[])} with {@code fallbackPattern} otherwise.
     */
    default void playTactileCue(HapticCue cue, long[] fallbackPattern) {
        vibrate(fallbackPattern);
    }
}
