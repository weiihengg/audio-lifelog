package com.audio.lifelog.settings;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Pure JVM test of the launch update-check preference: no Android framework, no device. */
public class SettingsAutoUpdateTest {

    @Test
    public void freshDefaults_autoCheckUpdatesIsOn() {
        assertTrue(Settings.defaults().autoCheckUpdatesOnLaunch());
    }

    @Test
    public void builderChangesOnlyTheAutoCheckFlag() {
        Settings changed = Settings.defaults().toBuilder()
                .autoCheckUpdatesOnLaunch(false)
                .build();

        assertFalse(changed.autoCheckUpdatesOnLaunch());
        assertFalse(changed.wifiFilterEnabled());
        assertTrue(changed.nightlySyncEnabled());
    }
}
