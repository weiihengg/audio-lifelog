package com.audio.lifelog.permissions;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

/** Single source of truth for the runtime permission checks the scaffold depends on. */
public final class PermissionChecks {
    private PermissionChecks() {
    }

    public static boolean hasRecordAudio(Context context) {
        return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * On API 33+ POST_NOTIFICATIONS gates whether our notification appears in the drawer.
     * Android still shows foreground-service notices in Task Manager when it is denied, and
     * does not require it to launch a foreground service; this app nonetheless treats it as
     * mandatory because the persistent, user-visible notification is part of the armed-state
     * contract. Below API 33 the permission does not exist and is implicitly granted.
     *
     * See developer.android.com/develop/ui/views/notifications/notification-permission
     */
    public static boolean hasPostNotifications(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true;
        }
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Wi-Fi SSID access on API 31+ needs fine location when reading {@code WifiInfo}. This is a
     * check only: no caller here requests the permission, and the optional Wi-Fi filter is the only
     * feature that may ask for it (from Settings, after a contextual explanation).
     */
    public static boolean hasFineLocation(Context context) {
        return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Motion access is optional: it is granted only after the user enables the transit guard and
     * confirms the explanation. Everywhere else the app must behave as though activity
     * recognition did not exist, so no caller should check this except the single settings writer
     * that gates the guard. Minimum SDK is 31, so the permission always exists at runtime.
     */
    public static boolean hasActivityRecognition(Context context) {
        return context.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)
                == PackageManager.PERMISSION_GRANTED;
    }
}
