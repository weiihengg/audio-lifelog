package com.audio.lifelog;

import android.content.Context;

import com.audio.lifelog.permissions.PermissionChecks;

import java.util.Objects;

/**
 * The one read-only probe for the two grants an arm requires. It has no request operation, so
 * neither a sticky restart nor a boot restore can silently ask for anything. Both the service and
 * the boot receiver use this same mapping of platform state to the restorer's gate.
 */
public final class LifecyclePermissions implements ArmedStateRestorer.Permissions {
    private final Context context;

    public LifecyclePermissions(Context context) {
        this.context = Objects.requireNonNull(context, "context").getApplicationContext();
    }

    @Override
    public boolean recordAudioGranted() {
        return PermissionChecks.hasRecordAudio(context);
    }

    @Override
    public boolean postNotificationsGranted() {
        return PermissionChecks.hasPostNotifications(context);
    }
}
