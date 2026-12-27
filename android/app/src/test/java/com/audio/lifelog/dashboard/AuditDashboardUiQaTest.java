package com.audio.lifelog.dashboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;

import com.audio.lifelog.R;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.ui.WaveformScrubView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowMediaPlayer;
import org.robolectric.shadows.util.DataSource;

import java.io.File;
import java.util.concurrent.Executor;

/**
 * UI/UX QA suite for the Android playback deck: playing vs paused vs error feedback, real voice
 * waveform scrubber rendering, honest empty-waveform fallback, tabular time, and calm header.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class AuditDashboardUiQaTest {
    private RecordingStore store;

    @Before
    public void setUp() {
        store = new RecordingStore(RuntimeEnvironment.getApplication().getFilesDir());
        File[] existing = store.directory().listFiles();
        if (existing != null) {
            for (File file : existing) {
                assertTrue(file.delete());
            }
        }
        WaveformTestActivity.nextEnvelope = WaveformEnvelope.empty();
    }

    @Test
    public void playbackState_showsPlayingPausedAndNeverOverwritesHeaderWithCodecJargon()
            throws Exception {
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-wave", 1, 90, 512, true);
        ShadowMediaPlayer.addMediaInfo(
                DataSource.toDataSource(session.partFile().getAbsolutePath()),
                new ShadowMediaPlayer.MediaInfo(90_000, 0));
        WaveformTestActivity.nextEnvelope = WaveformEnvelope.ofPeaks(
                new float[]{0.1f, 0.8f, 0.9f, 0.0f, 0.5f, 0.2f});

        AuditDashboardActivity activity = Robolectric.buildActivity(WaveformTestActivity.class)
                .setup().get();
        ListView list = activity.findViewById(R.id.session_list);
        list.performItemClick(list.getAdapter().getView(0, null, list), 0,
                list.getAdapter().getItemId(0));
        shadowOf(Looper.getMainLooper()).idle();

        WaveformScrubView scrub = activity.findViewById(R.id.scrub_seek);
        TextView status = activity.findViewById(R.id.dashboard_status);
        TextView stateLabel = activity.findViewById(R.id.playback_state_label);
        TextView codecLabel = activity.findViewById(R.id.playback_codec_label);
        TextView positionLabel = activity.findViewById(R.id.position_label);
        Button playBtn = activity.findViewById(R.id.play_button);
        Button pauseBtn = activity.findViewById(R.id.pause_button);

        assertTrue("decoded waveform loads onto scrubber", scrub.hasWaveform());
        assertEquals(6, scrub.waveform().size());
        assertEquals("Ready", stateLabel.getText().toString());
        assertEquals("0:00 / 1:30", positionLabel.getText().toString());
        assertFalse(scrub.isPlayingVisual());
        assertTrue(codecLabel.getText().toString().contains("opus/ogg"));

        playBtn.performClick();
        assertEquals("Playing", stateLabel.getText().toString());
        assertEquals("Playing", playBtn.getText().toString());
        assertTrue(scrub.isPlayingVisual());
        assertTrue(pauseBtn.isEnabled());
        assertFalse("header must not be overwritten with Codec jargon",
                status.getText().toString().contains("Codec:"));
        assertEquals(activity.getString(R.string.audit_title), status.getText().toString());

        activity.onUserScrub(30_000);
        assertEquals("0:30 / 1:30", positionLabel.getText().toString());
        assertEquals(1f / 3f, scrub.playheadFraction(), 0.01f);

        // Draw smoke check with active waveform and playing playhead
        scrub.measure(
                View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(64, View.MeasureSpec.EXACTLY));
        scrub.layout(0, 0, 320, 64);
        scrub.draw(new Canvas(Bitmap.createBitmap(320, 64, Bitmap.Config.ARGB_8888)));

        pauseBtn.performClick();
        assertEquals("Paused", stateLabel.getText().toString());
        assertEquals("Play", playBtn.getText().toString());
        assertFalse(scrub.isPlayingVisual());
        assertFalse(pauseBtn.isEnabled());
    }

    @Test
    public void prunedSession_showsErrorToneAndHonestUnavailableIndicator() throws Exception {
        DashboardFixtures.pruned(store, "ses-gone", 1);

        AuditDashboardActivity activity = Robolectric.buildActivity(WaveformTestActivity.class)
                .setup().get();
        ListView list = activity.findViewById(R.id.session_list);
        list.performItemClick(list.getAdapter().getView(0, null, list), 0,
                list.getAdapter().getItemId(0));
        shadowOf(Looper.getMainLooper()).idle();

        WaveformScrubView scrub = activity.findViewById(R.id.scrub_seek);
        assertFalse("pruned session never invents waveform bars", scrub.hasWaveform());

        activity.findViewById(R.id.play_button).performClick();
        TextView status = activity.findViewById(R.id.dashboard_status);
        TextView stateLabel = activity.findViewById(R.id.playback_state_label);

        assertEquals(activity.getColor(R.color.lifelog_accent_recording),
                status.getCurrentTextColor());
        assertTrue(status.getText().toString().contains("pruned"));
        assertEquals("Audio pruned", stateLabel.getText().toString());
        assertFalse(scrub.isPlayingVisual());
        assertFalse(activity.findViewById(R.id.pause_button).isEnabled());
    }

    @Test
    public void emptyWaveform_drawsCalmBaselineWithoutCrashing() {
        AuditDashboardActivity activity = Robolectric.buildActivity(WaveformTestActivity.class)
                .create().get();
        WaveformScrubView scrub = activity.findViewById(R.id.scrub_seek);
        assertFalse(scrub.hasWaveform());
        scrub.setMax(100);
        scrub.setProgress(25);
        scrub.setEnabled(true);
        scrub.measure(
                View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(48, View.MeasureSpec.EXACTLY));
        scrub.layout(0, 0, 300, 48);
        scrub.draw(new Canvas(Bitmap.createBitmap(300, 48, Bitmap.Config.ARGB_8888)));
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES, scrub.getImportantForAccessibility());
        assertEquals(activity.getString(R.string.waveform_scrub_description),
                scrub.getContentDescription().toString());
    }

    public static final class WaveformTestActivity extends AuditDashboardActivity {
        static WaveformEnvelope nextEnvelope = WaveformEnvelope.empty();

        @Override
        protected AudioWaveformDecoder createWaveformDecoder() {
            return (file, barCount) -> nextEnvelope;
        }

        @Override
        protected Executor createWaveformExecutor() {
            return Runnable::run;
        }
    }
}
