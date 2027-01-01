package com.fares.luxurycarlauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * Tesla-style driving visualisation: a minimalist perspective road with
 * converging lane lines that fade toward the horizon, and a shaded top-down
 * car asset with a soft ground shadow. Pure Canvas, no shaders heavier than
 * two linear gradients, so it stays smooth on API 25 head units.
 */
public class DrivingVisualizationView extends View {

    private final Paint roadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lanePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int accentColor = Color.parseColor("#3E6AE1");
    private boolean rainMode = false;
    private final Paint rainPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path roadPath = new Path();
    private final RectF carRect = new RectF();

    private Bitmap carBitmap;
    private Bitmap carSource;
    private float speedKmh = 0f;
    private float phase = 0f;          // 0..1 lane-dash scroll phase
    private long lastFrameMs = 0L;
    private boolean attached = false;

    private final Runnable frameRunnable = new Runnable() {
        @Override
        public void run() {
            if (!attached) return;
            long now = System.currentTimeMillis();
            float dt = lastFrameMs == 0 ? 0.033f : Math.min(0.1f, (now - lastFrameMs) / 1000f);
            lastFrameMs = now;
            if (speedKmh > 0.5f || rainMode) {
                // Dash scroll speed proportional to road speed.
                phase = (phase + dt * (0.25f + speedKmh / 55f)) % 1f;
                invalidate();
                postDelayed(this, 33L);
            }
        }
    };

    public DrivingVisualizationView(Context context) {
        super(context);
        init();
    }

