package com.lyrnox.heatup;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import java.util.Locale;

public class HeatGaugeView extends View {
    private static final float START_ANGLE = 140f;
    private static final float SWEEP_ANGLE = 260f;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pulsePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private final float[] ticks = new float[21 * 4];

    private float temp = -1f;
    private boolean running;
    private String valueText = "--";

    public HeatGaugeView(Context context) {
        super(context);
        init();
    }

    public HeatGaugeView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setColor(0xFF2A1C17);

        glowPaint.set(trackPaint);
        glowPaint.setColor(0xFFFF6A2A);

        arcPaint.set(trackPaint);
        tickPaint.setStrokeWidth(dp(1.5f));
        tickPaint.setColor(0xFF3B2A22);

        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setColor(0xFFA8948A);
        labelPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        valuePaint.setTextAlign(Paint.Align.LEFT);
        valuePaint.setColor(0xFFFFF5EC);
        valuePaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));

        unitPaint.setTextAlign(Paint.Align.LEFT);
        unitPaint.setColor(0xFFFFB07A);
        unitPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(0xFFFFE1C4);

        pulsePaint.setTextAlign(Paint.Align.CENTER);
        pulsePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    public void setData(float temperature, boolean isRunning) {
        if (Float.compare(temp, temperature) == 0 && running == isRunning && getContentDescription() != null) return;
        this.temp = temperature;
        this.running = isRunning;
        this.valueText = temperature > 0f
                ? String.format(Locale.US, "%.1f", temperature)
                : "--";
        setContentDescription(temperature > 0f ? "电池温度 " + valueText + " 摄氏度" : "电池温度暂无读数");
        invalidate();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        float cx = width / 2f;
        float cy = height * 0.47f;
        float radius = Math.min(width * 0.37f, height * 0.40f);
        float stroke = dp(12f);
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius);

        // Tick marks around the dial.
        for (int i = 0; i <= 20; i++) {
            float angle = START_ANGLE + SWEEP_ANGLE * i / 20f;
            double rad = Math.toRadians(angle);
            float inner = radius + stroke * 0.5f + dp(5f);
            float outer = inner + ((i % 5 == 0) ? dp(6f) : dp(3.5f));
            float cos = (float) Math.cos(rad), sin = (float) Math.sin(rad);
            ticks[i * 4] = cx + cos * inner;
            ticks[i * 4 + 1] = cy + sin * inner;
            ticks[i * 4 + 2] = cx + cos * outer;
            ticks[i * 4 + 3] = cy + sin * outer;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = arcRect.centerX(), cy = arcRect.centerY();
        float radius = arcRect.width() * 0.5f;
        float stroke = dp(12f);
        canvas.drawLines(ticks, tickPaint);

        // Track.
        trackPaint.setStrokeWidth(stroke);
        canvas.drawArc(arcRect, START_ANGLE, SWEEP_ANGLE, false, trackPaint);

        float clamped = temp > 0f ? Math.max(20f, Math.min(55f, temp)) : 20f;
        float fraction = (clamped - 20f) / 35f;
        float sweep = SWEEP_ANGLE * fraction;
        long now = android.os.SystemClock.uptimeMillis();
        float pulse = (float) (0.5 + 0.5 * Math.sin(now / 330.0));

        if (running) {
            glowPaint.setStrokeWidth(stroke + dp(11f));
            glowPaint.setAlpha((int) (32 + 30 * pulse));
            canvas.drawArc(arcRect, START_ANGLE, sweep, false, glowPaint);
        }

        int arcColor = blendColor(0xFFFFB347, 0xFFFF3D2E, fraction);
        arcPaint.setColor(arcColor);
        arcPaint.setStrokeWidth(stroke);
        canvas.drawArc(arcRect, START_ANGLE, sweep, false, arcPaint);

        // Bright dot at the end of the progress arc.
        double endRad = Math.toRadians(START_ANGLE + sweep);
        float dotX = cx + (float) Math.cos(endRad) * radius;
        float dotY = cy + (float) Math.sin(endRad) * radius;
        dotPaint.setColor(0xFFFFF0DC);
        canvas.drawCircle(dotX, dotY, dp(5.5f), dotPaint);
        if (running) {
            dotPaint.setColor(0xFFFF6A2A);
            dotPaint.setAlpha((int) (70 + 90 * pulse));
            canvas.drawCircle(dotX, dotY, dp(11f), dotPaint);
        }

        // Center temperature text.
        float valueSize = Math.min(sp(52f), radius * 0.72f);
        float unitSize = valueSize * 0.4f;
        float labelSize = Math.min(sp(12f), radius * 0.16f);
        valuePaint.setTextSize(valueSize);
        unitPaint.setTextSize(unitSize);
        labelPaint.setTextSize(labelSize);
        pulsePaint.setTextSize(labelSize);

        String unit = "°C";
        float gap = dp(4f);
        float valueWidth = valuePaint.measureText(valueText);
        float unitWidth = unitPaint.measureText(unit);
        float totalWidth = valueWidth + gap + unitWidth;
        float startX = cx - totalWidth / 2f;
        float baseline = cy + valueSize * 0.34f;
        canvas.drawText(valueText, startX, baseline, valuePaint);
        canvas.drawText(unit, startX + valueWidth + gap, baseline - valueSize * 0.06f, unitPaint);

        canvas.drawText("电池温度", cx, cy + radius * 0.58f, labelPaint);

        pulsePaint.setColor(running ? 0xFFFF9A5C : 0xFF76635A);
        pulsePaint.setAlpha(running ? (int) (185 + 70 * pulse) : 255);
        canvas.drawText(running ? "● 升温中" : "待机", cx, cy - radius * 0.56f, pulsePaint);

        if (running && isShown() && getWindowVisibility() == VISIBLE
                && (android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled())) {
            postInvalidateDelayed(50L);
        }
    }

    private static int blendColor(int from, int to, float fraction) {
        float f = Math.max(0f, Math.min(1f, fraction));
        int a = (int) (0xFF + (((to >>> 24) & 0xFF) - 0xFF) * f);
        int r = (int) (((from >>> 16) & 0xFF) + (((to >>> 16) & 0xFF) - ((from >>> 16) & 0xFF)) * f);
        int g = (int) (((from >>> 8) & 0xFF) + (((to >>> 8) & 0xFF) - ((from >>> 8) & 0xFF)) * f);
        int b = (int) ((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * f);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private float sp(float value) {
        return value * getResources().getDisplayMetrics().scaledDensity;
    }
}
