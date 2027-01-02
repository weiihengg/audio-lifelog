package com.audio.lifelog.ui;

import com.audio.lifelog.R;
import com.audio.lifelog.service.LifelogCommands;
import com.audio.lifelog.state.SharedPreferencesArmedStateStore;
import com.audio.lifelog.state.SharedPreferencesOnboardingFlagStore;

import android.Manifest;
import android.app.Activity;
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
import com.audio.lifelog.sync.HttpSyncTransport;
import com.audio.lifelog.sync.JdkHttpConnectionOpener;
import com.audio.lifelog.sync.ProbeResult;
import com.audio.lifelog.sync.SyncTarget;
import com.audio.lifelog.sync.WorkstationLinkBus;
import com.audio.lifelog.sync.WorkstationLinkSnapshot;
import com.audio.lifelog.sync.WorkstationLinkState;
import com.audio.lifelog.updates.LaunchUpdateCheck;
import com.audio.lifelog.permissions.FirstRunGate;
import com.audio.lifelog.permissions.OnboardingFlagStore;
import com.audio.lifelog.permissions.PermissionChecks;
import com.audio.lifelog.permissions.ServiceStartPolicy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Onboarding entry point: requests permissions before arming the microphone service. */
public final class MainActivity extends Activity {
    private static final int REQUEST_PERMISSIONS = 1;
    private static final int REQUEST_BATTERY_EXEMPTION = 2;
    private static final long LINK_PROBE_STALE_MS = 60_000L;
    private static final AtomicBoolean LINK_PROBE_IN_FLIGHT = new AtomicBoolean(false);

