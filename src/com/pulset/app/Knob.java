package com.pulset.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.View;

/**
 * A rotary knob, 0..100 %. Drag up to raise, down to lower, or tap a spot on the
 * ring to jump there. Draws a track arc, an accent sweep from the 12 o'clock
 * start, and a pointer line — the two dials under the equalizer.
 */
public class Knob extends View {

    public interface Listener {
        void onValueChanged(int percent, boolean fromUser);

        /**
         * The gesture began. Defaults to nothing so a two-argument lambda at a
         * call site that does not care keeps compiling — the equalizer uses it
         * to enable Tone on first contact rather than on the first movement.
         */
        default void onStart(int percent) { }

        /** The gesture ended. Same reasoning as {@link #onStart}. */
        default void onEnd(int percent) { }
    }

    private static final float START_ANGLE = -135f;   // 7:30 position
    private static final float SWEEP = 270f;          // ends at 4:30

    private int value = 0;
    private Listener listener;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dialPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();

    private float downY;
    private float downX;
    private int downValue;

    /**
     * How the current gesture is being read.
     *
     * <p>Unset until the first MOVE past the slop, then latched for the rest of
     * the gesture. Latching matters: a thumb circling the dial drifts vertically
     * as it goes, and re-deciding every frame would make the value stutter
     * between two schemes.
     */
    private static final int MODE_NONE = 0;
    private static final int MODE_VERTICAL = 1;
    private static final int MODE_CIRCULAR = 2;
    private int mode = MODE_NONE;

    /** Where the finger was on the previous MOVE, for incremental angle tracking. */
    private float lastAngle;

    /** Finger travel, in px, before the gesture commits to a scheme. */
    private final int touchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();

    public Knob(Context c) { this(c, null); }
    public Knob(Context c, AttributeSet a) { this(c, a, 0); }
    public Knob(Context c, AttributeSet a, int defStyle) {
        super(c, a, defStyle);
        float d = getResources().getDisplayMetrics().density;

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(5f * d);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setColor(0xFF2B2A31);

        sweepPaint.setStyle(Paint.Style.STROKE);
        sweepPaint.setStrokeWidth(5f * d);
        sweepPaint.setStrokeCap(Paint.Cap.ROUND);
        sweepPaint.setColor(AccentManager.getAccentColor(c));

        dialPaint.setStyle(Paint.Style.FILL);
        dialPaint.setColor(0xFF1D1C21);

        pointerPaint.setStrokeWidth(3.5f * d);
        pointerPaint.setStrokeCap(Paint.Cap.ROUND);
        pointerPaint.setColor(AccentManager.getAccentColor(c));

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(AccentManager.getAccentColor(c));

        setFocusable(true);
    }

    public void setListener(Listener l) { listener = l; }

    /** Repaint the sweep and pointer in the live accent. */
    public void setAccent(int color) {
        sweepPaint.setColor(color);
        pointerPaint.setColor(color);
        dotPaint.setColor(color);
        invalidate();
    }

    public int value() { return value; }

    public void setValue(int v) {
        int next = Math.max(0, Math.min(100, v));
        if (next == value) return;
        value = next;
        invalidate();
        if (listener != null) listener.onValueChanged(value, false);
    }

    private float inset() { return 7f * getResources().getDisplayMetrics().density; }

