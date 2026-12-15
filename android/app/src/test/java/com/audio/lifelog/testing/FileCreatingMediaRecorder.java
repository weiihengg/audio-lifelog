package com.audio.lifelog.testing;

import android.media.MediaRecorder;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowMediaRecorder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Test-only framework double: Robolectric's MediaRecorder shadow records setters but never
 * creates the output file and does not intercept pause/resume, so the real RecordingStore would
 * have nothing to size on stop. This shadow creates an empty file at the configured path and logs
 * the four recorder commands. It encodes no audio and claims no codec evidence; it exists only so
 * JVM tests can exercise the live file-wiring path end to end.
 */
@Implements(MediaRecorder.class)
public class FileCreatingMediaRecorder extends ShadowMediaRecorder {
    public static final List<String> COMMANDS = new ArrayList<>();

    public static void resetCommands() {
        COMMANDS.clear();
    }

    @Implementation
    protected void start() {
        COMMANDS.add("start");
        String path = getOutputPath();
        if (path != null) {
            try {
                Files.createFile(new File(path).toPath());
            } catch (IOException ignored) {
                // already present, or the path is not writable: leave the framework to report it
            }
        }
        super.start();
    }

    @Implementation
    protected void pause() {
        COMMANDS.add("pause");
    }

    @Implementation
    protected void resume() {
        COMMANDS.add("resume");
    }

    @Implementation
    protected void stop() {
        COMMANDS.add("stop");
        super.stop();
    }
}
