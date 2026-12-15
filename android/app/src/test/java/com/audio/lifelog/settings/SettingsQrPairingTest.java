package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.widget.CompoundButton;
import android.widget.EditText;

import com.audio.lifelog.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class SettingsQrPairingTest {
    @Test
    public void applyingValidQrPayloadUpdatesAndPersistsEndpointAndToken() {
        SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class)
                .create().start().resume().get();

        boolean applied = activity.applyPairingPayload(
                "{\"url\":\"http://100.64.9.8:8765\",\"token\":\"qr-tok-99\"}");

        assertTrue(applied);
        assertFalse(((CompoundButton) activity.findViewById(R.id.workstation_auto_toggle)).isChecked());
        assertEquals("100.64.9.8",
                ((EditText) activity.findViewById(R.id.workstation_host_input)).getText().toString());
        assertEquals("8765",
                ((EditText) activity.findViewById(R.id.workstation_port_input)).getText().toString());
        assertEquals("qr-tok-99",
                ((EditText) activity.findViewById(R.id.pre_shared_token_input)).getText().toString());

        Settings persisted = new SharedPreferencesSettingsRepository(RuntimeEnvironment.getApplication()).load();
        assertEquals("100.64.9.8", persisted.workstation().host());
        assertEquals(8765, persisted.workstation().port());
        assertEquals("qr-tok-99", persisted.preSharedToken());
    }

    @Test
    public void applyingInsecureQrPayloadRejectsWithoutOverwritingSettings() {
        SettingsRepository repo = new SharedPreferencesSettingsRepository(RuntimeEnvironment.getApplication());
        repo.save(Settings.defaults().toBuilder()
                .workstation(WorkstationAddress.manual("192.168.1.50", 8765))
                .preSharedToken("existing-token")
                .build());

        SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class)
                .create().start().resume().get();

        boolean applied = activity.applyPairingPayload(
                "{\"url\":\"http://public.example.com:8765\",\"token\":\"bad\"}");

        assertFalse(applied);
        Settings after = repo.load();
        assertEquals("192.168.1.50", after.workstation().host());
        assertEquals("existing-token", after.preSharedToken());
    }
}
