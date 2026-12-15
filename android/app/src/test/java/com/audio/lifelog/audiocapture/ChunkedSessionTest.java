package com.audio.lifelog.audiocapture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.RecorderCommand;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.EventType;
import com.audio.lifelog.events.TriggerEventStore;
import com.audio.lifelog.settings.ChunkDuration;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.testing.PartFileName;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * JVM ROTATION EVIDENCE — NOT device evidence. A real coordinator, real app-private files and a
 * real event store are driven by an injected clock and a fake recorder writer. No codec, codec
 * container, Android framework or device clock is claimed. Every assertion reads an output
 * artifact, the command order at the recorder seam, or the store's public query seam.
 */
public class ChunkedSessionTest {
    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    private static final long START = Instant.parse("2026-11-22T13:45:06Z").toEpochMilli();
    private static final long ONE_MINUTE = 60_000L;
    private static final long WEEK = 7L * 24 * 60 * 60 * 1000;

    private RecordingStore store;
    private FakeRecorderBackend backend;
    private FakeRecordingClock clock;

    @Before
    public void setUp() {
        store = new RecordingStore(filesDir.getRoot());
        backend = new FakeRecorderBackend();
        clock = new FakeRecordingClock(START, java.time.ZoneOffset.UTC);
    }

    private TriggerEventStore eventStore() {
        return new TriggerEventStore(filesDir.getRoot(), clock::nowEpochMillis, () -> 50,
                TriggerEventStore.DEFAULT_MAX_ENTRIES, WEEK);
    }

    private AudioCaptureCoordinator coordinator(ChunkDuration duration, TriggerEventStore events) {
        return new AudioCaptureCoordinator(store, backend,
                RecorderConfigurationPolicy.configure(new FakeEncoderCapability(true)), clock,
                DeskTriggerMode.FACE_DOWN_ONLY, FakeContextTagSource.unavailable(),
                duration, events::recordChunkRotated);
    }

    private static List<EventEntry> rotations(TriggerEventStore events) {
        List<EventEntry> matches = new ArrayList<>();
        for (EventEntry entry : events.entries()) {
            if (entry.eventType() == EventType.CHUNK_ROTATED) {
                matches.add(entry);
            }
        }
        return matches;
    }

    private static String metadataJsonFor(File part) throws IOException {
        File metadata = new File(part.getParentFile(),
                part.getName().replace(".opus", ".json"));
        return new String(Files.readAllBytes(metadata.toPath()), StandardCharsets.UTF_8);
    }

    private void advanceToElapsedMinute(long elapsedMinutes) {
        clock.advanceBy(START + elapsedMinutes * ONE_MINUTE - clock.nowEpochMillis());
    }

    @Test
    public void defaultThirtyMinuteSession_rotatesAtTheBoundaryAndKeepsItsSessionId()
            throws Exception {
        assertEquals("the setting from ticket 01 is the boundary source",
                ChunkDuration.MINUTES_30, Settings.defaults().chunkDuration());
        TriggerEventStore events = eventStore();
        AudioCaptureCoordinator subject = coordinator(Settings.defaults().chunkDuration(), events);

        subject.handle(RecorderCommand.START, "lecture-1");
        advanceToElapsedMinute(29);
        subject.onClockTick();
        assertEquals("no early rotation", 1, backend.startedFiles().size());

        advanceToElapsedMinute(30);
        subject.onClockTick();

        assertEquals(2, backend.startedFiles().size());
        assertEquals("the old part closes before the next part opens",
                Arrays.asList("start", "stop", "start"), backend.commands());
        File first = backend.startedFiles().get(0);
        File second = backend.startedFiles().get(1);
        assertEquals("lecture-1", PartFileName.sessionIdOf(first));
        assertEquals("rotation must stay inside the logical session",
                PartFileName.sessionIdOf(first), PartFileName.sessionIdOf(second));
        assertTrue("the closed part is still on disk", first.isFile());
        assertTrue("the opened part is on disk", second.isFile());
        assertTrue(metadataJsonFor(first).contains("\"sessionId\": \"lecture-1\""));
        assertTrue("the closed part is exactly 30 minutes",
                metadataJsonFor(first).contains("\"duration\": 1800"));
        assertEquals(1, rotations(events).size());
        assertEquals("lecture-1 part 2", rotations(events).get(0).details());
    }

