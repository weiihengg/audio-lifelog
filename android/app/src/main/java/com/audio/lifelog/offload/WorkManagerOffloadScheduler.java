package com.audio.lifelog.offload;

import android.content.Context;

import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * The one production scheduler: the only translation from the framework-independent specs to
 * WorkManager requests. Both the nightly periodic guard and the manual CONNECTED guard are mapped
 * here, so the battery/mobile-data rules live in app code, not only in tests.
 */
public final class WorkManagerOffloadScheduler implements OffloadScheduler, ManualSyncScheduler {
    private final Context context;
    private final ExistingPeriodicWorkPolicy periodicPolicy;

    public WorkManagerOffloadScheduler(Context context) {
        this(context, ExistingPeriodicWorkPolicy.UPDATE);
    }

    public WorkManagerOffloadScheduler(Context context, ExistingPeriodicWorkPolicy periodicPolicy) {
        this.context = Objects.requireNonNull(context, "context").getApplicationContext();
        this.periodicPolicy = Objects.requireNonNull(periodicPolicy, "periodicPolicy");
    }

    @Override
    public void scheduleNightly(OffloadSchedule schedule) {
        Objects.requireNonNull(schedule, "schedule");
        PeriodicWorkRequest request = requestFor(schedule);
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(schedule.workName(),
                periodicPolicy, request);
    }

    @Override
    public void cancelNightly(String workName) {
        Objects.requireNonNull(workName, "workName");
        WorkManager.getInstance(context).cancelUniqueWork(workName);
    }

    /**
     * A tap always enqueues a fresh request whose id can be watched; REPLACE avoids the KEEP case
     * where the returned id belongs to a request WorkManager discarded. Cancelling an older
     * in-flight offload is safe: per-part state is durable and the coordinator re-skips SYNCED
     * parts on every run.
     */
    @Override
    public String scheduleOneTime(ManualSyncSchedule schedule) {
        Objects.requireNonNull(schedule, "schedule");
        OneTimeWorkRequest request = requestFor(schedule);
        WorkManager.getInstance(context).enqueueUniqueWork(schedule.workName(),
                ExistingWorkPolicy.REPLACE, request);
        return request.getId().toString();
    }

    /** The constraint and retry mapping is pure WorkManager value construction; test it directly. */
    static PeriodicWorkRequest requestFor(OffloadSchedule schedule) {
        return new PeriodicWorkRequest.Builder(
                NightlyOffloadWorker.class, schedule.intervalMillis(), TimeUnit.MILLISECONDS)
                .setConstraints(constraints(schedule.networkType(), schedule.requiresCharging()))
                .setBackoffCriteria(BackoffPolicy.LINEAR, schedule.backoffMillis(),
                        TimeUnit.MILLISECONDS)
                .build();
    }

    /** The immediate, relaxed-network sibling of the nightly request. */
    static OneTimeWorkRequest requestFor(ManualSyncSchedule schedule) {
        return new OneTimeWorkRequest.Builder(NightlyOffloadWorker.class)
                .setConstraints(constraints(schedule.networkType(), schedule.requiresCharging()))
                .setBackoffCriteria(BackoffPolicy.LINEAR, schedule.backoffMillis(),
                        TimeUnit.MILLISECONDS)
                .setInputData(new Data.Builder()
                        .putBoolean(NightlyOffloadWorker.KEY_MANUAL, schedule.manual())
                        .build())
                .build();
    }

    private static Constraints constraints(OffloadNetworkType networkType, boolean requiresCharging) {
        NetworkType mapped = networkType == OffloadNetworkType.UNMETERED
                ? NetworkType.UNMETERED : NetworkType.CONNECTED;
        return new Constraints.Builder()
                .setRequiresCharging(requiresCharging)
                .setRequiredNetworkType(mapped)
                .build();
    }
}
