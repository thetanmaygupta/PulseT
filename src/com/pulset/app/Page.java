package com.pulset.app;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * One screen inside {@link MainActivity}'s {@code pageSlot}.
 *
 * <p>This is deliberately not a Fragment. A page owns a single {@link View} and
 * a small set of lifecycle calls that {@code MainActivity} drives when the page
 * becomes visible or hidden. Fragments would bring a back stack, a manager, a
 * saved-state protocol and about 400KB of supporting classes; what is actually
 * needed here is "build a view once, tell it when it is showing, tell it when
 * it is not".
 *
 * <h3>Why the host is passed in rather than stored at construction</h3>
 * A page's constructor must not touch a {@link Context}. Anything that needs
 * one — layouts, drawables, prefs — happens in {@link #onCreate(Activity)},
 * which {@code MainActivity} calls after its own {@code super.onCreate()}.
 * That is the same rule the activities follow, and it is what makes a page
 * safe to construct in a field initialiser.
 */
abstract class Page {

    /** The root view. Non-null after {@link #onCreate(Activity)}. */
    View view;

    /** The activity this page belongs to. Non-null after onCreate. */
    Activity host;

    /**
     * True while this page's view is the one the user is looking at.
     *
     * An overlay page covers the tab page beneath it, so exactly one page is
     * ever {@code showing}: pushing an overlay clears the flag on the page
     * below without hiding its view, because the view has to stay on screen —
     * it is the background the overlay fades in over.
     *
     * This separation matters because onResume/onPause are gated on it. If a
     * covered page stayed marked as showing, its resume-side work (the Library
     * filter, the Equalizer ticker) would keep running underneath a screen the
     * user has drilled into.
     */
    boolean showing;

    /** The dock tab this page belongs to; -1 for overlay screens. */
    final int tab;

    /** Last value passed to {@link #applyTopInset}, in px. */
    protected int topInsetPx = 0;

    Page(int tab) {
        this.tab = tab;
    }

    /**
     * Builds the view. Called once, the first time the page is needed.
     *
     * @param host the owning activity, already themed
     */
    abstract void onCreate(Activity host);

    /** Called when the page becomes the visible one. */
    void onShow() {
        showing = true;
        if (view != null) view.setVisibility(View.VISIBLE);
    }

    /** Called when the page stops being visible. */
    /**
     * The host has finished switching away from this page.
     *
     * The view goes INVISIBLE, never GONE (Round V item 2). A GONE view is
     * skipped by measure and layout, so it would have to be measured again the
     * next time it is shown; INVISIBLE keeps it at its final size, which is
     * what makes a tab switch cost nothing but the crossfade.
     */
    void onHide() {
        showing = false;
        if (view != null) view.setVisibility(View.INVISIBLE);
    }

    /** Called from the host's onResume. Pages that poll the service use it. */
    void onResume() { }

    /** Called from the host's onPause. */
    void onPause() { }

    /**
     * True when the back key belongs to this page rather than to the host.
     * A search field with text, for example, wants the first back to clear.
     */
    boolean onBackPressed() {
        return false;
    }

    /**
     * Applies the status-bar inset to whatever this page draws at the top.
     *
     * The host measures the system bar once (there is one window and one inset
     * listener) and pushes the number to every page that has a header. Pages
     * without a header ignore it.
     *
     * @param px status-bar height plus the 8dp page gap
     */
    void applyTopInset(int px) {
        topInsetPx = px;
    }

    /**
     * Tells the page exactly how much empty space sits below its root view.
     *
     * <h3>Why this is pushed rather than measured</h3>
     * {@code pageSlot} is a weighted child of the same vertical column that
     * holds the mini player and the navigation capsule, so the page is already
     * clamped ABOVE both bars — the framework measures it to that height. A
     * drop shadow from the capsule is the only thing that ever reaches a few
     * pixels into the page, and there is no drop shadow.
     *
     * That means a bottom padding on a scrolling list inside a page turns into
     * visible dead space: the list is shortened, the padding is reserved at its
     * end, and the last card stops a full padding-height short of the capsule.
     * The browse screens carried 132dp for exactly this reason and showed a
     * thumb's width of empty canvas under the last row.
     *
     * The page therefore does not guess. {@link MainActivity} knows which bar is
     * on screen — it is the thing that just toggled {@code miniDock} — so it
     * passes {@code 0} and the page keeps a small comfortable tail instead.
     *
     * @param px blank space below the page root, in pixels
     */
    void applyDockClearance(int px) { }

    /**
     * Rebuilds this page's surfaces for a theme or accent change.
     *
     * Called by {@code MainActivity.repaintAll()} instead of recreating the
     * activity. Pages that build their own rows override it; pages whose chrome
     * is static XML are repainted by the host's tree walk and can ignore it.
     */
    void onThemeChanged() { }

    /** Releases anything the page holds across a configuration change. */
    void onDestroy() { }

    // ---------------------------------------------------------------- helpers

    final Context ctx() { return host; }

    final int dp(float v) {
        return Math.round(v * host.getResources().getDisplayMetrics().density);
    }

    final View inflate(int layout) {
        return host.getLayoutInflater().inflate(layout, null, false);
    }

    /** Adds a built view to the slot with full-bleed layout params. */
    static void addTo(ViewGroup parent, View child) {
        parent.addView(child, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }
}
