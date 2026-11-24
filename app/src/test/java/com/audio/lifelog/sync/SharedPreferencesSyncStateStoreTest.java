package com.audio.lifelog.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, not device evidence. Two store instances over the
 * same app-private SharedPreferences file stand in for two process lifetimes; the observation is
 * through {@link SyncStateStore#get}, never through a preference key.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class SharedPreferencesSyncStateStoreTest {
    private Context app;
    private SyncStateStore store;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        store = new SharedPreferencesSyncStateStore(app);
    }

    @Test
    public void freshInstall_hasNoRecordAndReadsAsPending() {
        SyncRecord record = store.get("session-1", 1);

        assertNotNull(record);
        assertEquals(SyncStatus.PENDING, record.status());
    }

    @Test
    public void syncedRecord_survivesANewStoreInstance() {
        store.put(SyncRecord.synced("session-1", 2,
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 1234L));

        SyncRecord reloaded = new SharedPreferencesSyncStateStore(app).get("session-1", 2);

        assertEquals(SyncStatus.SYNCED, reloaded.status());
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                reloaded.audioSha256());
        assertEquals(1234L, reloaded.updatedAtMillis());
    }

    @Test
    public void failedRecord_survivesANewStoreInstanceWithItsReason() {
        store.put(SyncRecord.failed("session-1", 1, "TIMEOUT", 5678L));

        SyncRecord reloaded = new SharedPreferencesSyncStateStore(app).get("session-1", 1);

        assertEquals(SyncStatus.FAILED, reloaded.status());
        assertEquals("TIMEOUT", reloaded.detail());
        assertEquals("", reloaded.audioSha256());
        assertEquals(5678L, reloaded.updatedAtMillis());
    }

    @Test
    public void replacingSyncedWithFailed_leavesNoStaleDigest() {
        store.put(SyncRecord.synced("session-1", 1, "digest", 10L));
        store.put(SyncRecord.failed("session-1", 1, "DIGEST_MISMATCH", 20L));

        SyncRecord reloaded = new SharedPreferencesSyncStateStore(app).get("session-1", 1);

        assertEquals(SyncStatus.FAILED, reloaded.status());
        assertEquals("DIGEST_MISMATCH", reloaded.detail());
        assertEquals("", reloaded.audioSha256());
    }

    @Test
    public void recordsForDifferentParts_areIndependent() {
        store.put(SyncRecord.synced("session-1", 1, "digest-a", 10L));
        store.put(SyncRecord.failed("session-1", 2, "TIMEOUT", 20L));

        assertEquals(SyncStatus.SYNCED, store.get("session-1", 1).status());
        assertEquals(SyncStatus.FAILED, store.get("session-1", 2).status());
        assertEquals(SyncStatus.PENDING, store.get("session-2", 1).status());
    }

    @Test
    public void all_onFreshInstallIsEmpty() {
        assertTrue(store.all().isEmpty());
    }

    @Test
    public void all_listsEveryStoredPartSoTheWorkerCanSkipSyncedOnes() {
        store.put(SyncRecord.synced("session-1", 1, "digest", 10L));
        store.put(SyncRecord.failed("session-2", 2, "TIMEOUT", 20L));

        java.util.List<SyncRecord> records = store.all();

        assertEquals("only stored parts appear; PENDING parts have no record", 2, records.size());
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (SyncRecord record : records) {
            keys.add(record.sessionId() + "#" + record.partNumber());
        }
        assertTrue(keys.contains("session-1#1"));
        assertTrue(keys.contains("session-2#2"));
    }
}
