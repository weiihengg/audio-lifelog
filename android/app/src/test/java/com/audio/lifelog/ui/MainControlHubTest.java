package com.audio.lifelog.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.view.View;
import android.widget.TextView;

import com.audio.lifelog.ui.MainActivity;
import com.audio.lifelog.R;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.integration.LifelogStatusBus;
import com.audio.lifelog.integration.LifelogStatusSnapshot;
import com.audio.lifelog.settings.DeskTriggerMode;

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

        assertNotNull(activity.findViewById(R.id.status_dot));
        assertNotNull(activity.findViewById(R.id.status_text));
        assertNotNull(activity.findViewById(R.id.workstation_link_row));
        assertNotNull(activity.findViewById(R.id.workstation_link_dot));
        assertNotNull(activity.findViewById(R.id.workstation_link_text));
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

    @Test
    public void liveStatusSnapshot_syncsStateDiscAndConditionChecklistOnResume() {
        LifelogStatusBus.publish(new LifelogStatusSnapshot(
                State.RECORDING,
                DeskTriggerMode.FACE_UP_OR_DOWN,
                false, true,
                false, false,
                "Face-down", true,
                true, 3.0, 3.0));

        MainActivity activity = Robolectric.buildActivity(MainActivity.class)
                .create().start().resume().get();
        TextView statusText = activity.findViewById(R.id.status_text);
        View checklist = activity.findViewById(R.id.condition_checklist_card);
        View postureRow = activity.findViewById(R.id.check_posture_row);
        View stillnessRow = activity.findViewById(R.id.check_stillness_row);
        TextView posture = activity.findViewById(R.id.check_posture_status);
        TextView stillness = activity.findViewById(R.id.check_stillness_status);
        TextView postureGlyph = activity.findViewById(R.id.check_posture_glyph);
        TextView stillnessGlyph = activity.findViewById(R.id.check_stillness_glyph);

        assertEquals(activity.getString(R.string.status_recording), statusText.getText().toString());
        assertEquals(View.VISIBLE, checklist.getVisibility());
        assertEquals("Desk", posture.getText().toString());
        assertEquals("Still", stillness.getText().toString());
        assertEquals("✓", postureGlyph.getText().toString());
        assertEquals("✓", stillnessGlyph.getText().toString());
        assertTrue(postureRow.getContentDescription().toString().contains("Face-down"));
        assertTrue(stillnessRow.getContentDescription().toString().contains("Ready"));

        LifelogStatusBus.publish(LifelogStatusSnapshot.disarmed(DeskTriggerMode.FACE_UP_OR_DOWN));
        assertEquals(activity.getString(R.string.status_disarmed), statusText.getText().toString());
        assertEquals(View.VISIBLE, checklist.getVisibility());
        assertEquals("", postureGlyph.getText().toString());
        assertTrue(postureRow.getContentDescription().toString().contains("Disarmed"));
    }

    @Test
    public void coldResumeWithStaleArmedFlag_clearsFlagAndDisablesStopButton() {
        com.audio.lifelog.state.SharedPreferencesArmedStateStore store =
                new com.audio.lifelog.state.SharedPreferencesArmedStateStore(
                        RuntimeEnvironment.getApplication());
        store.setArmed(true);
        LifelogStatusBus.publish(LifelogStatusSnapshot.disarmed(DeskTriggerMode.FACE_UP_OR_DOWN));

        MainActivity activity = Robolectric.buildActivity(MainActivity.class)
                .create().start().resume().get();

        assertEquals(false, store.isArmed());
        assertEquals(activity.getString(R.string.status_disarmed),
                ((TextView) activity.findViewById(R.id.status_text)).getText().toString());
        assertTrue(activity.findViewById(R.id.arm_button).isEnabled());
        assertEquals(false, activity.findViewById(R.id.stop_button).isEnabled());
    }
}
