package com.audio.lifelog.state;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Objects;

/**
 * SharedPreferences-backed implementation of the one durable armed flag. A synchronous commit is
 * used because an OS kill can arrive immediately after an arm; the store de-duplicates in place so
 * no caller needs a cached boolean alongside it.
 */
public final class SharedPreferencesArmedStateStore implements ArmedStateStore {
    private static final String PREFS_NAME = "lifelog_lifecycle";
    private static final String KEY_ARMED = "armed";

    private final SharedPreferences prefs;

    public SharedPreferencesArmedStateStore(Context context) {
        this.prefs = Objects.requireNonNull(context, "context").getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    @Override
    public boolean isArmed() {
        return prefs.getBoolean(KEY_ARMED, false);
    }

    @Override
    public void setArmed(boolean armed) {
        if (isArmed() == armed) {
            return;
        }
        if (!prefs.edit().putBoolean(KEY_ARMED, armed).commit()) {
            throw new IllegalStateException("Failed to persist armed state");
        }
    }
}
