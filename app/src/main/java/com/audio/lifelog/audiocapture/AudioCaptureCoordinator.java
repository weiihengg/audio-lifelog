package com.audio.lifelog.audiocapture;

import com.audio.lifelog.debounce.RecorderCommand;
import com.audio.lifelog.settings.ChunkDuration;
import com.audio.lifelog.settings.DeskTriggerMode;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Turns domain recorder commands into one or more app-private audio parts. It owns pause-aware
 * elapsed time, the configured chunk-limit rotation, and finalization: after the backend closes
 * a part it reads the real file size and commits that part's metadata atomically. This is the
 * field the pure domain module cannot supply. The chosen {@link ChunkDuration} is the only owner
 * of the limit and of the "Off" choice; rotation is reported once through the injected
 * {@link ChunkRotationSink} after the next part is open.
 */
public final class AudioCaptureCoordinator {

    private final RecordingStore store;
    private final RecorderBackend backend;
    private final RecorderConfiguration configuration;
    private final RecordingClock clock;
    /**
     * The mode from the one settings record that also builds the trigger; this coordinator holds
     * only the value handed to it, never a second reader of preferences and never a literal.
     */
    private final DeskTriggerMode triggerMode;
    /** Platform facts sampled at finalization; never a domain decision. */
    private final ContextTagSource contextTags;
    private final ChunkDuration chunkDuration;
    private final ChunkRotationSink rotationSink;

    private String sessionId;
    private int partNumber;
    private File currentPart;
    private long partStartMillis;
    private long lastObservedMillis;
    private long partActiveMillis;
    private int pauseCount;
    private boolean active;
    private boolean paused;
    private PartMetadata lastFinalized;

    public AudioCaptureCoordinator(RecordingStore store, RecorderBackend backend,
            RecorderConfiguration configuration, RecordingClock clock, DeskTriggerMode triggerMode,
            ContextTagSource contextTags, ChunkDuration chunkDuration,
            ChunkRotationSink rotationSink) {
        this.store = Objects.requireNonNull(store, "store");
        this.backend = Objects.requireNonNull(backend, "backend");
        this.configuration = Objects.requireNonNull(configuration, "configuration");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.triggerMode = Objects.requireNonNull(triggerMode, "triggerMode");
        this.contextTags = Objects.requireNonNull(contextTags, "contextTags");
        this.chunkDuration = Objects.requireNonNull(chunkDuration, "chunkDuration");
        this.rotationSink = Objects.requireNonNull(rotationSink, "rotationSink");
    }

    /** The domain's recorder commands, including the session id they were emitted for. */
    public void handle(RecorderCommand command, String commandSessionId) {
        Objects.requireNonNull(command, "command");
        long now = clock.nowEpochMillis();
        switch (command) {
            case START:
                if (!active) {
                    sessionId = commandSessionId;
                    active = true;
                    partNumber = 1;
                    openPart(now);
                }
                break;
            case PAUSE:
                if (active && !paused) {
                    advanceTo(now);
                    paused = true;
                    pauseCount++;
                    backend.pause();
                }
                break;
            case RESUME:
                if (active && paused) {
                    paused = false;
                    lastObservedMillis = now;
                    backend.resume();
                }
                break;
            case STOP:
                if (active) {
                    advanceTo(now);
                    closePart(now);
                    clearSession();
                }
                break;
            default:
                throw new AssertionError(command);
        }
    }

    /**
     * Time probe for the recorder service's timer ticks. Rotation is checked here because
     * elapsed time is the only thing a clock can change without a domain command. A single tick
     * that jumps several limits closes one part and opens the next: the clock is the cadence
     * owner, and a fake clock drives one boundary per tick in the multi-hour simulations.
     */
    public void onClockTick() {
        if (!active || paused) {
            return;
        }
        long now = clock.nowEpochMillis();
        advanceTo(now);
        if (!rotationDue()) {
            return;
        }
        closePart(now);
        partNumber++;
        openPart(now);
        rotationSink.onChunkRotated(sessionId, partNumber);
    }

    private boolean rotationDue() {
        return chunkDuration.isChunkingEnabled()
                && partActiveMillis >= chunkDuration.limitMillis();
    }

    /** Metadata of the most recently closed part, including its measured file size. */
    public PartMetadata lastPartMetadata() {
        return lastFinalized;
    }

    private void advanceTo(long now) {
        if (!active) {
            return;
        }
        if (!paused && now > lastObservedMillis) {
            partActiveMillis += now - lastObservedMillis;
        }
        lastObservedMillis = now;
    }

    private void openPart(long now) {
        currentPart = store.partFile(now, sessionId, partNumber, clock.zone());
        partStartMillis = now;
        partActiveMillis = 0;
        pauseCount = 0;
        lastObservedMillis = now;
        backend.configure(configuration);
        backend.start(currentPart);
    }

    private void closePart(long now) {
        backend.stop();
        long fileSize;
        try {
            fileSize = store.fileSizeBytes(currentPart);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot size " + currentPart, e);
        }
        // The only production PartMetadata construction: compose the three context tags here, at
        // the file-commit boundary, so a real recording can never persist the missing defaults.
        SessionContext context = SessionContext.of(
                contextTags.networkName(), triggerMode.name(), contextTags.batteryImpact());
        lastFinalized = new PartMetadata(sessionId, partNumber, partStartMillis, now, clock.zone(),
                TimeUnit.MILLISECONDS.toSeconds(partActiveMillis), pauseCount, fileSize,
                configuration, context);
        try {
            store.writeMetadataAtomic(currentPart, MetadataJson.serialize(lastFinalized));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write metadata for " + currentPart, e);
        }
    }

    private void clearSession() {
        active = false;
        paused = false;
        sessionId = null;
        currentPart = null;
        partNumber = 0;
        partActiveMillis = 0;
        pauseCount = 0;
    }
}
