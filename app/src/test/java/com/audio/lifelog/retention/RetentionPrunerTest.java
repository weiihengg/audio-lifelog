package com.audio.lifelog.retention;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.audiocapture.MetadataJson;
import com.audio.lifelog.audiocapture.PartMetadata;
import com.audio.lifelog.audiocapture.RecorderConfiguration;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.settings.RetentionPolicy;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.sync.SyncRecord;
import com.audio.lifelog.sync.SyncStateStore;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JVM observation of pruning through the public store and state seams: real part/metadata files
 * in an app-private test directory, an injected clock and an in-memory transfer store. No device,
 * worker dispatch or wall-clock wait.
 */
public class RetentionPrunerTest {
    private static final long NOW = Instant.parse("2026-11-25T12:00:00Z").toEpochMilli();
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC);
    private static final long HOUR = 3_600_000L;

    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    private RecordingStore store;
    private FakeStateStore stateStore;
    private RetentionPruner pruner;

    @Before
    public void setUp() {
        store = new RecordingStore(filesDir.getRoot());
        stateStore = new FakeStateStore();
        pruner = new RetentionPruner(CLOCK, store);
    }

    @Test
    public void default48Hours_syncedPartJustOlderThanTheWindow_isPrunedAndFlagged() throws Exception {
        Fixture old = fixture("old", 1);
        stateStore.put(SyncRecord.synced("old", 1, "digest-old", NOW - 49 * HOUR));

        pruner.prune(Settings.defaults(), stateStore);

        assertFalse("audio from a verified session is removed", old.part.isFile());
        assertTrue("the companion JSON stays as the audit record", old.metadata.isFile());
        String json = read(old.metadata);
        assertTrue("the pruned fact is explicit on disk", MetadataJson.audioPruned(json));
        assertEquals("old", MetadataJson.stringField(json, "sessionId"));
        assertEquals(1L, MetadataJson.longField(json, "part"));
    }

    @Test
    public void exactBoundary_isPrunedAndYoungerPartIsKept() throws Exception {
        Fixture exact = fixture("exact", 1);
        Fixture younger = fixture("young", 1);
        stateStore.put(SyncRecord.synced("exact", 1, "digest-exact", NOW - 48 * HOUR));
        stateStore.put(SyncRecord.synced("young", 1, "digest-young", NOW - 48 * HOUR + 1));

        pruner.prune(Settings.defaults(), stateStore);

        assertFalse(exact.part.isFile());
        assertTrue(younger.part.isFile());
        assertFalse(MetadataJson.audioPruned(read(younger.metadata)));
    }

    @Test
    public void policy24Hours_prunesAPartThatThe48HourPolicyKeeps() throws Exception {
        Fixture part = fixture("day-old", 1);
        stateStore.put(SyncRecord.synced("day-old", 1, "digest", NOW - 30 * HOUR));
        Settings policy24 = Settings.defaults().toBuilder()
                .retentionPolicy(RetentionPolicy.PURGE_AFTER_24_HOURS).build();

        pruner.prune(policy24, stateStore);

        assertFalse(part.part.isFile());
        assertTrue(MetadataJson.audioPruned(read(part.metadata)));
    }

    @Test
    public void unsyncedAndFailedParts_areNeverPrunedEvenWhenOld() throws Exception {
        Fixture pending = fixture("pending", 1);
        Fixture failed = fixture("failed", 1);
        stateStore.put(SyncRecord.failed("failed", 1, "TIMEOUT", NOW - 200 * HOUR));

        pruner.prune(Settings.defaults(), stateStore);

        assertTrue("pending audio must stay", pending.part.isFile());
        assertTrue("failed audio must stay", failed.part.isFile());
        assertFalse(MetadataJson.audioPruned(read(pending.metadata)));
        assertFalse(MetadataJson.audioPruned(read(failed.metadata)));
    }

    @Test
    public void manualOnly_neverPrunesSyncedAudio() throws Exception {
        Fixture part = fixture("manual", 1);
        stateStore.put(SyncRecord.synced("manual", 1, "digest", NOW - 500 * HOUR));
        Settings manual = Settings.defaults().toBuilder()
                .retentionPolicy(RetentionPolicy.MANUAL_ONLY).build();

        pruner.prune(manual, stateStore);

        assertTrue(part.part.isFile());
        assertFalse(MetadataJson.audioPruned(read(part.metadata)));
    }

    @Test
    public void secondRunChangesNothingAndDoesNotRewriteTheMetadataBytes() throws Exception {
        Fixture part = fixture("twice", 1);
        stateStore.put(SyncRecord.synced("twice", 1, "digest", NOW - 100 * HOUR));
        Settings settings = Settings.defaults();

        pruner.prune(settings, stateStore);
        String afterFirst = read(part.metadata);
        long modified = part.metadata.lastModified();
        pruner.prune(settings, stateStore);

        assertEquals("an idempotent rerun leaves the JSON untouched", afterFirst, read(part.metadata));
        assertEquals("no needless rewrite on the second pass", modified, part.metadata.lastModified());
    }

    @Test
    public void aPartSyncedInTheFuture_isNotPruned() throws Exception {
        Fixture part = fixture("future", 1);
        stateStore.put(SyncRecord.synced("future", 1, "digest", NOW + HOUR));

        pruner.prune(Settings.defaults(), stateStore);

        assertTrue(part.part.isFile());
    }

    @Test
    public void metadataFlagIsRepairedWhenAudioWasAlreadyRemovedByAnEarlierPartialRun()
            throws Exception {
        Fixture part = fixture("partial", 1);
        stateStore.put(SyncRecord.synced("partial", 1, "digest", NOW - 100 * HOUR));
        pruner.prune(Settings.defaults(), stateStore);
        String flagged = read(part.metadata);
        Files.write(part.metadata.toPath(), flagged.replace("\"audio_pruned\": true",
                "\"audio_pruned\": false").getBytes(StandardCharsets.UTF_8));
        assertFalse(MetadataJson.audioPruned(read(part.metadata)));

        pruner.prune(Settings.defaults(), stateStore);

        assertTrue("the historical record regains its explicit pruned flag",
                MetadataJson.audioPruned(read(part.metadata)));
        assertEquals(flagged, read(part.metadata));
    }

    @Test
    public void allCapturedMetadataFieldsSurviveTheFlagUpdate() throws Exception {
        Fixture part = fixture("fields", 1);
        stateStore.put(SyncRecord.synced("fields", 1, "digest", NOW - 100 * HOUR));
        String before = read(part.metadata);

        pruner.prune(Settings.defaults(), stateStore);
        String after = read(part.metadata);

        for (String field : new String[]{"start", "end", "sessionId", "codec", "container",
                "audioSource", "networkName", "orientationMode", "batteryImpact"}) {
            assertEquals("field " + field + " must remain in the audit record",
                    MetadataJson.stringField(before, field), MetadataJson.stringField(after, field));
        }
        for (String field : new String[]{"duration", "pauseCount", "fileSize", "part",
                "sampleRateHz", "channels", "bitrateBps"}) {
            assertEquals("field " + field + " must remain in the audit record",
                    MetadataJson.longField(before, field), MetadataJson.longField(after, field));
        }
    }

    private Fixture fixture(String sessionId, int partNumber) throws Exception {
        long start = NOW - 200 * HOUR;
        File part = store.partFile(start, sessionId, partNumber, ZoneOffset.UTC);
        Files.write(part.toPath(), new byte[]{1, 2, 3, 4});
        RecorderConfiguration configuration = new RecorderConfiguration(
                RecorderConfiguration.AUDIO_SOURCE_VOICE_RECOGNITION,
                RecorderConfiguration.OUTPUT_FORMAT_OGG,
                RecorderConfiguration.AUDIO_ENCODER_OPUS, 16000, 1, 32000);
        PartMetadata metadata = new PartMetadata(sessionId, partNumber, start, start + 60_000L,
                ZoneOffset.UTC, 60L, 0, 4, configuration);
        store.writeMetadataAtomic(part, MetadataJson.serialize(metadata));
        return new Fixture(part, store.metadataFileFor(part));
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static final class Fixture {
        final File part;
        final File metadata;

        Fixture(File part, File metadata) {
            this.part = part;
            this.metadata = metadata;
        }
    }

    /** In-memory store at the public seam; no production storage internals are mocked. */
    private static final class FakeStateStore implements SyncStateStore {
        private final Map<String, SyncRecord> records = new LinkedHashMap<>();

        @Override
        public SyncRecord get(String sessionId, int partNumber) {
            SyncRecord record = records.get(sessionId + "#" + partNumber);
            return record == null ? SyncRecord.pending(sessionId, partNumber) : record;
        }

        @Override
        public List<SyncRecord> all() {
            return new ArrayList<>(records.values());
        }

        @Override
        public void put(SyncRecord record) {
            records.put(record.sessionId() + "#" + record.partNumber(), record);
        }
    }
}
