package com.audio.lifelog.settings;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * SharedPreferences adapter for {@link SettingsRepository}. All fields are written in one editor
 * transaction and committed synchronously so a value changed just before a process restart is
 * already durable. Unknown or corrupted values fall back to the documented defaults individually.
 */
public final class SharedPreferencesSettingsRepository implements SettingsRepository {
    private static final String PREFS_NAME = "lifelog_settings";
    private static final String KEY_DESK_MODE = "desk_trigger_mode";
    private static final String KEY_WIFI_FILTER = "wifi_filter_enabled";
    private static final String KEY_SSIDS = "allowed_ssids_csv";
    private static final String KEY_TRANSIT = "transit_inhibit_enabled";
    private static final String KEY_DEBOUNCE = "debounce_seconds";
    private static final String KEY_NIGHTLY_SYNC = "nightly_sync_enabled";
    private static final String KEY_SYNC_FREQUENCY = "sync_frequency";
    private static final String KEY_WEEKLY_SYNC_DAY = "weekly_sync_day";
    private static final String KEY_SYNC_REQUIRE_CHARGING = "sync_require_charging";
    private static final String KEY_SYNC_REQUIRE_UNMETERED = "sync_require_unmetered";
    private static final String KEY_WORKSTATION_AUTO = "workstation_auto_mdns";
    private static final String KEY_SCHEME = "workstation_scheme";
    private static final String KEY_HOST = "workstation_host";
    private static final String KEY_PORT = "workstation_port";
    private static final String KEY_RETENTION = "retention_hours";
    private static final String KEY_TOKEN = "pre_shared_token";
    private static final String KEY_CHUNK = "chunk_duration_minutes";
    private static final String KEY_WIFI_AUTO_ARM = "wifi_auto_arm_on_rejoin";
    private static final String KEY_AUTO_UPDATE = "auto_check_updates_on_launch";

    private final SharedPreferences prefs;

