package com.audio.lifelog.permissions;

/**
 * Persistence seam for one-time onboarding decisions. Kept free of Android types so the
 * first-run policy can be exercised on the JVM.
 */
public interface OnboardingFlagStore {
    boolean isBatteryPromptShown();

    void markBatteryPromptShown();

    /**
     * Makes the one-time prompt available again. Used when the user opened the exemption screen
     * but declined: accepting the intent is not the same as being granted the exemption.
     */
    void resetBatteryPromptShown();
}
