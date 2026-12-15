package com.audio.lifelog.settings;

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
            DebounceWindow.SECONDS_30.seconds(),
            30L,
            true,
            WorkstationAddress.automatic(),
            RetentionPolicy.PURGE_AFTER_48_HOURS,
            "",
            ChunkDuration.DEFAULT,
            false,
            true,
            Collections.emptyList());

    private final DeskTriggerMode deskTriggerMode;
    private final boolean wifiFilterEnabled;
    private final List<String> allowedSsids;
    private final boolean transitInhibitEnabled;
    private final long debounceSeconds;
    private final long liftGraceSeconds;
    private final boolean nightlySyncEnabled;
    private final WorkstationAddress workstation;
    private final RetentionPolicy retentionPolicy;
    private final String preSharedToken;
    private final ChunkDuration chunkDuration;
    private final boolean wifiAutoArmOnRejoin;
    private final boolean autoCheckUpdatesOnLaunch;
    private final List<QuietSchedule> quietSchedules;

    private Settings(DeskTriggerMode deskTriggerMode, boolean wifiFilterEnabled,
            List<String> allowedSsids, boolean transitInhibitEnabled,
            long debounceSeconds, long liftGraceSeconds, boolean nightlySyncEnabled,
            WorkstationAddress workstation, RetentionPolicy retentionPolicy,
            String preSharedToken, ChunkDuration chunkDuration, boolean wifiAutoArmOnRejoin,
            boolean autoCheckUpdatesOnLaunch, List<QuietSchedule> quietSchedules) {
        this.deskTriggerMode = deskTriggerMode;
        this.wifiFilterEnabled = wifiFilterEnabled;
        this.allowedSsids = allowedSsids;
        this.transitInhibitEnabled = transitInhibitEnabled;
        this.debounceSeconds = debounceSeconds;
        this.liftGraceSeconds = liftGraceSeconds;
        this.nightlySyncEnabled = nightlySyncEnabled;
        this.workstation = workstation;
        this.retentionPolicy = retentionPolicy;
        this.preSharedToken = preSharedToken;
        this.chunkDuration = chunkDuration;
        this.wifiAutoArmOnRejoin = wifiAutoArmOnRejoin;
        this.autoCheckUpdatesOnLaunch = autoCheckUpdatesOnLaunch;
        this.quietSchedules = quietSchedules;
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
        return DebounceWindow.fromSeconds(debounceSeconds);
    }

    /** The domain's view of the setting; supports both presets and custom seconds. */
    public long debounceSeconds() {
        return debounceSeconds;
    }

    public long liftGraceSeconds() {
        return liftGraceSeconds;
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

    public List<QuietSchedule> quietSchedules() {
        return quietSchedules;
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
        private long debounceSeconds;
        private long liftGraceSeconds;
        private boolean nightlySyncEnabled;
        private WorkstationAddress workstation;
        private RetentionPolicy retentionPolicy;
        private String preSharedToken;
        private ChunkDuration chunkDuration;
        private boolean wifiAutoArmOnRejoin;
        private boolean autoCheckUpdatesOnLaunch;
        private List<QuietSchedule> quietSchedules;

        private Builder(Settings source) {
            this.deskTriggerMode = source.deskTriggerMode;
            this.wifiFilterEnabled = source.wifiFilterEnabled;
            this.allowedSsids = source.allowedSsids;
            this.transitInhibitEnabled = source.transitInhibitEnabled;
            this.debounceSeconds = source.debounceSeconds;
            this.liftGraceSeconds = source.liftGraceSeconds;
            this.nightlySyncEnabled = source.nightlySyncEnabled;
            this.workstation = source.workstation;
            this.retentionPolicy = source.retentionPolicy;
            this.preSharedToken = source.preSharedToken;
            this.chunkDuration = source.chunkDuration;
            this.wifiAutoArmOnRejoin = source.wifiAutoArmOnRejoin;
            this.autoCheckUpdatesOnLaunch = source.autoCheckUpdatesOnLaunch;
            this.quietSchedules = source.quietSchedules;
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
            this.debounceSeconds = Objects.requireNonNull(value, "debounceWindow").seconds();
            return this;
        }

        public Builder debounceSeconds(long seconds) {
            if (seconds <= 0) {
                throw new IllegalArgumentException("debounceSeconds must be positive: " + seconds);
            }
            this.debounceSeconds = seconds;
            return this;
        }

        public Builder liftGraceSeconds(long seconds) {
            if (seconds < 0) {
                throw new IllegalArgumentException("liftGraceSeconds must be non-negative: " + seconds);
            }
            this.liftGraceSeconds = seconds;
            return this;
        }

        public Builder nightlySyncEnabled(boolean value) {
            this.nightlySyncEnabled = value;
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

        public Builder quietSchedules(List<QuietSchedule> values) {
            this.quietSchedules = List.copyOf(Objects.requireNonNull(values, "quietSchedules"));
            return this;
        }

        public Settings build() {
            return new Settings(deskTriggerMode, wifiFilterEnabled, allowedSsids,
                    transitInhibitEnabled, debounceSeconds, liftGraceSeconds, nightlySyncEnabled,
                    workstation, retentionPolicy, preSharedToken, chunkDuration, wifiAutoArmOnRejoin,
                    autoCheckUpdatesOnLaunch, quietSchedules);
        }
    }
}
