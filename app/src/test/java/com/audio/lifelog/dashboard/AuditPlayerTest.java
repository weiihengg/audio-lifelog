package com.audio.lifelog.dashboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.audiocapture.RecordingCodec;
import com.audio.lifelog.audiocapture.RecordingStore;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.util.List;

/** Scrub seam through the public player interface; no MediaPlayer internals are mocked here. */
public class AuditPlayerTest {
    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    private RecordingStore store;
    private FakeMediaControl control;
    private AuditPlayer player;

    @Before
    public void setUp() {
        store = new RecordingStore(filesDir.getRoot());
        control = new FakeMediaControl();
        player = new AuditPlayer(control, store);
    }

    @Test
    public void play_opensTheRealPartPathAndPreparesBeforeStarting() throws Exception {
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-1", 1, 90, 512, true);
        control.durationMs = 90_000;

        player.play(session);

        assertEquals(session.partFile().getAbsolutePath(), control.dataSource);
        assertTrue(control.dataSource.endsWith(".opus"));
        assertEquals(1, control.prepares);
        assertEquals(1, control.starts);
        assertTrue(control.preparedBeforeStart);
        assertEquals(RecordingCodec.OPUS_OGG, player.selectedCodec());
    }

    @Test
    public void play_fallbackPartSelectsCodecFromMetadataNotTheOpusSuffix() throws Exception {
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-aac", 1, 90, 512, false);

        player.play(session);

        assertEquals(RecordingCodec.AAC_LC_MPEG4, player.selectedCodec());
        assertEquals("path, never a Uri inferred from the extension",
                session.partFile().getAbsolutePath(), control.dataSource);
    }

    @Test
    public void seekTo_changesPositionAndClampsToDuration() throws Exception {
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-1", 1, 90, 512, true);
        control.durationMs = 90_000;
        player.play(session);

        player.seekTo(60_000);

        assertEquals("the scrub itself moves the observed position", 60_000,
                player.currentPositionMs());
        assertEquals(List.of(60_000), control.seeks);
        assertEquals(90_000, player.durationMs());

        player.seekTo(200_000);
        player.seekTo(-1);
        assertEquals(List.of(60_000, 90_000, 0), control.seeks);
    }

    @Test
    public void pauseAndStop_areForwardedToTheControl() throws Exception {
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-1", 1, 90, 512, true);
        player.play(session);

        player.pause();
        player.stop();

        assertEquals(1, control.pauses);
        assertEquals(2, control.resets); // one before play, one on stop
        assertFalse(player.isPlaying());
    }

    @Test
    public void prepareFailure_doesNotStartPlayback() throws Exception {
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-1", 1, 90, 512, true);
        control.failPrepare = true;

        try {
            player.play(session);
            org.junit.Assert.fail("prepare failure must be visible to the caller");
        } catch (IOException expected) {
            assertTrue(true);
        }
        assertEquals(0, control.starts);
    }
}
