package com.pulset.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * The capsule's progress line: a 3.5dp rounded track with an accent fill, drawn
 * directly, plus finger scrubbing.
 *
 * <h3>Why this is not a SeekBar any more</h3>
 * The bar was a framework SeekBar with the thumb removed and a hand-built
 * LayerDrawable for a track. That worked, but only after a long detour: the
 * fill was a ClipDrawable, and a ClipDrawable only animates when something
 * pushes a level into it. ProgressBar pushes that level through
 * {@code findDrawableByLayerId(android.R.id.progress)}, so a layer without that
 * exact id silently never filled. Two layer ids later it behaved — at the cost
 * of the widget's appearance being hostage to ProgressBar's internal drawable
 * plumbing, a subclass we neither own nor can test.
 *
 * Drawing two rounded rectangles is twenty lines of Canvas work. It cannot
 * regress when the framework changes how it tiles a LayerDrawable, and it needs
 * no layer ids, no insets to centre the line, no {@code @null} thumb and no
 * {@code splitTrack}.
 *
 * <h3>Geometry</h3>
 * The view is 24dp tall so it is a comfortable touch target; the line is 3.5dp
 * and centred, so the bar reads as a hairline that happens to be hittable
 * rather than a 24dp slab. The fill shares the track's radius, so at very low
 * fractions it stays a dot instead of becoming a sliver with square ends.
 */
public class MiniProgressView extends View {

    /** Track colour: white at 15% — a remainder that reads without competing. */
    private static final int TRACK_COLOR = 0x26FFFFFF;

    /** The line's thickness in dp; the touch target is the view's own height. */
    private static final float LINE_DP = 3.5f;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF line = new RectF();

    /** 0–1. Stored as a fraction, not pixels, so a resize cannot skew it. */
    private float fraction;

    /** Called with 0–1 while the finger moves, for the live clocks. */
    private OnScrubListener listener;

    /** True between ACTION_DOWN and ACTION_UP, so the host's ticker stands down. */
    private boolean dragging;

    public interface OnScrubListener {
        /** The fraction changed under the finger, before any seek is committed. */
        void onScrub(MiniProgressView v, float fraction);

        /** The finger lifted; commit the position. */
        void onCommit(MiniProgressView v, float fraction);
    }

    public MiniProgressView(Context c) {
        this(c, null);
    }

    public MiniProgressView(Context c, AttributeSet attrs) {
        super(c, attrs);
        float d = c.getResources().getDisplayMetrics().density;
        trackPaint.setColor(TRACK_COLOR);
        trackPaint.setStyle(Paint.Style.FILL);
        fillPaint.setStyle(Paint.Style.FILL);
        // A caller that sets no accent still gets a visible fill rather than an
        // invisible one; the accent arrives on the host's first theme pass.
        fillPaint.setColor(AccentManager.DEFAULT);
        setMinimumHeight(Math.round(24 * d));
        setClickable(true);
        setFocusable(false);
    }

    /** The accent fill colour, from whichever theme pass owns the host. */
    public void setAccent(int color) {
        if (fillPaint.getColor() == color) return;
        fillPaint.setColor(color);
        invalidate();
    }

    /** 0–1. Ignored while a finger is down — that is the drag's business. */
    public void setFraction(float f) {
        if (dragging) return;
        float next = f < 0f ? 0f : (f > 1f ? 1f : f);
        if (Math.abs(next - fraction) < 0.0005f) return;
        fraction = next;
        invalidate();
    }

    public float getFraction() {
        return fraction;
    }

    public boolean isDragging() {
        return dragging;
    }

    public void setOnScrubListener(OnScrubListener l) {
        this.listener = l;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float d = getResources().getDisplayMetrics().density;
        float lineH = LINE_DP * d;
        // Centre the line in the touch target. Rounding the top edge keeps the
        // line off a half pixel at odd heights, which would soften its ends.
        float top = Math.round((h - lineH) / 2f);
        float r = Math.min(lineH / 2f, w / 2f);

        line.set(0f, top, w, top + lineH);
        canvas.drawRoundRect(line, r, r, trackPaint);

        if (fraction <= 0f) return;                 // nothing to draw at zero
        // Never narrower than the line is tall: at 1% of a wide bar the true
        // fill is a 3dp sliver that reads as a rendering artefact. A dot reads
        // as "barely started", which is the truth.
        float right = Math.min(w, Math.max(w * fraction, lineH));
        line.set(0f, top, right, top + lineH);
        canvas.drawRoundRect(line, r, r, fillPaint);
    }

    /**
     * Scrub. Down and move repaint and move the clocks; up commits one seek.
     *
     * The commit happens on release rather than per move: a MediaPlayer seek per
     * pixel is what makes a scrub stutter, and the service's position reads back
     * stale for a frame or two after each call.
     */
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                // Stop any scrolling parent stealing a horizontal drag that
                // starts with a vertical wobble. Without this the gesture turns
                // into a page scroll halfway through the bar.
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                apply(e.getX());
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!dragging) return false;
                apply(e.getX());
                return true;

            case MotionEvent.ACTION_UP: {
                if (!dragging) return false;
                // A tap with no drag still counts: tapping two thirds along the
                // line is the fastest way to skip forward.
                apply(e.getX());
                dragging = false;
                if (listener != null) listener.onCommit(this, fraction);
                return true;
            }

            case MotionEvent.ACTION_CANCEL:
                // Leave the fill where the finger left it; the host's next tick
                // corrects it to whatever the service actually reports.
                dragging = false;
                invalidate();
                return true;

            default:
                return super.onTouchEvent(e);
        }
    }

    private void apply(float x) {
        int w = getWidth();
        if (w <= 0) return;
        float f = x / w;
        if (f < 0f) f = 0f;
        if (f > 1f) f = 1f;
        fraction = f;
        invalidate();
        if (listener != null) listener.onScrub(this, f);
    }

    /**
     * Accessibility services should announce this as an adjustable control
     * rather than a plain view.
     */
    @Override
    public CharSequence getAccessibilityClassName() {
        return "android.widget.SeekBar";
    }
}
