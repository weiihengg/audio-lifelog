package com.audio.lifelog.settings;

import java.time.DayOfWeek;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable snapshot of every user preference. The default instance is the zero-bloat
 * configuration: no network, location or activity permission is needed to start desk capture.
 */
public final class Settings {
    private static final Settings DEFAULTS = new Settings(
            DeskTriggerMode.FACE_UP_OR_DOWN,
            false,
            Collections.emptyList(),
            false,
            DebounceWindow.SECONDS_30,
            true,
            WorkstationAddress.automatic(),
            RetentionPolicy.PURGE_AFTER_48_HOURS,
            "",
            ChunkDuration.DEFAULT,
            false,
            true,
            SyncFrequency.DAILY,
            DayOfWeek.SUNDAY,
            true,
            true);

    private final DeskTriggerMode deskTriggerMode;
    private final boolean wifiFilterEnabled;
    private final List<String> allowedSsids;
    private final boolean transitInhibitEnabled;
    private final DebounceWindow debounceWindow;
    private final boolean nightlySyncEnabled;
    private final WorkstationAddress workstation;
    private final RetentionPolicy retentionPolicy;
    private final String preSharedToken;
    private final ChunkDuration chunkDuration;
    private final boolean wifiAutoArmOnRejoin;
    private final boolean autoCheckUpdatesOnLaunch;
    private final SyncFrequency syncFrequency;
    private final DayOfWeek weeklySyncDay;
    private final boolean syncRequireCharging;
    private final boolean syncRequireUnmetered;

    private Settings(DeskTriggerMode deskTriggerMode, boolean wifiFilterEnabled,
            List<String> allowedSsids, boolean transitInhibitEnabled,
            DebounceWindow debounceWindow, boolean nightlySyncEnabled,
            WorkstationAddress workstation, RetentionPolicy retentionPolicy,
            String preSharedToken, ChunkDuration chunkDuration, boolean wifiAutoArmOnRejoin,
            boolean autoCheckUpdatesOnLaunch, SyncFrequency syncFrequency,
            DayOfWeek weeklySyncDay, boolean syncRequireCharging, boolean syncRequireUnmetered) {
        this.deskTriggerMode = deskTriggerMode;
        this.wifiFilterEnabled = wifiFilterEnabled;
        this.allowedSsids = allowedSsids;
        this.transitInhibitEnabled = transitInhibitEnabled;
        this.debounceWindow = debounceWindow;
        this.nightlySyncEnabled = nightlySyncEnabled;
        this.workstation = workstation;
        this.retentionPolicy = retentionPolicy;
        this.preSharedToken = preSharedToken;
        this.chunkDuration = chunkDuration;
        this.wifiAutoArmOnRejoin = wifiAutoArmOnRejoin;
        this.autoCheckUpdatesOnLaunch = autoCheckUpdatesOnLaunch;
        this.syncFrequency = syncFrequency;
        this.weeklySyncDay = weeklySyncDay;
        this.syncRequireCharging = syncRequireCharging;
        this.syncRequireUnmetered = syncRequireUnmetered;
    }

    public static Settings defaults() {
        return DEFAULTS;
    }

    public DeskTriggerMode deskTriggerMode() {
        return deskTriggerMode;
    }

    public boolean wifiFilterEnabled() {
        return wifiFilterEnabled;
    }

    public List<String> allowedSsids() {
        return allowedSsids;
    }

    public boolean transitInhibitEnabled() {
        return transitInhibitEnabled;
    }

    public DebounceWindow debounceWindow() {
        return debounceWindow;
    }

    /** The domain's view of the setting; the enum is a UI/storage detail of Settings. */
    public long debounceSeconds() {
        return debounceWindow.seconds();
    }

    public boolean nightlySyncEnabled() {
        return nightlySyncEnabled;
    }

    public WorkstationAddress workstation() {
        return workstation;
    }

    public RetentionPolicy retentionPolicy() {
        return retentionPolicy;
    }

    /** Local pre-shared token; empty means sync is not configured and must fail closed. */
    public String preSharedToken() {
        return preSharedToken;
    }

    /** The enum is the UI/storage detail; the minute count is what the capture domain reads. */
    public ChunkDuration chunkDuration() {
        return chunkDuration;
    }

    public int chunkDurationMinutes() {
        return chunkDuration.minutes();
    }

    /** A rejoin toggle alone must never arm anything; the whitelist filter gates it. */
    public boolean wifiAutoArmOnRejoin() {
        return wifiAutoArmOnRejoin;
    }

    public boolean wifiAutoArmEffective() {
        return wifiAutoArmOnRejoin && wifiFilterEnabled();
    }

    /** Launch-time GitHub check, on by default per v0.0.3 Implementation Decision 1. */
    public boolean autoCheckUpdatesOnLaunch() {
        return autoCheckUpdatesOnLaunch;
    }

    public SyncFrequency syncFrequency() {
        return syncFrequency;
    }

    public DayOfWeek weeklySyncDay() {
        return weeklySyncDay;
    }

