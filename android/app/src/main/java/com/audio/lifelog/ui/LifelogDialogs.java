package com.audio.lifelog.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;

import com.audio.lifelog.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.shape.MaterialShapeDrawable;

/**
 * Single entry point for transient Android dialogs: monochrome canvas fill, hairline outline,
 * and the app dialog theme. Every new dialog must come through here so future call sites cannot
 * drift back to stock Material 3 surfaces.
 */
public final class LifelogDialogs {
    private LifelogDialogs() {
    }

    public static MaterialAlertDialogBuilder builder(Context context) {
        MaterialAlertDialogBuilder builder =
                new MaterialAlertDialogBuilder(context, R.style.ThemeOverlay_Lifelog_Dialog);
        Drawable background = builder.getBackground();
        if (background instanceof MaterialShapeDrawable) {
            MaterialShapeDrawable shape = (MaterialShapeDrawable) background;
            shape.setFillColor(ColorStateList.valueOf(context.getColor(R.color.lifelog_canvas)));
            shape.setStroke(
                    context.getResources().getDisplayMetrics().density,
                    context.getColor(R.color.lifelog_outline_strong));
        }
        return builder;
    }
}