    private OnboardingFlagStore onboardingFlags;
    private TextView statusText;
    private TextView modeCaption;
    private View statusDot;
    private View workstationLinkRow;
    private View workstationLinkDot;
    private TextView workstationLinkText;
    private TextView workstationLinkDetail;
    private View conditionChecklistCard;
    private View checkWifiRow;
    private View checkWifiDot;
    private TextView checkWifiStatus;
    private View checkMotionRow;
    private View checkMotionDot;
    private TextView checkMotionStatus;
    private View checkPostureRow;
    private View checkPostureDot;
    private TextView checkPostureStatus;
    private View checkStillnessRow;
    private View checkStillnessDot;
    private TextView checkStillnessStatus;
    private View checkPrivateRow;
    private View checkPrivateDot;
    private TextView checkPrivateStatus;
    private View checkMicRow;
    private View checkMicDot;
    private TextView checkMicStatus;
    private UiHapticFeedback haptics;
    private boolean permissionRequestInFlight;
    private final Consumer<LifelogStatusSnapshot> statusListener =
            snapshot -> runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    renderSnapshot(snapshot);
                }
            });
    private final Consumer<WorkstationLinkSnapshot> linkListener =
            snapshot -> runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    renderWorkstationLink(snapshot);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        onboardingFlags = new SharedPreferencesOnboardingFlagStore(this);
        haptics = UiHapticFeedback.from(this);
        setContentView(R.layout.activity_main);
        statusText = findViewById(R.id.status_text);
        modeCaption = findViewById(R.id.mode_caption);
        statusDot = findViewById(R.id.status_dot);
        workstationLinkRow = findViewById(R.id.workstation_link_row);
        workstationLinkDot = findViewById(R.id.workstation_link_dot);
        workstationLinkText = findViewById(R.id.workstation_link_text);
        workstationLinkDetail = findViewById(R.id.workstation_link_detail);
        conditionChecklistCard = findViewById(R.id.condition_checklist_card);
        if (workstationLinkRow != null) {
            workstationLinkRow.setOnClickListener(v -> {
                if (haptics != null) {
                    haptics.performClick();
                }
                startActivity(new Intent(this,
                        com.audio.lifelog.settings.SettingsActivity.class));
            });
        }
        checkWifiRow = findViewById(R.id.check_wifi_row);
        checkWifiDot = findViewById(R.id.check_wifi_dot);
        checkWifiStatus = findViewById(R.id.check_wifi_status);
        checkMotionRow = findViewById(R.id.check_motion_row);
        checkMotionDot = findViewById(R.id.check_motion_dot);
        checkMotionStatus = findViewById(R.id.check_motion_status);
        checkPostureRow = findViewById(R.id.check_posture_row);
        checkPostureDot = findViewById(R.id.check_posture_dot);
        checkPostureStatus = findViewById(R.id.check_posture_status);
        checkStillnessRow = findViewById(R.id.check_stillness_row);
        checkStillnessDot = findViewById(R.id.check_stillness_dot);
        checkStillnessStatus = findViewById(R.id.check_stillness_status);
        checkPrivateRow = findViewById(R.id.check_private_row);
        checkPrivateDot = findViewById(R.id.check_private_dot);
        checkPrivateStatus = findViewById(R.id.check_private_status);
        checkMicRow = findViewById(R.id.check_mic_row);
        checkMicDot = findViewById(R.id.check_mic_dot);
        checkMicStatus = findViewById(R.id.check_mic_status);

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

        if (savedInstanceState != null) {
            permissionRequestInFlight = savedInstanceState.getBoolean("permissionRequestInFlight", false);
        }
        if (!permissionRequestInFlight && !requestRequiredPermissionsIfNeeded()) {
            maybePromptBatteryOptimization();
        }
        // Quiet launch check: off the main thread, gated by the saved setting, and disabled in
        // unit tests so no test ever makes a live GitHub request.
        LaunchUpdateCheck.startOnLaunch(this);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putBoolean("permissionRequestInFlight", permissionRequestInFlight);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Only acts on an update the user already accepted and left to grant; no check or launch
        // path calls this with a pending result.
        LaunchUpdateCheck.retryPendingInstall(this);
        LifelogStatusBus.addListener(statusListener);
        WorkstationLinkBus.addListener(linkListener);
        LifelogStatusSnapshot current = LifelogStatusBus.current();
        com.audio.lifelog.settings.Settings appSettings =
                new SharedPreferencesSettingsRepository(this).load();
        if (current.state() == State.DISARMED) {
            // If no live service has published an armed state, ensure stale persisted flag is
            // cleared so the UI never falsely shows Armed on a cold launch.
            new SharedPreferencesArmedStateStore(this).setArmed(false);
            current = LifelogStatusSnapshot.disarmed(appSettings.deskTriggerMode());
        }
        renderSnapshot(current);
        WorkstationLinkSnapshot linkSnapshot = WorkstationLinkSnapshot.fromSettings(
                appSettings, WorkstationLinkBus.current());
        renderWorkstationLink(linkSnapshot);
        maybeProbeWorkstationAsync(appSettings, linkSnapshot);
    }

    @Override
    protected void onPause() {
        WorkstationLinkBus.removeListener(linkListener);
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
        com.google.android.material.button.MaterialButton stopButton = findViewById(R.id.stop_button);
        boolean armed = snapshot.state() != State.DISARMED;
        boolean recording = snapshot.state() == State.RECORDING;
        if (armButton != null) {
            armButton.setEnabled(!armed);
            armButton.setVisibility(armed ? View.GONE : View.VISIBLE);
        }
        if (stopButton != null) {
            stopButton.setEnabled(armed);
            stopButton.setVisibility(armed ? View.VISIBLE : View.GONE);
            if (recording) {
                stopButton.setBackgroundTintList(
                        ColorStateList.valueOf(getColor(R.color.lifelog_accent_recording)));
                stopButton.setTextColor(getColor(R.color.lifelog_on_primary));
                stopButton.setStrokeWidth(0);
            } else {
                stopButton.setBackgroundTintList(
                        ColorStateList.valueOf(getColor(R.color.lifelog_canvas)));
                stopButton.setTextColor(getColor(R.color.lifelog_accent_recording));
                stopButton.setStrokeColor(
                        ColorStateList.valueOf(getColor(R.color.lifelog_accent_recording)));
                stopButton.setStrokeWidth(Math.round(getResources().getDisplayMetrics().density));
            }
        }
        if (modeCaption != null) {
            if (!armed) {
                if (!PermissionChecks.hasRecordAudio(this)) {
                    modeCaption.setText(getString(R.string.status_denied));
                } else if (!PermissionChecks.hasPostNotifications(this)) {
                    modeCaption.setText(getString(R.string.status_notifications_denied));
                } else {
                    modeCaption.setText(getString(R.string.mic_standby_caption));
                }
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
            boolean quietActive = isQuietScheduleActiveNow();
            boolean micGranted = PermissionChecks.hasRecordAudio(this);
            java.util.List<ConditionReadinessModel.Item> items =
                    ConditionReadinessModel.evaluate(snapshot, quietActive, micGranted);
            bindConditionItem(checkWifiRow, checkWifiDot, checkWifiStatus, items.get(0));
            bindConditionItem(checkMotionRow, checkMotionDot, checkMotionStatus, items.get(1));
            bindConditionItem(checkPostureRow, checkPostureDot, checkPostureStatus, items.get(2));
            bindConditionItem(checkStillnessRow, checkStillnessDot, checkStillnessStatus, items.get(3));
            bindConditionItem(checkPrivateRow, checkPrivateDot, checkPrivateStatus, items.get(4));
            bindConditionItem(checkMicRow, checkMicDot, checkMicStatus, items.get(5));
        }
    }

    private boolean isQuietScheduleActiveNow() {
        try {
            com.audio.lifelog.settings.Settings settings =
                    new SharedPreferencesSettingsRepository(this).load();
            return com.audio.lifelog.settings.QuietScheduleEvaluator.isQuietAt(
                    settings.quietSchedules(), java.time.ZonedDateTime.now());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private void bindConditionItem(
            View row, View dot, TextView status, ConditionReadinessModel.Item item) {
        if (status == null || item == null) {
            return;
        }
        int colorRes;
        int textColorRes;
        switch (item.tone()) {
            case READY:
                colorRes = R.color.lifelog_accent_synced;
                textColorRes = R.color.lifelog_accent_synced;
                break;
            case WAITING:
                colorRes = R.color.lifelog_accent_armed;
                textColorRes = R.color.lifelog_accent_armed;
                break;
            case BLOCKED:
                colorRes = R.color.lifelog_accent_recording;
                textColorRes = R.color.lifelog_accent_recording;
                break;
            case NEUTRAL:
            default:
                colorRes = R.color.lifelog_accent_disarmed;
                textColorRes = R.color.lifelog_ink_secondary;
                break;
        }
        int dotColor = getColor(colorRes);
        if (dot != null) {
            dot.setBackgroundTintList(ColorStateList.valueOf(dotColor));
        }
        status.setText(item.label() + ": " + item.readout());
        status.setTextColor(getColor(textColorRes));
        if (row != null) {
            row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            row.setContentDescription(item.contentDescription());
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

    private void renderWorkstationLink(WorkstationLinkSnapshot snapshot) {
        if (workstationLinkText == null || snapshot == null) {
            return;
        }
        workstationLinkText.setText(snapshot.label());
        int dotColor;
        switch (snapshot.state()) {
            case CONNECTED:
                dotColor = R.color.lifelog_accent_synced;
                break;
            case TRANSFERRING:
            case CHECKING:
                dotColor = R.color.lifelog_accent_armed;
                break;
            case OFFLINE:
                dotColor = R.color.lifelog_accent_recording;
                break;
            case UNPAIRED:
            default:
                dotColor = R.color.lifelog_accent_disarmed;
                break;
        }
        if (workstationLinkDot != null) {
            workstationLinkDot.setBackgroundTintList(ColorStateList.valueOf(getColor(dotColor)));
        }
        if (workstationLinkDetail != null) {
            String detail = humanizeWorkstationDetail(snapshot.state(), snapshot.detail());
            boolean showDetail = detail != null && !detail.trim().isEmpty()
                    && snapshot.state() != WorkstationLinkState.UNPAIRED;
            workstationLinkDetail.setVisibility(showDetail ? View.VISIBLE : View.GONE);
            if (showDetail) {
                workstationLinkDetail.setText(detail);
            }
        }
        if (workstationLinkRow != null) {
            String detail = humanizeWorkstationDetail(snapshot.state(), snapshot.detail());
            String desc = (detail == null || detail.trim().isEmpty())
                    ? snapshot.label() + ". Tap to open settings."
                    : snapshot.label() + ". " + detail + ". Tap to open settings.";
            workstationLinkRow.setContentDescription(desc);
        }
    }

    private String humanizeWorkstationDetail(WorkstationLinkState state, String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return state == WorkstationLinkState.OFFLINE
                    ? getString(R.string.workstation_offline_hint)
                    : "";
        }
        String lower = raw.toLowerCase(Locale.ROOT);
        if (state == WorkstationLinkState.OFFLINE
                && (lower.contains("failed to connect")
                || lower.contains("econnrefused")
                || lower.contains("connection refused")
                || lower.contains("timed out")
                || lower.contains("timeout")
                || lower.contains("unknownhost")
                || lower.contains("unreachable")
                || lower.contains("socket")
                || lower.contains("port ")
                || lower.contains("tls")
                || lower.contains("ssl")
                || lower.contains("cert")
                || lower.contains("security policy")
                || lower.contains("config")
                || lower.contains("http "))) {
            return getString(R.string.workstation_offline_hint);
        }
        return raw;
    }

    private void maybeProbeWorkstationAsync(
            com.audio.lifelog.settings.Settings settings,
            WorkstationLinkSnapshot current) {
        if ("true".equals(System.getProperty("lifelog.updateCheck.disabled"))) {
            return;
        }
        if (!WorkstationLinkSnapshot.isPaired(settings)
                || current.state() == WorkstationLinkState.TRANSFERRING) {
            return;
        }
        long now = System.currentTimeMillis();
        long ageMs = now - current.updatedAtEpochMs();
        if (current.updatedAtEpochMs() > 0 && ageMs >= 0 && ageMs < LINK_PROBE_STALE_MS) {
            return;
        }
        SyncTarget target = SyncTarget.resolve(settings.workstation(), null);
        if (!target.resolved() || !LINK_PROBE_IN_FLIGHT.compareAndSet(false, true)) {
            return;
        }
        String token = settings.preSharedToken();
        String certSha = settings.workstationCertSha256();
        new Thread(() -> {
            try {
                HttpSyncTransport transport = (certSha != null && !certSha.trim().isEmpty())
                        ? new HttpSyncTransport(new JdkHttpConnectionOpener(certSha), 3_000, 5_000)
                        : new HttpSyncTransport(new JdkHttpConnectionOpener(), 3_000, 5_000);
                ProbeResult result = transport.probe(target, token);
                WorkstationLinkBus.publish(
                        WorkstationLinkSnapshot.fromProbe(result, System.currentTimeMillis()));
            } catch (RuntimeException err) {
                WorkstationLinkBus.publish(WorkstationLinkSnapshot.offline(
                        getString(R.string.workstation_offline_hint), System.currentTimeMillis()));
            } finally {
                LINK_PROBE_IN_FLIGHT.set(false);
            }
        }, "lifelog-home-link-probe").start();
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
        LifelogDialogs.builder(this)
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