    public DrivingVisualizationView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public DrivingVisualizationView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        lanePaint.setStyle(Paint.Style.STROKE);
        lanePaint.setStrokeCap(Paint.Cap.ROUND);
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setStyle(Paint.Style.FILL);
        rainPaint.setStyle(Paint.Style.STROKE);
        rainPaint.setStrokeCap(Paint.Cap.ROUND);
        rainPaint.setColor(Color.parseColor("#5E7EA2F2"));
        carSource = BitmapFactory.decodeResource(getResources(), R.drawable.car_top);
        carBitmap = carSource;
    }

    public void setAccentColor(int color) {
        accentColor = color;
        invalidate();
    }

    public void setRainMode(boolean rain) {
        if (rainMode == rain) return;
        rainMode = rain;
        if (rain && attached) {
            lastFrameMs = 0L;
            removeCallbacks(frameRunnable);
            post(frameRunnable);
        } else {
            invalidate();
        }
    }

    public void setSpeedKmh(float kmh) {
        boolean wasMoving = speedKmh > 0.5f;
        // A NaN fix would poison phase forever (dashes never return).
        if (Float.isNaN(kmh) || Float.isInfinite(kmh)) kmh = 0f;
        if (Float.isNaN(phase) || Float.isInfinite(phase)) phase = 0f;
        speedKmh = Math.max(0f, kmh);
        if (speedKmh > 0.5f && !wasMoving && attached) {
            lastFrameMs = 0L;
            removeCallbacks(frameRunnable);
            post(frameRunnable);
        } else if (speedKmh <= 0.5f && !rainMode) {
            // Rain keeps animating while parked; only stop when dry+still.
            removeCallbacks(frameRunnable);
            invalidate();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        if (speedKmh > 0.5f || rainMode) {
            lastFrameMs = 0L;
            removeCallbacks(frameRunnable);
            post(frameRunnable);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        removeCallbacks(frameRunnable);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        // Road surface: barely-there vertical gradient.
        roadPaint.setShader(new LinearGradient(0, 0, 0, h,
                Color.parseColor("#11151C"), Color.parseColor("#0C0F14"),
                Shader.TileMode.CLAMP));
        // Lane lines fade out toward the horizon.
        lanePaint.setShader(new LinearGradient(0, h * 0.04f, 0, h,
                Color.parseColor("#00C9D2DE"), Color.parseColor("#59C9D2DE"),
                Shader.TileMode.CLAMP));
        edgePaint.setShader(new LinearGradient(0, h * 0.04f, 0, h,
                Color.parseColor("#008B93A1"), Color.parseColor("#408B93A1"),
                Shader.TileMode.CLAMP));
        float carH = h * 0.94f;
        float carW = carH * 0.5625f;
        // Pre-scale once per size instead of scaling 720x1280 every frame.
        if (carSource != null && carW > 10 && carH > 10
                && (carBitmap == carSource
                        || Math.abs(carBitmap.getWidth() - carW) > 4
                        || Math.abs(carBitmap.getHeight() - carH) > 4)) {
            // Always scale from the original asset, not the last scaled
            // copy, so repeated size changes don't blur the car.
            carBitmap = Bitmap.createScaledBitmap(carSource,
                    Math.round(carW), Math.round(carH), true);
        }
        glowPaint.setShader(new android.graphics.RadialGradient(
                w / 2f, h * 0.03f + carH * 0.55f, Math.max(1f, carW * 0.85f),
                (accentColor & 0x00FFFFFF) | 0x1F000000,
                accentColor & 0x00FFFFFF,
                Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f;
        float horizonY = h * 0.03f;
        float bottomY = h * 1.02f;
        float roadHalfBottom = w * 0.46f;
        float roadHalfTop = w * 0.055f;

        // Road trapezoid
        roadPath.reset();
        roadPath.moveTo(cx - roadHalfTop, horizonY);
        roadPath.lineTo(cx + roadHalfTop, horizonY);
        roadPath.lineTo(cx + roadHalfBottom, bottomY);
        roadPath.lineTo(cx - roadHalfBottom, bottomY);
        roadPath.close();
        canvas.drawPath(roadPath, roadPaint);

        // Edge lines
        edgePaint.setStrokeWidth(Math.max(1.5f, w * 0.004f));
        canvas.drawLine(cx - roadHalfTop, horizonY, cx - roadHalfBottom, bottomY, edgePaint);
        canvas.drawLine(cx + roadHalfTop, horizonY, cx + roadHalfBottom, bottomY, edgePaint);

        // Dashed lane lines at ±1/3 road width, perspective-scaled.
        int dashes = 7;
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i < dashes; i++) {
                float t0 = (i + phase) / dashes;
                float t1 = Math.min(1f, t0 + 0.42f / dashes);
                // Ease so dashes bunch near the horizon (perspective).
                float p0 = t0 * t0 * (3 - 2 * t0);
                float p1 = t1 * t1 * (3 - 2 * t1);
                float y0 = horizonY + (bottomY - horizonY) * p0;
                float y1 = horizonY + (bottomY - horizonY) * p1;
                float half0 = roadHalfTop + (roadHalfBottom - roadHalfTop) * p0;
                float half1 = roadHalfTop + (roadHalfBottom - roadHalfTop) * p1;
                lanePaint.setStrokeWidth(Math.max(1.2f, w * 0.0035f + w * 0.006f * p0));
                canvas.drawLine(cx + side * half0 / 3f, y0, cx + side * half1 / 3f, y1, lanePaint);
            }
        }

        // Ambient glow pool under the car
        float carH = h * 0.94f;
        float carW = carH * 0.5625f; // asset aspect 720x1280
        float carTop = h * 0.03f;
        canvas.drawOval(new RectF(cx - carW * 0.85f, carTop + carH * 0.08f,
                cx + carW * 0.85f, carTop + carH * 1.02f), glowPaint);

        if (rainMode) {
            float density = getResources().getDisplayMetrics().density;
            rainPaint.setStrokeWidth(1.4f * density);
            for (int i = 0; i < 42; i++) {
                float rx = ((i * 137.5f) % 100f) / 100f * w;
                float speed = 0.55f + (i % 5) * 0.14f;
                float ry = (((i * 61.7f) % 100f) / 100f + phase * speed * 3f) % 1f * h;
                float len = (10f + (i % 4) * 5f) * density;
                canvas.drawLine(rx, ry, rx - len * 0.22f, ry + len, rainPaint);
            }
        }

        // Car asset (shadow is baked into the PNG)
        if (carBitmap != null) {
            carRect.set(cx - carW / 2f, carTop, cx + carW / 2f, carTop + carH);
            canvas.drawBitmap(carBitmap, null, carRect, bitmapPaint);
        }
    }
}
