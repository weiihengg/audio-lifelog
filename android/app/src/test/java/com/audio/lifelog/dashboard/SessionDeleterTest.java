package com.audio.lifelog.dashboard;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.audio.lifelog.audiocapture.RecordingCodec;
import com.audio.lifelog.audiocapture.RecordingStore;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;

/** Filesystem half of deletion: only app-private artifacts may be removed. */
public class SessionDeleterTest {
    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    @Test
    public void delete_removesBothThePartAndItsCompanionJson() throws Exception {
        RecordingStore store = new RecordingStore(filesDir.getRoot());
        FinalizedSession session = DashboardFixtures.finalized(store, "ses-7", 1, 60, 128, true);

        SessionDeleter.Deletion result = new SessionDeleter(store).delete(session);

        assertTrue(result.audioDeleted());
        assertTrue(result.metadataDeleted());
        assertFalse(session.partFile().exists());
        assertFalse(session.metadataFile().exists());
        assertFalse("no temporary file may be left behind",
                Files.list(store.directory().toPath()).findAny().isPresent());
    }

    @Test
    public void deleteOfAPrunedPart_removesOnlyTheRemainingMetadataAndReportsComplete()
            throws Exception {
        RecordingStore store = new RecordingStore(filesDir.getRoot());
        FinalizedSession pruned = DashboardFixtures.pruned(store, "ses-pruned", 1);

        SessionDeleter.Deletion result = new SessionDeleter(store).delete(pruned);

        assertTrue(result.complete());
        assertTrue(result.metadataDeleted());
        assertFalse(pruned.metadataFile().exists());
    }

    @Test
    public void delete_rejectsAPartOutsideTheAppPrivateDirectory() throws Exception {
        RecordingStore store = new RecordingStore(filesDir.getRoot());
        File foreign = new File(filesDir.getRoot(), "elsewhere.opus");
        Files.write(foreign.toPath(), new byte[16]);
        File insideMetadata = store.metadataFileFor(
                store.partFile(0L, "ses-x", 1, java.time.ZoneOffset.UTC));
        FinalizedSession foreignSession = new FinalizedSession(foreign, insideMetadata,
                "ses-x", 1, "2026-11-22T13:45:06Z", 60, 16, RecordingCodec.OPUS_OGG);

        try {
            new SessionDeleter(store).delete(foreignSession);
            fail("a path outside lifelog_recordings must never be deleted");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("outside"));
        }
        assertTrue(foreign.isFile());
    }
}
