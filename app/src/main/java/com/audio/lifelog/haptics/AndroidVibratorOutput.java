package com.audio.lifelog.haptics;

import android.os.VibrationEffect;
import android.os.Vibrator;

import java.util.Objects;

/** Production seam: plays one waveform through the platform vibrator, without repeating it. */
public final class AndroidVibratorOutput implements VibratorOutput {
    private final Vibrator vibrator;

    public AndroidVibratorOutput(Vibrator vibrator) {
        this.vibrator = Objects.requireNonNull(vibrator, "vibrator");
    }

    @Override
    public void vibrate(long[] pattern) {
        vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1));
    }
}
