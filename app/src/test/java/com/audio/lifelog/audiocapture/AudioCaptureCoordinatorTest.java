package com.audio.lifelog.audiocapture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.media.MediaRecorder;

import com.audio.lifelog.debounce.RecorderCommand;
import com.audio.lifelog.settings.ChunkDuration;
import com.audio.lifelog.settings.DeskTriggerMode;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Coordinator seam: fake clock in, fake recorder/writer out, real files on disk. Every assertion
 * crosses a public interface; no private field or framework shadow is used.
 */
public class AudioCaptureCoordinatorTest {
    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    private static final long START = Instant.parse("2026-11-22T13:45:06Z").toEpochMilli();
    private static final long ONE_MINUTE = 60_000L;
    private static final long ONE_HOUR = 60 * ONE_MINUTE;

    private RecordingStore store;
    private FakeRecorderBackend backend;
    private FakeRecordingClock clock;

    @Before
    public void setUp() {
        store = new RecordingStore(filesDir.getRoot());
        backend = new FakeRecorderBackend();
        clock = new FakeRecordingClock(START, ZoneOffset.UTC);
    }

    // These pre-existing codec/pause assertions were written against the v0.0.1 60-minute
    // rollover; the 30-minute default and the Off choice are exercised in ChunkedSessionTest.
    private AudioCaptureCoordinator coordinator(boolean opusAvailable) {
        return coordinator(opusAvailable, DeskTriggerMode.FACE_DOWN_ONLY,
                new FakeContextTagSource("Studio_5G", "Charging (plugged in)"));
    }

    private AudioCaptureCoordinator coordinator(boolean opusAvailable, DeskTriggerMode mode,
            ContextTagSource tags) {
        return new AudioCaptureCoordinator(store, backend,
                RecorderConfigurationPolicy.configure(new FakeEncoderCapability(opusAvailable)),
                clock, mode, tags, ChunkDuration.MINUTES_60, (session, part) -> { });
    }

    @Test
    public void withoutStart_noRecorderCommandTouchesTheBackend() {
        AudioCaptureCoordinator subject = coordinator(true);

        subject.handle(RecorderCommand.PAUSE, "ses-7");
        subject.handle(RecorderCommand.RESUME, "ses-7");
        subject.handle(RecorderCommand.STOP, "ses-7");
        subject.onClockTick();

        assertTrue(backend.startedFiles().isEmpty());
        assertEquals(0, backend.stops());
        assertEquals(0, store.directory().listFiles().length);
    }

    @Test
    public void start_appliesVoiceRecognitionConfigAndContractFileName() {
        AudioCaptureCoordinator subject = coordinator(true);

        subject.handle(RecorderCommand.START, "ses-7");

        assertEquals(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                backend.configuration().audioSource());
        assertEquals(MediaRecorder.OutputFormat.OGG, backend.configuration().outputFormat());
        assertEquals(MediaRecorder.AudioEncoder.OPUS, backend.configuration().audioEncoder());
        assertEquals(16000, backend.configuration().sampleRateHz());
        assertEquals(1, backend.configuration().channelCount());
        assertEquals(32000, backend.configuration().bitrateBps());
        assertEquals(Arrays.asList(new File(store.directory(),
                        "LIFELOG_20261122_134506_ses-7_part01.opus")),
                backend.startedFiles());
        assertEquals("nothing outside the private directory", 1,
                filesDir.getRoot().listFiles().length);
    }

    @Test
    public void missingOemOpusEncoder_fallsBackToAacLcWithSameSpeechSettings() throws Exception {
        AudioCaptureCoordinator subject = coordinator(false);

        subject.handle(RecorderCommand.START, "ses-8");

        assertEquals(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                backend.configuration().audioSource());
        assertEquals(MediaRecorder.OutputFormat.MPEG_4, backend.configuration().outputFormat());
        assertEquals(MediaRecorder.AudioEncoder.AAC, backend.configuration().audioEncoder());
        assertEquals(16000, backend.configuration().sampleRateHz());
        assertEquals(32000, backend.configuration().bitrateBps());
        clock.advanceBy(ONE_MINUTE);
        subject.handle(RecorderCommand.STOP, "ses-8");
        String json = metadataJsonFor(backend.startedFiles().get(0));
        assertTrue("metadata must name the real codec", json.contains("\"codec\": \"aac-lc\""));
    }

