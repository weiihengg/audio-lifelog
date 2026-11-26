package com.audio.lifelog.dashboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.audiocapture.MetadataJson;
import com.audio.lifelog.audiocapture.RecordingCodec;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.audiocapture.SessionContext;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

/** Read seam: every finalized part on disk becomes one row with its own artifact-derived facts. */
public class FinalizedSessionScannerTest {
    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    private static final long OLD_START = Instant.parse("2026-11-22T09:15:00Z").toEpochMilli();
    private static final long NEW_START = Instant.parse("2026-11-22T13:45:06Z").toEpochMilli();

    private RecordingStore store;

    @Before
    public void setUp() {
        store = new RecordingStore(filesDir.getRoot());
    }

    private File writePart(long start, String sessionId, int part, long durationSeconds,
            int sizeBytes, boolean opus) throws Exception {
        return DashboardFixtures.finalized(store, start, sessionId, part, durationSeconds,
                sizeBytes, opus, 2).partFile();
    }

    @Test
    public void scan_listsEveryFinalizedPartWithTimestampDurationAndSize() throws Exception {
        writePart(OLD_START, "ses-1", 1, 1800, 2048, true);
        writePart(NEW_START, "ses-2", 1, 3600, 4096, true);

        List<FinalizedSession> sessions = new FinalizedSessionScanner(store).scan();

        assertEquals("newest first", 2, sessions.size());
        FinalizedSession newest = sessions.get(0);
        assertEquals("ses-2", newest.sessionId());
        assertEquals(1, newest.partNumber());
        assertEquals("2026-11-22T13:45:06Z", newest.startIso());
        assertEquals(3600L, newest.durationSeconds());
        assertEquals("size must be the real artifact length", 4096L, newest.sizeBytes());
        assertEquals(RecordingCodec.OPUS_OGG, newest.codec());
        assertEquals("ses-1", sessions.get(1).sessionId());
        assertEquals("2026-11-22T09:15:00Z", sessions.get(1).startIso());
        assertEquals(1800L, sessions.get(1).durationSeconds());
        assertEquals(2048L, sessions.get(1).sizeBytes());
    }

    @Test
    public void scan_partWithoutCompanionJsonIsNotFinalizedAndIsNotListed() throws Exception {
        File open = store.partFile(NEW_START, "ses-open", 1, ZoneOffset.UTC);
        Files.write(open.toPath(), new byte[64]);

        assertTrue(new FinalizedSessionScanner(store).scan().isEmpty());

        writePart(NEW_START, "ses-open", 1, 60, 64, true);
        assertEquals(1, new FinalizedSessionScanner(store).scan().size());
    }

    @Test
    public void scan_capturedContextTagsAreReadFromTheCompanionJson() throws Exception {
        DashboardFixtures.finalizedWithContext(store, "ses-ctx", 1,
                SessionContext.of("Studio_5G", "FACE_UP", "3 percent over 4 hours"));

        FinalizedSession session = new FinalizedSessionScanner(store).scan().get(0);

        assertEquals("Studio_5G", session.networkName());
        assertEquals("FACE_UP", session.orientationMode());
        assertEquals("3 percent over 4 hours", session.batteryImpact());
    }

    @Test
    public void scan_missingContextTagsStayEmptyInsteadOfBeingInvented() throws Exception {
        writePart(NEW_START, "ses-plain", 1, 60, 512, true);

        FinalizedSession session = new FinalizedSessionScanner(store).scan().get(0);

        assertEquals("", session.networkName());
        assertEquals("", session.orientationMode());
        assertEquals("", session.batteryImpact());
    }

    @Test
    public void scan_prunedMetadataStaysAsAHistoricalRowWithoutImplyingAudioIsPresent()
            throws Exception {
        FinalizedSession pruned = DashboardFixtures.pruned(store, "ses-pruned", 1);

        List<FinalizedSession> sessions = new FinalizedSessionScanner(store).scan();

        assertEquals(1, sessions.size());
        FinalizedSession row = sessions.get(0);
        assertEquals("ses-pruned", row.sessionId());
        assertTrue("the flag is carried into the read model", row.audioPruned());
        assertFalse("no audio file remains", row.partFile().isFile());
        assertTrue("the audit JSON remains", row.metadataFile().isFile());
        assertEquals("audio pruned", row.sizeLabel());
        assertEquals(pruned.metadataFile(), row.metadataFile());
    }

    @Test
    public void scan_prunedBadgeFollowsTheRecordedFlagNotAFileProbe() throws Exception {
        FinalizedSession part = DashboardFixtures.finalized(store, "ses-flagged", 1, 60, 512, true);
        String json = new String(Files.readAllBytes(part.metadataFile().toPath()),
                java.nio.charset.StandardCharsets.UTF_8);
        store.writeMetadataAtomic(part.partFile(), MetadataJson.markAudioPruned(json));

        FinalizedSession row = new FinalizedSessionScanner(store).scan().get(0);

        assertTrue("the badge reads recorded state, never file existence (ADR 0005 decision 1)",
                row.audioPruned());
        assertTrue(part.partFile().isFile());
    }

    @Test
    public void scan_metadataWithNoAudioAndNoPrunedFlagIsNotShownAsASession() throws Exception {
        FinalizedSession part = DashboardFixtures.finalized(store, "ses-open", 1, 60, 512, true);
        Files.delete(part.partFile().toPath());

        assertTrue("an unflagged metadata-only file is not a recorded artifact",
                new FinalizedSessionScanner(store).scan().isEmpty());
    }

    @Test
    public void scan_emptyStoreReturnsEmptyListForTheEmptyState() {
        assertTrue(new FinalizedSessionScanner(store).scan().isEmpty());
    }

    @Test
    public void scan_fallbackPartReportsAacFromMetadataDespiteOpusSuffix() throws Exception {
        File part = writePart(NEW_START, "ses-fallback", 1, 120, 128, false);

        FinalizedSession session = new FinalizedSessionScanner(store).scan().get(0);

        assertTrue(part.getName().endsWith(".opus"));
        assertEquals("codec never comes from the filename", RecordingCodec.AAC_LC_MPEG4,
                session.codec());
        assertEquals("aac-lc", MetadataJson.stringField(
                new String(Files.readAllBytes(session.metadataFile().toPath()),
                        StandardCharsets.UTF_8), "codec"));
    }
}
