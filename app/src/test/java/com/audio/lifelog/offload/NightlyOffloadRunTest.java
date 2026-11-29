package com.audio.lifelog.offload;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.audiocapture.MetadataJson;
import com.audio.lifelog.audiocapture.PartMetadata;
import com.audio.lifelog.audiocapture.RecorderConfiguration;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.dashboard.FinalizedSession;
import com.audio.lifelog.dashboard.FinalizedSessionScanner;
import com.audio.lifelog.retention.RetentionPruner;
import com.audio.lifelog.settings.RetentionPolicy;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.WorkstationAddress;
import com.audio.lifelog.sync.FileSha256;
import com.audio.lifelog.sync.RetryPolicy;
import com.audio.lifelog.sync.Sleeper;
import com.audio.lifelog.sync.SyncCoordinator;
import com.audio.lifelog.sync.SyncJob;
import com.audio.lifelog.sync.SyncRecord;
import com.audio.lifelog.sync.SyncStateStore;
import com.audio.lifelog.sync.SyncStatus;
import com.audio.lifelog.sync.SyncTarget;
import com.audio.lifelog.sync.SyncTransport;
import com.audio.lifelog.sync.SyncTransportException;
import com.audio.lifelog.sync.TransportTimeoutException;
import com.audio.lifelog.sync.UploadRequest;
import com.audio.lifelog.sync.UploadResponse;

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
 * Pure JVM observation of the nightly run through the task-6 transport/state seams and the
 * injected scheduler resolver. No socket, router, mDNS responder, phone or overnight wait.
 */
public class NightlyOffloadRunTest {
    private static final String AUDIO = "abc";
    private static final String AUDIO_SHA =
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final long START = Instant.parse("2026-11-22T13:45:06Z").toEpochMilli();
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-11-23T01:00:00Z"), ZoneOffset.UTC);

    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    private RecordingStore recordingStore;
    private FakeTransport transport;
    private FakeStateStore stateStore;
    private FakeServiceResolver resolver;
    private FakeSleeper sleeper;
    private SyncCoordinator coordinator;
    private NightlyOffloadRun run;

    @Before
    public void setUp() {
        recordingStore = new RecordingStore(filesDir.getRoot());
        transport = new FakeTransport();
        stateStore = new FakeStateStore();
        resolver = new FakeServiceResolver();
        sleeper = new FakeSleeper();
        coordinator = new SyncCoordinator(transport, stateStore, RetryPolicy.bounded(3, 25),
                sleeper, CLOCK);
        run = new NightlyOffloadRun(CLOCK, new RetentionPruner(CLOCK, recordingStore));
    }

    @Test
    public void nightlySyncDisabled_uploadsNothingAndNeverDiscovers() {
        FinalizedSession part = finalized("session-1", 1);
        transport.script(verified(part));
        List<FinalizedSession> sessions = List.of(part);

        OffloadOutcome outcome = run.run(settings(false, false), sessions,
                stateStore, resolver, coordinator);

        assertFalse(outcome.enabled());
        assertEquals(0, outcome.attempted());
        assertEquals(0, transport.attempts());
        assertFalse("no discovery when the policy is off", resolver.called);
    }

    @Test
    public void manualRun_overridesOnlyTheNightlyGateAndStillNeedsVerifiedTransfer() {
        FinalizedSession part = finalized("session-1", 1);
        transport.script(verified(part));
        List<FinalizedSession> sessions = List.of(part);

        OffloadOutcome outcome = run.run(settings(false, false), sessions,
                stateStore, resolver, coordinator, true);

        assertTrue("a user-initiated offload is not blocked by the nightly toggle",
                outcome.enabled());
        assertEquals(1, outcome.attempted());
        assertEquals(1, transport.attempts());
        assertEquals(SyncStatus.SYNCED, stateStore.get("session-1", 1).status());
    }

    @Test
    public void manualRun_skipsAlreadySyncedPartsLikeTheNightlyRun() {
        FinalizedSession part = finalized("session-1", 1);
        transport.script(verified(part));
        stateStore.put(SyncRecord.synced("session-1", 1, AUDIO_SHA, 10L));
        List<FinalizedSession> sessions = List.of(part);

        OffloadOutcome outcome = run.run(settings(false, false), sessions,
                stateStore, resolver, coordinator, true);

        assertEquals(0, outcome.attempted());
        assertEquals(0, transport.attempts());
        assertFalse(resolver.called);
        assertEquals(SyncStatus.SYNCED, stateStore.get("session-1", 1).status());
        assertNotNull(outcome);
    }

