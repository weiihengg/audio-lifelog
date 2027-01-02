package com.audio.lifelog.settings;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import androidx.appcompat.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.Vibrator;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import com.audio.lifelog.R;
import com.audio.lifelog.service.LifelogForegroundService;
import com.audio.lifelog.service.SensorListenerController;
import com.audio.lifelog.haptics.AndroidVibratorOutput;
import com.audio.lifelog.haptics.HapticCuePlayer;
import com.audio.lifelog.haptics.UiHapticFeedback;
import com.audio.lifelog.integration.LifelogStatusSnapshot;
import com.audio.lifelog.integration.PostureSensorSampler;
import com.audio.lifelog.integration.TriggerTestSession;
import com.audio.lifelog.offload.NightlyOffloadSetup;
import com.audio.lifelog.offload.WorkManagerOffloadScheduler;
import com.audio.lifelog.sync.HttpSyncTransport;
import com.audio.lifelog.sync.ProbeResult;
import com.audio.lifelog.sync.SyncTarget;
import com.audio.lifelog.ui.ConditionReadinessModel;
import com.audio.lifelog.ui.LifelogDialogs;
import com.audio.lifelog.ui.LifelogDropdownAdapter;
import com.audio.lifelog.updates.LaunchUpdateCheck;
import com.audio.lifelog.permissions.PermissionChecks;
import com.audio.lifelog.wifi.WifiSsidReader;

import java.time.DayOfWeek;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Dedicated settings screen. Every change is written immediately through the one repository
 * interface; the screen keeps no second copy of the values. All controls are purely local except
 * the Wi-Fi filter and transit guard (which request their optional permissions just in time) and
 * the manual update check button (which triggers {@link LaunchUpdateCheck}); Wi-Fi rejoin
 * auto-arm is filter-gated and the launch update toggle controls launch-time update checks. Each permission-backed guard stores its on value only
 * after the grant, so denial leaves the rest of the app fully usable. A saved change is also
 * signalled to a running service so the master Wi-Fi toggle takes effect immediately. The domain
 * receives the whole stored record at the next arm, so every preference has the repository as its
 * only persistent owner.
 */
public final class SettingsActivity extends Activity {
    /** Distinct from MainActivity's onboarding request code; only the transit guard uses it. */
    private static final int REQUEST_TRANSIT_ACTIVITY = 7;
    /** Distinct from the transit request; only the Wi-Fi filter uses it. */
    private static final int REQUEST_WIFI_LOCATION = 8;
    /** Distinct from permission codes; used for external QR scanner activity result. */
    private static final int REQUEST_QR_SCAN = 9;

    /** Orders match DebounceWindow's declaration and the radio layout; never re-sort one alone. */
    private static final int[] DEBOUNCE_RADIO_IDS = {
            R.id.debounce_15_radio, R.id.debounce_30_radio, R.id.debounce_60_radio
    };
    private static final int DEBOUNCE_CUSTOM_RADIO_ID = R.id.debounce_custom_radio;
    private static final int[] LIFT_GRACE_RADIO_IDS = {
            View.generateViewId(), View.generateViewId(), View.generateViewId()
    };
    private static final int LIFT_GRACE_CUSTOM_RADIO_ID = View.generateViewId();
    private static final long[] TIMING_PRESET_SECONDS = {15L, 30L, 60L};
    /** Orders match ChunkDuration's declaration and the radio layout; never re-sort one alone. */
    private static final int[] CHUNK_RADIO_IDS = {
            R.id.chunk_30_radio, R.id.chunk_60_radio, R.id.chunk_off_radio
    };
    private static final int[] SYNC_FREQ_RADIO_IDS = {
            R.id.sync_freq_off, R.id.sync_freq_daily, R.id.sync_freq_weekly
    };
    private static final int[] QUIET_DAY_IDS = {
            R.id.quiet_day_mon, R.id.quiet_day_tue, R.id.quiet_day_wed, R.id.quiet_day_thu,
            R.id.quiet_day_fri, R.id.quiet_day_sat, R.id.quiet_day_sun
    };

    private SettingsRepository repository;
    private Spinner deskMode;
    private CompoundButton wifiFilter;
    private CompoundButton wifiAutoArm;
    private TextView wifiAutoArmHint;
    private EditText allowedSsids;
    private Button addCurrentNetwork;
    private WifiSsidReader ssidReader;
    private CompoundButton transitInhibit;
    private RadioGroup debounceGroup;
    private View debounceCustomRow;
    private EditText debounceCustom;
    private RadioGroup liftGraceGroup;
    private View liftGraceCustomRow;
    private EditText liftGraceCustom;
    private android.widget.LinearLayout quietSchedulesList;
    private RadioGroup chunkGroup;
    private CompoundButton nightlySync;
    private RadioGroup syncFrequencyGroup;
    private Spinner weeklySyncDaySpinner;
    private CompoundButton syncRequireCharging;
    private CompoundButton syncRequireUnmetered;
    private CompoundButton workstationAuto;
    private EditText workstationHost;
    private EditText workstationPort;
    private Button scanPairingQrButton;
    private Button testConnectionButton;
    private TextView connectionProbeStatus;
    private ConnectionProber connectionProber = (target, token, certSha256, callback) -> {
        new Thread(() -> {
            HttpSyncTransport transport = (certSha256 != null && !certSha256.trim().isEmpty())
                    ? new HttpSyncTransport(new com.audio.lifelog.sync.JdkHttpConnectionOpener(certSha256),
                            5_000, 10_000)
                    : new HttpSyncTransport();
            ProbeResult result = transport.probe(target, token);
            callback.onResult(result);
        }, "lifelog-connection-probe").start();
    };
    private Spinner retention;
    private EditText preSharedToken;
    private CompoundButton autoUpdate;
    private RadioGroup updateChannelGroup;
    private SeekBar glyphBrightnessSeekBar;
    private TextView glyphBrightnessValue;
    private UiHapticFeedback haptics;
    private boolean suppressToggleSave;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        repository = new SharedPreferencesSettingsRepository(this);
        haptics = UiHapticFeedback.from(this);
        setContentView(R.layout.activity_settings);
        View backButton = findViewById(R.id.back_button);
        if (backButton != null) {
            backButton.setOnClickListener(v -> {
                if (haptics != null) {
                    haptics.performClick();
                }
                finish();
            });
        }

