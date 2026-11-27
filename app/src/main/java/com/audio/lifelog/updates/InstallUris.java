package com.audio.lifelog.updates;

/** Platform wire values shared by the pure handoff and the Android launcher/provider. */
public final class InstallUris {
    public static final String AUTHORITY = "com.audio.lifelog.verified-apk";
    public static final String PATH = "/update.apk";
    public static final String VERIFIED_APK_URI = "content://" + AUTHORITY + PATH;

    private InstallUris() {
    }
}
