package com.audio.lifelog.eventlog;

import com.audio.lifelog.events.TriggerEventStore;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Objects;

/**
 * Writes one readable text snapshot of the event log into app-private storage. This is an
 * export artifact, not a second log: it is written only from text the viewer already derived
 * from {@code TriggerEventStore.entries()} and is never read back as a data source.
 */
public final class EventLogExportWriter {
    public static final String EXPORT_FILE_NAME = "event_log_export.txt";

    private final File destination;

    public EventLogExportWriter(File filesDir) {
        Objects.requireNonNull(filesDir, "filesDir");
        this.destination = new File(new File(filesDir, TriggerEventStore.DIRECTORY_NAME),
                EXPORT_FILE_NAME);
    }

    public File destination() {
        return destination;
    }

    public File write(String text) {
        Objects.requireNonNull(text, "text");
        File directory = destination.getParentFile();
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IllegalStateException("cannot create " + directory);
        }
        try {
            Files.write(destination.toPath(), text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + destination, e);
        }
        return destination;
    }
}