        deskMode = findViewById(R.id.desk_mode_spinner);
        applyMonochromeAdapter(deskMode, R.array.desk_modes);
        wifiFilter = findViewById(R.id.wifi_filter_toggle);
        wifiAutoArm = findViewById(R.id.wifi_auto_arm_toggle);
        wifiAutoArmHint = findViewById(R.id.wifi_auto_arm_hint);
        allowedSsids = findViewById(R.id.allowed_ssids_input);
        addCurrentNetwork = findViewById(R.id.add_current_ssid_button);
        ssidReader = new WifiSsidReader(this);
        transitInhibit = findViewById(R.id.transit_inhibit_toggle);
        debounceGroup = findViewById(R.id.debounce_group);
        debounceCustomRow = buildCustomSecondsRow(debounceGroup, "e.g. 90");
        debounceCustom = debounceCustomRow.findViewWithTag("custom_seconds_input");
        liftGraceGroup = buildLiftGraceGroup(debounceCustomRow);
        liftGraceCustomRow = buildCustomSecondsRow(liftGraceGroup, "e.g. 45");
        liftGraceCustom = liftGraceCustomRow.findViewWithTag("custom_seconds_input");
        quietSchedulesList = buildQuietSchedulesSection(liftGraceCustomRow);
        chunkGroup = findViewById(R.id.chunk_group);
        nightlySync = findViewById(R.id.nightly_sync_toggle);
        syncFrequencyGroup = findViewById(R.id.sync_frequency_group);
        weeklySyncDaySpinner = findViewById(R.id.weekly_sync_day_spinner);
        applyMonochromeAdapter(weeklySyncDaySpinner, R.array.weekly_sync_days);
        syncRequireCharging = findViewById(R.id.sync_require_charging_toggle);
        syncRequireUnmetered = findViewById(R.id.sync_require_unmetered_toggle);
        workstationAuto = findViewById(R.id.workstation_auto_toggle);
        workstationHost = findViewById(R.id.workstation_host_input);
        workstationPort = findViewById(R.id.workstation_port_input);
        scanPairingQrButton = findViewById(R.id.scan_pairing_qr_button);
        testConnectionButton = findViewById(R.id.test_connection_button);
        connectionProbeStatus = findViewById(R.id.connection_probe_status);
        retention = findViewById(R.id.retention_spinner);
        applyMonochromeAdapter(retention, R.array.retention_options);
        preSharedToken = findViewById(R.id.pre_shared_token_input);
        autoUpdate = findViewById(R.id.auto_update_toggle);
        updateChannelGroup = findViewById(R.id.update_channel_group);
        glyphBrightnessSeekBar = findViewById(R.id.glyph_brightness_seekbar);
        glyphBrightnessValue = findViewById(R.id.glyph_brightness_value);
        TextView appVersion = findViewById(R.id.settings_app_version);
        if (appVersion != null) {
            appVersion.setText(formatInstalledVersion(this));
        }