    @Test
    public void sixtyMinuteChoice_movesTheBoundaryToSixtyMinutes() throws Exception {
        TriggerEventStore events = eventStore();
        AudioCaptureCoordinator subject = coordinator(ChunkDuration.MINUTES_60, events);

        subject.handle(RecorderCommand.START, "lecture-2");
        advanceToElapsedMinute(30);
        subject.onClockTick();
        advanceToElapsedMinute(59);
        subject.onClockTick();
        assertEquals("30 and 59 minutes are too early for the 60-minute choice", 1,
                backend.startedFiles().size());

        advanceToElapsedMinute(60);
        subject.onClockTick();

        assertEquals(2, backend.startedFiles().size());
        assertTrue("the closed part covers the full 60 minutes",
                metadataJsonFor(backend.startedFiles().get(0))
                        .contains("\"duration\": 3600"));
        assertEquals("lecture-2 part 2", rotations(events).get(0).details());
    }

    @Test
    public void off_neverRotatesAcrossAFourHourSession() throws Exception {
        TriggerEventStore events = eventStore();
        AudioCaptureCoordinator subject = coordinator(ChunkDuration.OFF, events);

        subject.handle(RecorderCommand.START, "lecture-3");
        for (long minutes : new long[] {30, 60, 120, 240}) {
            advanceToElapsedMinute(minutes);
            subject.onClockTick();
            assertEquals("Off must not open a second part at " + minutes + " minutes", 1,
                    backend.startedFiles().size());
        }

        subject.handle(RecorderCommand.STOP, "lecture-3");
        assertEquals(1, backend.stops());
        assertTrue(metadataJsonFor(backend.startedFiles().get(0))
                .contains("\"duration\": 14400"));
        assertTrue("no rotation event without rotation", events.entries().isEmpty());
    }

    @Test
    public void threeHourSession_rotatesAtEveryBoundaryWithAllPartsLinked() throws Exception {
        TriggerEventStore events = eventStore();
        AudioCaptureCoordinator subject = coordinator(ChunkDuration.MINUTES_30, events);

        subject.handle(RecorderCommand.START, "lecture-4");
        for (int rotation = 1; rotation <= 5; rotation++) {
            advanceToElapsedMinute(30L * rotation);
            subject.onClockTick();
        }
        subject.handle(RecorderCommand.STOP, "lecture-4");

        assertEquals("six 30-minute parts in three hours", 6, backend.startedFiles().size());
        assertEquals("the final part closes on STOP", 6, backend.stops());
        assertEquals(5, rotations(events).size());
        for (int index = 0; index < 6; index++) {
            File part = backend.startedFiles().get(index);
            assertEquals("every part carries the one session id",
                    "lecture-4", PartFileName.sessionIdOf(part));
            assertTrue("every part has bytes: " + part, part.length() > 0);
            String json = metadataJsonFor(part);
            assertTrue(json.contains("\"sessionId\": \"lecture-4\""));
            assertTrue(json.contains("\"fileSize\": " + part.length()));
        }
        List<String> details = new ArrayList<>();
        for (EventEntry entry : rotations(events)) {
            details.add(entry.details());
        }
        assertEquals(Arrays.asList("lecture-4 part 2", "lecture-4 part 3",
                "lecture-4 part 4", "lecture-4 part 5", "lecture-4 part 6"), details);
        assertEquals("six parts and six companion JSON files", 12,
                store.directory().listFiles().length);
    }