    @Test
    public void fallbackRecord_keepsOpusNameButCodecOfReportsAacMpeg4() throws Exception {
        AudioCaptureCoordinator subject = coordinator(false);

        subject.handle(RecorderCommand.START, "ses-9");
        clock.advanceBy(ONE_MINUTE);
        subject.handle(RecorderCommand.STOP, "ses-9");

        File part = backend.startedFiles().get(0);
        PartMetadata metadata = subject.lastPartMetadata();
        assertEquals("the v0.0.1 naming contract keeps .opus even on the AAC-LC fallback path",
                "LIFELOG_20261122_134506_ses-9_part01.opus", part.getName());
        assertTrue(part.getName().endsWith(".opus"));
        assertEquals(RecordingCodec.AAC_LC_MPEG4, store.codecOf(metadata));
        assertEquals("aac-lc", store.codecOf(metadata).codecLabel());
        assertEquals("mpeg-4", store.codecOf(metadata).containerLabel());
        String json = metadataJsonFor(part);
        assertTrue("persisted codec must agree with the authoritative codecOf seam: " + json,
                json.contains("\"codec\": \"" + store.codecOf(metadata).codecLabel() + "\""));
        assertTrue("container must be authoritative in metadata, not guessed from the suffix: "
                + json, json.contains("\"container\": \"mpeg-4\""));
        assertEquals("a consumer holding only the companion JSON gets the same answer",
                RecordingCodec.AAC_LC_MPEG4, store.codecOf(metadataFileFor(part)));
    }

    @Test
    public void pauseResume_finalizesWithPauseCountDurationAndRealFileSize() throws Exception {
        AudioCaptureCoordinator subject = coordinator(true);
        subject.handle(RecorderCommand.START, "ses-7");
        clock.advanceBy(10_000);
        subject.handle(RecorderCommand.PAUSE, "ses-7");
        clock.advanceBy(5_000);
        subject.handle(RecorderCommand.RESUME, "ses-7");
        clock.advanceBy(10_000);
        subject.handle(RecorderCommand.STOP, "ses-7");

        assertEquals(1, backend.pauses());
        assertEquals(1, backend.resumes());
        assertEquals(1, backend.stops());
        File part = backend.startedFiles().get(0);
        String json = metadataJsonFor(part);
        assertTrue(json.contains("\"duration\": 20"));
        assertTrue(json.contains("\"pauseCount\": 1"));
        assertTrue(json.contains("\"fileSize\": " + Files.size(part.toPath())));
        assertEquals(Files.size(part.toPath()), subject.lastPartMetadata().fileSizeBytes());
    }

    @Test
    public void sixtyMinuteContinuousSession_rollsIntoPart02() throws Exception {
        AudioCaptureCoordinator subject = coordinator(true);
        subject.handle(RecorderCommand.START, "ses-7");

        clock.advanceBy(59 * ONE_MINUTE);
        subject.onClockTick();
        assertEquals("no early rollover", 1, backend.startedFiles().size());

        clock.advanceBy(ONE_MINUTE);
        subject.onClockTick();

        assertEquals("60 minutes must open exactly one additional part", 2,
                backend.startedFiles().size());
        assertEquals("LIFELOG_20261122_134506_ses-7_part01.opus",
                backend.startedFiles().get(0).getName());
        assertEquals("LIFELOG_20261122_144506_ses-7_part02.opus",
                backend.startedFiles().get(1).getName());
        assertEquals("rollover closes part01; part02 is still open", 1, backend.stops());

        clock.advanceBy(10 * ONE_MINUTE);
        subject.handle(RecorderCommand.STOP, "ses-7");

        assertEquals("final stop closes part02", 2, backend.stops());
        for (File part : backend.startedFiles()) {
            assertEquals(store.directory(), part.getParentFile());
            assertTrue("each part must have companion metadata", metadataFileFor(part).exists());
        }
        String first = metadataJsonFor(backend.startedFiles().get(0));
        String second = metadataJsonFor(backend.startedFiles().get(1));
        assertTrue("first part must be exactly 60 minutes: " + first,
                first.contains("\"duration\": 3600"));
        assertTrue("second part carries the post-rollover time: " + second,
                second.contains("\"duration\": 600"));
        assertNotNull(subject.lastPartMetadata());
    }

