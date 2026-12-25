package com.audio.lifelog.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.AttributeSet;
import android.view.View;

import com.audio.lifelog.R;
import com.audio.lifelog.debounce.State;

/**
 * Custom hardware-instrument dot-matrix view inspired by the Nothing Phone (4a) Pro
 * 137-LED Glyph Matrix. Renders cleanly on light paper monochrome surfaces with zero
 * external dependencies and pauses its animation loop when detached or dormant.
 */
public final class GlyphMatrixView extends View {
    private static final long FRAME_INTERVAL_MS = 45L;

    private final Paint ledPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wellPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cellRect = new RectF();

    private State currentState = State.DISARMED;
    private long startMs = SystemClock.uptimeMillis();
    private long rippleStartMs = -1L;
    private boolean running;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running || !isAttachedToWindow()) {
                return;
            }
            invalidate();
            if (shouldKeepAnimating()) {
                postDelayed(this, FRAME_INTERVAL_MS);
            } else {
                running = false;
            }
        }
    };

    public GlyphMatrixView(Context context) {
        this(context, null);
    }

    public GlyphMatrixView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public GlyphMatrixView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        wellPaint.setStyle(Paint.Style.FILL);
        wellPaint.setColor(0xFFECEEF1);
        ledPaint.setStyle(Paint.Style.FILL);
        if (getImportantForAccessibility() == IMPORTANT_FOR_ACCESSIBILITY_AUTO) {
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
        updateContentDescription();
    }

    public void setState(State state) {
        State next = state == null ? State.DISARMED : state;
        if (this.currentState == next) {
            return;
        }
        this.currentState = next;
        this.startMs = SystemClock.uptimeMillis();
        updateContentDescription();
        invalidate();
        ensureAnimatingIfNeeded();
    }

    /** Triggers an interactive radial ripple pulse across the LED matrix. */
    public void triggerPulse() {
        this.rippleStartMs = SystemClock.uptimeMillis();
        invalidate();
        ensureAnimatingIfNeeded();
    }

    private void updateContentDescription() {
        if (getImportantForAccessibility() == IMPORTANT_FOR_ACCESSIBILITY_NO) {
            return;
        }
        switch (currentState) {
            case RECORDING:
                setContentDescription("Glyph matrix: recording active");
                break;
            case SUSPENDED:
                setContentDescription("Glyph matrix: recording suspended");
                break;
            case IDLE:
                setContentDescription("Glyph matrix: armed and watching desk");
                break;
            case DISARMED:
            default:
                setContentDescription("Glyph matrix: disarmed, microphone inactive");
                break;
        }
    }

    private boolean animationsAllowed() {
        try {
            float scale = Settings.Global.getFloat(
                    getContext().getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1.0f);
            return scale > 0.0f;
        } catch (Exception ignored) {
            return true;
        }
    }

    private boolean shouldKeepAnimating() {
        if (!animationsAllowed()) {
            return false;
        }
        long now = SystemClock.uptimeMillis();
        boolean rippleActive = rippleStartMs >= 0L && (now - rippleStartMs) < 950L;
        return rippleActive || currentState != State.DISARMED;
    }

    private void ensureAnimatingIfNeeded() {
        if (!isAttachedToWindow()) {
            return;
        }
        if (shouldKeepAnimating() && !running) {
            running = true;
            postDelayed(tick, FRAME_INTERVAL_MS);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ensureAnimatingIfNeeded();
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) {
            ensureAnimatingIfNeeded();
        } else {
            running = false;
            removeCallbacks(tick);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        int side = Math.min(w, h);
        if (side <= 0) {
            return;
        }
        float leftOffset = (w - side) / 2.0f;
        float topOffset = (h - side) / 2.0f;
        float cell = side / (float) GlyphMatrixFrames.GRID_SIZE;
        float pad = cell * 0.16f;
        float corner = cell * 0.24f;

        long now = SystemClock.uptimeMillis();
        double phase = animationsAllowed() ? (now - startMs) / 1000.0 : 0.0;
        GlyphMatrixFrames.Frame frame = GlyphMatrixFrames.render(currentState, phase);
        if (rippleStartMs >= 0L) {
            double age = (now - rippleStartMs) / 1000.0;
            if (age <= 0.9) {
                GlyphMatrixFrames.Accent rippleAccent = currentState == State.RECORDING
                        ? GlyphMatrixFrames.Accent.CRIMSON
                        : (currentState == State.DISARMED
                                ? GlyphMatrixFrames.Accent.NEUTRAL
                                : GlyphMatrixFrames.Accent.AMBER);
                frame = GlyphMatrixFrames.withRipple(frame, age, rippleAccent);
            } else {
                rippleStartMs = -1L;
            }
        }

        int inkColor = getContext().getColor(R.color.lifelog_ink_primary);
        int amberColor = getContext().getColor(R.color.lifelog_accent_armed);
        int crimsonColor = getContext().getColor(R.color.lifelog_accent_recording);
        int greenColor = getContext().getColor(R.color.lifelog_accent_synced);

        for (int y = 0; y < GlyphMatrixFrames.GRID_SIZE; y++) {
            for (int x = 0; x < GlyphMatrixFrames.GRID_SIZE; x++) {
                if (!GlyphMatrixFrames.isInMask(x, y)) {
                    continue;
                }
                float cx = leftOffset + x * cell;
                float cy = topOffset + y * cell;
                cellRect.set(cx + pad, cy + pad, cx + cell - pad, cy + cell - pad);
                // Recessed unlit mini-LED well
                canvas.drawRoundRect(cellRect, corner, corner, wellPaint);

                float level = frame.brightnessAt(x, y);
                if (level <= 0.02f) {
                    continue;
                }
                int baseColor;
                switch (frame.accentAt(x, y)) {
                    case CRIMSON:
                        baseColor = crimsonColor;
                        break;
                    case AMBER:
                        baseColor = amberColor;
                        break;
                    case GREEN:
                        baseColor = greenColor;
                        break;
                    case NEUTRAL:
                    default:
                        baseColor = inkColor;
                        break;
                }
                int alpha = Math.max(0, Math.min(255, Math.round(level * 255.0f)));
                ledPaint.setColor((baseColor & 0x00FFFFFF) | (alpha << 24));
                canvas.drawRoundRect(cellRect, corner, corner, ledPaint);
            }
        }
    }
}
