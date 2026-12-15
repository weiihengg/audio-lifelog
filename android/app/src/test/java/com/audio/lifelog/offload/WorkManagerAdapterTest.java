package com.audio.lifelog.offload;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import androidx.work.BackoffPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;

import org.junit.Test;

/**
 * Pure JVM observation of the one production mapping that enforces the hard constraint: the
 * WorkManager request built from the nightly spec. No WorkManager dispatch or device is involved.
 */
public class WorkManagerAdapterTest {
    @Test
    public void nightlyRequest_requiresChargingAndUnmeteredNetwork() {
        PeriodicWorkRequest request =
                WorkManagerOffloadScheduler.requestFor(OffloadSchedule.nightly());

        assertTrue("never on battery", request.getWorkSpec().constraints.requiresCharging());
        assertEquals("never on mobile data", NetworkType.UNMETERED,
                request.getWorkSpec().constraints.getRequiredNetworkType());
    }

    @Test
    public void nightlyRequest_usesA24HourPeriodAndLinearBackoff() {
        PeriodicWorkRequest request =
                WorkManagerOffloadScheduler.requestFor(OffloadSchedule.nightly());

        assertEquals(24L * 60L * 60L * 1000L, request.getWorkSpec().intervalDuration);
        assertEquals(BackoffPolicy.LINEAR, request.getWorkSpec().backoffPolicy);
        assertEquals(15L * 60L * 1000L, request.getWorkSpec().backoffDelayDuration);
    }

    @Test
    public void nightlyRequest_runsTheProductionWorkerClass() {
        PeriodicWorkRequest request =
                WorkManagerOffloadScheduler.requestFor(OffloadSchedule.nightly());

        assertTrue("the worker class must ship in app/src/main", request.getWorkSpec()
                .workerClassName.equals(NightlyOffloadWorker.class.getName()));
    }
}
