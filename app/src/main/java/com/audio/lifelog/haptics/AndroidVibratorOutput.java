package com.audio.lifelog.haptics;

import android.os.VibrationEffect;
import android.os.Vibrator;

import com.audio.lifelog.debounce.HapticCue;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Production seam: plays high-fidelity linear resonant actuator compositions on API 31+ hardware
 * when primitives are supported, falling back cleanly to timing waveforms otherwise.
 */
public final class AndroidVibratorOutput implements VibratorOutput {
    private final Vibrator vibrator;
    private final Consumer<VibrationEffect> effectSink;

    public AndroidVibratorOutput(Vibrator vibrator) {
        this(vibrator, Objects.requireNonNull(vibrator, "vibrator")::vibrate);
    }

    AndroidVibratorOutput(Vibrator vibrator, Consumer<VibrationEffect> effectSink) {
        this.vibrator = Objects.requireNonNull(vibrator, "vibrator");
        this.effectSink = Objects.requireNonNull(effectSink, "effectSink");
    }

    @Override
    public void vibrate(long[] pattern) {
        vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1));
    }

    @Override
    public void playTactileCue(HapticCue cue, long[] fallbackPattern) {
        Objects.requireNonNull(cue, "cue");
        Objects.requireNonNull(fallbackPattern, "fallbackPattern");
        VibrationEffect composed = composeFor(cue);
        if (composed != null) {
            effectSink.accept(composed);
        } else {
            vibrate(fallbackPattern);
        }
    }

    /** Escalating tactile rise terminating in a crisp click when arming the detector. */
    public void playArmEngaged() {
        if (vibrator.areAllPrimitivesSupported(
                VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                VibrationEffect.Composition.PRIMITIVE_CLICK)) {
            VibrationEffect effect = VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.5f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1.0f)
                    .compose();
            effectSink.accept(effect);
        } else {
            effectSink.accept(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK));
        }
    }

    /** Subtle downward detent when capture is suspended. */
    public void playSuspendDetent() {
        if (vibrator.areAllPrimitivesSupported(
                VibrationEffect.Composition.PRIMITIVE_QUICK_FALL)) {
            VibrationEffect effect = VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_FALL, 0.7f)
                    .compose();
            effectSink.accept(effect);
        } else {
            effectSink.accept(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK));
        }
    }

    private VibrationEffect composeFor(HapticCue cue) {
        switch (cue) {
            case DOUBLE_PULSE:
                if (vibrator.areAllPrimitivesSupported(
                        VibrationEffect.Composition.PRIMITIVE_CLICK)) {
                    return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1.0f)
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1.0f, 60)
                            .compose();
                }
                return null;
            case SINGLE_PULSE:
                if (vibrator.areAllPrimitivesSupported(
                        VibrationEffect.Composition.PRIMITIVE_TICK)) {
                    return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 1.0f)
                            .compose();
                }
                return null;
            case LONG_BUZZ:
                if (vibrator.areAllPrimitivesSupported(
                        VibrationEffect.Composition.PRIMITIVE_SLOW_RISE,
                        VibrationEffect.Composition.PRIMITIVE_THUD)) {
                    return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_SLOW_RISE, 0.6f)
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 1.0f)
                            .compose();
                }
                return null;
            default:
                throw new IllegalArgumentException("Unknown haptic cue: " + cue);
        }
    }
}
