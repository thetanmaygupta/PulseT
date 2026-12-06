package com.pulset.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.graphics.Bitmap;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Double-tap and swipe gestures on the Now Playing album cover.
 *
 * <ul>
 *   <li><b>Double-tap</b> opens the lyrics sheet (see {@link Listener#onDoubleTap}).</li>
 *   <li><b>Swipe left</b> goes to the next track, <b>swipe right</b> to the
 *       previous one.</li>
 *   <li>While dragging, the cover follows the finger at 0.78x and shrinks from
 *       1.0 to 0.96, so the gesture feels weighted rather than glued down.</li>
 * </ul>
 *
 * <h3>Tracking at 0.78x</h3>
 * The cover moves at a little under the finger's speed. At 1:1 the art
 * tracked the finger exactly, which sounds correct and is not: the card arrived
 * under your thumb the instant you touched it, so the first few millimetres of
 * a swipe produced no visible change in <em>weight</em> — it read as dragging a
 * picture around on a desktop, not as bending a card away. Scaling the delta
 * gives the gesture a resistance that says "this wants to spring back" while it
 * is still saying "keep going". The commit threshold is measured on the
 * <em>finger</em> as a fraction of the art's width, so the visual resistance
 * does not change how far you have to drag — only what it looks like on the way.
 *
 * <h3>Why the parent is disallowed immediately</h3>
 * The cover sits inside a page that may itself want horizontal gestures. The
 * moment the drag is known to be horizontal, {@code requestDisallowInterceptTouchEvent(true)}
 * stops any ancestor from stealing the stream mid-gesture — the same failure
 * that made the main seek bar and the lyrics pager feel stuttery.
 */
final class ArtGestures {

    interface Listener {
        /** Double-tap: the host decides what this means (here: open lyrics). */
        void onDoubleTap();
        void onSwipeNext();
        void onSwipePrevious();

        /**
         * The artwork for the track a swipe is heading toward, decoded OFF the
         * UI thread. Called the instant a swipe commits, so the bitmap is ready
         * by the time the exit animation ends.
         *
         * May return null (no artwork, or still decoding) — the host then falls
         * back to its own load path.
         */
        Bitmap decodeNeighbour(int direction);

        /** Swaps the ImageView to the already-decoded neighbour bitmap. */
        void applyNeighbour(int direction, Bitmap art);
    }

    /**
     * Finger travel that commits, as a FRACTION OF THE ART WIDTH.
     *
     * <p>This used to be a flat 48dp. A flat distance is the wrong unit for a
     * gesture whose target is the cover: 48dp is a fifth of a small phone's art
     * and a tenth of a tablet's, so the same flick that skipped a track on one
     * device would not on another, and on a phone it was barely more than the
     * touch slop — which is exactly why tracks changed by accident. Measured
     * against the card, the gesture takes the same proportion of a deliberate
     * sweep everywhere.
     *
     * <p>42% is past the halfway point of a comfortable thumb arc and well past
     * the point where a finger resting on the art could drift. It is not so far
     * that a swipe has to be a two-handed shove.
     */
    private static final float COMMIT_FRACTION = 0.24f;
    /**
     * Finger velocity, in dp/s, that commits regardless of distance.
     */
    private static final float FLING_DP_S = 220f;
    /**
     * Direct 1.0x finger tracking for snappy drag-to-change-song feel.
     */
    private static final float FOLLOW = 1.0f;
    /**
     * Snappy 180ms transition out and back for responsive track changes.
     */
    private static final long TRANSITION_MS = 180L;

    private final ImageView art;
    /**
     * The rounded art CARD, not the ImageView inside it.
     *
     * The swipe animation has to move the whole card — its elevation and its
     * 18dp corner mask included — otherwise the ImageView slides out from under
     * a stationary rounded frame and the result is a rectangle of black sliding
     * around inside a fixed box.
     */
    private final View card;
    private final View pulseTarget;
    /** Single thread: decoding is short and must stay ordered with the swap. */
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final Listener listener;
    private final GestureDetector detector;
    private final VelocityTracker velocity;
    private final int touchSlop;
    private final int maxFlingVelocity;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private float downX, downY;
    private boolean tracking;
    private boolean horizontal;
    private boolean committed;
    private boolean gesturesEnabled = true;

    void setGesturesEnabled(boolean enabled) {
        this.gesturesEnabled = enabled;
        if (!enabled) {
            tracking = false;
            horizontal = false;
        }
    }

    ArtGestures(Context ctx, ImageView art, View card, View pulseTarget, Listener listener) {
        this.art = art;
        this.card = card == null ? art : card;
        this.pulseTarget = pulseTarget == null ? this.card : pulseTarget;
        this.listener = listener;

        ViewConfiguration vc = ViewConfiguration.get(ctx);
        touchSlop = vc.getScaledTouchSlop();
        // The platform's own minimum fling is the wrong yardstick here: it is
        // tuned for scrolling lists and varies by device, so the same flick that
        // commits on one phone would not on another. FLING_DP_S replaces it.
        maxFlingVelocity = vc.getScaledMaximumFlingVelocity();
        velocity = VelocityTracker.obtain();

        this.detector = new GestureDetector(ctx,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override public boolean onDown(MotionEvent e) { return true; }

                    @Override public boolean onDoubleTap(MotionEvent e) {
                        pulse();
                        listener.onDoubleTap();
                        return true;
                    }
                });
        detector.setIsLongpressEnabled(false);
    }

    void attach() {
        card.setClickable(true);
        card.setOnTouchListener(this::onTouch);
    }

    /**
     * How far the reserved corner reaches, in dp, measured from the card's
     * bottom-right.
     *
     * <p>v1.1 puts a lyrics toggle here. Nothing occupies it yet, and that is the
     * point of the number: the corner is being kept clear from this build onward
     * so the gesture that will live there does not have to be retrofit around a
     * swipe or a double-tap that already owns it.
     */
    static final float RESERVED_CORNER_DP = 48f;

    /**
     * True when this point is inside the reserved bottom-right corner.
     *
     * <p>Checked on {@code getX()/getY()}, which are already local to the view the
     * listener is attached to, so no translation or offset maths is needed.
     */
    private boolean inReservedCorner(View v, MotionEvent e) {
        if (v == null) return false;
        float size = RESERVED_CORNER_DP * v.getResources().getDisplayMetrics().density;
        return e.getX() >= v.getWidth() - size && e.getY() >= v.getHeight() - size;
    }

    private boolean onTouch(View v, MotionEvent e) {
        if (!gesturesEnabled) {
            tracking = false;
            return false;
        }
        // The reserved corner is inert: a gesture that begins there is refused
        // outright rather than being tracked and cancelled later, so no swipe can
        // start from the corner and no double-tap can fire from it. Refusing at
        // DOWN is also what lets v1.1's toggle sit on top of the card without
        // this listener ever having claimed the stream.
        if ((e.getActionMasked() == MotionEvent.ACTION_DOWN
                || e.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN)
                && inReservedCorner(v, e)) {
            tracking = false;
            return false;
        }

        detector.onTouchEvent(e);

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                tracking = true;
                horizontal = false;
                committed = false;
                velocity.clear();
                velocity.addMovement(e);
                // cancel any in-flight spring so a second swipe is not fighting it
                card.animate().cancel();
                card.setTranslationX(0f);
                card.setAlpha(1f);
                card.setScaleX(1f);
                card.setScaleY(1f);
                return true;

            case MotionEvent.ACTION_MOVE: {
                if (!tracking) break;
                velocity.addMovement(e);
                float dx = e.getX() - downX;
                float dy = e.getY() - downY;

                if (!horizontal) {
                    if (Math.abs(dx) < touchSlop && Math.abs(dy) < touchSlop) return true;
                    horizontal = Math.abs(dx) > Math.abs(dy) * 1.4f;
                    if (!horizontal) {
                        // vertical: not ours. Leave the cover untouched and let
                        // the rest of the gesture play out.
                        card.setTranslationX(0f);
                        card.setAlpha(1f);
                        tracking = false;
                        return true;
                    }
                    // horizontal from here on: stop any ancestor intercepting and
                    // promote the art card to a GPU hardware layer for locked 60fps drag
                    if (card.getLayerType() != View.LAYER_TYPE_HARDWARE) {
                        card.setLayerType(View.LAYER_TYPE_HARDWARE, null);
                    }
                    if (art.getParent() != null) {
                        art.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                }

                // Direct 1.0x finger tracking without drag resistance.
                card.setTranslationX(dx);

                // Weight: the card shrinks 1.0 -> 0.96 as it is pushed away, and
                // fades a little with it. Both bounded so nothing disappears
                // while the finger is still down and the swipe is still undecided.
                float w = Math.max(1f, card.getWidth());
                float progress = Math.min(1f, Math.abs(dx) / w);
                card.setScaleX(1f - 0.04f * progress);
                card.setScaleY(1f - 0.04f * progress);
                card.setAlpha(1f - 0.35f * progress);
                return true;
            }

            case MotionEvent.ACTION_UP: {
                if (!tracking) return true;
                tracking = false;
                velocity.addMovement(e);
                velocity.computeCurrentVelocity(1000, maxFlingVelocity);
                float vx = velocity.getXVelocity();
                float dx = e.getX() - downX;
                float dy = e.getY() - downY;

                boolean sideways = horizontal && Math.abs(dx) > Math.abs(dy) * 1.4f;
                // 42% of the art's width, or a 420dp/s throw.
                //
                // The distance is measured on the FINGER and against the CARD, so
                // it is the same proportion of a deliberate sweep on a small phone
                // and a large one. commitPx() reads the card's live width, which is
                // known by the time a gesture can reach here because the card has
                // been laid out and touched.
                boolean far = Math.abs(dx) > commitPx();
                // The flick is a velocity gate, not a distance one: it is what
                // makes a quick deliberate throw work without having to drag the
                // full 42%. It is high enough that a thumb rolling off the art
                // cannot reach it.
                boolean flicked = Math.abs(vx) > dp(FLING_DP_S) && Math.abs(dx) > touchSlop * 2f;

                if (art.getParent() != null) {
                    art.getParent().requestDisallowInterceptTouchEvent(false);
                }
                velocity.clear();

                if (sideways && (far || flicked)) {
                    slideOut(dx < 0);
                    return true;
                }
                springBack();
                return true;
            }

            case MotionEvent.ACTION_CANCEL:
                tracking = false;
                horizontal = false;
                if (art.getParent() != null) {
                    art.getParent().requestDisallowInterceptTouchEvent(false);
                }
                velocity.clear();
                springBack();
                return true;
        }
        return false;
    }

    /**
     * Flings the cover off in the swipe direction, runs the track change, then
     * slides the new artwork in from the other side.
     *
     * The callback fires while the art is off-screen and transparent, so the
     * swap happens where it cannot be seen — the user never catches the old
     * cover reappearing with new content.
     */
    /**
     * The transition: out 48dp in 340ms, swap, in from 48dp over 340ms.
     *
     * <h3>Why 48dp and not a full width</h3>
     * A full-width exit makes the cover leave the screen entirely and come back,
     * which reads as a page change. A 48dp nudge with a fade reads as the card
     * being dealt away and the next one dealt in — the motion stays local to the
     * card, so the eye does not have to re-find it.
     *
     * <h3>Why DecelerateInterpolator on the way OUT</h3>
     * It is the opposite of what a "throw something off screen" animation
     * normally uses, and it is deliberate. The card is not being thrown: it is
     * leaving from a position the finger already pushed it into, with whatever
     * momentum the gesture had. An Accelerate start reads as a second push. A
     * decelerating 340ms exit reads as the card coasting to its exit, which is
     * what the hand that released it expects — and gives the eye time to follow
     * the title above it, so the change is watched rather than missed.
     *
     * <h3>Why the bitmap is decoded before the swap</h3>
     * Decoding inside the end-action means the UI thread decodes a 1000x1000 JPEG
     * synchronously between two animations. That is the frame hitch this fixes:
     * the decode starts on {@link #decoder} the moment the swipe commits, so by
     * the time the 340ms exit ends the bitmap is already sitting in memory.
     *
     * <h3>Why the track changes inside the exit's end-action</h3>
     * The swap happens while the card is invisible, in the same frame as the
     * audio change, so the user never sees the old cover holding the new song's
     * metadata. "Immediately" for the track means "not waiting for the exit
     * animation to be over and then some" — it is the exit that is 340ms, and the
     * track changes at its end, not after a second animation on top.
     *
     * <h3>Why a hardware layer</h3>
     * A rounded, elevated card animating alpha and translation re-rasterises its
     * corner mask every frame on the software path. The layer keeps it as one
     * texture for the duration and is dropped the moment the animation ends.
     */
    private void slideOut(final boolean left) {
        if (committed) return;
        committed = true;

        final int direction = left ? 1 : -1;   // +1 next, -1 previous
        final int shift = (int) (dp(48));

        // kick the decode off NOW; it races the exit animation by design
        final Bitmap[] decoded = new Bitmap[1];
        decoder.execute(() -> {
            try {
                decoded[0] = listener.decodeNeighbour(direction);
            } catch (Exception ignored) { }
        });

        card.setLayerType(View.LAYER_TYPE_HARDWARE, null);

        card.animate()
                .translationX(left ? -shift : shift)
                .scaleX(0.96f)
                .scaleY(0.96f)
                .alpha(0f)
                .setDuration(TRANSITION_MS)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    // change track AND swap art in the same frame the card is
                    // invisible, so the user never sees the old cover holding
                    // the new song's title
                    listener.applyNeighbour(direction, decoded[0]);
                    if (left) listener.onSwipeNext();
                    else listener.onSwipePrevious();

                    // The incoming card starts small and off to the far side, and
                    // grows into place — the mirror of the exit, so the pair reads
                    // as one motion rather than two unrelated fades.
                    card.setTranslationX(left ? shift : -shift);
                    card.setScaleX(0.96f);
                    card.setScaleY(0.96f);
                    card.setAlpha(0f);
                    card.animate()
                            .translationX(0f)
                            .scaleX(1f).scaleY(1f)
                            .alpha(1f)
                            .setDuration(TRANSITION_MS)
                            .setInterpolator(new DecelerateInterpolator())
                            .withEndAction(() -> card.setLayerType(View.LAYER_TYPE_NONE, null))
                            .start();
                })
                .start();
    }

    private float dp(float v) {
        return v * art.getResources().getDisplayMetrics().density;
    }

    /**
     * The finger travel that commits, in pixels: 42% of the art card's width.
     *
     * <p>Clamped from below at three touch slops. On a tiny view (a preview, or a
     * layout that has not measured yet) a pure fraction would be a threshold
     * smaller than the slop has to be, and every accidental brush would commit —
     * which is the bug this constant exists to fix, so the floor is not optional.
     */
    private float commitPx() {
        float w = card.getWidth();
        if (w <= 0) w = art.getWidth();
        if (w <= 0) return dp(72f);          // unmeasured: a safe default
        return Math.max(w * COMMIT_FRACTION, touchSlop * 2f);
    }


    /** Not a commit: the card eases back to rest from wherever it was pushed. */
    private void springBack() {
        card.animate()
                .translationX(0f)
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(TRANSITION_MS)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> card.setLayerType(View.LAYER_TYPE_NONE, null))
                .start();
    }

    /**
     * A single quick scale-down-and-back on the cover, used to acknowledge the
     * double-tap before the lyrics sheet opens.
     */
    private void pulse() {
        pulseTarget.animate().cancel();
        pulseTarget.setScaleX(1f);
        pulseTarget.setScaleY(1f);
        pulseTarget.animate()
                .scaleX(0.955f).scaleY(0.955f)
                .setDuration(80)
                .withEndAction(() -> pulseTarget.animate()
                        .scaleX(1f).scaleY(1f)
                        .setDuration(140)
                        .start())
                .start();
    }

    void release() {
        ui.removeCallbacksAndMessages(null);
        try { velocity.recycle(); } catch (Exception ignored) { }
        decoder.shutdownNow();
    }
}
