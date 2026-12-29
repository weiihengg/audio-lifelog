package com.audio.lifelog.testing;

import android.app.Dialog;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import org.robolectric.shadows.ShadowDialog;

/** Shared Robolectric helper for inspecting Material 3 {@link AlertDialog} instances. */
public final class TestDialogs {
    private TestDialogs() {
    }

    public static AlertDialog latest() {
        Dialog dialog = ShadowDialog.getLatestDialog();
        if (dialog instanceof AlertDialog) {
            return (AlertDialog) dialog;
        }
        return null;
    }

    public static String title(AlertDialog dialog) {
        if (dialog == null) {
            return "";
        }
        TextView view = dialog.findViewById(androidx.appcompat.R.id.alertTitle);
        return view == null || view.getText() == null ? "" : view.getText().toString();
    }

    public static String message(AlertDialog dialog) {
        if (dialog == null) {
            return "";
        }
        TextView view = dialog.findViewById(android.R.id.message);
        return view == null || view.getText() == null ? "" : view.getText().toString();
    }
}
