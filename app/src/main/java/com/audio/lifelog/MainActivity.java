package com.audio.lifelog;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;

import com.audio.lifelog.haptics.UiHapticFeedback;
import com.audio.lifelog.permissions.BatteryPromptResponse;
import com.audio.lifelog.updates.LaunchUpdateCheck;
import com.audio.lifelog.permissions.FirstRunGate;
import com.audio.lifelog.permissions.OnboardingFlagStore;
import com.audio.lifelog.permissions.PermissionChecks;
import com.audio.lifelog.permissions.ServiceStartPolicy;

import java.util.ArrayList;
import java.util.List;

/** Onboarding entry point: requests permissions before arming the microphone service. */
public final class MainActivity extends Activity {
    private static final int REQUEST_PERMISSIONS = 1;
    private static final int REQUEST_BATTERY_EXEMPTION = 2;

    private OnboardingFlagStore onboardingFlags;
    private TextView statusText;
    private View statusDot;
    private UiHapticFeedback haptics;
    private boolean permissionRequestInFlight;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        onboardingFlags = new SharedPreferencesOnboardingFlagStore(this);
        haptics = UiHapticFeedback.from(this);
        setContentView(R.layout.activity_main);
        statusText = findViewById(R.id.status_text);
        statusDot = findViewById(R.id.status_dot);

        findViewById(R.id.arm_button).setOnClickListener(v -> onArmClicked());
        findViewById(R.id.stop_button).setOnClickListener(v -> {
            // Disarm goes through the same command the tile uses; the domain owns the rule,
            // including finalizing an active session. No second stop path lives here.
            if (haptics != null) {
                haptics.performDestructiveWarning();
            }
            LifelogCommands.disarm(this);
            statusText.setText(R.string.status_disarmed);
            setStatusDotColor(R.color.lifelog_accent_disarmed);
        });
        findViewById(R.id.dashboard_button).setOnClickListener(v -> {
            if (haptics != null) {
                haptics.performClick();
            }
            startActivity(new Intent(this,
                    com.audio.lifelog.dashboard.AuditDashboardActivity.class));
        });
        findViewById(R.id.event_log_button).setOnClickListener(v -> {
            if (haptics != null) {
                haptics.performClick();
            }
            startActivity(new Intent(this,
                    com.audio.lifelog.eventlog.EventLogActivity.class));
        });
        findViewById(R.id.settings_button).setOnClickListener(v -> {
            if (haptics != null) {
                haptics.performClick();
            }
            startActivity(new Intent(this,
                    com.audio.lifelog.settings.SettingsActivity.class));
        });

