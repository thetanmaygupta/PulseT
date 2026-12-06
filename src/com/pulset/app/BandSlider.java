package com.pulset.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * A vertical equalizer fader: thin rail, tick marks every 3 dB, a wide pill thumb
 * and no text. Used by the full-screen equalizer for every band and for preamp.
 *
 * All three constructors are present on purpose: a custom View that misses the
 * attribute constructor crashes the moment the layout inflater touches it.
 */
public class BandSlider extends View {

    public interface Listener { void onValueChanged(int value, boolean fromUser); }

    private int min = -12, max = 12, value = 0;
    private boolean fromUser = false;
    private boolean zeroCentred = true;
    private Listener listener;

    private final Paint railPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gripPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmp = new RectF();

    public BandSlider(Context c) { this(c, null); }
    public BandSlider(Context c, AttributeSet a) { this(c, a, 0); }
    public BandSlider(Context c, AttributeSet a, int defStyle) {
        super(c, a, defStyle);
        float d = getResources().getDisplayMetrics().density;
        railPaint.setColor(0xFF2B2A31);
        railPaint.setStrokeCap(Paint.Cap.ROUND);
        railPaint.setStrokeWidth(3f * d);

        tickPaint.setColor(0xFF232228);
        tickPaint.setStrokeWidth(1f * d);

        fillPaint.setColor(accentOf(getContext()));
        fillPaint.setStrokeCap(Paint.Cap.ROUND);
        fillPaint.setStrokeWidth(3f * d);

        thumbPaint.setColor(0xFF2A2930);

        gripPaint.setColor(0xFFC7C3CB);
        gripPaint.setStrokeCap(Paint.Cap.ROUND);
        gripPaint.setStrokeWidth(2.5f * d);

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

    /** Repaint in the live accent after the user changes it. */
    public void setAccent(int color) {
        fillPaint.setColor(color);
        invalidate();
    }

    private static int accentOf(android.content.Context c) {
        return AccentManager.getAccentColor(c);
    }

    public int value() { return value; }

    public void setValue(int v) {
        int next = clamp(v);
        if (next == value) return;
        value = next;
        invalidate();
        if (listener != null) listener.onValueChanged(value, fromUser);
    }

    private int clamp(int v) { return Math.max(min, Math.min(max, v)); }

    private float fraction() {
        if (max == min) return 0.5f;
        return (value - min) / (float) (max - min);
    }

    private float railTop() { return getPaddingTop() + dp(13); }
    private float railBottom() { return getHeight() - getPaddingBottom() - dp(13); }

    private float thumbCenterY() {
        float top = railTop(), bottom = railBottom();
        return bottom - fraction() * (bottom - top);
    }

    private float thumbH() { return dp(26); }
    private float thumbW() { return Math.min(getWidth() - dp(4), dp(36)); }

    @Override
    protected void onDraw(Canvas cv) {
        float cx = getWidth() / 2f;
        float top = railTop(), bottom = railBottom();
        float thumbY = thumbCenterY();

        // rail
        cv.drawLine(cx, top, cx, bottom, railPaint);

        // ticks: a short dash on both sides of the rail, 6 steps
        for (int i = 0; i <= 6; i++) {
            float y = top + (bottom - top) * i / 6f;
            cv.drawLine(cx - dp(9), y, cx - dp(4), y, tickPaint);
            cv.drawLine(cx + dp(4), y, cx + dp(9), y, tickPaint);
        }

        // active part: from the 0 dB mark towards the thumb, like the reference
        float zeroY = bottom - ((zeroCentred ? (0 - min) / (float) (max - min) : fraction()))
                * (bottom - top);
        zeroY = Math.max(top, Math.min(bottom, zeroY));
        if (Math.abs(thumbY - zeroY) > 1f) {
            cv.drawLine(cx, zeroY, cx, thumbY, fillPaint);
        }

        // thumb
        float w = thumbW(), h = thumbH();
        tmp.set(cx - w / 2f, thumbY - h / 2f, cx + w / 2f, thumbY + h / 2f);
        cv.drawRoundRect(tmp, h / 2f, h / 2f, thumbPaint);
        cv.drawLine(cx - dp(7), thumbY, cx + dp(7), thumbY, gripPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE: {
                getParent().requestDisallowInterceptTouchEvent(true);
                float top = railTop(), bottom = railBottom();
                float span = Math.max(1f, bottom - top);
                float f = (bottom - e.getY()) / span;
                f = Math.max(0f, Math.min(1f, f));
                fromUser = true;
                int next = Math.round(min + f * (max - min));
                if (next != value) {
                    value = next;
                    invalidate();
                    if (listener != null) listener.onValueChanged(value, true);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                fromUser = true;
                int v = value;
                invalidate();
                if (listener != null) listener.onValueChanged(v, true);
                fromUser = false;
                return true;
            }
            default:
                return super.onTouchEvent(e);
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
