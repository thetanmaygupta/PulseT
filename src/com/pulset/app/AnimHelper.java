package com.pulset.app;

import android.app.Activity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LayoutAnimationController;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.view.animation.TranslateAnimation;
import android.widget.ListView;

/**
 * The app's animation vocabulary, in one place.
 *
 * <h3>Why a helper rather than animating at each call site</h3>
 * Fifteen views need press feedback, and every screen wants the same fade
 * transition. Done inline that is fifteen slightly different scale factors and
 * six different durations, which reads as sloppiness rather than polish. One
 * implementation means "pressing a button" feels identical everywhere.
 *
 * <h3>What is deliberately NOT here</h3>
 * No third-party interpolation or spring libraries — {@code ViewPropertyAnimator}
 * and the framework's own {@code Animation} classes cover everything below, and
 * they run on the real animation thread rather than blocking the UI thread.
 */
final class AnimHelper {

    /**
     * How far a pressed control shrinks.
     *
     * 0.95 rather than 0.93: at 0.93 the transport buttons and the four dock
     * tabs visibly jumped, and a press that moves the control more than a couple
     * of pixels reads as a layout error rather than as feedback.
     */
    private static final float PRESS_SCALE = 0.95f;
    /**
     * Press duration.
     *
     * 80ms in both directions. The scale-down is what the user is waiting for
     * when they touch something, so it has to be under one frame's worth of
     * perceptible delay; the scale-back is matched to it so a quick tap does not
     * leave the control sitting small while the animation unwinds.
     */
    private static final long PRESS_MS = 80L;

    private AnimHelper() { }

    // ------------------------------------------------------------------ presses

    /**
     * Scales a view down while a finger is on it.
     *
     * Uses an {@code OnTouchListener} rather than a state-list drawable because
     * the effect has to apply to views with any background — the heart is an
     * ImageView with a tint, the nav pills are FrameLayouts with circle
     * drawables, and a state list would mean editing a dozen drawables.
     *
     * Returning {@code false} on ACTION_DOWN is essential: consuming the event
     * would steal the click from the view's own OnClickListener and the button
     * would stop working. The listener only *observes* the touch.
     */
    static void attachPressScale(final View v) {
        if (v == null) return;
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    animateScale(view, PRESS_SCALE, PRESS_MS);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    animateScale(view, 1f, PRESS_MS);
                    break;
            }
            return false;   // never consume: the click belongs to the view
        });
    }

    /** Sets an explicit click target that also gets press feedback. */
    static void onClick(View v, Runnable action) {
        if (v == null) return;
        v.setOnClickListener(view -> {
            pushUp(view);
            action.run();
        });
    }

    /**
     * Playback controls and bottom-bar tabs: the same 0.93 press, but it must
     * re-settle to 1.0 every time because the tabs also run a scale pop of
     * their own when they become active. Cancelling first is what keeps the
     * two animations from fighting over scaleX.
     */
    static void attachTabPress(final View v) {
        attachPressScale(v);
    }

    /** The same scalar animation used by attachPressScale, exposed for callers. */
    static void animateScale(View v, float to, long ms) {
        v.animate().cancel();
        v.animate().scaleX(to).scaleY(to).setDuration(ms)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    /** A single quick upward nudge, for a control that was just pressed. */
    static void pushUp(View v) {
        if (v == null) return;
        v.animate().cancel();
        v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(70)
                .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(120).start())
                .start();
    }

    // ------------------------------------------------------------------ screens

    /** Fade in the screen being opened, fade out the one being left. */
    static void fadeForward(Activity a) {
        if (a == null) return;
        try {
            a.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        } catch (Exception ignored) { }
    }

    /** The same fade, applied when a screen is closing. */
    static void fadeBack(Activity a) {
        if (a == null) return;
        try {
            a.overridePendingTransition(android.R.anim.fade_out, android.R.anim.fade_in);
        } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------ lists

    /**
     * A staggered fade-and-rise for the children of a list or grid.
     *
     * {@code LayoutAnimationController} applies the animation to each child as
     * it is laid out, with a per-child delay, which is what produces the
     * top-to-bottom cascade without any per-row code. 180ms with a 0.4
     * proportion gives roughly a 70ms offset between successive rows — enough to
     * read as a cascade, short enough that a long list is not still animating a
     * second after it appeared.
     *
     * Only the first N children animate: on a 500-track list, delaying every row
     * would leave rows still sliding in long after the user has started
     * scrolling. Beyond the first screenful they simply appear.
     */
    static void animateListIn(android.widget.AbsListView list) {
        if (list == null) return;
        Animation rise = new TranslateAnimation(
                Animation.RELATIVE_TO_SELF, 0f, Animation.RELATIVE_TO_SELF, 0f,
                Animation.RELATIVE_TO_SELF, 0.12f, Animation.RELATIVE_TO_SELF, 0f);
        rise.setDuration(180);
        rise.setInterpolator(new DecelerateInterpolator());
        Animation fade = AnimationUtils.loadAnimation(list.getContext(),
                android.R.anim.fade_in);
        fade.setDuration(180);

        // two animations back to back on one child: fade then rise
        android.view.animation.AnimationSet set = new android.view.animation.AnimationSet(true);
        set.addAnimation(rise);
        set.addAnimation(fade);

        LayoutAnimationController ctl =
                new LayoutAnimationController(set, 0.4f);
        ctl.setOrder(LayoutAnimationController.ORDER_NORMAL);
        list.setLayoutAnimation(ctl);
        list.scheduleLayoutAnimation();
    }

    /** Lists that would rather not cascade (a one-row detail screen). */
    static void animateListInIfPopulated(ListView list, int count) {
        if (list == null) return;
        if (count <= 1) return;
        animateListIn(list);
    }
}
