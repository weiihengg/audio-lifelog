package com.audio.lifelog.audiocapture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Filesystem seam: a real temporary directory stands in for {@code filesDir}. No Android API,
 * MediaRecorder or ContentResolver is involved; every path is observed on disk.
 */
public class RecordingFileStoreTest {
    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    private static final long START = Instant.parse("2026-11-22T13:45:06Z").toEpochMilli();
    private static final long END = Instant.parse("2026-11-22T14:45:06Z").toEpochMilli();

    @Test
    public void naming_followsTheContractForBothParts() {
        assertEquals("LIFELOG_20261122_134506_ses-7_part01.opus",
                RecordingFileNaming.forPart(START, "ses-7", 1, ZoneOffset.UTC));
        assertEquals("LIFELOG_20261122_134506_ses-7_part02.opus",
                RecordingFileNaming.forPart(START, "ses-7", 2, ZoneOffset.UTC));
    }

    @Test
    public void naming_rejectsPathTraversalInSessionId() {
        String name = RecordingFileNaming.forPart(START, "../evil", 1, ZoneOffset.UTC);
        assertFalse("session id must never escape into a parent path", name.contains("/"));
        assertFalse(name.contains(".."));
    }

    @Test
    public void files_areOnlyCreatedUnderFilesDirLifelogRecordings() throws Exception {
        RecordingStore store = new RecordingStore(filesDir.getRoot());
        File part = store.partFile(START, "ses-7", 1, ZoneOffset.UTC);

        assertEquals("lifelog_recordings", part.getParentFile().getName());
        assertEquals(new File(filesDir.getRoot(), "lifelog_recordings"), part.getParentFile());
        File[] atRoot = filesDir.getRoot().listFiles();
        assertEquals("nothing may be written beside the recordings directory", 1, atRoot.length);
        assertEquals("lifelog_recordings", atRoot[0].getName());
        assertTrue(part.getParentFile().isDirectory());
    }

    @Test
    public void metadata_jsonCarriesStartEndDurationPauseCountAndFileSize() {
        RecorderConfiguration configuration =
                RecorderConfigurationPolicy.configure(new FakeEncoderCapability(true));
        PartMetadata metadata = new PartMetadata("ses-7", 1, START, END, ZoneOffset.UTC,
                3600, 2, 4096L, configuration);
        String json = MetadataJson.serialize(metadata);

        assertEquals("\"2026-11-22T13:45:06Z\"", field(json, "start"));
        assertEquals("\"2026-11-22T14:45:06Z\"", field(json, "end"));
        assertEquals("3600", field(json, "duration"));
        assertEquals("2", field(json, "pauseCount"));
        assertEquals("4096", field(json, "fileSize"));
        assertEquals("\"opus\"", field(json, "codec"));
        assertEquals("\"ogg\"", field(json, "container"));
        assertEquals("\"VOICE_RECOGNITION\"", field(json, "audioSource"));
    }

    @Test
    public void metadataWrite_isAtomicAndLeavesNoPartialFile() throws Exception {
        RecordingStore store = new RecordingStore(filesDir.getRoot());
        File part = store.partFile(START, "ses-7", 1, ZoneOffset.UTC);
        File target = new File(part.getParentFile(),
                part.getName().replaceFirst("\\.opus$", ".json"));
        Files.write(target.toPath(), "PREEXISTING".getBytes(StandardCharsets.UTF_8));

        store.writeMetadataAtomic(part, "{\"fileSize\":4096}");

        String written = new String(Files.readAllBytes(target.toPath()), StandardCharsets.UTF_8);
        assertEquals("{\"fileSize\":4096}", written);
        assertFalse("no stale bytes from the previous file may survive", written.contains("PREEXISTING"));
        for (File file : part.getParentFile().listFiles()) {
            assertFalse("a temporary file must never remain after commit: " + file.getName(),
                    file.getName().endsWith(".tmp"));
        }
    }

    @Test
    public void codecOf_comesFromMetadataNotFromTheOpusExtension() {
        PartMetadata opusPart = new PartMetadata("ses-7", 1, START, END, ZoneOffset.UTC,
                60, 0, 4096L,
                RecorderConfigurationPolicy.configure(new FakeEncoderCapability(true)));
        PartMetadata fallbackPart = new PartMetadata("ses-7", 1, START, END, ZoneOffset.UTC,
                60, 0, 4096L,
                RecorderConfigurationPolicy.configure(new FakeEncoderCapability(false)));
        RecordingStore store = new RecordingStore(filesDir.getRoot());

        assertTrue("naming is extension-only and codec-independent",
                store.partFile(START, "ses-7", 1, ZoneOffset.UTC).getName().endsWith(".opus"));
        assertEquals("same suffix, Opus metadata", RecordingCodec.OPUS_OGG,
                store.codecOf(opusPart));
        assertEquals("same suffix, AAC-LC fallback metadata", RecordingCodec.AAC_LC_MPEG4,
                store.codecOf(fallbackPart));
    }

    private static String field(String json, String key) {
        Matcher matcher = Pattern.compile("\"" + key + "\"\\s*:\\s*(\"[^\"]*\"|-?\\d+)")
                .matcher(json);
        assertTrue("missing JSON field " + key, matcher.find());
        return matcher.group(1);
    }
}