    public SharedPreferencesSettingsRepository(Context context) {
        this.prefs = Objects.requireNonNull(context, "context").getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    @Override
    public Settings load() {
        Settings.Builder builder = Settings.defaults().toBuilder();
        try {
            builder.deskTriggerMode(DeskTriggerMode.valueOf(
                    prefs.getString(KEY_DESK_MODE, DeskTriggerMode.FACE_UP_OR_DOWN.name())));
        } catch (IllegalArgumentException ignored) {
            // keep the default
        }
        builder.wifiFilterEnabled(prefs.getBoolean(KEY_WIFI_FILTER, false));
        List<String> ssids = new ArrayList<>();
        String storedSsids = prefs.getString(KEY_SSIDS, "");
        if (storedSsids != null && !storedSsids.isEmpty()) {
            for (String ssid : storedSsids.split("\n")) {
                if (!ssid.isEmpty()) {
                    ssids.add(ssid);
                }
            }
        }
        builder.allowedSsids(ssids);
        builder.transitInhibitEnabled(prefs.getBoolean(KEY_TRANSIT, false));
        builder.debounceWindow(DebounceWindow.fromSeconds(
                prefs.getLong(KEY_DEBOUNCE, DebounceWindow.SECONDS_30.seconds())));
        boolean legacyNightly = prefs.getBoolean(KEY_NIGHTLY_SYNC, true);
        String freqRaw = prefs.getString(KEY_SYNC_FREQUENCY, null);
        if (freqRaw != null) {
            try {
                builder.syncFrequency(SyncFrequency.valueOf(freqRaw));
            } catch (IllegalArgumentException ignored) {
                builder.nightlySyncEnabled(legacyNightly);
            }
        } else {
            builder.nightlySyncEnabled(legacyNightly);
        }
        int dayVal = prefs.getInt(KEY_WEEKLY_SYNC_DAY, DayOfWeek.SUNDAY.getValue());
        if (dayVal >= 1 && dayVal <= 7) {
            builder.weeklySyncDay(DayOfWeek.of(dayVal));
        }
        builder.syncRequireCharging(prefs.getBoolean(KEY_SYNC_REQUIRE_CHARGING, true));
        builder.syncRequireUnmetered(prefs.getBoolean(KEY_SYNC_REQUIRE_UNMETERED, true));
        boolean autoMdns = prefs.getBoolean(KEY_WORKSTATION_AUTO, true);
        if (autoMdns) {
            builder.workstation(WorkstationAddress.automatic());
        } else {
            String scheme = prefs.getString(KEY_SCHEME, "http");
            String host = prefs.getString(KEY_HOST, "");
            int port = prefs.getInt(KEY_PORT, 0);
            if (host == null || host.trim().isEmpty() || port == 0) {
                builder.workstation(WorkstationAddress.manualUnconfigured());
            } else {
                try {
                    builder.workstation(WorkstationAddress.manual(scheme, host, port));
                } catch (IllegalArgumentException ignored) {
                    // Keep manual mode: an out-of-range override must not silently become AUTO_MDNS
                    // or start a network call with an untrusted port.
                    builder.workstation(WorkstationAddress.manualUnconfigured());
                }
            }
        }
        builder.retentionPolicy(RetentionPolicy.fromHours(
                prefs.getInt(KEY_RETENTION, RetentionPolicy.PURGE_AFTER_48_HOURS.hours())));
        String token = prefs.getString(KEY_TOKEN, "");
        builder.preSharedToken(token == null ? "" : token);
        builder.chunkDuration(ChunkDuration.fromMinutes(
                prefs.getInt(KEY_CHUNK, Settings.defaults().chunkDurationMinutes())));
        builder.wifiAutoArmOnRejoin(prefs.getBoolean(KEY_WIFI_AUTO_ARM,
                Settings.defaults().wifiAutoArmOnRejoin()));
        builder.autoCheckUpdatesOnLaunch(prefs.getBoolean(KEY_AUTO_UPDATE,
                Settings.defaults().autoCheckUpdatesOnLaunch()));
        return builder.build();
    }

    @Override
    public void save(Settings settings) {
        Objects.requireNonNull(settings, "settings");
        WorkstationAddress workstation = settings.workstation();
        SharedPreferences.Editor editor = prefs.edit()
                .putString(KEY_DESK_MODE, settings.deskTriggerMode().name())
                .putBoolean(KEY_WIFI_FILTER, settings.wifiFilterEnabled())
                .putString(KEY_SSIDS, String.join("\n", settings.allowedSsids()))
                .putBoolean(KEY_TRANSIT, settings.transitInhibitEnabled())
                .putLong(KEY_DEBOUNCE, settings.debounceWindow().seconds())
                .putBoolean(KEY_NIGHTLY_SYNC, settings.nightlySyncEnabled())
                .putString(KEY_SYNC_FREQUENCY, settings.syncFrequency().name())
                .putInt(KEY_WEEKLY_SYNC_DAY, settings.weeklySyncDay().getValue())
                .putBoolean(KEY_SYNC_REQUIRE_CHARGING, settings.syncRequireCharging())
                .putBoolean(KEY_SYNC_REQUIRE_UNMETERED, settings.syncRequireUnmetered())
                .putBoolean(KEY_WORKSTATION_AUTO, workstation.autoMdns())
                .putString(KEY_SCHEME, workstation.scheme())
                .putString(KEY_HOST, workstation.host())
                .putInt(KEY_PORT, workstation.port())
                .putInt(KEY_RETENTION, settings.retentionPolicy().hours())
                .putString(KEY_TOKEN, settings.preSharedToken())
                .putInt(KEY_CHUNK, settings.chunkDurationMinutes())
                .putBoolean(KEY_WIFI_AUTO_ARM, settings.wifiAutoArmOnRejoin())
                .putBoolean(KEY_AUTO_UPDATE, settings.autoCheckUpdatesOnLaunch());
        if (!editor.commit()) {
            throw new IllegalStateException("Failed to persist settings");
        }
    }
}
