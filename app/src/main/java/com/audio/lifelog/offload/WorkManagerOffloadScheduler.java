package com.audio.lifelog.offload;

import android.content.Context;

import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * The one production scheduler: translates the framework-independent spec into a unique
 * periodic WorkManager request. Charging and UNMETERED are set here, in app code, not in tests.
 */
public final class WorkManagerOffloadScheduler implements OffloadScheduler {
    private final Context context;

    public WorkManagerOffloadScheduler(Context context) {
        this.context = Objects.requireNonNull(context, "context").getApplicationContext();
    }

    @Override
    public void scheduleNightly(OffloadSchedule schedule) {
        Objects.requireNonNull(schedule, "schedule");
        PeriodicWorkRequest request = requestFor(schedule);
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(schedule.workName(),
                ExistingPeriodicWorkPolicy.KEEP, request);
    }

    /** The constraint and retry mapping is pure WorkManager value construction; test it directly. */
    static PeriodicWorkRequest requestFor(OffloadSchedule schedule) {
        Constraints constraints = new Constraints.Builder()
                .setRequiresCharging(schedule.requiresCharging())
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .build();
        return new PeriodicWorkRequest.Builder(
                NightlyOffloadWorker.class, schedule.intervalMillis(), TimeUnit.MILLISECONDS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.LINEAR, schedule.backoffMillis(),
                        TimeUnit.MILLISECONDS)
                .build();
    }
}