    public boolean syncRequireCharging() {
        return syncRequireCharging;
    }

    public boolean syncRequireUnmetered() {
        return syncRequireUnmetered;
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    /** Builder always starts from the spec defaults, so an omitted field never becomes null. */
    public static final class Builder {
        private DeskTriggerMode deskTriggerMode;
        private boolean wifiFilterEnabled;
        private List<String> allowedSsids;
        private boolean transitInhibitEnabled;
        private DebounceWindow debounceWindow;
        private boolean nightlySyncEnabled;
        private WorkstationAddress workstation;
        private RetentionPolicy retentionPolicy;
        private String preSharedToken;
        private ChunkDuration chunkDuration;
        private boolean wifiAutoArmOnRejoin;
        private boolean autoCheckUpdatesOnLaunch;
        private SyncFrequency syncFrequency;
        private DayOfWeek weeklySyncDay;
        private boolean syncRequireCharging;
        private boolean syncRequireUnmetered;

        private Builder(Settings source) {
            this.deskTriggerMode = source.deskTriggerMode;
            this.wifiFilterEnabled = source.wifiFilterEnabled;
            this.allowedSsids = source.allowedSsids;
            this.transitInhibitEnabled = source.transitInhibitEnabled;
            this.debounceWindow = source.debounceWindow;
            this.nightlySyncEnabled = source.nightlySyncEnabled;
            this.workstation = source.workstation;
            this.retentionPolicy = source.retentionPolicy;
            this.preSharedToken = source.preSharedToken;
            this.chunkDuration = source.chunkDuration;
            this.wifiAutoArmOnRejoin = source.wifiAutoArmOnRejoin;
            this.autoCheckUpdatesOnLaunch = source.autoCheckUpdatesOnLaunch;
            this.syncFrequency = source.syncFrequency;
            this.weeklySyncDay = source.weeklySyncDay;
            this.syncRequireCharging = source.syncRequireCharging;
            this.syncRequireUnmetered = source.syncRequireUnmetered;
        }

        public Builder deskTriggerMode(DeskTriggerMode value) {
            this.deskTriggerMode = Objects.requireNonNull(value, "deskTriggerMode");
            return this;
        }

        public Builder wifiFilterEnabled(boolean value) {
            this.wifiFilterEnabled = value;
            return this;
        }

        public Builder allowedSsids(List<String> values) {
            this.allowedSsids = List.copyOf(Objects.requireNonNull(values, "allowedSsids"));
            return this;
        }

        public Builder transitInhibitEnabled(boolean value) {
            this.transitInhibitEnabled = value;
            return this;
        }

        public Builder debounceWindow(DebounceWindow value) {
            this.debounceWindow = Objects.requireNonNull(value, "debounceWindow");
            return this;
        }

        public Builder nightlySyncEnabled(boolean value) {
            this.nightlySyncEnabled = value;
            if (!value) {
                this.syncFrequency = SyncFrequency.OFF;
            } else if (this.syncFrequency == SyncFrequency.OFF) {
                this.syncFrequency = SyncFrequency.DAILY;
            }
            return this;
        }

        public Builder workstation(WorkstationAddress value) {
            this.workstation = Objects.requireNonNull(value, "workstation");
            return this;
        }

        public Builder retentionPolicy(RetentionPolicy value) {
            this.retentionPolicy = Objects.requireNonNull(value, "retentionPolicy");
            return this;
        }

        public Builder preSharedToken(String value) {
            this.preSharedToken = Objects.requireNonNull(value, "preSharedToken");
            return this;
        }

        public Builder chunkDuration(ChunkDuration value) {
            this.chunkDuration = Objects.requireNonNull(value, "chunkDuration");
            return this;
        }

        public Builder wifiAutoArmOnRejoin(boolean value) {
            this.wifiAutoArmOnRejoin = value;
            return this;
        }

        public Builder autoCheckUpdatesOnLaunch(boolean value) {
            this.autoCheckUpdatesOnLaunch = value;
            return this;
        }

        public Builder syncFrequency(SyncFrequency value) {
            this.syncFrequency = Objects.requireNonNull(value, "syncFrequency");
            this.nightlySyncEnabled = value != SyncFrequency.OFF;
            return this;
        }

        public Builder weeklySyncDay(DayOfWeek value) {
            this.weeklySyncDay = Objects.requireNonNull(value, "weeklySyncDay");
            return this;
        }

        public Builder syncRequireCharging(boolean value) {
            this.syncRequireCharging = value;
            return this;
        }

        public Builder syncRequireUnmetered(boolean value) {
            this.syncRequireUnmetered = value;
            return this;
        }

        public Settings build() {
            return new Settings(deskTriggerMode, wifiFilterEnabled, allowedSsids,
                    transitInhibitEnabled, debounceWindow, nightlySyncEnabled, workstation,
                    retentionPolicy, preSharedToken, chunkDuration, wifiAutoArmOnRejoin,
                    autoCheckUpdatesOnLaunch, syncFrequency, weeklySyncDay,
                    syncRequireCharging, syncRequireUnmetered);
        }
    }
}
