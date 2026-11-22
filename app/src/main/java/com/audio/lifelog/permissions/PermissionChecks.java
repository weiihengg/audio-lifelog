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
}
