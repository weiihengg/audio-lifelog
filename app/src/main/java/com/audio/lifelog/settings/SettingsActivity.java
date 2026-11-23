package com.audio.lifelog.settings;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.Spinner;

import com.audio.lifelog.R;
import com.audio.lifelog.permissions.PermissionChecks;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Dedicated settings screen. Every change is written immediately through the one repository
 * interface; the screen keeps no second copy of the values. All controls except the transit guard
 * are purely local; switching the guard on is the one place that explains and requests the
 * optional motion permission, and it persists the guard only after that permission is granted.
 * The listening domain receives the whole stored record at the next arm, so every preference has
 * the repository as its only persistent owner.
 */
public final class SettingsActivity extends Activity {
    /** Distinct from MainActivity's onboarding request code; only the transit guard uses it. */
    private static final int REQUEST_TRANSIT_ACTIVITY = 7;

    /** Orders match DebounceWindow's declaration and the radio layout; never re-sort one alone. */
    private static final int[] DEBOUNCE_RADIO_IDS = {
            R.id.debounce_15_radio, R.id.debounce_30_radio, R.id.debounce_60_radio
    };

    private SettingsRepository repository;
    private Spinner deskMode;
    private CheckBox wifiFilter;
    private EditText allowedSsids;
    private CheckBox transitInhibit;
    private RadioGroup debounceGroup;
    private CheckBox nightlySync;
    private CheckBox workstationAuto;
    private EditText workstationHost;
    private EditText workstationPort;
    private Spinner retention;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        repository = new SharedPreferencesSettingsRepository(this);
        setContentView(R.layout.activity_settings);

        deskMode = findViewById(R.id.desk_mode_spinner);
        wifiFilter = findViewById(R.id.wifi_filter_toggle);
        allowedSsids = findViewById(R.id.allowed_ssids_input);
        transitInhibit = findViewById(R.id.transit_inhibit_toggle);
        debounceGroup = findViewById(R.id.debounce_group);
        nightlySync = findViewById(R.id.nightly_sync_toggle);
        workstationAuto = findViewById(R.id.workstation_auto_toggle);
        workstationHost = findViewById(R.id.workstation_host_input);
        workstationPort = findViewById(R.id.workstation_port_input);
        retention = findViewById(R.id.retention_spinner);

        render(repository.load());
        attachListeners();
    }

    private void render(Settings settings) {
        deskMode.setSelection(settings.deskTriggerMode() == DeskTriggerMode.FACE_UP_DESK ? 1 : 0);
        wifiFilter.setChecked(settings.wifiFilterEnabled());
        allowedSsids.setText(String.join(", ", settings.allowedSsids()));
        transitInhibit.setChecked(settings.transitInhibitEnabled() && motionAccessGranted());
        debounceGroup.check(DEBOUNCE_RADIO_IDS[settings.debounceWindow().ordinal()]);
        nightlySync.setChecked(settings.nightlySyncEnabled());
        WorkstationAddress workstation = settings.workstation();
        workstationAuto.setChecked(workstation.autoMdns());
        workstationHost.setText(workstation.host());
        workstationPort.setText(workstation.port() == 0 ? "" : Integer.toString(workstation.port()));
        retention.setSelection(settings.retentionPolicy().ordinal());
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
        CompoundButton.OnCheckedChangeListener onToggle = (button, checked) -> saveFromViews();
        wifiFilter.setOnCheckedChangeListener(onToggle);
        transitInhibit.setOnCheckedChangeListener((button, checked) -> {
            if (checked) {
                onTransitGuardEnabled();
            } else {
                // Turning the guard off is purely local; no permission is ever requested here.
                saveFromViews();
            }
        });
        nightlySync.setOnCheckedChangeListener(onToggle);
        workstationAuto.setOnCheckedChangeListener(onToggle);
        debounceGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId != -1) {
                saveFromViews();
            }
        });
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
    }

    /** Commits the whole snapshot in one transaction; the repository is the only owner. */
    private void saveFromViews() {
        Settings current = repository.load();
        Settings.Builder builder = current.toBuilder()
                .deskTriggerMode(deskMode.getSelectedItemPosition() == 1
                        ? DeskTriggerMode.FACE_UP_DESK : DeskTriggerMode.FACE_DOWN_ONLY)
                .wifiFilterEnabled(wifiFilter.isChecked())
                .allowedSsids(parseSsids(allowedSsids.getText().toString()))
                .transitInhibitEnabled(transitGuardEffective())
                .nightlySyncEnabled(nightlySync.isChecked())
                .debounceWindow(debounceFromCheckedId(debounceGroup.getCheckedRadioButtonId()))
                .retentionPolicy(retentionFrom(retention.getSelectedItemPosition()))
                .workstation(readWorkstation(current.workstation()));
        repository.save(builder.build());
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
}
