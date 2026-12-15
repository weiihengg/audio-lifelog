package com.audio.lifelog.offload;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.work.BackoffPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;

import com.audio.lifelog.dashboard.SyncNowCommand;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure JVM observation of the manual entry point: a relaxed CONNECTED one-time request that runs
 * the task-7 worker, plus the command seam that starts exactly one request and watches its result.
 * No device, WorkManager dispatch or network is involved.
 */
public class ManualSyncSchedulingTest {
    @Test
    public void manualSpec_isConnectedOneTimeWithoutChargingAndReusesNightlyBackoff() {
        ManualSyncSchedule spec = ManualSyncSchedule.now();

        assertEquals("sync_now", spec.workName());
        assertEquals(OffloadNetworkType.CONNECTED, spec.networkType());
        assertFalse("manual offload is allowed on any connected network", spec.requiresCharging());
        assertEquals("one retry policy for both entry points",
                OffloadSchedule.BACKOFF_MILLIS, spec.backoffMillis());
        assertTrue("the worker must bypass only the nightly policy gate", spec.manual());
    }

    @Test
    public void manualRequest_relaxesNetworkToConnectedButKeepsTheProductionWorker() {
        OneTimeWorkRequest request = WorkManagerOffloadScheduler.requestFor(ManualSyncSchedule.now());

        assertEquals("immediate work allows mobile data", NetworkType.CONNECTED,
                request.getWorkSpec().constraints.getRequiredNetworkType());
        assertFalse("immediate work does not wait for a charger",
                request.getWorkSpec().constraints.requiresCharging());
        assertEquals(NightlyOffloadWorker.class.getName(),
                request.getWorkSpec().workerClassName);
        assertEquals(BackoffPolicy.LINEAR, request.getWorkSpec().backoffPolicy);
        assertEquals(OffloadSchedule.BACKOFF_MILLIS, request.getWorkSpec().backoffDelayDuration);
        assertTrue("the same worker reads the manual flag from input data",
                request.getWorkSpec().input.getBoolean(NightlyOffloadWorker.KEY_MANUAL, false));
    }

    @Test
    public void nightlyRequestStillRequiresChargingAndUnmeteredThroughTheSharedEnum() {
        assertEquals(OffloadNetworkType.UNMETERED, OffloadSchedule.nightly().networkType());
        assertEquals(NetworkType.UNMETERED,
                WorkManagerOffloadScheduler.requestFor(OffloadSchedule.nightly())
                        .getWorkSpec().constraints.getRequiredNetworkType());
    }

    @Test
    public void command_schedulesOneRequestAndWatchesThatRequestForItsResult() {
        FakeManualScheduler scheduler = new FakeManualScheduler();
        FakeWatcher watcher = new FakeWatcher();
        int[] results = {0};
        SyncNowCommand command = new WorkManagerSyncNowCommand(scheduler, watcher);

        command.start(() -> results[0]++);

        assertEquals(1, scheduler.requests.size());
        assertEquals(ManualSyncSchedule.now(), scheduler.requests.get(0));
        assertEquals("the watched id is the request that was just enqueued",
                scheduler.returnedId, watcher.watchedId);
        assertEquals(0, results[0]);

        watcher.finish();

        assertEquals("the callback is the only result signal the screen uses", 1, results[0]);
    }

    private static final class FakeManualScheduler implements ManualSyncScheduler {
        final List<ManualSyncSchedule> requests = new ArrayList<>();
        final String returnedId = "request-1";

        @Override
        public String scheduleOneTime(ManualSyncSchedule schedule) {
            requests.add(schedule);
            return returnedId;
        }
    }

    private static final class FakeWatcher implements WorkCompletionWatcher {
        String watchedId;
        Runnable onFinished;

        @Override
        public void watch(String requestId, Runnable onFinished) {
            watchedId = requestId;
            this.onFinished = onFinished;
        }

        void finish() {
            onFinished.run();
        }
    }
}
