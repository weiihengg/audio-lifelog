package com.audio.lifelog.updates;

import java.io.File;
import java.util.Objects;

/**
 * Pure description of the install request emitted for a verified APK. The Android launcher maps
 * the booleans onto real Intent flags; tests observe this value without touching the framework.
 */
public final class InstallIntentSpec {
    private static final String INSTALL_ACTION = "android.intent.action.INSTALL_PACKAGE";
    private static final String APK_MIME = "application/vnd.android.package-archive";

    private final String action;
    private final String contentUri;
    private final String mimeType;
    private final boolean grantReadUriPermission;
    private final boolean newTask;
    private final File apkFile;

    private InstallIntentSpec(String action, String contentUri, String mimeType,
            boolean grantReadUriPermission, boolean newTask, File apkFile) {
        this.action = action;
        this.contentUri = contentUri;
        this.mimeType = mimeType;
        this.grantReadUriPermission = grantReadUriPermission;
        this.newTask = newTask;
        this.apkFile = apkFile;
    }

    public static InstallIntentSpec verifiedUpdate(File apkFile) {
        return new InstallIntentSpec(INSTALL_ACTION, InstallUris.VERIFIED_APK_URI, APK_MIME,
                true, true, Objects.requireNonNull(apkFile, "apkFile"));
    }

    public String action() {
        return action;
    }

    public String contentUri() {
        return contentUri;
    }

    public String mimeType() {
        return mimeType;
    }

    public boolean grantReadUriPermission() {
        return grantReadUriPermission;
    }

    public boolean newTask() {
        return newTask;
    }

    public File apkFile() {
        return apkFile;
    }
}
