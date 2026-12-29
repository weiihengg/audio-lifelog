package com.audio.lifelog.updates;

import android.app.Activity;
import android.content.Context;
import android.widget.Toast;

import com.audio.lifelog.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Production message sink: a plain dialog from an Activity, a short toast otherwise. A verified
 * update adds an explicit Install button whose callback is the only path into the install handoff.
 */
public final class AlertDialogUpdateMessageSink implements UpdateMessageSink {
    private final Context context;
    private final Consumer<CheckResult> onInstallAccepted;

    public AlertDialogUpdateMessageSink(Context context, Consumer<CheckResult> onInstallAccepted) {
        this.context = Objects.requireNonNull(context, "context");
        this.onInstallAccepted = Objects.requireNonNull(onInstallAccepted, "onInstallAccepted");
    }

    @Override
    public void show(String title, String message) {
        if (context instanceof Activity) {
            new MaterialAlertDialogBuilder(context, R.style.ThemeOverlay_Lifelog_Dialog)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
        } else {
            // Launched from an application context: there is no window token for a dialog.
            Toast.makeText(context, title + ": " + message, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void offerInstall(CheckResult result, String title, String message) {
        if (!(context instanceof Activity)) {
            show(title, message);
            return;
        }
        new MaterialAlertDialogBuilder(context, R.style.ThemeOverlay_Lifelog_Dialog)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(R.string.install_update,
                        (dialog, which) -> onInstallAccepted.accept(result))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
