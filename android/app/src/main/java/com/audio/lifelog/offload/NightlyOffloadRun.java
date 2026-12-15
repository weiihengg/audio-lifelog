package com.audio.lifelog.offload;

import com.audio.lifelog.dashboard.FinalizedSession;
import com.audio.lifelog.retention.RetentionPruner;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.sync.SyncCoordinator;
import com.audio.lifelog.sync.SyncJob;
import com.audio.lifelog.sync.SyncRecord;
import com.audio.lifelog.sync.SyncStateStore;
import com.audio.lifelog.sync.SyncStatus;
import com.audio.lifelog.sync.SyncTarget;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Pure JVM orchestration of one nightly pass: prune audio whose verified timestamp has aged past
 * the retention window, skip finalized parts already SYNCED, resolve a destination only when
 * something is pending, then delegate each upload to the task-6 coordinator. The coordinator alone
 * owns the verified-response gate and the SYNCED transition.
 */
public final class NightlyOffloadRun {
    private final Clock clock;
    private final RetentionPruner pruner;

    public NightlyOffloadRun(Clock clock, RetentionPruner pruner) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.pruner = Objects.requireNonNull(pruner, "pruner");
    }

    public OffloadOutcome run(Settings settings, List<FinalizedSession> finalized,
            SyncStateStore store, ServiceResolver resolver, SyncCoordinator coordinator) {
        return run(settings, finalized, store, resolver, coordinator, false);
    }

    /**
     * One orchestration for both entry points. {@code manual} bypasses only the nightly-enabled
     * policy gate; skip-synced, resolution, checksum verification and all retries are identical.
     */
    public OffloadOutcome run(Settings settings, List<FinalizedSession> finalized,
            SyncStateStore store, ServiceResolver resolver, SyncCoordinator coordinator,
            boolean manual) {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(finalized, "finalized");
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(resolver, "resolver");
        Objects.requireNonNull(coordinator, "coordinator");
        // Retention is independent of the nightly toggle and runs before the upload pass: even an
        // already-fully-synced device must reclaim space on the next worker run.
        pruner.prune(settings, store);
        long now = clock.millis();

        if (!manual && !settings.nightlySyncEnabled()) {
            return OffloadOutcome.disabled(now);
        }

        Set<String> alreadySynced = new HashSet<>();
        for (SyncRecord record : store.all()) {
            if (record.status() == SyncStatus.SYNCED) {
                alreadySynced.add(key(record.sessionId(), record.partNumber()));
            }
        }
        List<FinalizedSession> unsynced = new ArrayList<>();
        for (FinalizedSession session : finalized) {
            if (session.audioPruned()) {
                continue; // a historical record has no local audio to upload
            }
            if (!alreadySynced.contains(key(session.sessionId(), session.partNumber()))) {
                unsynced.add(session);
            }
        }
        if (unsynced.isEmpty()) {
            return OffloadOutcome.idle(now);
        }

        boolean discoveryAttempted = settings.workstation().autoMdns();
        SyncTarget discovered = null;
        if (discoveryAttempted) {
            SyncTarget found = resolver.resolve();
            if (found != null && found.resolved()) {
                discovered = found;
            }
        }

        int synced = 0;
        int failed = 0;
        for (FinalizedSession session : unsynced) {
            SyncJob job = new SyncJob(session.sessionId(), session.partNumber(),
                    session.partFile(), session.metadataFile(), discovered);
            if (coordinator.sync(job, settings) == SyncStatus.SYNCED) {
                synced++;
            } else {
                failed++;
            }
        }
        return OffloadOutcome.completed(now, unsynced.size(), synced, failed,
                discoveryAttempted, discovered != null);
    }

    private static String key(String sessionId, int partNumber) {
        return sessionId + "#" + partNumber;
    }
}
