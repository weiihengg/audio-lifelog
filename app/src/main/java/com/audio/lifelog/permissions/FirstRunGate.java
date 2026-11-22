package com.audio.lifelog.permissions;

import java.util.Objects;

/** Ensures the battery-optimization exemption prompt is shown at most once. */
public final class FirstRunGate {
    private final OnboardingFlagStore store;

    public FirstRunGate(OnboardingFlagStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    public static boolean shouldShowBatteryPrompt(OnboardingFlagStore store) {
        return new FirstRunGate(store).shouldShowBatteryPrompt();
    }

    public boolean shouldShowBatteryPrompt() {
        return !store.isBatteryPromptShown();
    }

    public void markPromptShown() {
        store.markBatteryPromptShown();
    }
}
