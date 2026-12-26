package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;

import com.audio.lifelog.R;
import com.audio.lifelog.sync.ProbeResult;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class SettingsConnectionProbeTest {
    @Test
    public void testConnectionButtonDisplaysConnectedBadgeWithVersionAndLatency() {
        SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class)
                .create().start().resume().get();
        activity.setConnectionProberForTest((target, token, certSha256, callback) ->
                callback.onResult(ProbeResult.connected("0.0.7", 18L)));

        ((CompoundButton) activity.findViewById(R.id.workstation_auto_toggle)).setChecked(false);
        ((EditText) activity.findViewById(R.id.workstation_host_input))
                .setText("http://100.64.0.5:8765");
        ((EditText) activity.findViewById(R.id.workstation_port_input)).setText("");

        Button testBtn = activity.findViewById(R.id.test_connection_button);
        testBtn.performClick();

        TextView status = activity.findViewById(R.id.connection_probe_status);
        assertEquals(View.VISIBLE, status.getVisibility());
        assertTrue(status.getText().toString().contains("Connected"));
        assertTrue(status.getText().toString().contains("0.0.7"));
        assertTrue(status.getText().toString().contains("18 ms"));
    }

    @Test
    public void testConnectionButtonDisplaysUnauthorizedWhenTokenRejected() {
        SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class)
                .create().start().resume().get();
        activity.setConnectionProberForTest((target, token, certSha256, callback) ->
                callback.onResult(ProbeResult.unauthorized()));

        ((CompoundButton) activity.findViewById(R.id.workstation_auto_toggle)).setChecked(false);
        ((EditText) activity.findViewById(R.id.workstation_host_input))
                .setText("100.64.0.5:8765");
        ((EditText) activity.findViewById(R.id.workstation_port_input)).setText("");

        activity.findViewById(R.id.test_connection_button).performClick();

        TextView status = activity.findViewById(R.id.connection_probe_status);
        assertEquals("Unauthorized", status.getText().toString());
    }
}
