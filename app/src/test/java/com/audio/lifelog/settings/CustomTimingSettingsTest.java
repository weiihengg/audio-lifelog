package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;

import android.content.Context;

import com.audio.lifelog.debounce.DebounceStateMachine;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/**
 * Verifies custom integer seconds for Lift Grace and Debounce Window across Settings,
 * SharedPreferencesSettingsRepository, and DebounceStateMachine.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class CustomTimingSettingsTest {

    @Test
    public void defaults_provide30SecondsLiftGraceAndDebounce() {
        Settings defaults = Settings.defaults();
        assertEquals(30L, defaults.liftGraceSeconds());
        assertEquals(30L, defaults.debounceSeconds());
    }

    @Test
    public void repository_roundTripsCustomLiftGraceAndCustomDebounceSeconds() {
        Context context = RuntimeEnvironment.getApplication();
        SharedPreferencesSettingsRepository repo = new SharedPreferencesSettingsRepository(context);

        Settings custom = Settings.defaults().toBuilder()
                .liftGraceSeconds(45L)
                .debounceSeconds(90L)
                .build();
        repo.save(custom);

        Settings loaded = repo.load();
        assertEquals(45L, loaded.liftGraceSeconds());
        assertEquals(90L, loaded.debounceSeconds());

        DebounceStateMachine machine = new DebounceStateMachine(loaded);
        assertEquals(0L, machine.liftGraceRemainingSeconds()); // not yet recording
    }
}
