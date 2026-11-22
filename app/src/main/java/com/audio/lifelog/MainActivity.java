package com.audio.lifelog;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.TextView;

import com.audio.lifelog.permissions.FirstRunGate;
import com.audio.lifelog.permissions.OnboardingFlagStore;
import com.audio.lifelog.permissions.ServiceStartPolicy;

import java.util.ArrayList;
import java.util.List;

/** Onboarding entry point: requests permissions before arming the microphone service. */
public final class MainActivity extends Activity {
    private static final int REQUEST_PERMISSIONS = 1;

    private OnboardingFlagStore onboardingFlags;
    private TextView statusText;
    private boolean permissionRequestInFlight;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        onboardingFlags = new SharedPreferencesOnboardingFlagStore(this);
        setContentView(R.layout.activity_main);
        statusText = findViewById(R.id.status_text);

        findViewById(R.id.arm_button).setOnClickListener(v -> onArmClicked());
        findViewById(R.id.stop_button).setOnClickListener(v -> {
            stopService(new Intent(this, LifelogForegroundService.class));
            statusText.setText(R.string.status_disarmed);
        });

        if (!requestRequiredPermissionsIfNeeded()) {
            maybePromptBatteryOptimization();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_PERMISSIONS) {
            return;
        }
        permissionRequestInFlight = false;
        boolean granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        statusText.setText(granted ? R.string.status_ready : R.string.status_denied);
        maybePromptBatteryOptimization();
    }

    /** @return true when a runtime permission request was started. */
    private boolean requestRequiredPermissionsIfNeeded() {
        List<String> needed = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (needed.isEmpty()) {
            return false;
        }
        permissionRequestInFlight = true;
        requestPermissions(needed.toArray(new String[0]), REQUEST_PERMISSIONS);
        return true;
    }

    private void onArmClicked() {
        boolean granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        switch (ServiceStartPolicy.decide(granted, permissionRequestInFlight)) {
            case REQUEST_RECORD_AUDIO:
                requestRequiredPermissionsIfNeeded();
                statusText.setText(R.string.status_permission_requested);
                break;
            case STAY_DISARMED:
                statusText.setText(R.string.status_denied);
                break;
            case START_FOREGROUND_SERVICE:
                startForegroundService(new Intent(this, LifelogForegroundService.class));
                statusText.setText(R.string.status_armed);
                break;
            default:
                throw new IllegalStateException("Unhandled permission decision");
        }
    }

    private void maybePromptBatteryOptimization() {
        FirstRunGate gate = new FirstRunGate(onboardingFlags);
        if (!gate.shouldShowBatteryPrompt()) {
            return;
        }
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager != null && powerManager.isIgnoringBatteryOptimizations(getPackageName())) {
            gate.markPromptShown();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.battery_title)
                .setMessage(R.string.battery_message)
                .setPositiveButton(R.string.battery_allow, (dialog, which) -> {
                    Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                            .setData(Uri.parse("package:" + getPackageName()));
                    try {
                        startActivity(intent);
                    } catch (ActivityNotFoundException ignored) {
                        // OEM without the exemption screen: keep the app usable.
                    }
                })
                .setNegativeButton(R.string.battery_later, null)
                .show();
        // Count the prompt as shown as soon as it appears so it never recurs on later runs.
        gate.markPromptShown();
    }
}