        render(repository.load());
        attachListeners();
        if (scanPairingQrButton != null) {
            scanPairingQrButton.setOnClickListener(v -> onScanPairingQr());
        }
        if (testConnectionButton != null) {
            testConnectionButton.setOnClickListener(v -> onTestConnection());
        }
        View testTrigger = findViewById(R.id.test_trigger_button);
        if (testTrigger != null) {
            testTrigger.setOnClickListener(v -> {
                if (haptics != null) {
                    haptics.performClick();
                }
                openTriggerTestDialog();
            });
        }
    }

    private void render(Settings settings) {
        boolean wasSuppressed = suppressToggleSave;
        suppressToggleSave = true;
        try {
            deskMode.setSelection(deskModeIndex(settings.deskTriggerMode()));
            wifiFilter.setChecked(settings.wifiFilterEnabled());
            wifiAutoArm.setChecked(settings.wifiAutoArmOnRejoin());
            allowedSsids.setText(String.join(", ", settings.allowedSsids()));
            transitInhibit.setChecked(settings.transitInhibitEnabled() && motionAccessGranted());
            syncTimingControls(debounceGroup, DEBOUNCE_RADIO_IDS, DEBOUNCE_CUSTOM_RADIO_ID,
                    debounceCustomRow, debounceCustom, settings.debounceSeconds());
            syncTimingControls(liftGraceGroup, LIFT_GRACE_RADIO_IDS, LIFT_GRACE_CUSTOM_RADIO_ID,
                    liftGraceCustomRow, liftGraceCustom, settings.liftGraceSeconds());
            renderQuietSchedules(settings.quietSchedules());
            chunkGroup.check(CHUNK_RADIO_IDS[settings.chunkDuration().ordinal()]);
            nightlySync.setChecked(settings.nightlySyncEnabled());
            syncFrequencyGroup.check(SYNC_FREQ_RADIO_IDS[settings.syncFrequency().ordinal()]);
            weeklySyncDaySpinner.setSelection(settings.weeklySyncDay().getValue() - 1);
            weeklySyncDaySpinner.setVisibility(
                    settings.syncFrequency() == SyncFrequency.WEEKLY ? View.VISIBLE : View.GONE);
            syncRequireCharging.setChecked(settings.syncRequireCharging());
            syncRequireUnmetered.setChecked(settings.syncRequireUnmetered());
            WorkstationAddress workstation = settings.workstation();
            workstationAuto.setChecked(workstation.autoMdns());
            workstationHost.setText(workstation.host());
            workstationPort.setText(workstation.port() == 0 ? "" : Integer.toString(workstation.port()));
            retention.setSelection(settings.retentionPolicy().ordinal());
            preSharedToken.setText(settings.preSharedToken());
            autoUpdate.setChecked(settings.autoCheckUpdatesOnLaunch());
            if (updateChannelGroup != null) {
                updateChannelGroup.check(
                        settings.updateChannel() == UpdateChannel.BETA
                                ? R.id.update_channel_beta_radio
                                : R.id.update_channel_stable_radio);
            }
            if (glyphBrightnessSeekBar != null) {
                int pct = settings.glyphBrightnessPercent();
                glyphBrightnessSeekBar.setProgress(Math.max(0, Math.min(99, pct - 1)));
                if (glyphBrightnessValue != null) {
                    glyphBrightnessValue.setText(pct + "%");
                }
            }
            applyAutoArmAvailability();
        } finally {
            suppressToggleSave = wasSuppressed;
        }
    }

    private void attachListeners() {
        deskMode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (!suppressToggleSave) {
                    saveFromViews();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                // Keep the last committed mode.
            }
        });
        CompoundButton.OnCheckedChangeListener onToggle = (button, checked) -> {
            if (!suppressToggleSave) {
                if (haptics != null) {
                    haptics.performTick();
                }
                saveFromViews();
            }
        };
        RadioGroup.OnCheckedChangeListener onRadio = (group, checkedId) -> {
            if (checkedId != -1) {
                if (haptics != null) {
                    haptics.performTick();
                }
                saveFromViews();
            }
        };
        wifiFilter.setOnCheckedChangeListener((button, checked) -> {
            if (haptics != null) {
                haptics.performTick();
            }
            if (checked) {
                onWifiFilterEnabled();
            } else {
                // The master toggle is purely local and immediate: no permission is ever asked
                // and the saved whitelist is left untouched.
                saveFromViews();
            }
        });
        addCurrentNetwork.setOnClickListener(view -> {
            if (haptics != null) {
                haptics.performClick();
            }
            onAddCurrentNetwork();
        });
        transitInhibit.setOnCheckedChangeListener((button, checked) -> {
            if (haptics != null) {
                haptics.performTick();
            }
            if (checked) {
                onTransitGuardEnabled();
            } else {
                // Turning the guard off is purely local; no permission is ever requested here.
                saveFromViews();
            }
        });
        nightlySync.setOnCheckedChangeListener((button, checked) -> {
            if (!suppressToggleSave) {
                if (haptics != null) {
                    haptics.performTick();
                }
                suppressToggleSave = true;
                try {
                    if (!checked) {
                        syncFrequencyGroup.check(R.id.sync_freq_off);
                    } else if (syncFrequencyGroup.getCheckedRadioButtonId() == R.id.sync_freq_off) {
                        syncFrequencyGroup.check(R.id.sync_freq_daily);
                    }
                    weeklySyncDaySpinner.setVisibility(
                            syncFrequencyGroup.getCheckedRadioButtonId() == R.id.sync_freq_weekly
                                    ? View.VISIBLE : View.GONE);
                } finally {
                    suppressToggleSave = false;
                }
                saveFromViews();
            }
        });
        syncFrequencyGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (!suppressToggleSave && checkedId != -1) {
                if (haptics != null) {
                    haptics.performTick();
                }
                suppressToggleSave = true;
                try {
                    nightlySync.setChecked(checkedId != R.id.sync_freq_off);
                    weeklySyncDaySpinner.setVisibility(
                            checkedId == R.id.sync_freq_weekly ? View.VISIBLE : View.GONE);
                } finally {
                    suppressToggleSave = false;
                }
                saveFromViews();
            }
        });
        weeklySyncDaySpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (!suppressToggleSave) {
                    saveFromViews();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) { }
        });
        syncRequireCharging.setOnCheckedChangeListener(onToggle);
        syncRequireUnmetered.setOnCheckedChangeListener(onToggle);
        wifiAutoArm.setOnCheckedChangeListener(onToggle);
        autoUpdate.setOnCheckedChangeListener(onToggle);
        if (updateChannelGroup != null) {
            updateChannelGroup.setOnCheckedChangeListener((group, checkedId) -> {
                if (!suppressToggleSave && checkedId != -1) {
                    if (haptics != null) {
                        haptics.performTick();
                    }
                    saveFromViews();
                }
            });
        }
        if (glyphBrightnessSeekBar != null) {
            glyphBrightnessSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    int pct = progress + 1;
                    if (glyphBrightnessValue != null) {
                        glyphBrightnessValue.setText(pct + "%");
                    }
                    if (fromUser && !suppressToggleSave) {
                        saveFromViews();
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) { }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    if (!suppressToggleSave && haptics != null) {
                        haptics.performTick();
                    }
                }
            });
        }
        workstationAuto.setOnCheckedChangeListener(onToggle);
        findViewById(R.id.check_updates_button).setOnClickListener(view -> {
            if (haptics != null) {
                haptics.performClick();
            }
            checkForUpdates();
        });
        debounceGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (suppressToggleSave || checkedId == -1) {
                return;
            }
            if (haptics != null) {
                haptics.performTick();
            }
            if (checkedId == DEBOUNCE_CUSTOM_RADIO_ID) {
                debounceCustomRow.setVisibility(View.VISIBLE);
                debounceCustom.requestFocus();
                showKeyboard(debounceCustom);
                return;
            }
            long preset = presetSecondsFor(checkedId, DEBOUNCE_RADIO_IDS, 30L);
            suppressToggleSave = true;
            try {
                debounceCustom.setError(null);
                debounceCustom.setText(Long.toString(preset));
                debounceCustom.clearFocus();
                hideKeyboard(debounceCustom);
                debounceCustomRow.setVisibility(View.GONE);
            } finally {
                suppressToggleSave = false;
            }
            saveFromViews();
        });
        liftGraceGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (suppressToggleSave || checkedId == -1) {
                return;
            }
            if (haptics != null) {
                haptics.performTick();
            }
            if (checkedId == LIFT_GRACE_CUSTOM_RADIO_ID) {
                liftGraceCustomRow.setVisibility(View.VISIBLE);
                liftGraceCustom.requestFocus();
                showKeyboard(liftGraceCustom);
                return;
            }
            long preset = presetSecondsFor(checkedId, LIFT_GRACE_RADIO_IDS, 30L);
            suppressToggleSave = true;
            try {
                liftGraceCustom.setError(null);
                liftGraceCustom.setText(Long.toString(preset));
                liftGraceCustom.clearFocus();
                hideKeyboard(liftGraceCustom);
                liftGraceCustomRow.setVisibility(View.GONE);
            } finally {
                suppressToggleSave = false;
            }
            saveFromViews();
        });
        chunkGroup.setOnCheckedChangeListener(onRadio);
        retention.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (!suppressToggleSave) {
                    saveFromViews();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                // Keep the last committed policy.
            }
        });
        TextWatcher onText = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (suppressToggleSave) {
                    return;
                }
                saveFromViews();
            }

            @Override
            public void afterTextChanged(Editable s) { }
        };
        allowedSsids.addTextChangedListener(onText);
        debounceCustom.setContentDescription("Custom pause and resume window in seconds");
        liftGraceCustom.setContentDescription("Custom lift grace window in seconds");
        debounceCustom.addTextChangedListener(customTimingWatcher(
                debounceGroup, DEBOUNCE_RADIO_IDS, DEBOUNCE_CUSTOM_RADIO_ID, debounceCustom, 1L));
        liftGraceCustom.addTextChangedListener(customTimingWatcher(
                liftGraceGroup, LIFT_GRACE_RADIO_IDS, LIFT_GRACE_CUSTOM_RADIO_ID, liftGraceCustom, 0L));
        workstationHost.addTextChangedListener(onText);
        workstationPort.addTextChangedListener(onText);
        preSharedToken.addTextChangedListener(onText);
    }

    private void openTriggerTestDialog() {
        DeskTriggerMode mode = deskModeFrom(deskMode.getSelectedItemPosition());
        PostureSensorSampler sampler = new PostureSensorSampler(
                SystemClock.elapsedRealtimeNanos(), SystemClock::elapsedRealtimeNanos);
        Vibrator vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        HapticCuePlayer cuePlayer = (vibrator != null && vibrator.hasVibrator())
                ? new HapticCuePlayer(new AndroidVibratorOutput(vibrator))
                : new HapticCuePlayer(pattern -> { });

        View content = getLayoutInflater().inflate(R.layout.dialog_trigger_test, null);
        AlertDialog dialog = LifelogDialogs.builder(this)
                .setTitle(R.string.trigger_test_title)
                .setView(content)
                .setNegativeButton(R.string.trigger_test_close, null)
                .create();

        TriggerTestSession session = new TriggerTestSession(mode, sampler, cuePlayer, snapshot ->
                runOnUiThread(() -> {
                    if (dialog.isShowing()) {
                        renderTriggerTest(dialog, content, snapshot);
                    }
                }));
        renderTriggerTest(dialog, content, session.snapshot());

        SensorListenerController testSensors = new SensorListenerController(this, event -> {
            long ts = event.timestamp;
            switch (event.sensor.getType()) {
                case Sensor.TYPE_ACCELEROMETER:
                    sampler.onAccelerometer(event.values, ts);
                    break;
                case Sensor.TYPE_GRAVITY:
                    sampler.onGravity(event.values, ts);
                    break;
                case Sensor.TYPE_PROXIMITY:
                    sampler.onProximity(event.values, ts);
                    break;
                case Sensor.TYPE_LIGHT:
                    sampler.onLight(event.values);
                    break;
                default:
                    return;
            }
            if (!session.isPassed()) {
                session.pump();
            }
        });

        dialog.setOnDismissListener(d -> testSensors.setArmed(false));
        dialog.show();
        testSensors.setArmed(true);
    }

    private void renderTriggerTest(AlertDialog dialog, View content, LifelogStatusSnapshot snapshot) {
        boolean passed = snapshot.state() == com.audio.lifelog.debounce.State.RECORDING;
        boolean postureReady = snapshot.postureReady();
        boolean stillnessReady = snapshot.stillnessReady();
        int green = getColor(R.color.lifelog_accent_synced);
        int amber = getColor(R.color.lifelog_accent_armed);

        dialog.setTitle(passed ? R.string.trigger_test_verified_title : R.string.trigger_test_title);
        TextView summary = content.findViewById(R.id.trigger_test_summary);
        TextView subtitle = content.findViewById(R.id.trigger_test_subtitle);
        View summaryDot = content.findViewById(R.id.trigger_test_summary_dot);
        View postureDot = content.findViewById(R.id.trigger_test_posture_dot);
        View stillnessDot = content.findViewById(R.id.trigger_test_stillness_dot);
        TextView postureValue = content.findViewById(R.id.trigger_test_posture_value);
        TextView stillnessValue = content.findViewById(R.id.trigger_test_stillness_value);
        ProgressBar progress = content.findViewById(R.id.trigger_test_progress);
        TextView conditions = content.findViewById(R.id.trigger_test_conditions);

        if (passed) {
            summary.setText(R.string.trigger_test_summary_verified);
            subtitle.setText(R.string.trigger_test_instruction_verified);
        } else if (postureReady) {
            summary.setText(R.string.trigger_test_summary_settling);
            subtitle.setText(R.string.trigger_test_instruction);
        } else {
            summary.setText(R.string.trigger_test_summary_waiting);
            subtitle.setText(R.string.trigger_test_instruction);
        }

        summaryDot.setBackgroundTintList(ColorStateList.valueOf(passed ? green : amber));
        postureDot.setBackgroundTintList(ColorStateList.valueOf(postureReady ? green : amber));
        stillnessDot.setBackgroundTintList(ColorStateList.valueOf(stillnessReady ? green : amber));

        postureValue.setText(postureReady
                ? "✓ " + snapshot.postureLabel()
                : snapshot.postureLabel());
        double required = Math.max(0.0, snapshot.stillnessRequiredSeconds());
        double elapsed = Math.max(0.0, Math.min(snapshot.stillnessSeconds(), required));
        stillnessValue.setText(stillnessReady
                ? "✓ " + getString(R.string.trigger_test_ready)
                : String.format(java.util.Locale.US, "%.1f / %.1fs", elapsed, required));

        int progressPercent = required > 0.0
                ? (int) Math.round(100.0 * elapsed / required) : 0;
        if (stillnessReady) {
            progressPercent = 100;
        }
        progress.setProgress(Math.max(0, Math.min(100, progressPercent)));
        progress.setProgressTintList(ColorStateList.valueOf(stillnessReady ? green : amber));

        if (conditions != null) {
            boolean quietActive = com.audio.lifelog.settings.QuietScheduleEvaluator.isQuietAt(
                    repository.load().quietSchedules(), java.time.ZonedDateTime.now());
            boolean micGranted = PermissionChecks.hasRecordAudio(this);
            conditions.setText(ConditionReadinessModel.formatDryRunConditions(
                    snapshot, quietActive, micGranted));
        }
    }

    private static int deskModeIndex(DeskTriggerMode mode) {
        switch (mode) {
            case FACE_DOWN_ONLY:
                return 1;
            case FACE_UP_DESK:
                return 2;
            case FACE_UP_OR_DOWN:
            default:
                return 0;
        }
    }

    private static DeskTriggerMode deskModeFrom(int position) {
        switch (position) {
            case 1:
                return DeskTriggerMode.FACE_DOWN_ONLY;
            case 2:
                return DeskTriggerMode.FACE_UP_DESK;
            case 0:
            default:
                return DeskTriggerMode.FACE_UP_OR_DOWN;
        }
    }

    /** Commits the whole snapshot in one transaction; the repository is the only owner. */
    private void saveFromViews() {
        if (suppressToggleSave) {
            return;
        }
        Settings current = repository.load();
        Settings.Builder builder = current.toBuilder()
                .deskTriggerMode(deskModeFrom(deskMode.getSelectedItemPosition()))
                .wifiFilterEnabled(wifiFilterEffective())
                .wifiAutoArmOnRejoin(wifiFilterEffective() && wifiAutoArm.isChecked())
                .allowedSsids(parseSsids(allowedSsids.getText().toString()))
                .transitInhibitEnabled(transitGuardEffective())
                .syncFrequency(syncFrequencyFromCheckedId(syncFrequencyGroup.getCheckedRadioButtonId()))
                .weeklySyncDay(DayOfWeek.of(Math.max(1, Math.min(7,
                        weeklySyncDaySpinner.getSelectedItemPosition() + 1))))
                .syncRequireCharging(syncRequireCharging.isChecked())
                .syncRequireUnmetered(syncRequireUnmetered.isChecked())
                .debounceSeconds(parsePositiveSeconds(debounceCustom.getText().toString(),
                        current.debounceSeconds(), 1L))
                .liftGraceSeconds(parsePositiveSeconds(liftGraceCustom.getText().toString(),
                        current.liftGraceSeconds(), 0L))
                .chunkDuration(chunkFromCheckedId(chunkGroup.getCheckedRadioButtonId()))
                .retentionPolicy(retentionFrom(retention.getSelectedItemPosition()))
                .autoCheckUpdatesOnLaunch(autoUpdate.isChecked())
                .updateChannel(updateChannelGroup != null
                        && updateChannelGroup.getCheckedRadioButtonId() == R.id.update_channel_beta_radio
                        ? UpdateChannel.BETA : UpdateChannel.STABLE)
                .glyphBrightnessPercent(glyphBrightnessSeekBar != null
                        ? glyphBrightnessSeekBar.getProgress() + 1
                        : current.glyphBrightnessPercent())
                .workstation(readWorkstation(current.workstation()))
                .preSharedToken(preSharedToken.getText().toString());
        Settings updated = builder.build();
        repository.save(updated);
        applyAutoArmAvailability();
        if (current.syncFrequency() != updated.syncFrequency()
                || current.weeklySyncDay() != updated.weeklySyncDay()
                || current.syncRequireCharging() != updated.syncRequireCharging()
                || current.syncRequireUnmetered() != updated.syncRequireUnmetered()) {
            try {
                NightlyOffloadSetup.configure(new WorkManagerOffloadScheduler(this), updated);
            } catch (IllegalStateException ignored) {
                // WorkManager may not be initialized in isolated Activity unit tests.
            }
        }
        // Only Wi-Fi edits need to reach a live session. Initial render callbacks and unrelated
        // controls still persist normally but do not start/signal the background service. The
        // rejoin opt-in is part of that half: a toggle-only save must update a running service.
        if (current.wifiFilterEnabled() != updated.wifiFilterEnabled()
                || !current.allowedSsids().equals(updated.allowedSsids())
                || current.wifiAutoArmOnRejoin() != updated.wifiAutoArmOnRejoin()) {
            notifySettingsChanged();
        }
    }

    /** The manual path always reports its result plainly; the launch path stays silent on error. */
    private void checkForUpdates() {
        if (!LaunchUpdateCheck.updateChecksEnabled()) {
            return;
        }
        LaunchUpdateCheck.newRunner(this).check(true);
    }

    /** A saved change reaches an already-armed session without an arm/disarm cycle. */
    private void notifySettingsChanged() {
        startService(new Intent(this, LifelogForegroundService.class)
                .setAction(LifelogForegroundService.ACTION_SETTINGS_CHANGED));
    }

    /**
     * The single permission check for the Wi-Fi half of this screen. Keeping it in one method
     * prevents the render, persist and enable paths from disagreeing about whether the stored
     * filter is genuinely active.
     */
    private boolean locationGranted() {
        return PermissionChecks.hasFineLocation(this);
    }

    private boolean wifiFilterEffective() {
        return wifiFilter.isChecked() && locationGranted();
    }

    /**
     * The rejoin toggle is visibly available only while the whitelist filter is on. Turning the
     * filter off clears the toggle so a disabled feature can never look active, and the record
     * saved by {@link #saveFromViews()} has already dropped the stored flag. No permission is
     * involved: this is a local UI availability rule, not a new guard.
     */
    private void applyAutoArmAvailability() {
        boolean available = wifiFilter.isChecked() && locationGranted();
        wifiAutoArm.setEnabled(available);
        wifiAutoArmHint.setText(available
                ? R.string.settings_wifi_auto_arm_hint_on
                : R.string.settings_wifi_auto_arm_hint_off);
        if (!available && wifiAutoArm.isChecked()) {
            suppressToggleSave = true;
            try {
                wifiAutoArm.setChecked(false);
            } finally {
                suppressToggleSave = false;
            }
        }
    }

    private void onWifiFilterEnabled() {
        if (locationGranted()) {
            saveFromViews(); // already granted: an OS prompt would be pointless
            return;
        }
        LifelogDialogs.builder(this)
                .setTitle(R.string.wifi_permission_title)
                .setMessage(R.string.wifi_permission_message)
                .setPositiveButton(R.string.wifi_permission_continue,
                        (dialog, which) -> requestWifiLocation())
                .setNegativeButton(R.string.wifi_permission_cancel,
                        (dialog, which) -> revertWifiToggle())
                .setOnCancelListener(dialog -> revertWifiToggle())
                .show();
    }

    private void requestWifiLocation() {
        requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION},
                REQUEST_WIFI_LOCATION);
    }

    private void revertWifiToggle() {
        if (wifiFilter.isChecked()) {
            // The listener persists the effective (off) value through the one repository.
            wifiFilter.setChecked(false);
        } else {
            saveFromViews();
        }
    }

    /** One-tap whitelisting: reads the current SSID once and appends it to the saved list. */
    private void onAddCurrentNetwork() {
        String ssid = ssidReader.currentSsid(locationGranted());
        if (ssid == null) {
            LifelogDialogs.builder(this)
                    .setTitle(R.string.wifi_ssid_unavailable_title)
                    .setMessage(R.string.wifi_ssid_unavailable_message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        List<String> ssids = parseSsids(allowedSsids.getText().toString());
        if (!ssids.contains(ssid)) {
            ssids.add(ssid);
            // The text watcher commits the whole snapshot in one transaction.
            allowedSsids.setText(String.join(", ", ssids));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Finishes an accepted handoff after the permission screen; a plain launch has none.
        LaunchUpdateCheck.retryPendingInstall(this);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == LaunchUpdateCheck.REQUEST_INSTALL) {
            LaunchUpdateCheck.reportInstallResult(resultCode);
        } else if (requestCode == REQUEST_QR_SCAN && resultCode == RESULT_OK && data != null) {
            if (data.getBooleanExtra(QrScannerActivity.EXTRA_FALLBACK_PASTE, false)) {
                String reason = data.getStringExtra(QrScannerActivity.EXTRA_FALLBACK_REASON);
                showPairingJsonPasteDialog(reason);
                return;
            }
            String scanned = data.getStringExtra(QrScannerActivity.EXTRA_QR_PAYLOAD);
            if (scanned != null && applyPairingPayload(scanned)) {
                if (haptics != null) {
                    haptics.performGlyphLockIn();
                }
                onTestConnection();
            }
        }
    }

    private void onScanPairingQr() {
        if (haptics != null) {
            haptics.performClick();
        }
        // Always use the built-in offline scanner; never delegate pairing to an untrusted
        // third-party scanner intent.
        Intent scanIntent = new Intent(this, QrScannerActivity.class);
        startActivityForResult(scanIntent, REQUEST_QR_SCAN);
    }

    private void showPairingJsonPasteDialog(String message) {
        View container = getLayoutInflater().inflate(R.layout.dialog_pairing_paste, null);
        EditText input = container.findViewById(R.id.pairing_paste_input);
        com.google.android.material.dialog.MaterialAlertDialogBuilder builder =
                LifelogDialogs.builder(this)
                        .setTitle(R.string.settings_pairing_qr_paste_title)
                        .setView(container)
                        .setPositiveButton(android.R.string.ok,
                                (dialog, which) -> {
                                    if (applyPairingPayload(input.getText().toString())) {
                                        onTestConnection();
                                    }
                                })
                        .setNegativeButton(android.R.string.cancel, null);
        if (message != null && !message.trim().isEmpty()) {
            builder.setMessage(message.trim());
        }
        builder.show();
    }

    boolean applyPairingPayload(String rawJson) {
        try {
            PairingQrPayload payload = PairingQrPayload.parse(rawJson);
            Settings updated = repository.load().toBuilder()
                    .workstation(payload.address())
                    .preSharedToken(payload.token())
                    .workstationCertSha256(payload.certSha256())
                    .build();
            repository.save(updated);
            suppressToggleSave = true;
            try {
                render(updated);
            } finally {
                suppressToggleSave = false;
            }
            return true;
        } catch (IllegalArgumentException invalid) {
            LifelogDialogs.builder(this)
                    .setTitle(R.string.settings_pairing_qr_invalid_title)
                    .setMessage(R.string.settings_pairing_qr_invalid_message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return false;
        }
    }

    /**
     * The single permission check for this screen. Keeping it in one method prevents the render,
     * persist and enable paths from drifting about what "the guard is effective" means.
     */
    private void applyMonochromeAdapter(Spinner spinner, int arrayResId) {
        if (spinner == null) {
            return;
        }
        spinner.setAdapter(new LifelogDropdownAdapter(this, spinner, arrayResId));
    }

    private boolean motionAccessGranted() {
        return PermissionChecks.hasActivityRecognition(this);
    }

    private static String formatInstalledVersion(Context context) {
        try {
            android.content.pm.PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            String versionName = (info.versionName == null || info.versionName.trim().isEmpty())
                    ? "unknown" : info.versionName.trim();
            long versionCode = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P
                    ? info.getLongVersionCode()
                    : info.versionCode;
            return "Version " + versionName + " (Build " + versionCode + ")";
        } catch (PackageManager.NameNotFoundException err) {
            android.util.Log.w("SettingsActivity", "Unable to read installed app version", err);
            return "Version unknown";
        }
    }

    /**
     * This screen is the single writer of the transit preference, so it is also the single owner
     * of the "permission granted before the guard can be on" invariant. No other module has to
     * re-check a permission to know whether the stored guard is genuinely active.
     */
    private boolean transitGuardEffective() {
        return transitInhibit.isChecked() && motionAccessGranted();
    }

    private void onTransitGuardEnabled() {
        if (motionAccessGranted()) {
            saveFromViews(); // already granted: an OS prompt would be pointless
            return;
        }
        LifelogDialogs.builder(this)
                .setTitle(R.string.transit_permission_title)
                .setMessage(R.string.transit_permission_message)
                .setPositiveButton(R.string.transit_permission_continue,
                        (dialog, which) -> requestTransitPermission())
                .setNegativeButton(R.string.transit_permission_cancel,
                        (dialog, which) -> revertTransitToggle())
                // Back / outside tap is a cancellation, not an acceptance.
                .setOnCancelListener(dialog -> revertTransitToggle())
                .show();
    }

    private void requestTransitPermission() {
        requestPermissions(new String[]{Manifest.permission.ACTIVITY_RECOGNITION},
                REQUEST_TRANSIT_ACTIVITY);
    }

    private void revertTransitToggle() {
        if (transitInhibit.isChecked()) {
            // The listener persists the effective (off) value through the one repository.
            transitInhibit.setChecked(false);
        } else {
            saveFromViews();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
            int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_WIFI_LOCATION) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                saveFromViews();
            } else {
                // Denial leaves the filter off but leaves the saved SSIDs and all local capture
                // untouched: the app stays fully usable without this optional permission.
                revertWifiToggle();
            }
            return;
        }
        if (requestCode != REQUEST_TRANSIT_ACTIVITY) {
            return;
        }
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            saveFromViews();
        } else {
            // Denial leaves the guard off but changes nothing else: desk capture needs no motion
            // access, so the app stays fully usable without this optional permission.
            revertTransitToggle();
        }
    }

    interface ProbeCallback {
        void onResult(ProbeResult result);
    }

    interface ConnectionProber {
        void probe(SyncTarget target, String token, String certSha256, ProbeCallback callback);
    }

    void setConnectionProberForTest(ConnectionProber prober) {
        this.connectionProber = prober;
    }

    private void onTestConnection() {
        if (haptics != null) {
            haptics.performClick();
        }
        saveFromViews();
        Settings current = repository.load();
        SyncTarget target = SyncTarget.resolve(current.workstation(), null);
        if (!target.resolved()) {
            showProbeStatus(getString(R.string.settings_workstation_address_required));
            return;
        }
        showProbeStatus(getString(R.string.settings_testing_connection));
        connectionProber.probe(target, current.preSharedToken(), current.workstationCertSha256(),
                result -> {
                    com.audio.lifelog.sync.WorkstationLinkBus.publish(
                            com.audio.lifelog.sync.WorkstationLinkSnapshot.fromProbe(
                                    result, System.currentTimeMillis()));
                    runOnUiThread(() -> showProbeStatus(result.formatSummary()));
                });
    }

    private void showProbeStatus(String message) {
        if (connectionProbeStatus != null) {
            connectionProbeStatus.setVisibility(View.VISIBLE);
            connectionProbeStatus.setText(message);
        }
    }

    private WorkstationAddress readWorkstation(WorkstationAddress previous) {
        if (workstationAuto.isChecked()) {
            return WorkstationAddress.automatic();
        }
        String host = workstationHost.getText().toString().trim();
        String portText = workstationPort.getText().toString().trim();
        if (host.isEmpty()) {
            return previous.autoMdns() ? WorkstationAddress.manualUnconfigured() : previous;
        }
        String preservedScheme = (!previous.autoMdns() && previous.scheme() != null
                && !previous.scheme().trim().isEmpty())
                ? previous.scheme() : "http";
        if (portText.isEmpty()) {
            try {
                if (host.contains("://")) {
                    return WorkstationAddress.parse(host);
                }
                return WorkstationAddress.parse(preservedScheme + "://" + host);
            } catch (IllegalArgumentException invalidInput) {
                return previous.autoMdns() ? WorkstationAddress.manualUnconfigured() : previous;
            }
        }
        try {
            if (host.contains("://")) {
                WorkstationAddress parsed = WorkstationAddress.parse(host);
                return WorkstationAddress.manual(parsed.scheme(), parsed.host(),
                        Integer.parseInt(portText));
            }
            return WorkstationAddress.manual(preservedScheme, host, Integer.parseInt(portText));
        } catch (IllegalArgumentException invalidInput) {
            // Partial typing or a bad port must not erase the last complete override.
            return previous.autoMdns() ? WorkstationAddress.manualUnconfigured() : previous;
        }
    }

    private static List<String> parseSsids(String raw) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String ssid = part.trim();
            if (!ssid.isEmpty()) {
                unique.add(ssid);
            }
        }
        return new ArrayList<>(unique);
    }

    /** The retention spinner entries are declared in RetentionPolicy order in strings.xml. */
    private static RetentionPolicy retentionFrom(int position) {
        RetentionPolicy[] policies = RetentionPolicy.values();
        return position >= 0 && position < policies.length
                ? policies[position] : RetentionPolicy.PURGE_AFTER_48_HOURS;
    }

    private static DebounceWindow debounceFromCheckedId(int checkedId) {
        DebounceWindow[] windows = DebounceWindow.values();
        for (int i = 0; i < DEBOUNCE_RADIO_IDS.length; i++) {
            if (DEBOUNCE_RADIO_IDS[i] == checkedId) {
                return windows[i];
            }
        }
        return DebounceWindow.SECONDS_30;
    }

    private static ChunkDuration chunkFromCheckedId(int checkedId) {
        ChunkDuration[] durations = ChunkDuration.values();
        for (int i = 0; i < CHUNK_RADIO_IDS.length; i++) {
            if (CHUNK_RADIO_IDS[i] == checkedId) {
                return durations[i];
            }
        }
        return Settings.defaults().chunkDuration();
    }

    private static SyncFrequency syncFrequencyFromCheckedId(int checkedId) {
        SyncFrequency[] values = SyncFrequency.values();
        for (int i = 0; i < SYNC_FREQ_RADIO_IDS.length; i++) {
            if (SYNC_FREQ_RADIO_IDS[i] == checkedId) {
                return values[i];
            }
        }
        return SyncFrequency.DAILY;
    }

    private void syncTimingControls(
            RadioGroup group, int[] radioIds, int customRadioId, View customRow,
            EditText input, long seconds) {
        int match = -1;
        for (int i = 0; i < TIMING_PRESET_SECONDS.length; i++) {
            if (TIMING_PRESET_SECONDS[i] == seconds) {
                match = radioIds[i];
                break;
            }
        }
        if (match != -1) {
            group.check(match);
            if (customRow != null) {
                customRow.setVisibility(View.GONE);
            }
        } else {
            group.check(customRadioId);
            if (customRow != null) {
                customRow.setVisibility(View.VISIBLE);
            }
        }
        input.setText(Long.toString(seconds));
    }

    private static long presetSecondsFor(int checkedId, int[] radioIds, long fallback) {
        for (int i = 0; i < radioIds.length; i++) {
            if (radioIds[i] == checkedId) {
                return TIMING_PRESET_SECONDS[i];
            }
        }
        return fallback;
    }

    private void showKeyboard(View target) {
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(target, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard(View target) {
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(target.getWindowToken(), 0);
        }
    }

    private TextWatcher customTimingWatcher(
            RadioGroup group, int[] radioIds, int customRadioId, EditText input, long minAllowed) {
        return new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (suppressToggleSave) {
                    return;
                }
                long parsed = parsePositiveSeconds(s.toString(), -1L, minAllowed);
                if (parsed >= minAllowed) {
                    input.setError(null);
                    suppressToggleSave = true;
                    try {
                        int match = -1;
                        for (int i = 0; i < TIMING_PRESET_SECONDS.length; i++) {
                            if (TIMING_PRESET_SECONDS[i] == parsed) {
                                match = radioIds[i];
                                break;
                            }
                        }
                        if (match != -1) {
                            group.check(match);
                        } else {
                            group.check(customRadioId);
                        }
                    } finally {
                        suppressToggleSave = false;
                    }
                    saveFromViews();
                } else {
                    input.setError(getString(R.string.settings_custom_seconds_invalid, minAllowed));
                }
            }

            @Override
            public void afterTextChanged(Editable s) { }
        };
    }

    private static long parsePositiveSeconds(String raw, long fallback, long minAllowed) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        try {
            long value = Long.parseLong(raw.trim());
            return value >= minAllowed ? value : fallback;
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    EditText debounceCustomInput() {
        return debounceCustom;
    }

    EditText liftGraceCustomInput() {
        return liftGraceCustom;
    }

    private View buildCustomSecondsRow(View anchor, String hint) {
        android.view.ViewGroup parent = (android.view.ViewGroup) anchor.getParent();
        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_input_surface);
        row.setPadding(dp(12), dp(2), dp(12), dp(2));
        row.setVisibility(View.GONE);

        EditText input = new EditText(this);
        input.setTag("custom_seconds_input");
        input.setHint(hint);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setBackground(null);
        input.setTextColor(getColor(R.color.lifelog_ink_primary));
        input.setHintTextColor(getColor(R.color.lifelog_ink_tertiary));
        input.setFontFeatureSettings("tnum");
        input.setTextSize(14f);
        input.setMinHeight(dp(48));
        row.addView(input, new android.widget.LinearLayout.LayoutParams(
                0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView unit = new TextView(this);
        unit.setText(R.string.settings_seconds_unit);
        unit.setTextColor(getColor(R.color.lifelog_ink_secondary));
        unit.setTextSize(12f);
        unit.setPadding(dp(8), 0, 0, 0);
        row.addView(unit);

        android.widget.LinearLayout.LayoutParams params = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        int index = parent.indexOfChild(anchor) + 1;
        parent.addView(row, index, params);
        return row;
    }

    private RadioGroup buildLiftGraceGroup(View anchor) {
        android.view.ViewGroup parent = (android.view.ViewGroup) anchor.getParent();
        int insertIndex = parent.indexOfChild(anchor) + 1;

        TextView label = new TextView(this);
        label.setText(R.string.settings_lift_grace_label);
        label.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        label.setTextColor(getColor(R.color.lifelog_ink_primary));
        label.setTextSize(14f);
        android.widget.LinearLayout.LayoutParams labelParams = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(16);
        parent.addView(label, insertIndex, labelParams);

        TextView hint = new TextView(this);
        hint.setText(R.string.settings_lift_grace_hint);
        hint.setTextColor(getColor(R.color.lifelog_ink_secondary));
        hint.setTextSize(12f);
        android.widget.LinearLayout.LayoutParams hintParams = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        hintParams.topMargin = dp(2);
        parent.addView(hint, insertIndex + 1, hintParams);

        RadioGroup group = new RadioGroup(this);
        group.setOrientation(RadioGroup.HORIZONTAL);
        android.widget.LinearLayout.LayoutParams groupParams = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        groupParams.topMargin = dp(8);
        String[] labels = {"15s", "30s", "60s"};
        android.graphics.Typeface medium =
                android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL);
        for (int i = 0; i < LIFT_GRACE_RADIO_IDS.length; i++) {
            android.widget.RadioButton radio = new android.widget.RadioButton(this);
            radio.setId(LIFT_GRACE_RADIO_IDS[i]);
            radio.setButtonDrawable(null);
            radio.setBackgroundResource(R.drawable.bg_segmented_pill);
            radio.setTypeface(medium);
            radio.setFontFeatureSettings("tnum");
            radio.setGravity(android.view.Gravity.CENTER);
            radio.setText(labels[i]);
            radio.setTextColor(getColorStateList(R.color.selector_segmented_pill_text));
            radio.setTextSize(13f);
            RadioGroup.LayoutParams rp = new RadioGroup.LayoutParams(0, dp(44), 1f);
            rp.setMarginEnd(dp(4));
            group.addView(radio, rp);
        }
        android.widget.RadioButton customRadio = new android.widget.RadioButton(this);
        customRadio.setId(LIFT_GRACE_CUSTOM_RADIO_ID);
        customRadio.setButtonDrawable(null);
        customRadio.setBackgroundResource(R.drawable.bg_segmented_pill);
        customRadio.setTypeface(medium);
        customRadio.setGravity(android.view.Gravity.CENTER);
        customRadio.setText(R.string.settings_custom_option);
        customRadio.setTextColor(getColorStateList(R.color.selector_segmented_pill_text));
        customRadio.setTextSize(12f);
        RadioGroup.LayoutParams crp = new RadioGroup.LayoutParams(0, dp(44), 1.15f);
        group.addView(customRadio, crp);

        parent.addView(group, insertIndex + 2, groupParams);
        return group;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private android.widget.LinearLayout buildQuietSchedulesSection(View anchor) {
        android.view.ViewGroup parent = (android.view.ViewGroup) anchor.getParent();
        int insertIndex = parent.indexOfChild(anchor) + 1;

        TextView header = new TextView(this);
        header.setText(R.string.settings_quiet_schedules_label);
        header.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        header.setTextColor(getColor(R.color.lifelog_ink_primary));
        header.setTextSize(14f);
        android.widget.LinearLayout.LayoutParams hp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(16);
        parent.addView(header, insertIndex, hp);

        TextView hint = new TextView(this);
        hint.setText(R.string.settings_quiet_schedules_hint);
        hint.setTextColor(getColor(R.color.lifelog_ink_secondary));
        hint.setTextSize(12f);
        android.widget.LinearLayout.LayoutParams htp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        htp.topMargin = dp(2);
        parent.addView(hint, insertIndex + 1, htp);

        android.widget.LinearLayout list = new android.widget.LinearLayout(this);
        list.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        parent.addView(list, insertIndex + 2, lp);

        com.google.android.material.button.MaterialButton addBtn =
                new com.google.android.material.button.MaterialButton(
                        this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        addBtn.setText(R.string.settings_add_quiet_schedule);
        addBtn.setAllCaps(false);
        addBtn.setTextSize(13f);
        addBtn.setCornerRadius(dp(10));
        addBtn.setStrokeColor(ColorStateList.valueOf(getColor(R.color.lifelog_outline_strong)));
        addBtn.setStrokeWidth(dp(1));
        addBtn.setTextColor(getColor(R.color.lifelog_ink_primary));
        addBtn.setOnClickListener(v -> {
            if (haptics != null) {
                haptics.performClick();
            }
            openQuietScheduleDialog(null);
        });
        android.widget.LinearLayout.LayoutParams bp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48));
        bp.topMargin = dp(8);
        parent.addView(addBtn, insertIndex + 3, bp);

        return list;
    }

    private void renderQuietSchedules(List<QuietSchedule> schedules) {
        if (quietSchedulesList == null) {
            return;
        }
        quietSchedulesList.removeAllViews();
        android.graphics.Typeface medium =
                android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL);
        for (int i = 0; i < schedules.size(); i++) {
            QuietSchedule schedule = schedules.get(i);
            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(52));
            row.setPadding(0, dp(8), 0, dp(8));
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> {
                if (haptics != null) {
                    haptics.performClick();
                }
                openQuietScheduleDialog(schedule);
            });

            android.widget.LinearLayout textCol = new android.widget.LinearLayout(this);
            textCol.setOrientation(android.widget.LinearLayout.VERTICAL);
            TextView title = new TextView(this);
            title.setText(schedule.label());
            title.setTypeface(medium);
            title.setTextColor(getColor(R.color.lifelog_ink_primary));
            title.setTextSize(14f);
            textCol.addView(title);

            TextView subtitle = new TextView(this);
            String range = schedule.timeRangeLabel().replace(" - ", " – ");
            subtitle.setText(range + " · Tap to edit");
            subtitle.setFontFeatureSettings("tnum");
            subtitle.setTextColor(getColor(R.color.lifelog_ink_secondary));
            subtitle.setTextSize(12f);
            textCol.addView(subtitle);

            row.addView(textCol, new android.widget.LinearLayout.LayoutParams(
                    0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            com.google.android.material.materialswitch.MaterialSwitch toggle =
                    new com.google.android.material.materialswitch.MaterialSwitch(this);
            toggle.setThumbTintList(ColorStateList.valueOf(getColor(R.color.lifelog_canvas)));
            toggle.setTrackTintList(getColorStateList(R.color.selector_switch_track));
            toggle.setChecked(schedule.enabled());
            toggle.setContentDescription(schedule.label() + " quiet schedule");
            toggle.setOnCheckedChangeListener((b, checked) -> {
                if (haptics != null) {
                    haptics.performTick();
                }
                updateQuietScheduleEnabled(schedule.id(), checked);
            });
            row.addView(toggle);

            quietSchedulesList.addView(row);
            if (i < schedules.size() - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(getColor(R.color.lifelog_outline));
                quietSchedulesList.addView(divider, new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            }
        }
    }

    private void openQuietScheduleDialog(QuietSchedule existing) {
        boolean isEdit = existing != null;
        View body = getLayoutInflater().inflate(R.layout.dialog_quiet_schedule, null);
        EditText labelInput = body.findViewById(R.id.quiet_label_input);
        EditText startInput = body.findViewById(R.id.quiet_start_input);
        EditText endInput = body.findViewById(R.id.quiet_end_input);
        labelInput.setText(isEdit ? existing.label() : "Sleep");
        startInput.setText(isEdit ? formatMinutes(existing.startMinuteOfDay()) : "22:30");
        endInput.setText(isEdit ? formatMinutes(existing.endMinuteOfDay()) : "06:30");

        java.time.DayOfWeek[] allDays = java.time.DayOfWeek.values();
        android.widget.CompoundButton[] dayBoxes =
                new android.widget.CompoundButton[allDays.length];
        for (int i = 0; i < allDays.length; i++) {
            dayBoxes[i] = body.findViewById(QUIET_DAY_IDS[i]);
            dayBoxes[i].setChecked(!isEdit || existing.days().contains(allDays[i]));
        }

        AlertDialog.Builder builder = LifelogDialogs.builder(this)
                .setTitle(isEdit ? R.string.quiet_schedule_edit_title : R.string.quiet_schedule_title)
                .setView(body)
                .setPositiveButton(isEdit ? R.string.quiet_schedule_save : R.string.quiet_schedule_add, null)
                .setNegativeButton(android.R.string.cancel, null);
        if (isEdit) {
            builder.setNeutralButton(R.string.quiet_schedule_delete,
                    (d, w) -> confirmDeleteQuietSchedule(existing.id()));
        }
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> {
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (positive != null) {
                positive.setOnClickListener(v -> {
                    int startMin = parseHhMmStrict(startInput.getText().toString());
                    int endMin = parseHhMmStrict(endInput.getText().toString());
                    if (startMin < 0) {
                        startInput.setError(getString(R.string.quiet_schedule_invalid_time));
                        return;
                    }
                    if (endMin < 0) {
                        endInput.setError(getString(R.string.quiet_schedule_invalid_time));
                        return;
                    }
                    java.util.Set<java.time.DayOfWeek> days =
                            java.util.EnumSet.noneOf(java.time.DayOfWeek.class);
                    for (int i = 0; i < allDays.length; i++) {
                        if (dayBoxes[i].isChecked()) {
                            days.add(allDays[i]);
                        }
                    }
                    if (days.isEmpty()) {
                        labelInput.setError(getString(R.string.quiet_schedule_need_day));
                        return;
                    }
                    String label = labelInput.getText().toString().trim();
                    if (label.isEmpty()) {
                        label = "Quiet";
                    }
                    Settings current = repository.load();
                    List<QuietSchedule> next = new ArrayList<>();
                    if (isEdit) {
                        QuietSchedule updated = QuietSchedule.ofMinutes(
                                existing.id(), label, startMin, endMin, days, existing.enabled());
                        for (QuietSchedule s : current.quietSchedules()) {
                            next.add(s.id().equals(existing.id()) ? updated : s);
                        }
                    } else {
                        next.addAll(current.quietSchedules());
                        next.add(QuietSchedule.ofMinutes(
                                "qs-" + java.util.UUID.randomUUID(), label, startMin, endMin, days, true));
                    }
                    repository.save(current.toBuilder().quietSchedules(next).build());
                    renderQuietSchedules(next);
                    notifySettingsChanged();
                    dialog.dismiss();
                });
            }
        });
        dialog.show();
    }

    private void confirmDeleteQuietSchedule(String id) {
        LifelogDialogs.builder(this)
                .setTitle(R.string.quiet_schedule_delete_title)
                .setMessage(R.string.quiet_schedule_delete_message)
                .setPositiveButton(R.string.quiet_schedule_delete, (d, w) -> removeQuietSchedule(id))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static int parseHhMmStrict(String raw) {
        if (raw == null) {
            return -1;
        }
        String[] parts = raw.trim().split(":");
        if (parts.length != 2) {
            return -1;
        }
        try {
            int h = Integer.parseInt(parts[0].trim());
            int m = Integer.parseInt(parts[1].trim());
            if (h < 0 || h > 23 || m < 0 || m > 59) {
                return -1;
            }
            return h * 60 + m;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static String formatMinutes(int minutesOfDay) {
        int h = Math.max(0, Math.min(23, minutesOfDay / 60));
        int m = Math.max(0, Math.min(59, minutesOfDay % 60));
        return String.format(java.util.Locale.US, "%02d:%02d", h, m);
    }

    private void updateQuietScheduleEnabled(String id, boolean enabled) {
        Settings current = repository.load();
        List<QuietSchedule> next = new ArrayList<>();
        for (QuietSchedule s : current.quietSchedules()) {
            next.add(s.id().equals(id) ? s.withEnabled(enabled) : s);
        }
        repository.save(current.toBuilder().quietSchedules(next).build());
        notifySettingsChanged();
    }

    private void removeQuietSchedule(String id) {
        Settings current = repository.load();
        List<QuietSchedule> next = new ArrayList<>();
        for (QuietSchedule s : current.quietSchedules()) {
            if (!s.id().equals(id)) {
                next.add(s);
            }
        }
        repository.save(current.toBuilder().quietSchedules(next).build());
        renderQuietSchedules(next);
        notifySettingsChanged();
    }

    private static int parseHhMm(String raw, int fallback) {
        if (raw == null) {
            return fallback;
        }
        String[] parts = raw.trim().split(":");
        if (parts.length != 2) {
            return fallback;
        }
        try {
            int h = Integer.parseInt(parts[0].trim());
            int m = Integer.parseInt(parts[1].trim());
            if (h < 0 || h > 23 || m < 0 || m > 59) {
                return fallback;
            }
            return h * 60 + m;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
