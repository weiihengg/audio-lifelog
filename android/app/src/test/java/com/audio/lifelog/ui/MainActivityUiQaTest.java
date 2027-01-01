package com.audio.lifelog.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.view.View;
import android.widget.TextView;

import com.audio.lifelog.R;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.glyph.LifelogGlyphToyService;
import com.audio.lifelog.integration.LifelogStatusBus;
import com.audio.lifelog.integration.LifelogStatusSnapshot;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.sync.WorkstationLinkBus;
import com.audio.lifelog.sync.WorkstationLinkSnapshot;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.util.List;

/**
 * UI/UX QA gate tests for MainActivity accessibility, calm typographic status without simulated
 * on-screen LED matrices (#112), live workstation link indicator (#114), and Nothing Glyph Toy
 * manifest wiring.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class MainActivityUiQaTest {

    @Test
    public void typographicStatusAndWorkstationLink_announceLiveStateToTalkBack() {
        LifelogStatusBus.publish(LifelogStatusSnapshot.disarmed(DeskTriggerMode.FACE_UP_OR_DOWN));
        WorkstationLinkBus.resetForTest();

        MainActivity activity = Robolectric.buildActivity(MainActivity.class)
                .create().start().resume().get();

        View statusDot = activity.findViewById(R.id.status_dot);
        TextView statusText = activity.findViewById(R.id.status_text);
        TextView modeCaption = activity.findViewById(R.id.mode_caption);
        View linkRow = activity.findViewById(R.id.workstation_link_row);
        TextView linkText = activity.findViewById(R.id.workstation_link_text);

        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, statusDot.getImportantForAccessibility());
        assertNotNull(linkRow);
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, linkText.getAccessibilityLiveRegion());
        assertTrue(statusText.getText().toString().toLowerCase().contains("disarm"));
        assertTrue(linkText.getText().toString().toLowerCase().contains("not paired"));

        LifelogStatusBus.publish(new LifelogStatusSnapshot(
                State.RECORDING,
                DeskTriggerMode.FACE_UP_OR_DOWN,
                true, true,
                true, false,
                "Face-down", true,
                true, 3.0, 3.0));
        assertTrue(statusText.getText().toString().toLowerCase().contains("record"));
        assertTrue(modeCaption.getText().toString().toLowerCase().contains("capturing"));

        // #112: Single-row light boxes show semantic green + ✓ when satisfied, with TalkBack labels.
        int green = activity.getColor(R.color.lifelog_accent_synced);
        int red = activity.getColor(R.color.lifelog_accent_recording);
        int[] rowIds = {
                R.id.check_wifi_row,
                R.id.check_motion_row,
                R.id.check_posture_row,
                R.id.check_stillness_row,
                R.id.check_private_row,
                R.id.check_mic_row
        };
        int[] dotIds = {
                R.id.check_wifi_dot,
                R.id.check_motion_dot,
                R.id.check_posture_dot,
                R.id.check_stillness_dot,
                R.id.check_private_dot,
                R.id.check_mic_dot
        };
        int[] glyphIds = {
                R.id.check_wifi_glyph,
                R.id.check_motion_glyph,
                R.id.check_posture_glyph,
                R.id.check_stillness_glyph,
                R.id.check_private_glyph,
                R.id.check_mic_glyph
        };
        int[] statusIds = {
                R.id.check_wifi_status,
                R.id.check_motion_status,
                R.id.check_posture_status,
                R.id.check_stillness_status,
                R.id.check_private_status,
                R.id.check_mic_status
        };
        String[] expectedLabels = {"Wi-Fi", "Motion", "Desk", "Still", "Private", "Mic"};
        for (int i = 0; i < statusIds.length; i++) {
            View row = activity.findViewById(rowIds[i]);
            View dot = activity.findViewById(dotIds[i]);
            TextView glyph = activity.findViewById(glyphIds[i]);
            TextView tv = activity.findViewById(statusIds[i]);
            assertNotNull(row);
            assertNotNull(dot);
            assertNotNull(glyph);
            assertNotNull(tv);
            assertEquals(expectedLabels[i], tv.getText().toString());
            assertTrue("Expected green or blocked color on " + expectedLabels[i],
                    tv.getCurrentTextColor() == green || tv.getCurrentTextColor() == red);
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, dot.getImportantForAccessibility());
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, glyph.getImportantForAccessibility());
            assertNotNull(row.getContentDescription());
        }
        assertEquals(green, ((TextView) activity.findViewById(R.id.check_wifi_status)).getCurrentTextColor());
        assertEquals(green, ((TextView) activity.findViewById(R.id.check_motion_status)).getCurrentTextColor());
        assertEquals(green, ((TextView) activity.findViewById(R.id.check_posture_status)).getCurrentTextColor());
        assertEquals(green, ((TextView) activity.findViewById(R.id.check_stillness_status)).getCurrentTextColor());
        assertEquals("✓", ((TextView) activity.findViewById(R.id.check_wifi_glyph)).getText().toString());

        WorkstationLinkBus.publish(WorkstationLinkSnapshot.transferring(1000L));
        assertTrue(linkText.getText().toString().toLowerCase().contains("syncing"));

        WorkstationLinkBus.publish(WorkstationLinkSnapshot.connected("v0.0.10 · 11 ms", 2000L));
        assertTrue(linkText.getText().toString().toLowerCase().contains("connected"));

        WorkstationLinkBus.publish(WorkstationLinkSnapshot.offline("timeout", 3000L));
        assertTrue(linkText.getText().toString().toLowerCase().contains("offline"));

        // Restore clean state for subsequent tests.
        LifelogStatusBus.publish(LifelogStatusSnapshot.disarmed(DeskTriggerMode.FACE_UP_OR_DOWN));
        WorkstationLinkBus.resetForTest();
    }

    @Test
    public void nothingGlyphToyService_isExportedWithToyIntentAndAodSupport() throws Exception {
        PackageManager pm = RuntimeEnvironment.getApplication().getPackageManager();
        ComponentName component = new ComponentName(
                RuntimeEnvironment.getApplication(), LifelogGlyphToyService.class);
        ServiceInfo info = pm.getServiceInfo(component, PackageManager.GET_META_DATA);

        assertTrue("LifelogGlyphToyService must be exported for Glyph OS binding", info.exported);
        assertNotNull(info.metaData);
        assertEquals("1", String.valueOf(info.metaData.get("com.nothing.glyph.toy.aod_support")));

        Intent toyIntent = new Intent("com.nothing.glyph.action.TOY");
        toyIntent.setPackage(RuntimeEnvironment.getApplication().getPackageName());
        List<ResolveInfo> resolved = pm.queryIntentServices(toyIntent, 0);
        assertFalse("Manifest must advertise com.nothing.glyph.action.TOY", resolved.isEmpty());
    }
}
