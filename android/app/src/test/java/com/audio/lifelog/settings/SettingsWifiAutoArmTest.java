package com.audio.lifelog.settings;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Pure JVM test of the Wi-Fi rejoin auto-arm preference: no Android framework, no device. */
public class SettingsWifiAutoArmTest {

    @Test
    public void freshDefaults_autoArmIsOffEvenThoughItIsNotYetMeaningful() {
        Settings settings = Settings.defaults();

        assertFalse(settings.wifiAutoArmOnRejoin());
        assertFalse("the filter is off on a fresh install", settings.wifiFilterEnabled());
        assertFalse(settings.wifiAutoArmEffective());
    }

    @Test
    public void autoArmIsEffectiveOnlyWithTheFilterOn() {
        Settings withFilter = Settings.defaults().toBuilder()
                .wifiFilterEnabled(true)
                .wifiAutoArmOnRejoin(true)
                .build();
        Settings withoutFilter = Settings.defaults().toBuilder()
                .wifiAutoArmOnRejoin(true)
                .build();

        assertTrue(withFilter.wifiAutoArmEffective());
        assertFalse(withoutFilter.wifiAutoArmEffective());
    }

    @Test
    public void builderChangesOnlyAutoArm() {
        Settings changed = Settings.defaults().toBuilder()
                .wifiAutoArmOnRejoin(true)
                .build();

        assertTrue(changed.wifiAutoArmOnRejoin());
        assertFalse(changed.wifiFilterEnabled());
        assertFalse(changed.transitInhibitEnabled());
    }
}