    @Test
    public void rotation_appendsOneStructuredEventThroughTheStorePublicSeam() throws Exception {
        TriggerEventStore events = eventStore();
        AudioCaptureCoordinator subject = coordinator(ChunkDuration.MINUTES_30, events);

        subject.handle(RecorderCommand.START, "lecture-5");
        advanceToElapsedMinute(30);
        subject.onClockTick();

        assertEquals(1, events.entries().size());
        EventEntry entry = events.entries().get(0);
        assertEquals(EventType.CHUNK_ROTATED, entry.eventType());
        assertEquals("the injected clock stamps the event", START + 30 * ONE_MINUTE,
                entry.timestampUtc());
        File log = new File(new File(filesDir.getRoot(), "logs"), "trigger_events.jsonl");
        String line = new String(Files.readAllBytes(log.toPath()), StandardCharsets.UTF_8);
        assertTrue(line.contains("\"eventType\":\"CHUNK_ROTATED\""));
        assertTrue(line.contains("\"details\":\"lecture-5 part 2\""));
    }

    @Test
    public void twoProducersSharingOneStore_keepBothRotationEvents() {
        TriggerEventStore events = eventStore();
        AudioCaptureCoordinator first = coordinator(ChunkDuration.MINUTES_30, events);
        FakeRecorderBackend secondBackend = new FakeRecorderBackend();
        AudioCaptureCoordinator second = new AudioCaptureCoordinator(store, secondBackend,
                RecorderConfigurationPolicy.configure(new FakeEncoderCapability(true)), clock,
                DeskTriggerMode.FACE_DOWN_ONLY, FakeContextTagSource.unavailable(),
                ChunkDuration.MINUTES_30, events::recordChunkRotated);

        first.handle(RecorderCommand.START, "lecture-A");
        second.handle(RecorderCommand.START, "lecture-B");
        advanceToElapsedMinute(30);
        first.onClockTick();
        second.onClockTick();

        assertEquals("one owner of the append seam must not clobber the other producer", 2,
                rotations(events).size());
        assertEquals("lecture-A part 2", rotations(events).get(0).details());
        assertEquals("lecture-B part 2", rotations(events).get(1).details());
    }

    @Test
    public void suspendedTime_doesNotCountTowardTheThirtyMinuteBoundary() {
        TriggerEventStore events = eventStore();
        AudioCaptureCoordinator subject = coordinator(ChunkDuration.MINUTES_30, events);

        subject.handle(RecorderCommand.START, "lecture-6");
        advanceToElapsedMinute(20);
        subject.handle(RecorderCommand.PAUSE, "lecture-6");
        advanceToElapsedMinute(80);
        subject.onClockTick();
        assertEquals("a suspended session must not rotate", 1, backend.startedFiles().size());

        subject.handle(RecorderCommand.RESUME, "lecture-6");
        advanceToElapsedMinute(90);
        subject.onClockTick();
        assertEquals("only captured time reaches the boundary", 2, backend.startedFiles().size());
        assertEquals(1, rotations(events).size());
        assertEquals(Arrays.asList("start", "pause", "resume", "stop", "start"),
                backend.commands());
    }

    @Test
    public void aClockJumpWithNoIntermediateTick_keepsOneHonestPart() throws Exception {
        TriggerEventStore events = eventStore();
        AudioCaptureCoordinator subject = coordinator(ChunkDuration.MINUTES_30, events);

        subject.handle(RecorderCommand.START, "lecture-7");
        advanceToElapsedMinute(90);
        subject.onClockTick();
        subject.handle(RecorderCommand.STOP, "lecture-7");

        // A rotation needs a tick. The only tick here is at 90 minutes, so that is where the
        // part closes; inventing three backdated 30-minute files would misrepresent the audio
        // the backend actually wrote into the one 90-minute file. Production ticks arrive with
        // each sensor batch, normally well inside a boundary.
        assertEquals("one late rotation at the only tick", 2,
                backend.startedFiles().size());
        assertEquals(1, rotations(events).size());
        assertEquals("lecture-7 part 2", rotations(events).get(0).details());
        assertTrue(metadataJsonFor(backend.startedFiles().get(0))
                .contains("\"duration\": 5400"));
        assertTrue("the newly opened part has captured no time yet",
                metadataJsonFor(backend.startedFiles().get(1))
                        .contains("\"duration\": 0"));
    }
}
