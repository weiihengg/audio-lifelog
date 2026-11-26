package com.audio.lifelog.offload;

import android.content.Context;

import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.dashboard.FinalizedSession;
import com.audio.lifelog.dashboard.FinalizedSessionScanner;
import com.audio.lifelog.retention.RetentionPruner;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;
import com.audio.lifelog.sync.HttpSyncTransport;
import com.audio.lifelog.sync.RetryPolicy;
import com.audio.lifelog.sync.SharedPreferencesSyncStateStore;
import com.audio.lifelog.sync.SyncCoordinator;
import com.audio.lifelog.sync.SyncStateStore;
import com.audio.lifelog.sync.ThreadSleeper;

import java.time.Clock;
import java.util.List;

/** Production WorkManager entry point. All policy lives in the injected, JVM-testable classes. */
public final class NightlyOffloadWorker extends Worker {
    /** Set by the Sync Now one-time request; nightly work leaves it false. */
    public static final String KEY_MANUAL = "manual";

    public NightlyOffloadWorker(Context context, WorkerParameters params) {
        super(context, params);
    }

    @Override
    public Result doWork() {
        Context app = getApplicationContext();
        boolean manual = getInputData().getBoolean(KEY_MANUAL, false);
        Clock clock = Clock.systemUTC();
        Settings settings = new SharedPreferencesSettingsRepository(app).load();
        SyncStateStore stateStore = new SharedPreferencesSyncStateStore(app);
        SyncCoordinator coordinator = new SyncCoordinator(new HttpSyncTransport(), stateStore,
                RetryPolicy.bounded(3, 100L), new ThreadSleeper(), clock);
        ServiceResolver resolver = new NsdServiceResolver(app);
        RecordingStore recordings = new RecordingStore(app.getFilesDir());
        List<FinalizedSession> finalized = new FinalizedSessionScanner(recordings).scan();

        OffloadOutcome outcome = new NightlyOffloadRun(clock,
                new RetentionPruner(clock, recordings)).run(settings, finalized,
                stateStore, resolver, coordinator, manual);
        return outcome.needsRetry() ? Result.retry() : Result.success();
    }
}
