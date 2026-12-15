package com.audio.lifelog.audiocapture;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Fake writer/recorder seam. It records the configuration actually applied and writes a
 * deterministic payload to the real output file on stop, so metadata file-size assertions read a
 * genuine file length. It does NOT encode audio: the bytes are filler, not Ogg/Opus or AAC, and
 * no test here claims to probe a real codec. An encoded-file probe requires a device.
 */
final class FakeRecorderBackend implements RecorderBackend {
    private static final int PAYLOAD_BYTES = 4096;

    private final List<File> started = new ArrayList<>();
    private final List<String> commands = new ArrayList<>();
    private RecorderConfiguration configuration;
    private File current;
    private int pauses;
    private int resumes;
    private int stops;

    FakeRecorderBackend() {
    }

    @Override
    public void configure(RecorderConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void start(File outputFile) {
        current = outputFile;
        started.add(outputFile);
        commands.add("start");
        try {
            Files.createFile(outputFile.toPath());
        } catch (FileAlreadyExistsException ignored) {
            // rewriting an existing part path is not expected, but harmless for the fake
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void pause() {
        commands.add("pause");
        pauses++;
    }

    @Override
    public void resume() {
        commands.add("resume");
        resumes++;
    }

    @Override
    public void stop() {
        if (current == null || configuration == null) {
            throw new IllegalStateException("stop/prepare without an open part");
        }
        commands.add("stop");
        stops++;
        byte[] payload = new byte[PAYLOAD_BYTES];
        try (FileOutputStream out = new FileOutputStream(current)) {
            out.write(payload);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        current = null;
    }

    RecorderConfiguration configuration() {
        return configuration;
    }

    List<File> startedFiles() {
        return started;
    }

    /** Command order at the recorder seam, including a stop→start pair across a rotation. */
    List<String> commands() {
        return commands;
    }

    int pauses() {
        return pauses;
    }

    int resumes() {
        return resumes;
    }

    int stops() {
        return stops;
    }
}
