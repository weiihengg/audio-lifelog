package com.audio.lifelog.ui;

import com.audio.lifelog.R;
import com.audio.lifelog.service.LifelogCommands;
import com.audio.lifelog.state.SharedPreferencesArmedStateStore;
import com.audio.lifelog.state.SharedPreferencesOnboardingFlagStore;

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

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.haptics.UiHapticFeedback;
import com.audio.lifelog.integration.LifelogStatusBus;
import com.audio.lifelog.integration.LifelogStatusSnapshot;
import com.audio.lifelog.permissions.BatteryPromptResponse;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;
import com.audio.lifelog.updates.LaunchUpdateCheck;
import com.audio.lifelog.permissions.FirstRunGate;
import com.audio.lifelog.permissions.OnboardingFlagStore;
import com.audio.lifelog.permissions.PermissionChecks;
import com.audio.lifelog.permissions.ServiceStartPolicy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Onboarding entry point: requests permissions before arming the microphone service. */
public final class MainActivity extends Activity {
    private static final int REQUEST_PERMISSIONS = 1;
    private static final int REQUEST_BATTERY_EXEMPTION = 2;

    private OnboardingFlagStore onboardingFlags;
    private TextView statusText;
    private TextView modeCaption;
    private View statusDot;
    private GlyphMatrixView glyphMatrix;
    private GlyphBarView glyphBar;
    private View conditionChecklistCard;
    private TextView checkWifiStatus;
    private TextView checkMotionStatus;
    private TextView checkPostureStatus;
    private TextView checkStillnessStatus;
    private UiHapticFeedback haptics;
    private boolean permissionRequestInFlight;
    private final Consumer<LifelogStatusSnapshot> statusListener =
            snapshot -> runOnUiThread(() -> renderSnapshot(snapshot));

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        onboardingFlags = new SharedPreferencesOnboardingFlagStore(this);
        haptics = UiHapticFeedback.from(this);
        setContentView(R.layout.activity_main);
        statusText = findViewById(R.id.status_text);
        modeCaption = findViewById(R.id.mode_caption);
        statusDot = findViewById(R.id.status_dot);
        glyphMatrix = findViewById(R.id.glyph_matrix);
        glyphBar = findViewById(R.id.glyph_bar);
        conditionChecklistCard = findViewById(R.id.condition_checklist_card);
        View stateDisc = findViewById(R.id.state_disc);
        if (stateDisc != null) {
            stateDisc.setOnClickListener(v -> {
                if (glyphMatrix != null) {
                    glyphMatrix.triggerPulse();
                }
                if (haptics != null) {
                    haptics.performGlyphPulse();
                }
            });
            stateDisc.setOnLongClickListener(v -> {
                if (glyphMatrix != null) {
                    glyphMatrix.triggerPulse();
                }
                if (haptics != null) {
                    haptics.performGlyphLockIn();
                }
                return true;
            });
        }
        checkWifiStatus = findViewById(R.id.check_wifi_status);
        checkMotionStatus = findViewById(R.id.check_motion_status);
        checkPostureStatus = findViewById(R.id.check_posture_status);
        checkStillnessStatus = findViewById(R.id.check_stillness_status);

