package com.audio.lifelog.updates;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

import java.util.Objects;

/**
 * Production install-permission boundary. REQUEST_INSTALL_PACKAGES is a special permission: the
 * OS grants it from the unknown-app-sources settings screen, not from a runtime dialog. Both the
 * check and the request live here and are reached only from an accepted install handoff.
 */
public final class AndroidInstallPermissionGate implements InstallPermissionGate {
    private final Context context;

    public AndroidInstallPermissionGate(Context context) {
        this.context = Objects.requireNonNull(context, "context");
    }

    @Override
    public boolean canRequestInstalls() {
        return context.getPackageManager().canRequestPackageInstalls();
    }

    @Override
    public void requestInstallPermission() {
        Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                .setData(Uri.parse("package:" + context.getPackageName()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
        } catch (ActivityNotFoundException ignored) {
            // An OEM without this screen simply leaves the permission ungranted; the app stays
            // usable and the next handoff can ask again.
        }
    }
}
