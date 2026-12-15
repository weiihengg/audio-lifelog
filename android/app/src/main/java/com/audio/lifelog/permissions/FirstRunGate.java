package com.audio.lifelog.permissions;

import java.util.Objects;

/** Ensures the battery-optimization exemption prompt is shown at most once. */
public final class FirstRunGate {
    private final OnboardingFlagStore store;

    public FirstRunGate(OnboardingFlagStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    public boolean shouldShowBatteryPrompt() {
        return !store.isBatteryPromptShown();
    }

    public void markPromptShown() {
        store.markBatteryPromptShown();
    }

    /**
     * Records how the user responded and consumes the one-time prompt only on acceptance.
     * A deferral ("Later", back, or a tap outside) deliberately leaves the flag untouched so
     * the prompt can be offered again on a later onboarding pass. Binding this to a generic
     * dismiss callback would treat a deferral as acceptance and suppress the prompt forever.
     */
    public void recordBatteryPromptResponse(BatteryPromptResponse response) {
        if (response == BatteryPromptResponse.ACCEPTED) {
            markPromptShown();
        }
    }

    /**
     * Re-opens the one-time prompt when the exemption screen was shown but the exemption was
     * not actually granted. Consuming the prompt on the intent launch alone would suppress it
     * forever after a user declined in Settings.
     */
    public void recordExemptionDeclined() {
        store.resetBatteryPromptShown();
    }
}
