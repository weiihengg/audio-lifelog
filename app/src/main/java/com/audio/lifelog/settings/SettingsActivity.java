package com.audio.lifelog.settings;

import android.app.Activity;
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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Dedicated settings screen. Every change is written immediately through the one repository
 * interface; the screen keeps no second copy of the values and requests no permission. The
 * listening domain receives the whole stored record at the next arm, so every preference has
 * the repository as its only persistent owner.
 */
public final class SettingsActivity extends Activity {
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
        transitInhibit.setChecked(settings.transitInhibitEnabled());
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
        transitInhibit.setOnCheckedChangeListener(onToggle);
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
                .transitInhibitEnabled(transitInhibit.isChecked())
                .nightlySyncEnabled(nightlySync.isChecked())
                .debounceWindow(debounceFromCheckedId(debounceGroup.getCheckedRadioButtonId()))
                .retentionPolicy(retentionFrom(retention.getSelectedItemPosition()))
                .workstation(readWorkstation(current.workstation()));
        repository.save(builder.build());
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
