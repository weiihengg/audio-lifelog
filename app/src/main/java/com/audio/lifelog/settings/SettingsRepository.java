package com.audio.lifelog.settings;

/** Persistence seam for the one canonical settings snapshot; no domain logic lives here. */
public interface SettingsRepository {
    Settings load();

    void save(Settings settings);
}
