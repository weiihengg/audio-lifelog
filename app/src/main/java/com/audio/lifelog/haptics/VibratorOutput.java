package com.audio.lifelog.haptics;

/**
 * Hardware seam for tactile confirmation. Implementations play one Android-style timing pattern
 * (wait, on, off, on... in milliseconds); tests use a fake so no device is required, while the
 * production adapter hands the same pattern to the platform vibrator.
 */
public interface VibratorOutput {
    void vibrate(long[] pattern);
}