    @Test
    public void noUnsyncedParts_uploadsNothingAndNeverDiscovers() {
        FinalizedSession part = finalized("session-1", 1);
        transport.script(verified(part));
        stateStore.put(SyncRecord.synced("session-1", 1, AUDIO_SHA, 10L));
        List<FinalizedSession> sessions = List.of(part);

        OffloadOutcome outcome = run.run(settings(true, false), sessions,
                stateStore, resolver, coordinator);

        assertEquals(0, outcome.attempted());
        assertEquals(0, transport.attempts());
        assertFalse(resolver.called);
        assertEquals(SyncStatus.SYNCED, stateStore.get("session-1", 1).status());
    }

    @Test
    public void alreadySyncedSkipped_pendingAndFailedUploadedThenVerified() throws Exception {
        FinalizedSession p1 = finalized("session-1", 1);
        FinalizedSession p2 = finalized("session-1", 2);
        FinalizedSession p3 = finalized("session-1", 3);
        transport.script(verified(p2), verified(p3));
        stateStore.put(SyncRecord.synced("session-1", 1, "old-digest", 10L));
        stateStore.put(SyncRecord.failed("session-1", 3, "TIMEOUT", 11L));
        List<FinalizedSession> sessions = List.of(p1, p2, p3);

        OffloadOutcome outcome = run.run(settings(true, false), sessions,
                stateStore, resolver, coordinator);

        assertEquals(2, outcome.attempted());
        assertEquals(2, outcome.synced());
        assertEquals(0, outcome.failed());
        assertEquals(2, transport.attempts());
        assertEquals(SyncStatus.SYNCED, stateStore.get("session-1", 1).status());
        assertEquals("an already-synced part is never re-uploaded", "old-digest",
                stateStore.get("session-1", 1).audioSha256());
        assertEquals(SyncStatus.SYNCED, stateStore.get("session-1", 2).status());
        assertEquals(SyncStatus.SYNCED, stateStore.get("session-1", 3).status());
        assertEquals(AUDIO_SHA, stateStore.get("session-1", 3).audioSha256());
        assertEquals("token comes from the one settings record", "local-secret",
                transport.lastRequest().token());
    }

    @Test
    public void manualOverride_winsOverDiscoveryAndIsNeverQueried() {
        FinalizedSession part = finalized("session-1", 1);
        transport.script(verified(part));
        resolver.result = SyncTarget.of("192.168.1.99", 9000);
        List<FinalizedSession> sessions = List.of(part);

        OffloadOutcome outcome = run.run(settings(true, false), sessions,
                stateStore, resolver, coordinator);

        assertEquals(1, outcome.synced());
        assertFalse("a manual host/port must take precedence", resolver.called);
        assertEquals("192.168.1.20", transport.lastRequest().host());
        assertEquals(8765, transport.lastRequest().port());
    }

    @Test
    public void automaticMode_usesDiscoveredTarget() {
        FinalizedSession part = finalized("session-1", 1);
        transport.script(verified(part));
        resolver.result = SyncTarget.of("192.168.1.99", 9000);
        List<FinalizedSession> sessions = List.of(part);

        OffloadOutcome outcome = run.run(settings(true, true), sessions,
                stateStore, resolver, coordinator);

        assertEquals(1, outcome.synced());
        assertTrue("automatic mode must discover", resolver.called);
        assertEquals("192.168.1.99", transport.lastRequest().host());
        assertEquals(9000, transport.lastRequest().port());
    }

    @Test
    public void unresolvedAutomaticTarget_failsClosedWithoutAnyUpload() {
        FinalizedSession part = finalized("session-1", 1);
        transport.script(verified(part));
        List<FinalizedSession> sessions = List.of(part);

        OffloadOutcome outcome = run.run(settings(true, true), sessions,
                stateStore, resolver, coordinator);

        assertEquals(0, transport.attempts());
        assertEquals(1, outcome.failed());
        assertEquals(0, outcome.synced());
        assertTrue(outcome.needsRetry());
        assertEquals(SyncStatus.FAILED, stateStore.get("session-1", 1).status());
        assertEquals("ADDRESS_UNRESOLVED", stateStore.get("session-1", 1).detail());
    }

