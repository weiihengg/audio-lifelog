package com.audio.lifelog.settings;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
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
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;

import com.audio.lifelog.R;
import com.audio.lifelog.LifelogForegroundService;
import com.audio.lifelog.SensorListenerController;
import com.audio.lifelog.haptics.AndroidVibratorOutput;
import com.audio.lifelog.haptics.HapticCuePlayer;
import com.audio.lifelog.haptics.UiHapticFeedback;
import com.audio.lifelog.integration.LifelogStatusSnapshot;
import com.audio.lifelog.integration.PostureSensorSampler;
import com.audio.lifelog.integration.TriggerTestSession;
import com.audio.lifelog.offload.NightlyOffloadSetup;
import com.audio.lifelog.offload.WorkManagerOffloadScheduler;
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

    /** Orders match DebounceWindow's declaration and the radio layout; never re-sort one alone. */
    private static final int[] DEBOUNCE_RADIO_IDS = {
            R.id.debounce_15_radio, R.id.debounce_30_radio, R.id.debounce_60_radio
    };
    /** Orders match ChunkDuration's declaration and the radio layout; never re-sort one alone. */
    private static final int[] CHUNK_RADIO_IDS = {
            R.id.chunk_30_radio, R.id.chunk_60_radio, R.id.chunk_off_radio
    };
    private static final int[] SYNC_FREQ_RADIO_IDS = {
            R.id.sync_freq_off, R.id.sync_freq_daily, R.id.sync_freq_weekly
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
    private RadioGroup chunkGroup;
    private CompoundButton nightlySync;
    private RadioGroup syncFrequencyGroup;
    private Spinner weeklySyncDaySpinner;
    private CompoundButton syncRequireCharging;
    private CompoundButton syncRequireUnmetered;
    private CompoundButton workstationAuto;
    private EditText workstationHost;
    private EditText workstationPort;
    private Spinner retention;
    private EditText preSharedToken;
    private CompoundButton autoUpdate;
    private UiHapticFeedback haptics;
    private boolean suppressToggleSave;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        repository = new SharedPreferencesSettingsRepository(this);
        haptics = UiHapticFeedback.from(this);
        setContentView(R.layout.activity_settings);

        deskMode = findViewById(R.id.desk_mode_spinner);
        wifiFilter = findViewById(R.id.wifi_filter_toggle);
        wifiAutoArm = findViewById(R.id.wifi_auto_arm_toggle);
        wifiAutoArmHint = findViewById(R.id.wifi_auto_arm_hint);
        allowedSsids = findViewById(R.id.allowed_ssids_input);
        addCurrentNetwork = findViewById(R.id.add_current_ssid_button);
        ssidReader = new WifiSsidReader(this);
        transitInhibit = findViewById(R.id.transit_inhibit_toggle);
        debounceGroup = findViewById(R.id.debounce_group);
        chunkGroup = findViewById(R.id.chunk_group);
        nightlySync = findViewById(R.id.nightly_sync_toggle);
        syncFrequencyGroup = findViewById(R.id.sync_frequency_group);
        weeklySyncDaySpinner = findViewById(R.id.weekly_sync_day_spinner);
        syncRequireCharging = findViewById(R.id.sync_require_charging_toggle);
        syncRequireUnmetered = findViewById(R.id.sync_require_unmetered_toggle);
        workstationAuto = findViewById(R.id.workstation_auto_toggle);
        workstationHost = findViewById(R.id.workstation_host_input);
        workstationPort = findViewById(R.id.workstation_port_input);
        retention = findViewById(R.id.retention_spinner);
        preSharedToken = findViewById(R.id.pre_shared_token_input);
        autoUpdate = findViewById(R.id.auto_update_toggle);

        render(repository.load());
        attachListeners();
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
        deskMode.setSelection(deskModeIndex(settings.deskTriggerMode()));
        wifiFilter.setChecked(settings.wifiFilterEnabled());
        wifiAutoArm.setChecked(settings.wifiAutoArmOnRejoin());
        allowedSsids.setText(String.join(", ", settings.allowedSsids()));
        transitInhibit.setChecked(settings.transitInhibitEnabled() && motionAccessGranted());
        debounceGroup.check(DEBOUNCE_RADIO_IDS[settings.debounceWindow().ordinal()]);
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
        applyAutoArmAvailability();
    }

    private void attachListeners() {
        deskMode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                saveFromViews();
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
        workstationAuto.setOnCheckedChangeListener(onToggle);
        findViewById(R.id.check_updates_button).setOnClickListener(view -> {
            if (haptics != null) {
                haptics.performClick();
            }
            checkForUpdates();
        });
        debounceGroup.setOnCheckedChangeListener(onRadio);
        chunkGroup.setOnCheckedChangeListener(onRadio);
        retention.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                saveFromViews();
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
                saveFromViews();
            }

            @Override
            public void afterTextChanged(Editable s) { }
        };
        allowedSsids.addTextChangedListener(onText);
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

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Testing Trigger & Sensors")
                .setMessage("Place your phone flat on a desk and keep it still...\n\n"
                        + "Posture: Waiting\nStillness: 0.0 / 3.0s")
                .setNegativeButton("Close", null)
                .create();

        TriggerTestSession session = new TriggerTestSession(mode, sampler, cuePlayer, snapshot ->
                runOnUiThread(() -> {
                    if (!dialog.isShowing()) {
                        return;
                    }
                    if (snapshot.state() == com.audio.lifelog.debounce.State.RECORDING) {
                        dialog.setTitle("✓ System Working");
                        dialog.setMessage("Trigger verified (" + snapshot.postureLabel()
                                + ").\n\nNo audio file was saved (dry-run test).");
                    } else {
                        dialog.setMessage(formatTestStatus(snapshot));
                    }
                }));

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

    private static String formatTestStatus(LifelogStatusSnapshot snapshot) {
        String stillness = snapshot.stillnessReady()
                ? "✓ Ready"
                : String.format(java.util.Locale.US, "%.1f / %.1fs",
                        Math.min(snapshot.stillnessSeconds(),
                                snapshot.stillnessRequiredSeconds()),
                        snapshot.stillnessRequiredSeconds());
        return "Place your phone flat on a desk and keep it still...\n\n"
                + "Posture: " + (snapshot.postureReady() ? "✓ " : "") + snapshot.postureLabel()
                + "\nStillness: " + stillness;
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
                .debounceWindow(debounceFromCheckedId(debounceGroup.getCheckedRadioButtonId()))
                .chunkDuration(chunkFromCheckedId(chunkGroup.getCheckedRadioButtonId()))
                .retentionPolicy(retentionFrom(retention.getSelectedItemPosition()))
                .autoCheckUpdatesOnLaunch(autoUpdate.isChecked())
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
        new AlertDialog.Builder(this)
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
            new AlertDialog.Builder(this)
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
        }
    }

    /**
     * The single permission check for this screen. Keeping it in one method prevents the render,
     * persist and enable paths from drifting about what "the guard is effective" means.
     */
    private boolean motionAccessGranted() {
        return PermissionChecks.hasActivityRecognition(this);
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
        new AlertDialog.Builder(this)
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

    private WorkstationAddress readWorkstation(WorkstationAddress previous) {
        if (workstationAuto.isChecked()) {
            return WorkstationAddress.automatic();
        }
        String host = workstationHost.getText().toString().trim();
        String portText = workstationPort.getText().toString().trim();
        if (host.isEmpty() || portText.isEmpty()) {
            return previous.autoMdns() ? WorkstationAddress.manualUnconfigured() : previous;
        }
        try {
            return WorkstationAddress.manual(host, Integer.parseInt(portText));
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
}
