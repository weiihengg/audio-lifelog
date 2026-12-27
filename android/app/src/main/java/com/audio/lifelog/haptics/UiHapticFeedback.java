package com.audio.lifelog.haptics;

import android.content.Context;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Centralized UI micro-haptic touchpoints for buttons, toggles, segmented pills, and scrubbers.
 * Synthesizes crisp linear actuator ticks/clicks when hardware supports them, and falls back
 * gracefully to predefined platform effects.
 */
public final class UiHapticFeedback {
    private final Vibrator vibrator;
    private final Consumer<VibrationEffect> effectSink;
    private final AndroidVibratorOutput linearOutput;

    public static UiHapticFeedback from(Context context) {
        Objects.requireNonNull(context, "context");
        Vibrator vibrator = context.getSystemService(Vibrator.class);
        return vibrator != null ? new UiHapticFeedback(vibrator) : null;
    }

    public UiHapticFeedback(Vibrator vibrator) {
        this(vibrator, Objects.requireNonNull(vibrator, "vibrator")::vibrate);
    }

    UiHapticFeedback(Vibrator vibrator, Consumer<VibrationEffect> effectSink) {
        this.vibrator = Objects.requireNonNull(vibrator, "vibrator");
        this.effectSink = Objects.requireNonNull(effectSink, "effectSink");
        this.linearOutput = new AndroidVibratorOutput(vibrator, effectSink);
    }

    /** Crisp mechanical click for primary and secondary button taps. */
    public void performClick() {
        if (vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)) {
            effectSink.accept(VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.8f)
                    .compose());
        } else {
            effectSink.accept(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK));
        }
    }

    /** Subtle tactile tick for switches, segmented pill changes, and scrubber increments. */
    public void performTick() {
        if (vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)) {
            effectSink.accept(VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.7f)
                    .compose());
        } else {
            effectSink.accept(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK));
        }
    }

    /** Escalating tactile rise terminating in a crisp click when arming the detector. */
    public void performArmEscalation() {
        linearOutput.playArmEngaged();
    }

    /** Firm double-tap warning for destructive actions (delete session, disarm). */
    public void performDestructiveWarning() {
        if (vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)) {
            effectSink.accept(VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.9f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1.0f, 55)
                    .compose());
        } else {
            effectSink.accept(VibrationEffect.createPredefined(
                    VibrationEffect.EFFECT_DOUBLE_CLICK));
        }
    }

    /** Delicate expanding micro-ripple synchronized with a Glyph Matrix touch pulse. */
    public void performGlyphPulse() {
        if (vibrator.areAllPrimitivesSupported(
                VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
                VibrationEffect.Composition.PRIMITIVE_TICK)) {
            effectSink.accept(VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.5f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.72f, 38)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.35f, 65)
                    .compose());
        } else {
            effectSink.accept(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK));
        }
    }

    /** Crisp Nothing-style three-stage mechanical lock-in for tactile status checks. */
    public void performGlyphLockIn() {
        if (vibrator.areAllPrimitivesSupported(
                VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                VibrationEffect.Composition.PRIMITIVE_CLICK)) {
            effectSink.accept(VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.45f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.85f, 28)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.55f, 55)
                    .compose());
        } else {
            effectSink.accept(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK));
        }
    }
}
