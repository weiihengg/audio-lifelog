package com.audio.lifelog.offload;

import android.content.Context;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import java.util.Objects;
import java.util.UUID;

/**
 * Production completion watcher. `observeForever` needs no LifecycleOwner, so the screen receives
 * the result callback on the main thread without being recreated. Device-only: no JVM test claims
 * a real WorkManager dispatch.
 */
public final class WorkManagerWorkCompletionWatcher implements WorkCompletionWatcher {
    private final Context app;

    public WorkManagerWorkCompletionWatcher(Context context) {
        this.app = Objects.requireNonNull(context, "context").getApplicationContext();
    }

    @Override
    public void watch(String requestId, Runnable onFinished) {
        WorkManager manager = WorkManager.getInstance(app);
        LiveData<WorkInfo> live = manager.getWorkInfoByIdLiveData(UUID.fromString(requestId));
        Observer<WorkInfo> observer = new Observer<WorkInfo>() {
            @Override
            public void onChanged(WorkInfo info) {
                if (info != null && info.getState().isFinished()) {
                    live.removeObserver(this);
                    onFinished.run();
                }
            }
        };
        live.observeForever(observer);
    }
}
