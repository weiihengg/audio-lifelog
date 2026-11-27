package com.audio.lifelog.updates;

/**
 * Pure description of the install request emitted for a verified APK. The file itself is the
 * app-private canonical verified APK; the content URI and read grant are added by the Android
 * launcher, which is observed in AndroidInstallHandoffTest.
 */
public final class InstallIntentSpec {
    private static final String INSTALL_ACTION = "android.intent.action.INSTALL_PACKAGE";

    private final String action;
    private final String contentUri;
    private final String mimeType;

    private InstallIntentSpec(String action, String contentUri, String mimeType) {
        this.action = action;
        this.contentUri = contentUri;
        this.mimeType = mimeType;
    }

    public static InstallIntentSpec verifiedUpdate() {
        return new InstallIntentSpec(INSTALL_ACTION, InstallUris.VERIFIED_APK_URI,
                InstallUris.APK_MIME);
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
}