    @Override
    protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) / 2f - inset();
        if (r <= 0) return;

        arc.set(cx - r, cy - r, cx + r, cy + r);
        cv.drawArc(arc, START_ANGLE, SWEEP, false, trackPaint);
        cv.drawArc(arc, START_ANGLE, SWEEP * value / 100f, false, sweepPaint);

        // dial body with a hair of inset so the arc reads as a separate ring
        float dr = r - 6f * getResources().getDisplayMetrics().density;
        cv.drawCircle(cx, cy, Math.max(4f, dr), dialPaint);

        // pointer
        double a = Math.toRadians(START_ANGLE + SWEEP * value / 100f);
        float px = (float) Math.cos(a), py = (float) Math.sin(a);
        float outer = Math.max(6f, dr - 2f);
        float inner = outer * 0.42f;
        cv.drawLine(cx + px * inner, cy + py * inner, cx + px * outer, cy + py * outer, pointerPaint);

        // the indicator DOT, sitting on the arc's head rather than inside it.
        //
        // The line alone is unambiguous only once you are looking at it. A dot on
        // the sweep says "this is where the value is" in the same glance the arc
        // says how much sweep there is, and it is the mark that makes the ring
        // read as a dial instead of as a progress arc. Drawn at the ring's radius
        // so it moves exactly as far as the accent sweep does.
        float ringR = r;
        float dotR = 4.2f * getResources().getDisplayMetrics().density;
        cv.drawCircle(cx + px * ringR, cy + py * ringR, dotR, dotPaint);
    }

    /**
     * One-thumb control of the dial.
     *
     * <h3>Two schemes, chosen by the first real movement</h3>
     * <b>Vertical drag</b> is the primary: pulling up raises 0 -> 100% and
     * pulling down lowers 100 -> 0%. It is the gesture that works while the
     * phone is held in one hand with the thumb over the knob, and it needs no
     * precision — the whole travel is the screen height of the dial times 1.6.
     *
     * <b>Circular tracking</b> takes over when the finger moves sideways more
     * than it moves up: the angle from the dial's centre decides the value, and
     * the pointer follows the thumb around the ring exactly as it looks like it
     * should. Both writers land in the same {@link #value}, so the readout, the
     * arc and the DSP never disagree about which gesture is driving them.
     *
     * <h3>Why the angle is tracked incrementally</h3>
     * Assigning the value straight from the absolute angle makes the knob jump
     * the instant you touch the far side of the ring, and it makes the 7:30
     * dead-zone at the bottom of a 270-degree sweep unwalkable — crossing it
     * would swing the pointer from 100% to 0%. Accumulating the DELTA between
     * consecutive frames walks through the dead zone without a discontinuity,
     * which is how a physical knob behaves.
     *
     * <h3>Why the parent is disallowed at DOWN</h3>
     * The knobs sit inside a ScrollView. Without this the ScrollView claims
     * every vertical drag as a scroll before the knob ever sees a MOVE — which
     * is exactly why these dials felt dead.
     */
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // Claim the gesture from the ScrollView immediately, not on the
                // first MOVE. By the time a MOVE arrives the parent may already
                // have decided this is a scroll.
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                downY = e.getY();
                downX = e.getX();
                downValue = value;
                mode = MODE_NONE;
                lastAngle = angleOf(e.getX(), e.getY());
                if (listener != null) listener.onStart(value);
                return true;

            case MotionEvent.ACTION_MOVE: {
                float dy = downY - e.getY();       // up is positive
                float dx = e.getX() - downX;

                if (mode == MODE_NONE) {
                    if (Math.abs(dy) < touchSlop && Math.abs(dx) < touchSlop) return true;
                    mode = Math.abs(dx) > Math.abs(dy) ? MODE_CIRCULAR : MODE_VERTICAL;
                }

                int next;
                if (mode == MODE_VERTICAL) {
                    // 1.6x the dial's height for the full range: a 50dp knob is
                    // then ~80dp of travel, which a thumb can do without lifting.
                    float span = Math.max(1f, getHeight() * 1.6f);
                    next = Math.round(downValue + dy / span * 100f);
                } else {
                    float angle = angleOf(e.getX(), e.getY());
                    float delta = angle - lastAngle;
                    // take the short way round across the +/-180 seam
                    if (delta > 180f) delta -= 360f;
                    if (delta < -180f) delta += 360f;
                    lastAngle = angle;
                    next = Math.round(value + delta / SWEEP * 100f);
                }

                next = Math.max(0, Math.min(100, next));
                if (next != value) {
                    value = next;
                    invalidate();
                    if (listener != null) listener.onValueChanged(value, true);
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                mode = MODE_NONE;
                if (listener != null) listener.onEnd(value);
                return true;
            }

            default:
                return super.onTouchEvent(e);
        }
    }

    /**
     * The finger's bearing from the dial's centre, in degrees, in the same
     * frame the arc is drawn in: 0 is 3 o'clock and -90 is 12 o'clock.
     */
    private float angleOf(float x, float y) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        return (float) Math.toDegrees(Math.atan2(y - cy, x - cx));
    }

}