    @Test
    public void timeout_retriesWithInjectedBackoffAndNeverMarksSynced() {
        transport.script(new TransportTimeoutException("read timed out"),
                new TransportTimeoutException("read timed out"),
                new TransportTimeoutException("read timed out"));
        List<FinalizedSession> sessions = List.of(finalized("session-1", 1));

        OffloadOutcome outcome = run.run(settings(true, false), sessions,
                stateStore, resolver, coordinator);

        assertEquals(3, transport.attempts());
        assertEquals(List.of(25L, 50L), sleeper.events());
        assertEquals(1, outcome.failed());
        assertEquals(0, outcome.synced());
        assertTrue(outcome.needsRetry());
        assertEquals(SyncStatus.FAILED, stateStore.get("session-1", 1).status());
        assertEquals("TIMEOUT", stateStore.get("session-1", 1).detail());
    }

    @Test
    public void verifiedResponseWithMismatchedDigest_neverMarksSynced() {
        FinalizedSession part = finalized("session-1", 1);
        transport.script(UploadResponse.of(200, "verified",
                "0000000000000000000000000000000000000000000000000000000000000000",
                metadataSha256(part)));
        List<FinalizedSession> sessions = List.of(part);

        OffloadOutcome outcome = run.run(settings(true, false), sessions,
                stateStore, resolver, coordinator);

        assertEquals(1, outcome.failed());
        assertEquals(SyncStatus.FAILED, stateStore.get("session-1", 1).status());
        assertEquals("DIGEST_MISMATCH", stateStore.get("session-1", 1).detail());
    }

    @Test
    public void emptyToken_failsClosedBeforeAnyUpload() {
        FinalizedSession part = finalized("session-1", 1);
        transport.script(verified(part));
        Settings noToken = Settings.defaults().toBuilder()
                .workstation(WorkstationAddress.manual("192.168.1.20", 8765)).build();
        List<FinalizedSession> sessions = List.of(part);

        OffloadOutcome outcome = run.run(noToken, sessions,
                stateStore, resolver, coordinator);

        assertEquals(0, transport.attempts());
        assertEquals(1, outcome.failed());
        assertEquals(SyncStatus.FAILED, stateStore.get("session-1", 1).status());
        assertEquals("TOKEN_NOT_CONFIGURED", stateStore.get("session-1", 1).detail());
    }

    @Test
    public void injectedClock_stampsTheOutcomeAndTheSyncedRecord() {
        FinalizedSession part = finalized("session-1", 1);
        transport.script(verified(part));
        List<FinalizedSession> sessions = List.of(part);

        OffloadOutcome outcome = run.run(settings(true, false), sessions,
                stateStore, resolver, coordinator);

        assertEquals(CLOCK.millis(), outcome.runAtMillis());
        assertEquals(CLOCK.millis(), stateStore.get("session-1", 1).updatedAtMillis());
        assertEquals("offload tests pin pruning off to isolate transfer behaviour",
                RetentionPolicy.MANUAL_ONLY, settings(true, false).retentionPolicy());
        assertNotNull(outcome);
    }

    @Test
    public void run_prunesSyncedAudioEvenWhenNothingIsLeftToUpload() throws Exception {
        FinalizedSession part = finalized("session-1", 1);
        stateStore.put(SyncRecord.synced("session-1", 1, AUDIO_SHA, 10L));
        Settings policy24 = settings(true, false).toBuilder()
                .retentionPolicy(RetentionPolicy.PURGE_AFTER_24_HOURS).build();

        run.run(policy24, List.of(part), stateStore, resolver, coordinator);

        assertFalse("verified audio older than the window is removed", part.partFile().isFile());
        String json = new String(Files.readAllBytes(part.metadataFile().toPath()),
                StandardCharsets.UTF_8);
        assertTrue(MetadataJson.audioPruned(json));
        assertEquals(0, transport.attempts());
    }

    @Test
    public void run_neverPrunesAnUnsyncedOrFailedPart() throws Exception {
        FinalizedSession pending = finalized("session-1", 1);
        FinalizedSession failed = finalized("session-1", 2);
        transport.script(verified(pending), verified(failed));
        stateStore.put(SyncRecord.failed("session-1", 2, "TIMEOUT", 10L));
        Settings policy24 = settings(true, false).toBuilder()
                .retentionPolicy(RetentionPolicy.PURGE_AFTER_24_HOURS).build();

        run.run(policy24, List.of(pending, failed), stateStore, resolver, coordinator);

        assertTrue(pending.partFile().isFile());
        assertTrue(failed.partFile().isFile());
    }