        if (!requestRequiredPermissionsIfNeeded()) {
            maybePromptBatteryOptimization();
        }
        // Quiet launch check: off the main thread, gated by the saved setting, and disabled in
        // unit tests so no test ever makes a live GitHub request.
        LaunchUpdateCheck.startOnLaunch(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Only acts on an update the user already accepted and left to grant; no check or launch
        // path calls this with a pending result.
        LaunchUpdateCheck.retryPendingInstall(this);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_PERMISSIONS) {
            return;
        }
        permissionRequestInFlight = false;
        updateStatusFromPermissions();
        maybePromptBatteryOptimization();
    }

    /**
     * The exemption screen reports no reliable grant result; re-check the actual OS state. A
     * user who opened Settings but declined must be offered the prompt again on a later pass.
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == LaunchUpdateCheck.REQUEST_INSTALL) {
            // A cancel or failure leaves every recording feature intact and never marks installed.
            LaunchUpdateCheck.reportInstallResult(resultCode);
            return;
        }
        if (requestCode != REQUEST_BATTERY_EXEMPTION) {
            return;
        }
        if (!isBatteryOptimizationExempt()) {
            new FirstRunGate(onboardingFlags).recordExemptionDeclined();
        }
    }

    /** Single source of truth for the exemption state the OS reports for this package. */
    private boolean isBatteryOptimizationExempt() {
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        return powerManager != null && powerManager.isIgnoringBatteryOptimizations(getPackageName());
    }

    /** @return true when a runtime permission request was started. */
    private boolean requestRequiredPermissionsIfNeeded() {
        List<String> needed = new ArrayList<>();
        if (!PermissionChecks.hasRecordAudio(this)) {
            needed.add(Manifest.permission.RECORD_AUDIO);
        }
        if (!PermissionChecks.hasPostNotifications(this)) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (needed.isEmpty()) {
            return false;
        }
        permissionRequestInFlight = true;
        requestPermissions(needed.toArray(new String[0]), REQUEST_PERMISSIONS);
        return true;
    }

    /** RECORD_AUDIO takes precedence; notifications are checked only where the OS has the permission. */
    private void updateStatusFromPermissions() {
        if (!PermissionChecks.hasRecordAudio(this)) {
            statusText.setText(R.string.status_denied);
        } else if (!PermissionChecks.hasPostNotifications(this)) {
            statusText.setText(R.string.status_notifications_denied);
        } else {
            statusText.setText(R.string.status_ready);
        }
    }

    private void onArmClicked() {
        boolean granted = PermissionChecks.hasRecordAudio(this);
        boolean notificationsAllowed = PermissionChecks.hasPostNotifications(this);
        switch (ServiceStartPolicy.decide(granted, permissionRequestInFlight, notificationsAllowed)) {
            case REQUEST_RECORD_AUDIO:
                requestRequiredPermissionsIfNeeded();
                statusText.setText(R.string.status_permission_requested);
                break;
            case STAY_DISARMED:
                statusText.setText(R.string.status_denied);
                break;
            case NOTIFICATIONS_DENIED:
                // Intentional: on API 33+ without POST_NOTIFICATIONS the FGS notice is absent
                // from the drawer, so the promised persistent notification cannot be honoured.
                statusText.setText(R.string.status_notifications_denied);
                break;
            case START_FOREGROUND_SERVICE:
                if (haptics != null) {
                    haptics.performArmEscalation();
                }
                LifelogCommands.arm(this);
                statusText.setText(R.string.status_armed);
                setStatusDotColor(R.color.lifelog_accent_armed);
                break;
            default:
                throw new IllegalStateException("Unhandled permission decision");
        }
    }

    private void setStatusDotColor(int colorResId) {
        if (statusDot != null) {
            statusDot.setBackgroundTintList(ColorStateList.valueOf(getColor(colorResId)));
        }
    }

    private void maybePromptBatteryOptimization() {
        if (isBatteryOptimizationExempt()) {
            // Already exempt: nothing to ask. Do not consume a prompt that was never shown.
            return;
        }
        FirstRunGate gate = new FirstRunGate(onboardingFlags);
        if (!gate.shouldShowBatteryPrompt()) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.battery_title)
                .setMessage(R.string.battery_message)
                .setPositiveButton(R.string.battery_allow, (dialog, which) -> {
                    Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                            .setData(Uri.parse("package:" + getPackageName()));
                    try {
                        // For-result so onActivityResult can detect a user who declines in Settings.
                        startActivityForResult(intent, REQUEST_BATTERY_EXEMPTION);
                        // Acceptance intent is the only path that consumes the one-time prompt;
                        // a decline re-opens it via onActivityResult.
                        gate.recordBatteryPromptResponse(BatteryPromptResponse.ACCEPTED);
                    } catch (ActivityNotFoundException ignored) {
                        // OEM without the exemption screen: keep the prompt for a later pass.
                    }
                })
                .setNegativeButton(R.string.battery_later,
                        (dialog, which) -> gate.recordBatteryPromptResponse(BatteryPromptResponse.DEFERRED))
                // No OnDismissListener: back/outside taps are implicit deferrals, not acceptance.
                .show();
    }
}
