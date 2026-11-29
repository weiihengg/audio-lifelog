package com.audio.lifelog.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.WorkstationAddress;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure JVM test of the sync coordinator. Every observation goes through the public
 * {@link SyncTransport}, {@link SyncStateStore} and {@link Sleeper} seams; no socket,
 * workstation or device is involved.
 */
public class SyncCoordinatorTest {
    private static final String AUDIO_SHA = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String METADATA_SHA = "44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a";
    private static final String CHANGED_AUDIO_SHA = "88d4266fd4e6338d13b845fcf289579d209c897823b9217da3e161936f031589";
    private static final String CHANGED_METADATA_SHA = "5041bf1f713df204784353e82f6a4a535931cb64f1f4b4a5aeaffcb720918b22";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private File audio;
    private File metadata;
    private FakeTransport transport;
    private FakeStateStore store;
    private RecordingSleeper sleeper;
    private SyncCoordinator coordinator;

    @Before
    public void setUp() throws Exception {
        audio = write("audio.opus", "abc");
        metadata = write("part.json", "{}");
        transport = new FakeTransport();
        store = new FakeStateStore();
        sleeper = new RecordingSleeper();
        coordinator = new SyncCoordinator(transport, store, RetryPolicy.bounded(3, 25),
                sleeper, Clock.fixed(Instant.parse("2026-11-24T12:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    public void verifiedResponseWithBothMatchingDigests_marksSessionSyncedAndRecordsTheDigest() {
        transport.script(verified(AUDIO_SHA, METADATA_SHA));
        SyncJob job = new SyncJob("session-1", 2, audio, metadata, null);

        SyncStatus status = coordinator.sync(job, configuredSettings());

        assertEquals(SyncStatus.SYNCED, status);
        assertEquals(1, transport.attempts());
        SyncRecord record = store.get("session-1", 2);
        assertNotNull(record);
        assertEquals(SyncStatus.SYNCED, record.status());
        assertEquals(AUDIO_SHA, record.audioSha256());
        assertEquals("the request carries both on-disk digests", AUDIO_SHA,
                transport.lastRequest().audioSha256());
        assertEquals(METADATA_SHA, transport.lastRequest().metadataSha256());
        assertEquals(Instant.parse("2026-11-24T12:00:00Z").toEpochMilli(),
                record.updatedAtMillis());
    }

    @Test
    public void perFileDigestsAndSettings_reachTheTransportRequest() throws Exception {
        transport.script(verified(AUDIO_SHA, METADATA_SHA));

        coordinator.sync(new SyncJob("session-1", 2, audio, metadata, null), configuredSettings());

        UploadRequest request = transport.lastRequest();
        assertEquals("192.168.1.20", request.host());
        assertEquals(8765, request.port());
        assertEquals("local-secret", request.token());
        assertEquals("session-1", request.sessionId());
        assertEquals(2, request.partNumber());
        assertEquals(audio, request.audioFile());
        assertEquals(metadata, request.metadataFile());
        assertEquals("abc digest of the audio file", AUDIO_SHA, request.audioSha256());
        assertEquals("{} digest of the companion JSON", METADATA_SHA, request.metadataSha256());
        // Metadata integrity: the digest is computed from the on-disk bytes, which remain intact.
        assertEquals("{}", new String(java.nio.file.Files.readAllBytes(metadata.toPath()),
                StandardCharsets.UTF_8));
        assertEquals(METADATA_SHA, FileSha256.hex(metadata));
    }

    @Test
    public void verifiedResponseWithWrongMetadataDigest_neverMarksSessionSynced() {
        transport.script(verified(AUDIO_SHA,
                "0000000000000000000000000000000000000000000000000000000000000000"));

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                configuredSettings());

        assertEquals(SyncStatus.FAILED, status);
        assertEquals("METADATA_DIGEST_MISMATCH", store.get("session-1", 1).detail());
        assertNotSynced("session-1", 1);
        assertEquals("a rejected response is not retryable", 1, transport.attempts());
    }

    @Test
    public void verifiedResponseWithoutMetadataDigest_neverMarksSessionSynced() {
        transport.script(verified(AUDIO_SHA, null));

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                configuredSettings());

        assertEquals(SyncStatus.FAILED, status);
        assertEquals("METADATA_DIGEST_MISMATCH", store.get("session-1", 1).detail());
        assertNotSynced("session-1", 1);
    }

    @Test
    public void requestDigestsFollowTheOnDiskBytesOfBothFiles() throws Exception {
        transport.script(verified(CHANGED_AUDIO_SHA, CHANGED_METADATA_SHA));
        write(audio, "abcd");
        write(metadata, "{\"x\":1}");

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                configuredSettings());

        assertEquals("digests are read from the files at send time", SyncStatus.SYNCED, status);
        assertEquals(CHANGED_AUDIO_SHA, transport.lastRequest().audioSha256());
        assertEquals(CHANGED_METADATA_SHA, transport.lastRequest().metadataSha256());
    }

