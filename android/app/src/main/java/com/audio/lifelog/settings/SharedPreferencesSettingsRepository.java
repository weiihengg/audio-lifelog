package com.audio.lifelog.settings;

import android.content.Context;
import android.content.SharedPreferences;

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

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
    private static final String KEY_LIFT_GRACE = "lift_grace_seconds";
    private static final String KEY_NIGHTLY_SYNC = "nightly_sync_enabled";
    private static final String KEY_SYNC_FREQUENCY = "sync_frequency";
    private static final String KEY_WEEKLY_SYNC_DAY = "weekly_sync_day";
    private static final String KEY_SYNC_REQUIRE_CHARGING = "sync_require_charging";
    private static final String KEY_SYNC_REQUIRE_UNMETERED = "sync_require_unmetered";
    private static final String KEY_WORKSTATION_AUTO = "workstation_auto_mdns";
    private static final String KEY_SCHEME = "workstation_scheme";
    private static final String KEY_HOST = "workstation_host";
    private static final String KEY_PORT = "workstation_port";
    private static final String KEY_CERT_SHA256 = "workstation_cert_sha256";
    private static final String KEY_RETENTION = "retention_hours";
    private static final String KEY_TOKEN = "pre_shared_token";
    private static final String KEY_CHUNK = "chunk_duration_minutes";
    private static final String KEY_WIFI_AUTO_ARM = "wifi_auto_arm_on_rejoin";
    private static final String KEY_AUTO_UPDATE = "auto_check_updates_on_launch";
    private static final String KEY_UPDATE_CHANNEL = "update_channel";
    private static final String KEY_GLYPH_BRIGHTNESS = "glyph_brightness_percent";
    private static final String KEY_QUIET_SCHEDULES = "quiet_schedules_v1";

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
        long storedDebounce = prefs.getLong(KEY_DEBOUNCE, Settings.defaults().debounceSeconds());
        builder.debounceSeconds(storedDebounce > 0 ? storedDebounce : Settings.defaults().debounceSeconds());
        long storedLiftGrace = prefs.getLong(KEY_LIFT_GRACE, Settings.defaults().liftGraceSeconds());
        builder.liftGraceSeconds(storedLiftGrace >= 0 ? storedLiftGrace : Settings.defaults().liftGraceSeconds());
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
        builder.updateChannel(UpdateChannel.fromStored(
                prefs.getString(KEY_UPDATE_CHANNEL, UpdateChannel.STABLE.name())));
        builder.glyphBrightnessPercent(prefs.getInt(
                KEY_GLYPH_BRIGHTNESS, Settings.defaults().glyphBrightnessPercent()));
        builder.quietSchedules(decodeQuietSchedules(prefs.getString(KEY_QUIET_SCHEDULES, "")));
        String certSha = prefs.getString(KEY_CERT_SHA256, "");
        builder.workstationCertSha256(certSha == null ? "" : certSha);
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
                .putLong(KEY_DEBOUNCE, settings.debounceSeconds())
                .putLong(KEY_LIFT_GRACE, settings.liftGraceSeconds())
                .putBoolean(KEY_NIGHTLY_SYNC, settings.nightlySyncEnabled())
                .putString(KEY_SYNC_FREQUENCY, settings.syncFrequency().name())
                .putInt(KEY_WEEKLY_SYNC_DAY, settings.weeklySyncDay().getValue())
                .putBoolean(KEY_SYNC_REQUIRE_CHARGING, settings.syncRequireCharging())
                .putBoolean(KEY_SYNC_REQUIRE_UNMETERED, settings.syncRequireUnmetered())
                .putBoolean(KEY_WORKSTATION_AUTO, workstation.autoMdns())
                .putString(KEY_SCHEME, workstation.scheme())
                .putString(KEY_HOST, workstation.host())
                .putInt(KEY_PORT, workstation.port())
                .putString(KEY_CERT_SHA256, settings.workstationCertSha256())
                .putInt(KEY_RETENTION, settings.retentionPolicy().hours())
                .putString(KEY_TOKEN, settings.preSharedToken())
                .putInt(KEY_CHUNK, settings.chunkDurationMinutes())
                .putBoolean(KEY_WIFI_AUTO_ARM, settings.wifiAutoArmOnRejoin())
                .putBoolean(KEY_AUTO_UPDATE, settings.autoCheckUpdatesOnLaunch())
                .putString(KEY_UPDATE_CHANNEL, settings.updateChannel().name())
                .putInt(KEY_GLYPH_BRIGHTNESS, settings.glyphBrightnessPercent())
                .putString(KEY_QUIET_SCHEDULES, encodeQuietSchedules(settings.quietSchedules()));
        if (!editor.commit()) {
            throw new IllegalStateException("Failed to persist settings");
        }
    }

    private static String encodeQuietSchedules(List<QuietSchedule> schedules) {
        if (schedules.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (QuietSchedule s : schedules) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            StringBuilder daysCsv = new StringBuilder();
            for (DayOfWeek d : s.days()) {
                if (daysCsv.length() > 0) {
                    daysCsv.append(',');
                }
                daysCsv.append(d.getValue());
            }
            String encodedId = Base64.getEncoder().encodeToString(s.id().getBytes(StandardCharsets.UTF_8));
            String encodedLabel = Base64.getEncoder().encodeToString(s.label().getBytes(StandardCharsets.UTF_8));
            sb.append(encodedId).append('|')
                    .append(encodedLabel).append('|')
                    .append(s.startMinuteOfDay()).append('|')
                    .append(s.endMinuteOfDay()).append('|')
                    .append(daysCsv).append('|')
                    .append(s.enabled());
        }
        return sb.toString();
    }

    private static List<QuietSchedule> decodeQuietSchedules(String raw) {
        List<QuietSchedule> result = new ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return result;
        }
        for (String line : raw.split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("\\|", -1);
            if (parts.length != 6) {
                continue;
            }
            try {
                String id = new String(Base64.getDecoder().decode(parts[0]), StandardCharsets.UTF_8);
                String label = new String(Base64.getDecoder().decode(parts[1]), StandardCharsets.UTF_8);
                int start = Integer.parseInt(parts[2]);
                int end = Integer.parseInt(parts[3]);
                Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
                if (!parts[4].isEmpty()) {
                    for (String dayVal : parts[4].split(",")) {
                        days.add(DayOfWeek.of(Integer.parseInt(dayVal)));
                    }
                }
                boolean enabled = Boolean.parseBoolean(parts[5]);
                result.add(QuietSchedule.ofMinutes(id, label, start, end, days, enabled));
            } catch (IllegalArgumentException ignored) {
                // Ignore malformed row rather than dropping the entire settings snapshot.
            }
        }
        return result;
    }
}