    @Test
    public void run_skipsPrunedHistoricalRowsInsteadOfRetryingMissingAudio() throws Exception {
        FinalizedSession part = finalized("session-1", 1);
        String json = new String(Files.readAllBytes(part.metadataFile().toPath()),
                StandardCharsets.UTF_8);
        recordingStore.writeMetadataAtomic(part.partFile(), MetadataJson.markAudioPruned(json));
        Files.delete(part.partFile().toPath());
        FinalizedSession pruned = new FinalizedSessionScanner(recordingStore).scan().get(0);
        assertTrue(pruned.audioPruned());

        OffloadOutcome outcome = run.run(settings(true, false), List.of(pruned),
                stateStore, resolver, coordinator);

        assertEquals(0, outcome.attempted());
        assertEquals(0, transport.attempts());
        assertEquals(SyncStatus.PENDING, stateStore.get("session-1", 1).status());
    }

    private Settings settings(boolean enabled, boolean automatic) {
        WorkstationAddress address = automatic
                ? WorkstationAddress.automatic()
                : WorkstationAddress.manual("192.168.1.20", 8765);
        return Settings.defaults().toBuilder()
                .nightlySyncEnabled(enabled)
                .workstation(address)
                .preSharedToken("local-secret")
                .retentionPolicy(RetentionPolicy.MANUAL_ONLY)
                .build();
    }

    private FinalizedSession finalized(String sessionId, int part) {
        try {
            long start = START + part;
            File partFile = recordingStore.partFile(start, sessionId, part, ZoneOffset.UTC);
            Files.write(partFile.toPath(), AUDIO.getBytes(StandardCharsets.UTF_8));
            RecorderConfiguration configuration = new RecorderConfiguration(
                    RecorderConfiguration.AUDIO_SOURCE_VOICE_RECOGNITION,
                    RecorderConfiguration.OUTPUT_FORMAT_OGG,
                    RecorderConfiguration.AUDIO_ENCODER_OPUS, 16000, 1, 32000);
            PartMetadata metadata = new PartMetadata(sessionId, part, start, start + 60_000L,
                    ZoneOffset.UTC, 60L, 0, AUDIO.length(), configuration);
            recordingStore.writeMetadataAtomic(partFile, MetadataJson.serialize(metadata));
            return new FinalizedSessionScanner(recordingStore).scan().stream()
                    .filter(s -> s.sessionId().equals(sessionId) && s.partNumber() == part)
                    .findFirst().orElseThrow();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static UploadResponse verified(FinalizedSession part) {
        return UploadResponse.of(200, "verified", AUDIO_SHA, metadataSha256(part));
    }

    private static String metadataSha256(FinalizedSession part) {
        try {
            return FileSha256.hex(part.metadataFile());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class FakeTransport implements SyncTransport {
        private final List<Object> script = new ArrayList<>();
        private int attempts;
        private UploadRequest lastRequest;

        void script(Object... results) {
            for (Object result : results) {
                script.add(result);
            }
        }

        @Override
        public UploadResponse upload(UploadRequest request) throws SyncTransportException {
            attempts++;
            lastRequest = request;
            if (attempts > script.size()) {
                throw new AssertionError("unexpected transport call " + attempts);
            }
            Object result = script.get(attempts - 1);
            if (result instanceof Exception) {
                throw (SyncTransportException) result;
            }
            return (UploadResponse) result;
        }

        int attempts() {
            return attempts;
        }

        UploadRequest lastRequest() {
            if (lastRequest == null) {
                throw new AssertionError("no upload happened");
            }
            return lastRequest;
        }
    }

    private static final class FakeStateStore implements SyncStateStore {
        private final Map<String, SyncRecord> records = new LinkedHashMap<>();

        private static String key(String id, int part) {
            return id + "#" + part;
        }

        @Override
        public SyncRecord get(String sessionId, int partNumber) {
            SyncRecord record = records.get(key(sessionId, partNumber));
            return record == null ? SyncRecord.pending(sessionId, partNumber) : record;
        }

        @Override
        public List<SyncRecord> all() {
            return new ArrayList<>(records.values());
        }

        @Override
        public void put(SyncRecord record) {
            records.put(key(record.sessionId(), record.partNumber()), record);
        }
    }

    private static final class FakeServiceResolver implements ServiceResolver {
        boolean called;
        SyncTarget result = SyncTarget.unresolved();

        @Override
        public SyncTarget resolve() {
            called = true;
            return result;
        }
    }

    private static final class FakeSleeper implements Sleeper {
        private final List<Long> events = new ArrayList<>();

        @Override
        public void sleep(long millis) {
            events.add(millis);
        }

        List<Long> events() {
            return events;
        }
    }
}