    @Test
    public void timeout_isRetriedUpToTheBoundThenFailsWithoutEverMarkingSynced() {
        transport.script(new TransportTimeoutException("read timed out"),
                new TransportTimeoutException("read timed out"),
                new TransportTimeoutException("read timed out"));

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                configuredSettings());

        assertEquals(SyncStatus.FAILED, status);
        assertEquals("exactly three attempts", 3, transport.attempts());
        assertEquals(2, sleeper.events().size());
        assertEquals(Long.valueOf(25L), sleeper.events().get(0));
        assertEquals(Long.valueOf(50L), sleeper.events().get(1));
        assertEquals(SyncStatus.FAILED, store.get("session-1", 1).status());
        assertEquals("TIMEOUT", store.get("session-1", 1).detail());
    }

    @Test
    public void timeoutThenSuccess_marksSyncedAfterTwoAttempts() {
        transport.script(new TransportTimeoutException("read timed out"), verified(AUDIO_SHA, METADATA_SHA));

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                configuredSettings());

        assertEquals(SyncStatus.SYNCED, status);
        assertEquals(2, transport.attempts());
        assertEquals(1, sleeper.events().size());
    }

    @Test
    public void server5xx_isRetriedUpToTheBoundThenFails() {
        transport.script(UploadResponse.httpError(503), UploadResponse.httpError(500),
                UploadResponse.httpError(502));

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                configuredSettings());

        assertEquals(SyncStatus.FAILED, status);
        assertEquals(3, transport.attempts());
        assertEquals("SERVER_5XX", store.get("session-1", 1).detail());
    }

    @Test
    public void server5xxThenVerified_marksSynced() {
        transport.script(UploadResponse.httpError(500), verified(AUDIO_SHA, METADATA_SHA));

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                configuredSettings());

        assertEquals(SyncStatus.SYNCED, status);
        assertEquals(2, transport.attempts());
        assertEquals(SyncStatus.SYNCED, store.get("session-1", 1).status());
    }

    @Test
    public void client4xx_failsImmediatelyWithoutRetry() {
        transport.script(UploadResponse.httpError(401));

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                configuredSettings());

        assertEquals(SyncStatus.FAILED, status);
        assertEquals("4xx is not retryable", 1, transport.attempts());
        assertEquals("HTTP_401", store.get("session-1", 1).detail());
    }

    @Test
    public void http200WithMismatchedDigest_marksFailedNeverSynced() {
        transport.script(verified("0000000000000000000000000000000000000000000000000000000000000000",
                METADATA_SHA));

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                configuredSettings());

        assertEquals(SyncStatus.FAILED, status);
        assertEquals("DIGEST_MISMATCH", store.get("session-1", 1).detail());
        assertEquals(1, transport.attempts());
    }

    @Test
    public void http200WithoutVerifiedStatus_marksFailed() {
        transport.script(UploadResponse.of(200, "queued", AUDIO_SHA, METADATA_SHA));

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                configuredSettings());

        assertEquals(SyncStatus.FAILED, status);
        assertEquals("UNVERIFIED_RESPONSE", store.get("session-1", 1).detail());
    }

    @Test
    public void emptyToken_failsClosedBeforeAnyTransportCall() {
        transport.script(verified(AUDIO_SHA, METADATA_SHA));
        Settings noToken = Settings.defaults().toBuilder()
                .workstation(WorkstationAddress.manual("192.168.1.20", 8765))
                .build();

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                noToken);

        assertEquals(SyncStatus.FAILED, status);
        assertEquals(0, transport.attempts());
        assertEquals("TOKEN_NOT_CONFIGURED", store.get("session-1", 1).detail());
    }

    @Test
    public void autoMdnsWithoutDiscoveredTarget_failsClosed() {
        transport.script(verified(AUDIO_SHA, METADATA_SHA));
        Settings automatic = Settings.defaults().toBuilder()
                .preSharedToken("local-secret").build();

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                automatic);

        assertEquals(SyncStatus.FAILED, status);
        assertEquals(0, transport.attempts());
        assertEquals("ADDRESS_UNRESOLVED", store.get("session-1", 1).detail());
    }

    @Test
    public void discoveredTargetIsUsedWhenSettingsAreAutomatic() {
        transport.script(verified(AUDIO_SHA, METADATA_SHA));
        Settings automatic = Settings.defaults().toBuilder()
                .preSharedToken("local-secret").build();

        coordinator.sync(new SyncJob("session-1", 1, audio, metadata,
                SyncTarget.of("192.168.1.99", 9000)), automatic);

        assertEquals("192.168.1.99", transport.lastRequest().host());
        assertEquals(9000, transport.lastRequest().port());
    }

    @Test
    public void manualOverrideTakesPrecedenceOverDiscoveredTarget() {
        transport.script(verified(AUDIO_SHA, METADATA_SHA));

        coordinator.sync(new SyncJob("session-1", 1, audio, metadata,
                SyncTarget.of("192.168.1.99", 9000)), configuredSettings());

        assertEquals("192.168.1.20", transport.lastRequest().host());
        assertEquals(8765, transport.lastRequest().port());
    }

    @Test
    public void missingMetadataFile_failsClosedWithoutTransportCall() {
        transport.script(verified(AUDIO_SHA, METADATA_SHA));

        SyncStatus status = coordinator.sync(
                new SyncJob("session-1", 1, audio, new File(folder.getRoot(), "absent.json"), null),
                configuredSettings());

        assertEquals(SyncStatus.FAILED, status);
        assertEquals(0, transport.attempts());
        assertEquals("MISSING_FILE", store.get("session-1", 1).detail());
    }

    @Test
    public void genericTransportFailure_failsWithoutRetry() {
        transport.script(new SyncTransportException("connection refused"));

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                configuredSettings());

        assertEquals(SyncStatus.FAILED, status);
        assertEquals(1, transport.attempts());
        assertEquals("TRANSPORT_ERROR", store.get("session-1", 1).detail());
    }

    /**
     * Ticket 09 supersedes the earlier last-write-wins rule: SYNCED is terminal because pruning
     * deletes audio on the strength of that fact. The rationale is recorded verbatim in
     * 09-synced-transition-decision.md.
     */
    @Test
    public void retryFailureOnAnAlreadySyncedPart_keepsTheVerifiedStateAndDoesNotReupload() {
        store.put(SyncRecord.synced("session-1", 1, AUDIO_SHA, 1L));
        transport.script(verified("0000000000000000000000000000000000000000000000000000000000000000",
                METADATA_SHA));

        SyncStatus status = coordinator.sync(new SyncJob("session-1", 1, audio, metadata, null),
                configuredSettings());

        assertEquals(SyncStatus.SYNCED, status);
        assertEquals("no second transfer of already verified bytes", 0, transport.attempts());
        assertEquals(SyncStatus.SYNCED, store.get("session-1", 1).status());
        assertEquals(AUDIO_SHA, store.get("session-1", 1).audioSha256());
        assertEquals(1L, store.get("session-1", 1).updatedAtMillis());
    }

    @Test
    public void failureAfterAConcurrentVerification_cannotDemoteThePartToFailed() {
        transport.script(UploadResponse.httpError(401));
        FlipOnSecondGetStore racing = new FlipOnSecondGetStore();

        SyncStatus status = new SyncCoordinator(transport, racing, RetryPolicy.bounded(3, 25),
                sleeper, Clock.fixed(Instant.parse("2026-11-24T12:00:00Z"), ZoneOffset.UTC))
                .sync(new SyncJob("session-1", 1, audio, metadata, null), configuredSettings());

        assertEquals(SyncStatus.SYNCED, status);
        assertEquals(SyncStatus.SYNCED, racing.get("session-1", 1).status());
        assertEquals("the verified digest survives the racing failure", AUDIO_SHA,
                racing.get("session-1", 1).audioSha256());
    }

    private Settings configuredSettings() {
        return Settings.defaults().toBuilder()
                .workstation(WorkstationAddress.manual("192.168.1.20", 8765))
                .preSharedToken("local-secret")
                .build();
    }

    private File write(String name, String content) throws Exception {
        File file = folder.newFile(name);
        write(file, content);
        return file;
    }

    private void write(File file, String content) throws Exception {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void assertNotSynced(String sessionId, int part) {
        assertEquals("a wrong or missing companion digest must never mark a session synced",
                SyncStatus.FAILED, store.get(sessionId, part).status());
    }

    private static UploadResponse verified(String audioDigest, String metadataDigest) {
        return UploadResponse.of(200, "verified", audioDigest, metadataDigest);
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
                throw new AssertionError("unexpected transport call number " + attempts);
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
            return lastRequest;
        }
    }

    private static class FakeStateStore implements SyncStateStore {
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

    /** Simulates a verification landing between the first read and the failure write. */
    private static final class FlipOnSecondGetStore extends FakeStateStore {
        private int gets;

        @Override
        public SyncRecord get(String sessionId, int partNumber) {
            gets++;
            if (gets == 2) {
                super.put(SyncRecord.synced(sessionId, partNumber, AUDIO_SHA, 99L));
            }
            return super.get(sessionId, partNumber);
        }
    }

    private static final class RecordingSleeper implements Sleeper {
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
