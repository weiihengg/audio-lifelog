package com.audio.lifelog.dashboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.media.MediaPlayer;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowMediaPlayer;
import org.robolectric.shadows.util.DataSource;

import java.io.File;
import java.nio.file.Files;

/**
 * Framework observation on the JVM: a real MediaPlayer, driven only through the production
 * adapter's public API, is prepared from a filesystem path and seeks. The shadow supplies
 * duration/position — it does not decode the part.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class AndroidMediaPlayerControlTest {
    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    @Test
    public void realMediaPlayerThroughShadow_preparesFromPathAndSeeks() throws Exception {
        File part = filesDir.newFile("LIFELOG_20261122_134506_ses-1_part01.opus");
        Files.write(part.toPath(), new byte[256]);
        String path = part.getAbsolutePath();
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(path),
                new ShadowMediaPlayer.MediaInfo(90_000, 0));

        AndroidMediaPlayerControl control = new AndroidMediaPlayerControl();
        ShadowMediaPlayer shadow = shadowOf(control.mediaPlayer());
        control.setDataSource(path);
        control.prepare();
        control.start();

        assertEquals(90_000, control.getDuration());
        assertEquals(DataSource.toDataSource(path), shadow.getDataSource());
        control.seekTo(60_000);
        assertEquals("a scrub must reach MediaPlayer.seekTo", 60_000, shadow.getPendingSeek());
        shadow.setCurrentPosition(60_000);
        assertEquals(60_000, control.getCurrentPosition());
        assertTrue(control.isPlaying());

        control.release();
    }
}
