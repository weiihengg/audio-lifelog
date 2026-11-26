package com.audio.lifelog.dashboard;

/**
 * The dashboard's only offload entry point. An implementation starts one immediate offload and
 * invokes {@code onResult} once the transfer's result is observable through the sync state store,
 * so the screen can refresh its badges without being recreated or the app restarted.
 */
public interface SyncNowCommand {
    void start(Runnable onResult);
}