    @Test
    public void suspendedTime_doesNotTriggerRollover() {
        AudioCaptureCoordinator subject = coordinator(true);
        subject.handle(RecorderCommand.START, "ses-7");
        clock.advanceBy(30 * ONE_MINUTE);
        subject.handle(RecorderCommand.PAUSE, "ses-7");
        clock.advanceBy(90 * ONE_MINUTE);
        subject.onClockTick();
        assertEquals("a paused session must not roll over", 1, backend.startedFiles().size());
    }

    @Test
    public void metadata_isAtomicAndHasNoTempResidueAfterRollover() throws Exception {
        AudioCaptureCoordinator subject = coordinator(true);
        subject.handle(RecorderCommand.START, "ses-7");
        clock.advanceBy(ONE_HOUR);
        subject.onClockTick();
        subject.handle(RecorderCommand.STOP, "ses-7");

        File[] files = store.directory().listFiles();
        assertNotNull(files);
        assertEquals("two parts + two metadata files, no temp files", 4, files.length);
        for (File file : files) {
            assertFalse(file.getName().endsWith(".tmp"));
            assertTrue("unexpected file " + file.getName(),
                    file.getName().endsWith(".opus") || file.getName().endsWith(".json"));
        }
    }

    @Test
    public void finalizedPart_persistsAllThreeCapturedContextTags() throws Exception {
        AudioCaptureCoordinator subject = coordinator(true, DeskTriggerMode.FACE_UP_DESK,
                new FakeContextTagSource("Studio_5G", "Charging (plugged in)"));

        subject.handle(RecorderCommand.START, "ses-ctx");
        clock.advanceBy(ONE_MINUTE);
        subject.handle(RecorderCommand.STOP, "ses-ctx");

        String json = metadataJsonFor(backend.startedFiles().get(0));
        assertEquals("orientation comes from the trigger's settings record, not a literal",
                "FACE_UP_DESK", MetadataJson.optionalStringField(json, "orientationMode"));
        assertEquals("Studio_5G", MetadataJson.optionalStringField(json, "networkName"));
        assertEquals("Charging (plugged in)",
                MetadataJson.optionalStringField(json, "batteryImpact"));
        assertEquals(SessionContext.of("Studio_5G", "FACE_UP_DESK", "Charging (plugged in)"),
                subject.lastPartMetadata().context());
    }

    @Test
    public void finalizedPart_whenNetworkUnavailable_persistsExplicitSentinelNotBlank()
            throws Exception {
        String sentinel = FakeContextTagSource.PERMISSION_SENTINEL;
        AudioCaptureCoordinator subject = coordinator(true, DeskTriggerMode.FACE_DOWN_ONLY,
                new FakeContextTagSource(sentinel, "On battery (unplugged)"));

        subject.handle(RecorderCommand.START, "ses-ctx");
        clock.advanceBy(ONE_MINUTE);
        subject.handle(RecorderCommand.STOP, "ses-ctx");

        String json = metadataJsonFor(backend.startedFiles().get(0));
        assertEquals(sentinel, MetadataJson.optionalStringField(json, "networkName"));
        assertEquals("FACE_DOWN_ONLY", MetadataJson.optionalStringField(json, "orientationMode"));
        assertEquals("On battery (unplugged)",
                MetadataJson.optionalStringField(json, "batteryImpact"));
        assertFalse("a blank network field is never an acceptable capture",
                MetadataJson.optionalStringField(json, "networkName").isEmpty());
    }

    private File metadataFileFor(File part) {
        return store.metadataFileFor(part);
    }

    private String metadataJsonFor(File part) throws IOException {
        return new String(Files.readAllBytes(metadataFileFor(part).toPath()),
                StandardCharsets.UTF_8);
    }
}
