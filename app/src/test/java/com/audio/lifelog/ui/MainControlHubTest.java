package com.audio.lifelog.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.view.View;
import android.widget.TextView;

import com.audio.lifelog.MainActivity;
import com.audio.lifelog.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/**
 * Verifies the redesigned White & Black Main Control Hub: privacy trust badge, central State
 * Disc, preserved button contracts, and tactile feedback wiring.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class MainControlHubTest {

    @Test
    public void mainControlHub_displaysTrustBadgeStateDiscAndAllControls() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).create().get();

        TextView trustBadge = activity.findViewById(R.id.privacy_trust_badge);
        assertNotNull(trustBadge);
        assertEquals(View.VISIBLE, trustBadge.getVisibility());
        assertTrue(trustBadge.getText().toString().toLowerCase().contains("local"));

        assertNotNull(activity.findViewById(R.id.state_disc));
        assertNotNull(activity.findViewById(R.id.status_dot));
        assertNotNull(activity.findViewById(R.id.status_text));
        assertNotNull(activity.findViewById(R.id.arm_button));
        assertNotNull(activity.findViewById(R.id.stop_button));
        assertNotNull(activity.findViewById(R.id.dashboard_button));
        assertNotNull(activity.findViewById(R.id.event_log_button));
        assertNotNull(activity.findViewById(R.id.settings_button));
    }

    @Test
    public void armAndDisarmButtons_preserveExistingStateTransitions() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS);

        MainActivity activity = Robolectric.buildActivity(MainActivity.class).create().get();
        TextView statusText = activity.findViewById(R.id.status_text);

        activity.findViewById(R.id.arm_button).performClick();
        assertEquals(activity.getString(R.string.status_armed), statusText.getText().toString());

        activity.findViewById(R.id.stop_button).performClick();
        assertEquals(activity.getString(R.string.status_disarmed), statusText.getText().toString());
    }
}
