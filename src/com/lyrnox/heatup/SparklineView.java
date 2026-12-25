package com.lyrnox.heatup;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import java.util.List;

public class SparklineView extends View {
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path();
    private final Path fillPath = new Path();

    private float[] data = new float[0];
    private String hintText = "等待温度曲线";

    public SparklineView(Context context) {
        super(context);
        init();
    }

    public SparklineView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(2.2f));
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        linePaint.setColor(0xFFFF7A3D);

        fillPaint.setStyle(Paint.Style.FILL);
        gridPaint.setStrokeWidth(dp(1f));
        gridPaint.setColor(0xFF241814);

        hintPaint.setTextAlign(Paint.Align.CENTER);
        hintPaint.setTextSize(sp(10f));
        hintPaint.setColor(0xFF5E4C44);

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(0xFFFFE1C4);
    }

    public void setSamples(List<Float> samples) {
        int size = samples == null ? 0 : samples.size();
        if (data.length != size) data = new float[size];
        for (int i = 0; i < size; i++) {
            Float value = samples.get(i);
            data[i] = value == null ? 0f : value;
        }
        invalidate();
    }

    public void setHint(String text) {
        hintText = text == null ? "" : text;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float top = dp(7f);
        fillPaint.setShader(new LinearGradient(0f, top, 0f, Math.max(top + 1f, h - top),
                0x55FF6A2A, 0x00FF6A2A, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;

        float top = dp(7f);
        float bottom = height - dp(7f);
        float gridY1 = top + (bottom - top) * 0.25f;
        float gridY2 = top + (bottom - top) * 0.75f;
        canvas.drawLine(dp(2f), gridY1, width - dp(2f), gridY1, gridPaint);
        canvas.drawLine(dp(2f), gridY2, width - dp(2f), gridY2, gridPaint);

        if (data.length < 2) {
            canvas.drawText(hintText, width / 2f, height / 2f + dp(3.5f), hintPaint);
            return;
        }

        float min = data[0];
        float max = data[0];
        for (int i = 1; i < data.length; i++) {
            if (data[i] < min) min = data[i];
            if (data[i] > max) max = data[i];
        }
        if (max - min < 1f) {
            float mid = (max + min) / 2f;
            min = mid - 0.5f;
            max = mid + 0.5f;
        }
        float span = max - min;
        min -= span * 0.12f;
        max += span * 0.12f;

        float left = dp(4f);
        float right = width - dp(4f);
        float usableWidth = right - left;
        float usableHeight = bottom - top;
        float step = usableWidth / (data.length - 1);

        linePath.reset();
        fillPath.reset();
        float lastX = left;
        float lastY = bottom;
        for (int i = 0; i < data.length; i++) {
            float x = left + step * i;
            float y = bottom - (data[i] - min) / (max - min) * usableHeight;
            if (i == 0) {
                linePath.moveTo(x, y);
                fillPath.moveTo(x, y);
            } else {
                linePath.lineTo(x, y);
                fillPath.lineTo(x, y);
            }
            lastX = x;
            lastY = y;
        }
        fillPath.lineTo(lastX, bottom);
        fillPath.lineTo(left, bottom);
        fillPath.close();

        canvas.drawPath(fillPath, fillPaint);
        canvas.drawPath(linePath, linePaint);
        canvas.drawCircle(lastX, lastY, dp(3f), dotPaint);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private float sp(float value) {
        return value * getResources().getDisplayMetrics().scaledDensity;
    }
}
