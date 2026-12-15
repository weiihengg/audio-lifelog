package com.audio.lifelog;

import android.app.Application;
import android.util.Log;

import androidx.work.Configuration;

import com.audio.lifelog.offload.NightlyOffloadSetup;
import com.audio.lifelog.offload.WorkManagerOffloadScheduler;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;

/**
 * On-create wiring for the nightly offload. Implementing {@link Configuration.Provider} makes
 * WorkManager initialization explicit and observable on the JVM as well as on a device: the
 * initializer content provider is not run by Robolectric, so relying on the default path would
 * leave existing framework tests throwing "WorkManager is not initialized".
 */
public final class LifelogApplication extends Application implements Configuration.Provider {
    @Override
    public void onCreate() {
        super.onCreate();
        // Idempotent: KEEP policy never creates a second periodic worker. The worker re-reads
        // settings on every run, so toggling nightly sync needs no re-install.
        NightlyOffloadSetup.configure(new WorkManagerOffloadScheduler(this),
                new SharedPreferencesSettingsRepository(this).load());
    }

    @Override
    public Configuration getWorkManagerConfiguration() {
        return new Configuration.Builder().setMinimumLoggingLevel(Log.WARN).build();
    }
}
