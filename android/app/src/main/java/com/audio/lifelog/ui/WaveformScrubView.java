package com.audio.lifelog.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

import androidx.appcompat.widget.AppCompatSeekBar;

import com.audio.lifelog.R;
import com.audio.lifelog.dashboard.WaveformEnvelope;

/**
 * Calm monochrome voice-waveform scrubber that extends {@link AppCompatSeekBar} so native drag
 * handling, keyboard stepping, and TalkBack range semantics remain intact.
 *
 * <p>Only renders vertical amplitude bars when backed by a real {@link WaveformEnvelope}; when no
 * waveform is available (loading, pruned, or unsupported codec), renders an honest hairline track.
 */
public final class WaveformScrubView extends AppCompatSeekBar {
    private static final float MIN_BAR_HEIGHT_DP = 2.5f;
    private static final float PLAYHEAD_WIDTH_DP = 2f;
    private static final float BASELINE_TRACK_DP = 2.5f;
    private static final float BASELINE_HANDLE_DP = 4.5f;

    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint playheadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();

    private WaveformEnvelope waveform = WaveformEnvelope.empty();
    private boolean playing;
    private float playheadAlpha = 1.0f;
    private ValueAnimator pulseAnimator;

    public WaveformScrubView(Context context) {
        this(context, null);
    }

    public WaveformScrubView(Context context, AttributeSet attrs) {
        this(context, attrs, android.R.attr.seekBarStyle);
    }

    public WaveformScrubView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setBackground(null);
        setProgressDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
        setThumb(new ColorDrawable(android.graphics.Color.TRANSPARENT));
        setSplitTrack(false);
        setThumbOffset(0);
        int hPad = dpInt(4f);
        setPadding(hPad, dpInt(6f), hPad, dpInt(6f));
        barPaint.setStyle(Paint.Style.FILL);
        playheadPaint.setStyle(Paint.Style.FILL);
        trackPaint.setStyle(Paint.Style.FILL);
    }

    /** Applies real decoded amplitude peaks, or {@link WaveformEnvelope#empty()} to clear. */
    public void setWaveform(WaveformEnvelope envelope) {
        this.waveform = envelope == null ? WaveformEnvelope.empty() : envelope;
        invalidate();
    }

    public WaveformEnvelope waveform() {
        return waveform;
    }

    public boolean hasWaveform() {
        return !waveform.isEmpty();
    }

    public void setPlaying(boolean playing) {
        if (this.playing == playing) {
            return;
        }
        this.playing = playing;
        updatePlayheadAnimation();
        invalidate();
    }

    public boolean isPlayingVisual() {
        return playing;
    }

    public float playheadFraction() {
        int max = Math.max(1, getMax());
        return Math.max(0f, Math.min(1f, getProgress() / (float) max));
    }

    private void updatePlayheadAnimation() {
        boolean shouldAnimate = playing
                && isAttachedToWindow()
                && getWindowVisibility() == View.VISIBLE
                && ValueAnimator.areAnimatorsEnabled();
        if (shouldAnimate) {
            if (pulseAnimator == null) {
                pulseAnimator = ValueAnimator.ofFloat(1.0f, 0.55f);
                pulseAnimator.setDuration(750L);
                pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
                pulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
                pulseAnimator.addUpdateListener(anim -> {
                    playheadAlpha = (Float) anim.getAnimatedValue();
                    invalidate();
                });
            }
            if (!pulseAnimator.isRunning()) {
                pulseAnimator.start();
            }
        } else {
            if (pulseAnimator != null) {
                pulseAnimator.cancel();
            }
            playheadAlpha = 1.0f;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updatePlayheadAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (pulseAnimator != null) {
            pulseAnimator.cancel();
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updatePlayheadAnimation();
    }

    @Override
    protected synchronized void onDraw(Canvas canvas) {
        float w = getWidth() - getPaddingLeft() - getPaddingRight();
        float h = getHeight() - getPaddingTop() - getPaddingBottom();
        if (w <= 0f || h <= 0f) {
            return;
        }
        float left = getPaddingLeft();
        float centerY = getPaddingTop() + h * 0.5f;
        float fraction = playheadFraction();
        float playheadX = left + w * fraction;
        boolean enabled = isEnabled();

        int inkColor = getContext().getColor(
                enabled ? R.color.lifelog_ink_primary : R.color.lifelog_ink_tertiary);
        int restColor = getContext().getColor(
                enabled ? R.color.lifelog_outline_strong : R.color.lifelog_outline);
        int activeColor = getContext().getColor(
                playing ? R.color.lifelog_accent_recording : R.color.lifelog_ink_primary);

        if (waveform.isEmpty()) {
            drawBaselineTrack(canvas, left, w, centerY, playheadX, inkColor, restColor, enabled);
        } else {
            drawWaveformBars(canvas, left, w, h, centerY, playheadX, inkColor, restColor);
        }

        if (enabled && (playing || getProgress() > 0 || !waveform.isEmpty())) {
            float phW = dp(PLAYHEAD_WIDTH_DP);
            float top = waveform.isEmpty() ? centerY - dp(8f) : getPaddingTop() + dp(1f);
            float bottom = waveform.isEmpty() ? centerY + dp(8f) : getPaddingTop() + h - dp(1f);
            int alpha = Math.max(0, Math.min(255, Math.round(playheadAlpha * 255f)));
            playheadPaint.setColor((activeColor & 0x00FFFFFF) | (alpha << 24));
            barRect.set(playheadX - phW * 0.5f, top, playheadX + phW * 0.5f, bottom);
            canvas.drawRoundRect(barRect, phW * 0.5f, phW * 0.5f, playheadPaint);
        }
    }

    private void drawBaselineTrack(
            Canvas canvas,
            float left,
            float width,
            float centerY,
            float playheadX,
            int inkColor,
            int restColor,
            boolean enabled) {
        float half = dp(BASELINE_TRACK_DP) * 0.5f;
        trackPaint.setColor(restColor);
        barRect.set(left, centerY - half, left + width, centerY + half);
        canvas.drawRoundRect(barRect, half, half, trackPaint);

        if (playheadX > left) {
            trackPaint.setColor(inkColor);
            barRect.set(left, centerY - half, playheadX, centerY + half);
            canvas.drawRoundRect(barRect, half, half, trackPaint);
        }
        if (enabled && !playing) {
            trackPaint.setColor(inkColor);
            canvas.drawCircle(playheadX, centerY, dp(BASELINE_HANDLE_DP), trackPaint);
        }
    }

    private void drawWaveformBars(
            Canvas canvas,
            float left,
            float width,
            float height,
            float centerY,
            float playheadX,
            int inkColor,
            int restColor) {
        int count = waveform.size();
        float slotW = width / count;
        float barW = Math.max(dp(1.5f), slotW * 0.54f);
        float maxBarH = Math.max(dp(MIN_BAR_HEIGHT_DP), height - dp(4f));
        float minBarH = dp(MIN_BAR_HEIGHT_DP);

        for (int i = 0; i < count; i++) {
            float peak = waveform.peakAt(i);
            float barH = minBarH + peak * (maxBarH - minBarH);
            float cx = left + (i + 0.5f) * slotW;
            barPaint.setColor(cx <= playheadX ? inkColor : restColor);
            barRect.set(cx - barW * 0.5f, centerY - barH * 0.5f,
                    cx + barW * 0.5f, centerY + barH * 0.5f);
            canvas.drawRoundRect(barRect, barW * 0.5f, barW * 0.5f, barPaint);
        }
    }

    private float dp(float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }

    private int dpInt(float value) {
        return Math.round(dp(value));
    }
}
