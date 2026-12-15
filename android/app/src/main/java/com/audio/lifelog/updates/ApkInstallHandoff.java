package com.audio.lifelog.updates;

import java.io.File;
import java.util.Objects;

/**
 * The install handoff: the only place that may ask for install permission or emit an install
 * request. It trusts task 15's {@link CheckResult} availability signal and never re-checks the
 * release or re-verifies the digest. A result that is not verified, an APK that is missing, and a
 * permission that is not granted all leave the app usable and emit nothing.
 */
public final class ApkInstallHandoff {
    public enum HandoffOutcome {
        NO_VERIFIED_UPDATE, APK_UNAVAILABLE, PERMISSION_REQUESTED, HANDED_OFF
    }

    private final VerifiedApkStore store;
    private final InstallPermissionGate permissionGate;
    private final InstallIntentLauncher launcher;
    private InstallResult lastResult;

    public ApkInstallHandoff(VerifiedApkStore store, InstallPermissionGate permissionGate,
            InstallIntentLauncher launcher) {
        this.store = Objects.requireNonNull(store, "store");
        this.permissionGate = Objects.requireNonNull(permissionGate, "permissionGate");
        this.launcher = Objects.requireNonNull(launcher, "launcher");
    }

    /** Called only after the user accepts a verified update. */
    public HandoffOutcome handoff(CheckResult result) {
        if (result == null || !result.installMayBeOffered()) {
            return HandoffOutcome.NO_VERIFIED_UPDATE;
        }
        File apk = store.verifiedFile(result);
        if (apk == null || !apk.isFile() || apk.length() == 0) {
            return HandoffOutcome.APK_UNAVAILABLE;
        }
        if (!permissionGate.canRequestInstalls()) {
            // REQUEST_INSTALL_PACKAGES is a special permission: the only real request is the
            // system unknown-app-sources screen, opened here and nowhere else.
            permissionGate.requestInstallPermission();
            return HandoffOutcome.PERMISSION_REQUESTED;
        }
        launcher.launch(InstallIntentSpec.verifiedUpdate());
        return HandoffOutcome.HANDED_OFF;
    }

    public void onInstallFinished(InstallResult result) {
        this.lastResult = Objects.requireNonNull(result, "result");
    }

    /** Read only for a pending accepted handoff; never at launch or during a check. */
    public boolean permissionGranted() {
        return permissionGate.canRequestInstalls();
    }

    /** True only after the installer reported a successful install. */
    public boolean installed() {
        return lastResult == InstallResult.INSTALLED;
    }

    /** Null until the installer reports back; a cancel or failure never marks an install. */
    public InstallResult lastInstallResult() {
        return lastResult;
    }
}
