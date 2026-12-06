package com.pulset.app;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

/**
 * A FrameLayout that always measures square: its height follows its width.
 *
 * Why it exists: the album art has to sit at ~92 % of the screen width with a
 * true 1:1 ratio. With a plain weighted box the ImageView gets height-limited
 * and {@code fitCenter} letterboxes it, which is what made the art look small
 * and left big empty gaps above and below the waveform.
 *
 * If the incoming height spec is smaller than the width, the view shrinks to
 * that height and reports the smaller width, so on short screens the art
 * scales down instead of pushing the transport row off the bottom.
 *
 * <h3>The slack problem, and why padding is the answer</h3>
 * The counterpart case — height LARGER than width — is what put a dead stretch
 * of canvas between the output line and the dock. A weighted child is handed an
 * {@code EXACTLY} height by LinearLayout; this view used to measure itself to
 * the square and report that smaller height instead. LinearLayout does not
 * re-run after a child under-measures, so the difference between what was
 * allocated and what was claimed stayed in the column as empty space below the
 * last child. Moving the transport under the waveform is what made it visible:
 * the void ended up between the output row and the controls.
 *
 * The fix is to report the FULL allocated height and centre the square inside
 * it with symmetric vertical padding. The art stays square, the column ends
 * exactly where its last child ends, and the slack becomes breathing room above
 * and below the cover — where it reads as composition — instead of a gap at the
 * bottom that reads as a bug.
 *
 * All three constructors are present — a custom view without the attribute
 * constructor crashes the moment the layout inflater builds it.
 */
public class SquareFrameLayout extends FrameLayout {

    public SquareFrameLayout(Context c) { this(c, null); }
    public SquareFrameLayout(Context c, AttributeSet a) { this(c, a, 0); }
    public SquareFrameLayout(Context c, AttributeSet a, int defStyle) {
        super(c, a, defStyle);
    }

    /**
     * The square side this view last measured itself to.
     *
     * Kept so the cover can be given the square and the rest of the box can be
     * treated as the card's own margin — see {@link #onLayout}.
     */
    private int side;

    /**
     * Lays the match_parent cover out as a square anchored at the top of the
     * box, and does NOT offset anything past the box.
     *
     * <h3>What went wrong the first time</h3>
     * Round Z resolved the "slack" case by centring the child with
     * {@code offsetTopAndBottom(padTop)}. That is wrong for a child that is
     * already {@code match_parent} in height: {@code super.onLayout} has
     * already stretched it to the FULL box, so the offset does not centre it,
     * it pushes it down by half the slack and out through the bottom, where
     * {@code clipToOutline} cuts it off. On the Now Playing screen the slack is
     * real (the weighted art box is taller than it is wide), so this was
     * visible as ~58dp of bare {@code #16161B} plate above every cover with the
     * artwork jammed against the bottom edge of the card.
     *
     * <h3>What it does instead</h3>
     * The cover gets exactly the square: {@code side} by {@code side}, anchored
     * at the box origin. Because {@link #onMeasure} now reports that same square
     * as the box's own height, the cover covers the box exactly — no plate is
     * visible above or below it, and the two rounded top corners of the card are
     * the rounded top corners of the artwork.
     *
     * No offset is applied to the cover at all, so a gap cannot be reintroduced
     * by a change to the measure maths alone.
     */
    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            // Non-cover children (the fallback glyph, the "Choose music" pill)
            // are match_content and centred by app:gravity, so leave them be.
            if (child.getLayoutParams().height == LayoutParams.MATCH_PARENT) {
                child.layout(0, 0, side, side);
            }
        }
    }

    /**
     * Measures square, and never larger than the height it is given.
     *
     * All three height modes have to shrink the square, not just AT_MOST:
     *
     *  - AT_MOST  — the parent is offering a ceiling. Shrink to it.
     *  - EXACTLY  — this is what a `layout_height="0dp"` + `layout_weight="1"`
     *               child is re-measured with once LinearLayout has divided the
     *               leftover space. Ignoring it (the old behaviour) let the art
     *               stay at full width while claiming a smaller slot, which
     *               pushed everything below it past the bottom of the page —
     *               the speaker line was the casualty.
     *  - UNSPECIFIED — nothing to respect, so width rules.
     *
     * Shrinking to a height also shrinks the reported width, because the art is
     * a square by definition; the parent centres it horizontally.
     */
    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int wMode = MeasureSpec.getMode(widthMeasureSpec);
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int hMode = MeasureSpec.getMode(heightMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);

        int side;
        if (wMode == MeasureSpec.UNSPECIFIED) {
            // no width constraint: the height is all we have to work from
            side = hMode == MeasureSpec.UNSPECIFIED ? 0 : h;
        } else if (hMode != MeasureSpec.UNSPECIFIED && h < w) {
            // AT_MOST or EXACTLY with less room than the width wants
            side = h;
        } else {
            side = w;                                  // width is the driver
        }

        // The box reports the SQUARE, for height as well as width.
        //
        // There are two ways to be handed more height than the square needs,
        // and both of them used to put bare plate inside the card:
        //
        //  1. Report the full slot. The card's own #16161B plate paints the
        //     part of the box the square does not cover — a strip of plate
        //     above the cover if the child is offset, below it if the cover sits
        //     at the top. This is what shipped: 188px / 58dp of it on a 1280px
        //     screen, and it is exactly what the user reported.
        //
        //  2. Report the square but keep the slot. Identical visible result,
        //     just with the strip at the other edge.
        //
        // The card is the rounded rect and it is supposed to BE the artwork, so
        // it must not be taller than the square. Reporting the square hands the
        // unused height back to the column, where it appears as ordinary space
        // above the title block instead of as a hole inside the card.
        //
        // The cap still applies: `side` was already reduced to `h` when the slot
        // was shorter than the width, so a short screen shrinks the art rather
        // than overflowing the page.
        this.side = side;

        int wSpec = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY);
        int hSpec = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY);
        super.onMeasure(wSpec, hSpec);
    }
}
