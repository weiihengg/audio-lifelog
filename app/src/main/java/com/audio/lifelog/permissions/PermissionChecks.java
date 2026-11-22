package com.audio.lifelog.permissions;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;

/** Single source of truth for the RECORD_AUDIO grant check. */
public final class PermissionChecks {
    private PermissionChecks() {
    }

    public static boolean hasRecordAudio(Context context) {
        return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }
}
