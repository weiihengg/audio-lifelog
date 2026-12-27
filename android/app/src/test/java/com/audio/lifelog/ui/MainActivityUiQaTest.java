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

import com.audio.lifelog.R;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.glyph.LifelogGlyphToyService;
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

import java.util.List;

/**
 * UI/UX QA gate tests for MainActivity accessibility, plain-English live summaries,
 * true microphone-state honesty, and Nothing Glyph Toy manifest wiring.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class MainActivityUiQaTest {

    @Test
    public void stateDiscAndGlyphBar_announceTrueMicrophoneStateToTalkBack() {
        LifelogStatusBus.publish(LifelogStatusSnapshot.disarmed(DeskTriggerMode.FACE_UP_OR_DOWN));
        MainActivity activity = Robolectric.buildActivity(MainActivity.class)
                .create().start().resume().get();

        View disc = activity.findViewById(R.id.state_disc);
        View matrix = activity.findViewById(R.id.glyph_matrix);
        View bar = activity.findViewById(R.id.glyph_bar);

        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, matrix.getImportantForAccessibility());
        assertNotNull(disc.getContentDescription());
        assertTrue(disc.getContentDescription().toString().toLowerCase().contains("disarm"));
        assertNotNull(bar.getContentDescription());
        assertFalse(bar.getContentDescription().toString().isEmpty());

        LifelogStatusBus.publish(new LifelogStatusSnapshot(
                State.RECORDING,
                DeskTriggerMode.FACE_UP_OR_DOWN,
                false, true,
                false, false,
                "Face-down", true,
                true, 3.0, 3.0));
        assertTrue(disc.getContentDescription().toString().toLowerCase().contains("record"));
        String recordingBarDesc = bar.getContentDescription().toString().toLowerCase();
        assertTrue(recordingBarDesc.contains("mic"));

        LifelogStatusBus.publish(new LifelogStatusSnapshot(
                State.SUSPENDED,
                DeskTriggerMode.FACE_UP_OR_DOWN,
                false, true,
                false, false,
                "Face-up", false,
                true, 0.0, 3.0));
        assertTrue(disc.getContentDescription().toString().toLowerCase().contains("suspend"));

        // Restore clean disarmed state for subsequent tests.
        LifelogStatusBus.publish(LifelogStatusSnapshot.disarmed(DeskTriggerMode.FACE_UP_OR_DOWN));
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
