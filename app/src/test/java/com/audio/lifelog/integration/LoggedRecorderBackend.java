package com.audio.lifelog.integration;

import com.audio.lifelog.audiocapture.RecorderBackend;
import com.audio.lifelog.audiocapture.RecorderConfiguration;
import com.audio.lifelog.audiocapture.RecordingClock;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Fake recorder seam that logs the real command sequence and the INJECTED clock reading at each
 * command, so a test can see which simulated cycle produced a pause. It writes deterministic bytes
 * on stop so metadata file-size checks read a genuine file. It writes no encoded audio.
 */
final class LoggedRecorderBackend implements RecorderBackend {
    private static final byte[] PAYLOAD = "lifelog-integration-fake".getBytes(StandardCharsets.UTF_8);

    private final RecordingClock clock;
    private final List<String> commands = new ArrayList<>();
    private final List<Long> commandTimes = new ArrayList<>();
    private final List<File> startedFiles = new ArrayList<>();
    private RecorderConfiguration configuration;
    private File current;

    LoggedRecorderBackend() {
        this(null);
    }

    LoggedRecorderBackend(RecordingClock clock) {
        this.clock = clock;
    }

    @Override
    public void configure(RecorderConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void start(File outputFile) {
        if (configuration == null) {
            throw new IllegalStateException("configure before start");
        }
        log("start");
        startedFiles.add(outputFile);
        current = outputFile;
        try {
            Files.createFile(outputFile.toPath());
        } catch (FileAlreadyExistsException ignored) {
            // idempotent fake
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void pause() {
        log("pause");
    }

    @Override
    public void resume() {
        log("resume");
    }

    @Override
    public void stop() {
        if (current == null) {
            throw new IllegalStateException("stop without an open part");
        }
        log("stop");
        try {
            Files.write(current.toPath(), PAYLOAD);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        current = null;
    }

    private void log(String command) {
        commands.add(command);
        commandTimes.add(clock == null ? -1L : clock.nowEpochMillis());
    }

    List<String> commands() {
        return new ArrayList<>(commands);
    }

    /** Injected-clock epoch millis captured at the moment each command reached the adapter. */
    List<Long> commandTimes() {
        return new ArrayList<>(commandTimes);
    }

    List<File> startedFiles() {
        return new ArrayList<>(startedFiles);
    }
}
