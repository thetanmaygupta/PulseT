package com.pulset.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * Pure-Java horizontal OLED slider for DSP controls (Virtualizer 0..100% and
 * Left/Right Channel Balance -100..+100). Matches BandSlider and Knob styling
 * and claims touch from enclosing ScrollView during drag.
 */
public class HorizontalDspSlider extends View {

    public interface Listener {
        void onValueChanged(int value, boolean fromUser);
    }

    private int min = 0;
    private int max = 100;
    private int value = 0;
    private boolean zeroCentred = false;
    private Listener listener;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public HorizontalDspSlider(Context c) { this(c, null); }
    public HorizontalDspSlider(Context c, AttributeSet a) { this(c, a, 0); }
    public HorizontalDspSlider(Context c, AttributeSet a, int defStyle) {
        super(c, a, defStyle);
        float d = getResources().getDisplayMetrics().density;

        trackPaint.setColor(0xFF2B2A31);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setStrokeWidth(4f * d);

        fillPaint.setColor(AccentManager.getAccentColor(c));
        fillPaint.setStrokeCap(Paint.Cap.ROUND);
        fillPaint.setStrokeWidth(4f * d);

        tickPaint.setColor(0xFF4A4954);
        tickPaint.setStrokeWidth(1.2f * d);

        thumbPaint.setColor(0xFFFFFFFF);
        thumbRimPaint.setStyle(Paint.Style.STROKE);
        thumbRimPaint.setStrokeWidth(2f * d);
        thumbRimPaint.setColor(AccentManager.getAccentColor(c));

        setFocusable(true);
    }

    public void config(int min, int max, int value, boolean zeroCentred) {
        this.min = min;
        this.max = max;
        this.zeroCentred = zeroCentred;
        this.value = clamp(value);
        invalidate();
    }

    public void setListener(Listener l) { listener = l; }

    public void setAccent(int color) {
        fillPaint.setColor(color);
        thumbRimPaint.setColor(color);
        invalidate();
    }

    public int value() { return value; }

    public void setValue(int v) {
        int next = clamp(v);
        if (next == value) return;
        value = next;
        invalidate();
        if (listener != null) listener.onValueChanged(value, false);
    }

    private int clamp(int v) { return Math.max(min, Math.min(max, v)); }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    private float railLeft() { return getPaddingLeft() + dp(12); }
    private float railRight() { return getWidth() - getPaddingRight() - dp(12); }

    private float xFor(int val) {
        float l = railLeft(), r = railRight();
        if (max == min || r <= l) return l;
        float frac = (val - min) / (float) (max - min);
        return l + frac * (r - l);
    }

    @Override
    protected void onDraw(Canvas cv) {
        float l = railLeft(), r = railRight();
        if (r <= l) return;
        float cy = getHeight() / 2f;

        cv.drawLine(l, cy, r, cy, trackPaint);

        if (zeroCentred && min < 0 && max > 0) {
            float zx = xFor(0);
            cv.drawLine(zx, cy - dp(6), zx, cy + dp(6), tickPaint);
            float vx = xFor(value);
            if (Math.abs(vx - zx) > 1f) {
                cv.drawLine(Math.min(zx, vx), cy, Math.max(zx, vx), cy, fillPaint);
            }
        } else {
            float vx = xFor(value);
            if (vx > l) cv.drawLine(l, cy, vx, cy, fillPaint);
        }

        float tx = xFor(value);
        float radius = dp(8);
        cv.drawCircle(tx, cy, radius, thumbPaint);
        cv.drawCircle(tx, cy, radius, thumbRimPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                updateFromX(e.getX());
                return true;
            case MotionEvent.ACTION_MOVE:
                updateFromX(e.getX());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    private void updateFromX(float x) {
        float l = railLeft(), r = railRight();
        if (r <= l) return;
        float frac = Math.max(0f, Math.min(1f, (x - l) / (r - l)));
        int next = clamp(Math.round(min + frac * (max - min)));
        if (zeroCentred && Math.abs(next) <= 3) next = 0; // gentle center detent
        if (next != value) {
            value = next;
            invalidate();
            if (listener != null) listener.onValueChanged(value, true);
        }
    }
}
