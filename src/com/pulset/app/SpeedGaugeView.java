package com.pulset.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * A speedometer glyph whose needle tracks the actual playback speed.
 *
 * <h3>Why this is a View and not a drawable</h3>
 * A vector drawable's path data is fixed at inflation time — rotating one
 * component it would mean either shipping seven pre-baked vectors and swapping
 * resources (which cannot tint per-needle, and cannot animate) or wrapping it in
 * a {@code RotateDrawable} and driving the level, which only gives a discrete
 * sweep and still cannot tint the needle independently of the dial. Drawing it
 * is a dozen lines and gets the exact geometry the row needs: a 270° dial from
 * 135° to 405°, a needle that turns proportionally across 0.5×–2.0×, and a
 * needle colour that switches to the accent the moment speed leaves 1.0×.
 *
 * <p>The dial arc and tick marks stay in the row's normal muted icon white in
 * every state, so the glyph never changes size or weight between 1.0× and
 * anything else — only the needle moves and warms up. That is what makes it
 * legible at 15dp: a fully tinted glyph at that size reads as a different icon,
 * not as the same icon reporting a value.
 */
final class SpeedGaugeView extends View {

    /** Slowest knob position, 0.5×. */
    static final float MIN_SPEED = 0.5f;
    /** Fastest knob position, 2.0×. */
    static final float MAX_SPEED = 2.0f;

    private static final float START_ANGLE = 135f;
    private static final float SWEEP = 270f;

    /** Muted icon white, matching every other row glyph. */
    private static final int DIAL = 0xB3FFFFFF;
    /**
     * Needle at 1.0×: the same muted white, so a resting speed reads as a plain
     * icon. Anything else and the needle is worth pointing at.
     */
    private static final int NEEDLE_REST = 0xB3FFFFFF;

    private final Paint dialPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path needle = new Path();
    private final RectF arc = new RectF();

    private float speed = 1f;
    private int accent = Color.WHITE;

    SpeedGaugeView(Context ctx) {
        super(ctx);
        dialPaint.setStyle(Paint.Style.STROKE);
        dialPaint.setStrokeCap(Paint.Cap.ROUND);
        dialPaint.setColor(DIAL);
        tickPaint.setColor(DIAL);
        tickPaint.setStrokeCap(Paint.Cap.ROUND);
        hubPaint.setColor(DIAL);
        needlePaint.setColor(NEEDLE_REST);
        needlePaint.setStrokeCap(Paint.Cap.ROUND);
        needlePaint.setStrokeJoin(Paint.Join.ROUND);
    }

    void setSpeed(float s) {
        if (Math.abs(s - speed) < 0.0005f) return;
        speed = s;
        invalidate();
    }

    void setAccent(int color) {
        if (color == accent) return;
        accent = color;
        invalidate();
    }

    /** True when speed differs from 1.0× and the needle should be accented. */
    private boolean isActive() {
        return Math.abs(speed - 1f) > 0.01f;
    }

    /**
     * Maps 0.5×–2.0× onto the 270° sweep.
     *
     * <p>Clamped rather than wrapped: a speed outside the range (0.25× from an
     * old prefs file, a 3.0× written by a future build) pegs the needle at the
     * end stop instead of spinning past it. The end stops are still on the dial,
     * so the reading stays honest.
     */
    private float angleFor(float s) {
        float t = (s - MIN_SPEED) / (MAX_SPEED - MIN_SPEED);
        t = Math.max(0f, Math.min(1f, t));
        return START_ANGLE + t * SWEEP;
    }

    @Override
    protected void onDraw(Canvas c) {
        final float w = getWidth();
        final float h = getHeight();
        if (w <= 0 || h <= 0) return;
        final float cx = w / 2f;
        final float cy = h / 2f;
        final float r = Math.min(w, h) / 2f;

        // Dial: an arc inset by half its own stroke so it does not clip at the
        // view bounds. 5% of the radius reads as a hairline at 15dp.
        float stroke = Math.max(1f, r * 0.10f);
        dialPaint.setStrokeWidth(stroke);
        float inset = stroke / 2f + r * 0.02f;
        arc.set(inset, inset, w - inset, h - inset);
        c.drawArc(arc, START_ANGLE, SWEEP, false, dialPaint);

        // End-stop ticks at 0.5× and 2.0×. Short, inside the arc, so the dial
        // reads as a gauge with limits instead of a smile.
        float tickLen = r * 0.16f;
        tickPaint.setStrokeWidth(Math.max(1f, r * 0.09f));
        drawTick(c, cx, cy, r - stroke - r * 0.10f, tickLen, START_ANGLE);
        drawTick(c, cx, cy, r - stroke - r * 0.10f, tickLen, START_ANGLE + SWEEP);

        // Needle: a tapered wedge from the hub to 62% of the radius. Drawn as a
        // triangle rather than a stroked line so it has visible weight at the
        // tip and stays readable when the whole glyph is 15dp.
        needle.reset();
        float a = (float) Math.toRadians(angleFor(speed));
        float sin = (float) Math.sin(a);
        float cos = (float) Math.cos(a);
        float len = r * 0.62f;
        float halfBase = Math.max(0.9f, r * 0.13f);
        // perpendicular to the needle direction
        float px = -sin * halfBase;
        float py = cos * halfBase;
        needle.moveTo(cx + px, cy + py);
        needle.lineTo(cx + cos * len, cy + sin * len);
        needle.lineTo(cx - px, cy - py);
        needle.close();

        needlePaint.setColor(isActive() ? accent : NEEDLE_REST);
        c.drawPath(needle, needlePaint);

        // Hub: a small filled disc so the needle looks pinned, not floating.
        c.drawCircle(cx, cy, Math.max(1.2f, r * 0.11f), hubPaint);
    }

    /** One end-stop tick, pointing at the hub from radius {@code fromR}. */
    private void drawTick(Canvas c, float cx, float cy, float fromR, float len, float deg) {
        double a = Math.toRadians(deg);
        float sin = (float) Math.sin(a);
        float cos = (float) Math.cos(a);
        c.drawLine(cx + cos * fromR, cy + sin * fromR,
                cx + cos * (fromR - len), cy + sin * (fromR - len), tickPaint);
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        // Square by default; the caller usually pins both sides anyway.
        int w = MeasureSpec.getSize(wSpec);
        int h = MeasureSpec.getSize(hSpec);
        int side = Math.min(w, h);
        setMeasuredDimension(side, side);
    }
}
