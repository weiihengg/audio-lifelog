package com.audio.lifelog.permissions;

/**
 * Persistence seam for one-time onboarding decisions. Kept free of Android types so the
 * first-run policy can be exercised on the JVM.
 */
public interface OnboardingFlagStore {
    boolean isBatteryPromptShown();

    void markBatteryPromptShown();
}