        findViewById(R.id.arm_button).setOnClickListener(v -> onArmClicked());
        findViewById(R.id.stop_button).setOnClickListener(v -> {
            // Disarm goes through the same command the tile uses; the domain owns the rule,
            // including finalizing an active session. No second stop path lives here.
            if (haptics != null) {
                haptics.performDestructiveWarning();
            }
            LifelogCommands.disarm(this);
            new SharedPreferencesArmedStateStore(this).setArmed(false);
            DeskTriggerMode mode = new SharedPreferencesSettingsRepository(this)
                    .load().deskTriggerMode();
            LifelogStatusSnapshot disarmed = LifelogStatusSnapshot.disarmed(mode);
            LifelogStatusBus.publish(disarmed);
            renderSnapshot(disarmed);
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
        LifelogStatusBus.addListener(statusListener);
        LifelogStatusSnapshot current = LifelogStatusBus.current();
        if (current.state() == State.DISARMED) {
            // If no live service has published an armed state, ensure stale persisted flag is
            // cleared so the UI never falsely shows Armed on a cold launch.
            new SharedPreferencesArmedStateStore(this).setArmed(false);
            DeskTriggerMode mode = new SharedPreferencesSettingsRepository(this)
                    .load().deskTriggerMode();
            current = LifelogStatusSnapshot.disarmed(mode);
        }
        renderSnapshot(current);
    }

    @Override
    protected void onPause() {
        LifelogStatusBus.removeListener(statusListener);
        super.onPause();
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
                DeskTriggerMode mode = new SharedPreferencesSettingsRepository(this)
                        .load().deskTriggerMode();
                LifelogStatusSnapshot armed = new LifelogStatusSnapshot(
                        State.IDLE, mode, false, true, false, false,
                        "Waiting", false, false, 0.0, 3.0);
                LifelogStatusBus.publish(armed);
                renderSnapshot(armed);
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

    private void renderSnapshot(LifelogStatusSnapshot snapshot) {
        if (statusText == null || snapshot == null) {
            return;
        }
        switch (snapshot.state()) {
            case RECORDING:
                statusText.setText(R.string.status_recording);
                setStatusDotColor(R.color.lifelog_accent_recording);
                break;
            case SUSPENDED:
                statusText.setText(R.string.status_suspended);
                setStatusDotColor(R.color.lifelog_accent_armed);
                break;
            case IDLE:
                statusText.setText(R.string.status_armed);
                setStatusDotColor(R.color.lifelog_accent_armed);
                break;
            case DISARMED:
            default:
                statusText.setText(R.string.status_disarmed);
                setStatusDotColor(R.color.lifelog_accent_disarmed);
                break;
        }
        View armButton = findViewById(R.id.arm_button);
        View stopButton = findViewById(R.id.stop_button);
        boolean armed = snapshot.state() != State.DISARMED;
        if (armButton != null) {
            armButton.setEnabled(!armed);
            armButton.setAlpha(armed ? 0.45f : 1.0f);
        }
        if (stopButton != null) {
            stopButton.setEnabled(armed);
            stopButton.setAlpha(armed ? 1.0f : 0.45f);
        }
        if (glyphMatrix != null) {
            glyphMatrix.setState(snapshot.state());
        }
        View disc = findViewById(R.id.state_disc);
        if (disc != null) {
            String desc;
            switch (snapshot.state()) {
                case RECORDING:
                    desc = "Glyph matrix: recording active. Tap to pulse.";
                    break;
                case SUSPENDED:
                    desc = "Glyph matrix: recording suspended. Tap to pulse.";
                    break;
                case IDLE:
                    desc = "Glyph matrix: armed and watching desk. Tap to pulse.";
                    break;
                case DISARMED:
                default:
                    desc = "Glyph matrix: disarmed, microphone inactive. Tap to pulse.";
                    break;
            }
            disc.setContentDescription(desc);
        }
        if (glyphBar != null) {
            if (!armed) {
                for (int i = 0; i < GlyphBarView.SEGMENT_COUNT; i++) {
                    glyphBar.setSegment(i, i == 4 ? 0.45f : 0.0f,
                            i == 4 ? R.color.lifelog_accent_synced : R.color.lifelog_accent_disarmed);
                }
                glyphBar.setAccessibilitySummary(
                        "Readiness bar: disarmed, local privacy active, microphone off");
            } else {
                float wifiLvl = (!snapshot.wifiFilterEnabled() || snapshot.wifiAllowed()) ? 1.0f : 0.18f;
                int wifiCol = (!snapshot.wifiFilterEnabled() || snapshot.wifiAllowed())
                        ? R.color.lifelog_accent_synced : R.color.lifelog_accent_recording;
                float motionLvl = (!snapshot.transitInhibitEnabled() || !snapshot.inTransit()) ? 1.0f : 0.18f;
                int motionCol = (!snapshot.transitInhibitEnabled() || !snapshot.inTransit())
                        ? R.color.lifelog_accent_synced : R.color.lifelog_accent_recording;
                float postureLvl = snapshot.postureReady() ? 1.0f : 0.25f;
                int postureCol = snapshot.postureReady()
                        ? R.color.lifelog_accent_armed : R.color.lifelog_ink_tertiary;
                float stillReq = Math.max(0.1f, (float) snapshot.stillnessRequiredSeconds());
                float stillFrac = snapshot.stillnessReady()
                        ? 1.0f : Math.max(0.12f, Math.min(1.0f, (float) snapshot.stillnessSeconds() / stillReq));
                int stillCol = snapshot.stillnessReady()
                        ? R.color.lifelog_accent_synced : R.color.lifelog_accent_armed;
                boolean recording = snapshot.state() == State.RECORDING;

                glyphBar.setSegment(0, wifiLvl, wifiCol);
                glyphBar.setSegment(1, motionLvl, motionCol);
                glyphBar.setSegment(2, postureLvl, postureCol);
                glyphBar.setSegment(3, stillFrac, stillCol);
                glyphBar.setSegment(4, 0.9f, R.color.lifelog_accent_synced);
                glyphBar.setSegment(5, recording ? 1.0f : 0.0f,
                        recording ? R.color.lifelog_accent_recording : R.color.lifelog_accent_disarmed);
                glyphBar.setAccessibilitySummary(String.format(Locale.US,
                        "Readiness bar: Wi-Fi %s, Motion %s, Posture %s, Stillness %s, Privacy local, Mic %s",
                        (!snapshot.wifiFilterEnabled() || snapshot.wifiAllowed()) ? "ok" : "blocked",
                        (!snapshot.transitInhibitEnabled() || !snapshot.inTransit()) ? "ok" : "transit",
                        snapshot.postureReady() ? "ready" : "waiting",
                        snapshot.stillnessReady() ? "ready" : "settling",
                        recording ? "recording" : "standby"));
            }
        }
        if (modeCaption != null) {
            if (!armed) {
                modeCaption.setText(getString(R.string.mic_standby_caption));
            } else if (snapshot.state() == State.RECORDING) {
                modeCaption.setText("Capturing live · " + modeLabel(snapshot.deskMode()));
            } else if (snapshot.state() == State.SUSPENDED) {
                modeCaption.setText("Paused — return to desk to resume");
            } else {
                modeCaption.setText("Watching desk · " + modeLabel(snapshot.deskMode()));
            }
        }
        if (conditionChecklistCard != null) {
            conditionChecklistCard.setVisibility(View.VISIBLE);
            if (!armed) {
                checkWifiStatus.setText("Wi-Fi: Standby");
                checkMotionStatus.setText("Motion: Standby");
                checkPostureStatus.setText("Posture: Disarmed");
                checkStillnessStatus.setText("Stillness: --");
            } else {
                checkWifiStatus.setText(!snapshot.wifiFilterEnabled()
                        ? "Wi-Fi: Off"
                        : (snapshot.wifiAllowed() ? "Wi-Fi: ✓ Allowed" : "Wi-Fi: ✗ Blocked"));
                checkMotionStatus.setText(!snapshot.transitInhibitEnabled()
                        ? "Motion: Ready"
                        : (snapshot.inTransit() ? "Motion: ✗ Transit" : "Motion: ✓ Still"));
                checkPostureStatus.setText("Posture: "
                        + (snapshot.postureReady() ? "✓ " : "") + snapshot.postureLabel());
                checkStillnessStatus.setText(snapshot.stillnessReady()
                        ? "Stillness: ✓ Ready"
                        : String.format(Locale.US, "Stillness: %.1f/%.1fs",
                                Math.min(snapshot.stillnessSeconds(),
                                        snapshot.stillnessRequiredSeconds()),
                                snapshot.stillnessRequiredSeconds()));
            }
        }
    }

    private static String modeLabel(DeskTriggerMode mode) {
        switch (mode) {
            case FACE_DOWN_ONLY:
                return "Face-Down Only";
            case FACE_UP_DESK:
                return "Face-Up Desk";
            case FACE_UP_OR_DOWN:
            default:
                return "Face-Up or Face-Down";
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
