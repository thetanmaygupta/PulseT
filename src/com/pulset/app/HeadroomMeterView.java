package com.pulset.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * Live Dark OLED headroom & clipping meter for Output & Dynamics (Tab 3).
 * Maps estimated peak output (-12 dB .. +9 dB) onto a segmented bar where 0 dB
 * marks the digital full-scale threshold.
 */
public class HeadroomMeterView extends View {

    private static final float MIN_DB = -12f;
    private static final float MAX_DB = 9f;

    private float peakDb = -6f;
    private int accentColor;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint segPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint zeroLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    public HeadroomMeterView(Context c) { this(c, null); }
    public HeadroomMeterView(Context c, AttributeSet a) { this(c, a, 0); }
    public HeadroomMeterView(Context c, AttributeSet a, int defStyle) {
        super(c, a, defStyle);
        accentColor = AccentManager.getAccentColor(c);
        bgPaint.setColor(0xFF1F1F26);
        zeroLinePaint.setColor(0xAAFFFFFF);
        zeroLinePaint.setStrokeWidth(1.5f * getResources().getDisplayMetrics().density);
    }

    public void setAccent(int color) {
        accentColor = color;
        invalidate();
    }

    public void setPeakDb(float peakDb) {
        float clamped = Math.max(MIN_DB, Math.min(MAX_DB, peakDb));
        if (Math.abs(clamped - this.peakDb) < 0.05f) return;
        this.peakDb = clamped;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float d = getResources().getDisplayMetrics().density;
        float r = h / 2f;

        rect.set(0, 0, w, h);
        cv.drawRoundRect(rect, r, r, bgPaint);

        int segments = 24;
        float gap = 2f * d;
        float pad = 3f * d;
        float innerW = Math.max(1f, w - pad * 2f);
        float segW = Math.max(1f, (innerW - gap * (segments - 1)) / segments);
        float frac = (peakDb - MIN_DB) / (MAX_DB - MIN_DB);
        int lit = Math.max(1, Math.min(segments, Math.round(frac * segments)));
        float zeroFrac = (0f - MIN_DB) / (MAX_DB - MIN_DB);

        for (int i = 0; i < segments; i++) {
            float sx = pad + i * (segW + gap);
            float segPos = (i + 0.5f) / segments;
            if (i < lit) {
                if (segPos > zeroFrac + 0.03f) {
                    segPaint.setColor(0xFFEF5350); // red clip zone
                } else if (segPos > zeroFrac - 0.14f) {
                    segPaint.setColor(0xFFF5A623); // amber warning zone
                } else {
                    segPaint.setColor(accentColor); // live album accent
                }
            } else {
                segPaint.setColor(0xFF2B2A34);
            }
            rect.set(sx, pad, sx + segW, h - pad);
            cv.drawRoundRect(rect, 2f * d, 2f * d, segPaint);
        }

        // 0 dB full-scale marker
        float zeroX = pad + zeroFrac * innerW;
        cv.drawLine(zeroX, 0, zeroX, h, zeroLinePaint);
    }
}
