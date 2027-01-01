package com.fares.luxurycarlauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/** Small animated equalizer bars shown while radio/music plays.
 *  Pure Canvas, 12 bars, ~15 fps, stops when paused or detached. */
public class EqualizerBarsView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean playing = false;
    private boolean attached = false;
    private long startMs = 0L;
    private final float[] levels = new float[12];
    private long lastLevelsMs = 0L;

    private final Runnable frame = new Runnable() {
        @Override
        public void run() {
            if (!attached || !playing) return;
            invalidate();
            postDelayed(this, 66L);
        }
    };

    public EqualizerBarsView(Context context) {
        super(context);
        init();
    }

    public EqualizerBarsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        paint.setColor(Color.parseColor("#3E6AE1"));
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setAccentColor(int color) {
        paint.setColor(color);
        invalidate();
    }

    /** Real audio levels (0..1 per bar) from the Visualizer FFT. */
    public void setLevels(float[] newLevels) {
        if (newLevels == null) return;
        for (int i = 0; i < levels.length && i < newLevels.length; i++) {
            float v = Math.max(0f, Math.min(1f, newLevels[i]));
            // Fast attack, slow decay like a real meter.
            levels[i] = v > levels[i] ? v : levels[i] * 0.72f + v * 0.28f;
        }
        lastLevelsMs = System.currentTimeMillis();
    }

    public void setPlaying(boolean playing) {
        if (this.playing == playing) return;
        this.playing = playing;
        removeCallbacks(frame);
        if (playing && attached) {
            startMs = System.currentTimeMillis();
            post(frame);
        } else {
            invalidate();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        removeCallbacks(frame); // never stack two frame loops
        if (playing) post(frame);
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        removeCallbacks(frame);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        int bars = 12;
        float slot = (float) w / bars;
        paint.setStrokeWidth(Math.max(2f, slot * 0.42f));
        long t = System.currentTimeMillis() - startMs;
        for (int i = 0; i < bars; i++) {
            float level;
            if (playing && System.currentTimeMillis() - lastLevelsMs < 400) {
                level = 0.08f + levels[i] * 0.92f;
            } else if (playing) {
                double a = Math.sin(t / 210.0 + i * 1.35);
                double b = Math.sin(t / 137.0 + i * 2.7);
                level = (float) (0.22 + 0.38 * (a * 0.5 + 0.5) + 0.34 * (b * 0.5 + 0.5));
            } else {
                level = 0.12f;
            }
            float barH = Math.max(3f, h * Math.min(1f, level));
            float x = slot * i + slot / 2f;
            canvas.drawLine(x, h - 2f, x, h - 2f - barH, paint);
        }
    }
}
