package com.audio.lifelog.state;

import android.content.Context;
import android.content.SharedPreferences;

import com.audio.lifelog.permissions.OnboardingFlagStore;

/** SharedPreferences-backed implementation of the onboarding persistence seam. */
public final class SharedPreferencesOnboardingFlagStore implements OnboardingFlagStore {
    private static final String PREFS_NAME = "onboarding";
    private static final String KEY_BATTERY_PROMPT_SHOWN = "battery_prompt_shown";

    private final SharedPreferences prefs;

    public SharedPreferencesOnboardingFlagStore(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    @Override
    public boolean isBatteryPromptShown() {
        return prefs.getBoolean(KEY_BATTERY_PROMPT_SHOWN, false);
    }

    @Override
    public void markBatteryPromptShown() {
        prefs.edit().putBoolean(KEY_BATTERY_PROMPT_SHOWN, true).apply();
    }

    @Override
    public void resetBatteryPromptShown() {
        prefs.edit().remove(KEY_BATTERY_PROMPT_SHOWN).apply();
    }
}
