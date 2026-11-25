package com.audio.lifelog.offload;

import com.audio.lifelog.dashboard.SyncNowCommand;

import java.util.Objects;

/**
 * The dashboard's offload command: enqueue exactly one immediate request, then let the watcher
 * signal when its result is observable. No transport, retry policy or clock is re-created here.
 */
public final class WorkManagerSyncNowCommand implements SyncNowCommand {
    private final ManualSyncScheduler scheduler;
    private final WorkCompletionWatcher watcher;

    public WorkManagerSyncNowCommand(ManualSyncScheduler scheduler, WorkCompletionWatcher watcher) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.watcher = Objects.requireNonNull(watcher, "watcher");
    }

    @Override
    public void start(Runnable onResult) {
        Objects.requireNonNull(onResult, "onResult");
        String requestId = scheduler.scheduleOneTime(ManualSyncSchedule.now());
        watcher.watch(requestId, onResult);
    }
}
