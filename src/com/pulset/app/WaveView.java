package com.pulset.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * SoundCloud-style seek bar: a strip of vertical rounded bars whose heights
 * form a repeating envelope, split by the playhead.
 *
 * Played bars on the left are drawn in the user's accent, unplayed bars on the
 * right in #33FFFFFF, and a crisp 3dp vertical line marks the current position.
 * The line is what you actually grab: it is drawn taller than the tallest bar
 * so it stays visible even over a quiet passage.
 *
 * This replaced the old sine-wave ribbon. A sine wave is decorative — it does
 * not tell you where you are in the track — whereas bar heights here are a
 * fixed function of bar index, so the shape is stable and only the colour
 * boundary moves.
 *
 * No Visualizer, no MediaPlayer dependency: this is a plain View with an
 * onProgressChanged callback, which keeps the pure-SDK constraint intact.
 */
public final class WaveView extends View {

    /** Bar count across the width. 58 sits in the requested 55–65 band. */
    private static final int BARS = 58;
    /** Bar width as a fraction of the per-bar slot, leaving a gap. */
    private static final float BAR_FILL = 0.52f;
    /** Shortest bar, so quiet passages still show a tick of colour. */
    private static final float MIN_BAND = 0.28f;
    /** Playhead width in dp. */
    private static final float PLAYHEAD_DP = 3f;

    private final Paint playedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint restPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();

    private float progress = 0f;          // 0..1
    private boolean dragging = false;
    private int accent = AccentManager.DEFAULT;

    /** Called on every user drag, in the 0..1 range. */
    public interface OnSeekListener {
        void onSeek(float fraction);
        /** Fired once when the finger lifts, so callers can commit the seek. */
        void onSeekFinished(float fraction);
    }

    private OnSeekListener listener;

    public WaveView(Context c) { this(c, null); }

    public WaveView(Context c, AttributeSet a) {
        super(c, a);
        playedPaint.setColor(accent);
        restPaint.setColor(0x33FFFFFF);
        headPaint.setColor(0xFFFFFFFF);
        setFocusable(true);
        setClickable(true);
    }

    // the platform's 3-arg ctor, because this view can be inflated from XML
    public WaveView(Context c, AttributeSet a, int defStyle) {
        this(c, a);
    }

    public void setOnSeekListener(OnSeekListener l) { this.listener = l; }

    /** The accent, resolved by the host so onDraw never touches prefs. */
    public void setAccent(int color) {
        this.accent = color;
        playedPaint.setColor(color);
        // the playhead is a white core inside an accent halo
        headPaint.setColor(0xFFFFFFFF);
        invalidate();
    }

    public void setProgress(float fraction) {
        if (dragging) return;            // the finger owns the position
        float p = clamp(fraction);
        if (Math.abs(p - progress) < 0.00005f) return;
        progress = p;
        invalidate();
    }

    public float getProgress() { return progress; }

    private static float clamp(float f) {
        return f < 0f ? 0f : (f > 1f ? 1f : f);
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float padV = h * 0.16f;                   // room for the playhead caps
        float top = padV, bottom = h - padV;
        float usable = bottom - top;
        if (usable <= 0f) return;

        float slot = (float) w / BARS;
        float barW = Math.max(1f, slot * BAR_FILL);
        float radius = barW / 2f;

        float headX = progress * (w - 1);
        float headW = PLAYHEAD_DP * getResources().getDisplayMetrics().density;

        for (int i = 0; i < BARS; i++) {
            float centre = (i + 0.5f) * slot;
            float band = env(i);
            float bh = usable * band;
            float l = centre - barW / 2f;
            float r = centre + barW / 2f;
            float t = top + (usable - bh) / 2f;   // vertically centred
            float b = t + bh;

            barRect.set(l, t, r, b);
            // a bar is "played" once the playhead has passed its centre
            boolean played = centre <= headX;
            canvas.drawRoundRect(barRect, radius, radius,
                    played ? playedPaint : restPaint);
        }

        // the scrubber line: a soft accent halo under a crisp white core
        float haloW = headW * 2.1f;
        headPaint.setColor(AccentManager.withAlpha(accent, 0x66));
        canvas.drawRoundRect(new RectF(headX - haloW / 2f, top - padV * 0.55f,
                        headX + haloW / 2f, bottom + padV * 0.55f),
                haloW / 2f, haloW / 2f, headPaint);
        headPaint.setColor(0xFFFFFFFF);
        canvas.drawRoundRect(new RectF(headX - headW / 2f, top - padV * 0.55f,
                        headX + headW / 2f, bottom + padV * 0.55f),
                headW / 2f, headW / 2f, headPaint);
    }

    /**
     * Deterministic envelope: a slow sine carrying a faster ripple, so the strip
     * reads as audio without ever changing shape between redraws.
     */
    private static float env(int i) {
        double slow = Math.sin(i * 0.42) * 0.5 + 0.5;
        double fast = Math.sin(i * 1.63 + 0.7) * 0.5 + 0.5;
        double v = 0.30 + 0.42 * slow + 0.28 * fast;
        return (float) (MIN_BAND + (1f - MIN_BAND) * clamp((float) v));
    }

    /**
     * Drag handling.
     *
     * Three things used to break scrubbing, and all three are fixed here:
     *
     *  1. `getParent()` was dereferenced without a null check. A WaveView with no
     *     parent (or one being detached mid-gesture) threw an NPE and the drag
     *     died silently. It is null-checked now, and the intercept is only
     *     claimed when there really is a parent to claim it from.
     *  2. ACTION_MOVE did not ask the parent to keep its hands off. The first
     *     horizontal movement was therefore swallowed by the ScrollView above
     *     and turned into a vertical scroll instead of a scrub. The flag is
     *     re-asserted on every MOVE, because some parents reset it.
     *  3. The ratio divided by the full width, so the playhead could never reach
     *     the last bar: x == width is the right edge of the view, but the
     *     playhead travels 0..(width - 1) so it stays visible. Dividing by
     *     (width - 1) makes "finger on the right edge" mean exactly 100%.
     *
     * The visual update happens on DOWN and every MOVE (invalidate), and the
     * caller is told about the final position exactly once, on UP.
     */
    @Override public boolean onTouchEvent(MotionEvent e) {
        int w = getWidth();
        if (w <= 0) return false;

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                // claim the gesture so a parent ScrollView/ViewPager cannot
                // turn this drag into a scroll
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                seekTo(e.getX());
                return true;

            case MotionEvent.ACTION_MOVE:
                if (dragging) {
                    // re-assert: some parents clear the flag after the first move
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    seekTo(e.getX());
                }
                return true;

            case MotionEvent.ACTION_UP:
                if (dragging) {
                    seekTo(e.getX());
                    dragging = false;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    if (listener != null) listener.onSeekFinished(progress);
                }
                return true;

            case MotionEvent.ACTION_CANCEL:
                // the gesture was taken away: commit what the user last saw
                // rather than snapping the bar back under their finger
                if (dragging) {
                    dragging = false;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    if (listener != null) listener.onSeekFinished(progress);
                }
                return true;

            default:
                return super.onTouchEvent(e);
        }
    }

    private void seekTo(float x) {
        int w = getWidth();
        // (w - 1), not w: the playhead is drawn at progress * (w - 1) so it
        // never straddles the edge, and the finger should match that mapping
        float f = w <= 1 ? 0f : clamp(x / (w - 1));
        progress = f;
        invalidate();
        if (listener != null) listener.onSeek(f);
    }
}
