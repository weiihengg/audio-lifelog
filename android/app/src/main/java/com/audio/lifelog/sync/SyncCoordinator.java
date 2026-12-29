package com.audio.lifelog.sync;

import com.audio.lifelog.settings.Settings;

import java.io.IOException;
import java.time.Clock;
import java.util.Objects;

/**
 * Owns one part upload from settings to recorded state: target resolution, per-file digests,
 * bounded retry and the verified-response gate. It is the only place that can move a part to
 * SYNCED, and SYNCED is terminal: an already-verified part is never re-uploaded or demoted to
 * FAILED by a later transient error, because pruning depends on that fact.
 */
public final class SyncCoordinator {
    private final SyncTransport transport;
    private final SyncStateStore store;
    private final RetryPolicy retryPolicy;
    private final Sleeper sleeper;
    private final Clock clock;

    public SyncCoordinator(SyncTransport transport, SyncStateStore store) {
        this(transport, store, RetryPolicy.bounded(3, 100L), new ThreadSleeper(),
                Clock.systemUTC());
    }

    public SyncCoordinator(SyncTransport transport, SyncStateStore store,
            RetryPolicy retryPolicy, Sleeper sleeper, Clock clock) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.store = Objects.requireNonNull(store, "store");
        this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public SyncStatus sync(SyncJob job, Settings settings) {
        Objects.requireNonNull(job, "job");
        Objects.requireNonNull(settings, "settings");
        if (store.get(job.sessionId(), job.partNumber()).status() == SyncStatus.SYNCED) {
            // SYNCED is terminal: verified bytes are already on the workstation. Re-uploading
            // could only produce a transient failure that would make this audio unprunable.
            return SyncStatus.SYNCED;
        }
        long now = clock.millis();

        SyncTarget target = SyncTarget.resolve(settings.workstation(), job.discoveredTarget());
        if (!target.resolved()) {
            return fail(job, "ADDRESS_UNRESOLVED", now);
        }
        String token = settings.preSharedToken();
        if (token.isEmpty()) {
            return fail(job, "TOKEN_NOT_CONFIGURED", now);
        }
        if (!job.audioFile().isFile() || !job.metadataFile().isFile()) {
            return fail(job, "MISSING_FILE", now);
        }

        String audioDigest;
        String metadataDigest;
        try {
            audioDigest = FileSha256.hex(job.audioFile());
            metadataDigest = FileSha256.hex(job.metadataFile());
        } catch (IOException e) {
            return fail(job, "CHECKSUM_ERROR", now);
        }

        UploadRequest request = new UploadRequest(target.scheme(), target.host(), target.port(),
                token, job.sessionId(), job.partNumber(), job.audioFile(), job.metadataFile(),
                audioDigest, metadataDigest);

        for (int attempt = 1; attempt <= retryPolicy.maxAttempts(); attempt++) {
            WorkstationLinkBus.publish(WorkstationLinkSnapshot.transferring(now));
            try {
                UploadResponse response = transport.upload(request);
                int statusCode = response.statusCode();
                if (statusCode >= 500) {
                    if (attempt < retryPolicy.maxAttempts()
                            && !pauseBeforeNextAttempt(attempt)) {
                        return fail(job, "INTERRUPTED", now);
                    }
                    if (attempt < retryPolicy.maxAttempts()) {
                        continue;
                    }
                    return fail(job, "SERVER_5XX", now);
                }
                if (statusCode != 200) {
                    return fail(job, "HTTP_" + statusCode, now);
                }
                if (!response.verified()) {
                    return fail(job, "UNVERIFIED_RESPONSE", now);
                }
                if (!echoMatches(audioDigest, response.sha256())) {
                    return fail(job, "DIGEST_MISMATCH", now);
                }
                if (!echoMatches(metadataDigest, response.metadataSha256())) {
                    return fail(job, "METADATA_DIGEST_MISMATCH", now);
                }
                store.put(SyncRecord.synced(job.sessionId(), job.partNumber(), audioDigest, now));
                WorkstationLinkBus.publish(WorkstationLinkSnapshot.connected("Synced just now", now));
                return SyncStatus.SYNCED;
            } catch (TransportTimeoutException e) {
                if (attempt < retryPolicy.maxAttempts()) {
                    if (!pauseBeforeNextAttempt(attempt)) {
                        return fail(job, "INTERRUPTED", now);
                    }
                    continue;
                }
                return fail(job, "TIMEOUT", now);
            } catch (SyncTransportException e) {
                return fail(job, "TRANSPORT_ERROR", now);
            }
        }
        return fail(job, "EXHAUSTED", now);
    }

    private static boolean echoMatches(String computedDigest, String echoedDigest) {
        return computedDigest.equalsIgnoreCase(echoedDigest == null ? "" : echoedDigest);
    }

    private boolean pauseBeforeNextAttempt(int completedAttempt) {
        try {
            sleeper.sleep(retryPolicy.backoffMillis() * completedAttempt);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private SyncStatus fail(SyncJob job, String detail, long now) {
        if (store.get(job.sessionId(), job.partNumber()).status() == SyncStatus.SYNCED) {
            // Defence in depth: a verification that lands mid-attempt must not be demoted.
            return SyncStatus.SYNCED;
        }
        store.put(SyncRecord.failed(job.sessionId(), job.partNumber(), detail, now));
        if ("ADDRESS_UNRESOLVED".equals(detail) || "TOKEN_NOT_CONFIGURED".equals(detail)) {
            WorkstationLinkBus.publish(WorkstationLinkSnapshot.unpaired());
        } else {
            WorkstationLinkBus.publish(WorkstationLinkSnapshot.offline(detail, now));
        }
        return SyncStatus.FAILED;
    }
}
