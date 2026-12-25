package com.audio.lifelog.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import com.audio.lifelog.R;

/**
 * 6-square mini-LED Glyph Bar inspired by the Nothing Phone (4a) vertical Glyph Bar.
 * Visualizes live readiness across: Wi-Fi, Motion, Posture, Stillness, Privacy, and Mic Gate.
 */
public final class GlyphBarView extends View {
    public static final int SEGMENT_COUNT = 6;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private final float[] levels = new float[SEGMENT_COUNT];
    private final int[] colors = new int[SEGMENT_COUNT];

    public GlyphBarView(Context context) {
        this(context, null);
    }

    public GlyphBarView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public GlyphBarView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(1.5f);
        borderPaint.setColor(context.getColor(R.color.lifelog_outline));
        fillPaint.setStyle(Paint.Style.FILL);
        int defaultOff = context.getColor(R.color.lifelog_surface_elevated);
        for (int i = 0; i < SEGMENT_COUNT; i++) {
            levels[i] = 0.0f;
            colors[i] = defaultOff;
        }
    }

    public void setSegment(int index, float level, int colorResId) {
        if (index < 0 || index >= SEGMENT_COUNT) {
            return;
        }
        levels[index] = Math.max(0.0f, Math.min(1.0f, level));
        colors[index] = getContext().getColor(colorResId);
        invalidate();
    }

    public void setAccessibilitySummary(String summary) {
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setContentDescription(summary);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float gap = h * 0.35f;
        float totalGap = gap * (SEGMENT_COUNT - 1);
        float segW = (w - totalGap) / SEGMENT_COUNT;
        float radius = Math.min(segW, h) * 0.28f;
        int offColor = getContext().getColor(R.color.lifelog_surface_elevated);

        for (int i = 0; i < SEGMENT_COUNT; i++) {
            float left = i * (segW + gap);
            rect.set(left, 1f, left + segW, h - 1f);
            fillPaint.setColor(offColor);
            canvas.drawRoundRect(rect, radius, radius, fillPaint);

            float lvl = levels[i];
            if (lvl > 0.02f) {
                int alpha = Math.max(0, Math.min(255, Math.round(lvl * 255.0f)));
                fillPaint.setColor((colors[i] & 0x00FFFFFF) | (alpha << 24));
                canvas.drawRoundRect(rect, radius, radius, fillPaint);
            }
            canvas.drawRoundRect(rect, radius, radius, borderPaint);
        }
    }
}
