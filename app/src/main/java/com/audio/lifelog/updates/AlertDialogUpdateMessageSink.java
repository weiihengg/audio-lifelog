package com.audio.lifelog.updates;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.widget.Toast;

import java.util.Objects;

/** Production message sink: a plain OK dialog from an Activity, a short toast otherwise. */
public final class AlertDialogUpdateMessageSink implements UpdateMessageSink {
    private final Context context;

    public AlertDialogUpdateMessageSink(Context context) {
        this.context = Objects.requireNonNull(context, "context");
    }

    @Override
    public void show(String title, String message) {
        if (context instanceof Activity) {
            new AlertDialog.Builder(context)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
        } else {
            // Launched from an application context: there is no window token for a dialog.
            Toast.makeText(context, title + ": " + message, Toast.LENGTH_LONG).show();
        }
    }
}
