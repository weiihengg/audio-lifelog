package com.audio.lifelog.offload;

/**
 * Observes the completion of one enqueued request. The production adapter uses WorkManager's
 * LiveData; JVM tests deliver the callback directly, without dispatch or a device.
 */
public interface WorkCompletionWatcher {
    void watch(String requestId, Runnable onFinished);
}
