package com.pulset.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.util.AttributeSet;
import android.view.View;

/**
 * Live response curve for the equalizer. Takes band gains in dB and draws a
 * smooth Catmull-Rom spline through them, with a faint 0 dB baseline. Purely a
 * preview — it never touches the audio engine.
 */
public class EqCurveView extends View {

    private float[] gains = {0, 0, 0, 0, 0};
    private float minDb = -12f, maxDb = 12f;

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint baselinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint endDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public EqCurveView(Context c) { this(c, null); }
    public EqCurveView(Context c, AttributeSet a) { this(c, a, 0); }
    public EqCurveView(Context c, AttributeSet a, int defStyle) {
        super(c, a, defStyle);
        float d = getResources().getDisplayMetrics().density;

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(2.2f * d);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        linePaint.setColor(AccentManager.getAccentColor(c));

        baselinePaint.setStrokeWidth(1f * d);
        baselinePaint.setColor(0xFF26252B);

        endDotPaint.setStyle(Paint.Style.FILL);
        endDotPaint.setColor(0xFFC7C3CB);
    }

    /** gains: dB per band, in band order (low to high frequency). */
    /** Repaint the response curve in the live accent. */
    public void setAccent(int color) {
        linePaint.setColor(color);
        invalidate();
    }

    public void setGains(float[] db, float minDb, float maxDb) {
        this.gains = db == null || db.length == 0 ? new float[]{0, 0, 0, 0, 0} : db.clone();
        if (maxDb > minDb) {
            this.minDb = minDb;
            this.maxDb = maxDb;
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas cv) {
        int n = gains.length;
        if (n == 0) return;
        float padL = dp(14), padR = dp(14);
        float top = dp(8), bottom = getHeight() - dp(8);
        float usable = Math.max(1f, bottom - top);
        float w = getWidth();

        // 0 dB baseline
        float zeroY = y(0f, top, usable);
        cv.drawLine(padL, zeroY, w - padR, zeroY, baselinePaint);

        float[] xs = new float[n];
        float[] ys = new float[n];
        float span = w - padL - padR;
        for (int i = 0; i < n; i++) {
            xs[i] = n == 1 ? w / 2f : padL + span * i / (float) (n - 1);
            ys[i] = y(gains[i], top, usable);
        }

        path.reset();
        path.moveTo(xs[0], ys[0]);
        if (n == 1) {
            path.lineTo(w - padR, ys[0]);
        } else {
            // Catmull-Rom -> cubic bezier, clamped to the view box
            for (int i = 0; i < n - 1; i++) {
                float x0 = i == 0 ? xs[i] : xs[i - 1];
                float y0 = i == 0 ? ys[i] : ys[i - 1];
                float x3 = i + 2 >= n ? xs[i + 1] : xs[i + 2];
                float y3 = i + 2 >= n ? ys[i + 1] : ys[i + 2];
                float c1x = xs[i] + (xs[i + 1] - x0) / 6f;
                float c1y = ys[i] + (ys[i + 1] - y0) / 6f;
                float c2x = xs[i + 1] - (x3 - xs[i]) / 6f;
                float c2y = ys[i + 1] - (y3 - ys[i]) / 6f;
                path.cubicTo(c1x, clampY(c1y, top, bottom), c2x, clampY(c2y, top, bottom),
                        xs[i + 1], ys[i + 1]);
            }
        }
        cv.drawPath(path, linePaint);

        // knobs at each band so the five points read clearly
        for (int i = 0; i < n; i++) {
            cv.drawCircle(xs[i], ys[i], dp(2.6f), endDotPaint);
        }
    }

    private float y(float db, float top, float usable) {
        float norm = (db - minDb) / (maxDb - minDb);
        norm = Math.max(0f, Math.min(1f, norm));
        return top + (1f - norm) * usable;
    }

    private float clampY(float v, float top, float bottom) {
        return Math.max(top, Math.min(bottom, v));
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    /** Kept for callers that measure; unused points are harmless. */
    public PointF pointAt(int i) {
        return new PointF(i, gains == null ? 0 : gains[Math.min(i, gains.length - 1)]);
    }
}
