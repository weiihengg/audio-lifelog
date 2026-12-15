package com.audio.lifelog.permissions;

/** How the user responded to the battery-optimization exemption prompt. */
public enum BatteryPromptResponse {
    /** The user accepted: the exemption settings screen was opened. */
    ACCEPTED,

    /**
     * Any non-acceptance: the "Later" button, the back button, or a tap outside the dialog.
     * A deferral must leave the one-time prompt available for a future onboarding pass.
     */
    DEFERRED
}
