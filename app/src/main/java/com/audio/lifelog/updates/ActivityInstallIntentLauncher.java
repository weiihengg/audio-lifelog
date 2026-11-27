package com.audio.lifelog.updates;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import java.util.Objects;

/** Maps a pure {@link InstallIntentSpec} onto the platform installer request. */
public final class ActivityInstallIntentLauncher implements InstallIntentLauncher {
    private final Context context;

    public ActivityInstallIntentLauncher(Context context) {
        this.context = Objects.requireNonNull(context, "context");
    }

    @Override
    public void launch(InstallIntentSpec spec) {
        Intent intent = new Intent(spec.action())
                .setDataAndType(Uri.parse(spec.contentUri()), spec.mimeType());
        if (spec.grantReadUriPermission()) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        if (spec.newTask()) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        if (context instanceof Activity) {
            // For-result so the Activity can report a cancel or failure without marking installed.
            ((Activity) context).startActivityForResult(intent, LaunchUpdateCheck.REQUEST_INSTALL);
        } else {
            context.startActivity(intent);
        }
    }
}
