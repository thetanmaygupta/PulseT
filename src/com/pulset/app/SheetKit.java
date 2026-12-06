package com.pulset.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * The one implementation of a PulseT modal bottom sheet.
 *
 * <h3>Why this exists</h3>
 * Every sheet in the app was assembled separately: {@code showSheet()} wrapped
 * its whole panel in a ScrollView, {@code showTrackSheet()} hand-built a panel
 * with its own height, Settings had {@code presentSheet()}, and each presenter
 * re-derived the bottom inset with slightly different arithmetic. The result was
 * sheets that did not agree with each other about where they ended, which ones
 * had a drag handle, or whether they could be dismissed with a gesture.
 *
 * This class owns all of it:
 *
 * <ul>
 *   <li><b>Flush to the bottom edge.</b> The dialog window is full-bleed and the
 *       panel carries {@code navInset + 16dp} as bottom PADDING, so the rounded
 *       #16161B surface reaches the screen edge and only the content stops above
 *       the gesture bar.</li>
 *   <li><b>One drag handle.</b> 36×4dp, #484852, 2dp radius, at the top of
 *       every sheet.</li>
 *   <li><b>One row rhythm.</b> {@link #ROW_H} for every option row, labels
 *       starting at {@link #LABEL_X}, so four different sheets put their text in
 *       the same column.</li>
 *   <li><b>Swipe down to dismiss.</b> See {@link #attachDragToDismiss}.</li>
 * </ul>
 */
final class SheetKit {

    // ------------------------------------------------------------------ geometry

    /** Height of every option row in every sheet. */
    static final int ROW_H = 52;
    /** The icon column. Wide enough for the widest glyph, identical everywhere. */
    static final int ICON_BOX = 22;
    /** The glyph inside that column. Uniform, so four drawables share a weight. */
    static final int ICON_GLYPH = 15;
    /** Gap between the icon column and the label. */
    static final int ICON_GAP = 14;
    /** Row padding, left and right. */
    static final int ROW_PAD = 14;
    /** Where the label column starts: 14 + 22 + 14 = 50dp. */
    static final int LABEL_X = ROW_PAD + ICON_BOX + ICON_GAP;

    /** Handle pill. */
    private static final int HANDLE_W = 36;
    private static final int HANDLE_H = 4;
    private static final int HANDLE_R = 2;
    /**
     * The pill's colour, opaque.
     *
     * <p>It used to be 0x33FFFFFF — white at 20% — which composites over the
     * panel's #16161B to roughly #454549. That is nearly the right value and not
     * the right value: the same sheet over a lighter wash came out lighter, so
     * the pill was slightly different on every surface it sat on. #484852 is the
     * colour it was always meant to be, stated once, and it no longer depends on
     * what is underneath it.
     */
    private static final int HANDLE_COLOR = 0xFF484852;
    /**
     * Pill colour while a finger is on the handle.
     *
     * <p>2× the resting alpha. The resting pill is deliberately faint — it is a
     * hint, not a control — so the press state has to be a real jump to read as
     * "you have hold of this", not a 5% shimmer that nobody notices on a phone
     * in daylight.
     */
    private static final int HANDLE_COLOR_ACTIVE = 0x66FFFFFF;

    /**
     * Touch target around the pill, in dp.
     *
     * <p>Full width × 48dp tall, centred on the 36×4dp pill. The width matters
     * more than the height — a 4dp-tall pill is a two-pixel target on a 3×
     * screen — but 48dp is the minimum that lands reliably under a thumb without
     * the user having to aim.
     */
    private static final int HANDLE_TOUCH_H = 48;

    /** Drag distance that commits a dismissal. */
    private static final int DISMISS_SLOP = 72;
    /** Downward velocity, in px/s, that commits a dismissal regardless of travel. */
    private static final int FLING_VELOCITY = 600;
    /** Out and back durations, in ms. Out is a touch slower than back. */
    private static final int DISMISS_MS = 180;
    private static final int RETURN_MS = 160;

    private SheetKit() { }

    // ------------------------------------------------------------------- panels

    /**
     * A sheet panel: vertical layout, #16161B, 24dp top corners, 1dp rim.
     *
     * The bottom corners are square because the panel meets the bottom edge of
     * the screen — a radius down there would show two notches of page.
     */
    static LinearLayout panel(Activity a) {
        SheetPanel col = new SheetPanel(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackground(surface(a));
        col.setPadding(0, 0, 0, 0);
        return col;
    }

    /**
     * The sheet container, with a drag hook in {@code onInterceptTouchEvent}.
     *
     * <h3>Why interception and not an OnTouchListener</h3>
     * {@code ViewGroup.dispatchTouchEvent()} only delivers MOVE to
     * {@code onTouchEvent()} — and therefore to a listener — if the DOWN
     * consumed the stream. A bare LinearLayout does not, so a listener attached
     * to one receives exactly one DOWN and then nothing: no drag, no dismiss,
     * no error. Interception sidesteps the whole question, because it runs
     * before the child dispatch and its true/false is honoured for the stream.
     *
     * <p>It also composes with the children instead of fighting them: returning
     * false lets a scrolled list keep the gesture, which is exactly the rule the
     * {@code atTop()} gate encodes.
     */
    static final class SheetPanel extends LinearLayout {
        private DragGesture drag;

        SheetPanel(Activity a) { super(a); }

        void setDrag(DragGesture g) { drag = g; }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (drag == null) return super.onInterceptTouchEvent(e);
            return drag.onTouch(this, e);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            // Needed so the stream continues to arrive once intercepted.
            if (drag != null) drag.onTouch(this, e);
            return true;
        }
    }

    /**
     * The sheet surface on its own: #16161B, 24dp TOP corners, 1dp rim.
     *
     * Separate from {@link #panel} because Settings builds its own container and
     * only wants the drawable — one definition of the surface, two callers.
     */
    static GradientDrawable surface(Activity a) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadii(new float[]{
                dp(a, 24), dp(a, 24),
                dp(a, 24), dp(a, 24),
                0, 0, 0, 0});
        bg.setColor(ThemeManager.sheet(a));
        bg.setStroke(Math.max(1, dp(a, 1)), ThemeManager.stroke(a));
        return bg;
    }

    /**
     * The header block: handle, then whatever title and caption the caller adds.
     *
     * Returned separately from the panel because the presenter decides whether
     * it goes inside a ScrollView (a short sheet) or stays pinned above one (a
     * sheet whose list can overflow).
     */
    static SheetPanel header(Activity a) {
        return header(a, 16);
    }

    /**
     * The header block with an explicit side inset.
     *
     * <p>Needed because the pill is centred from the header's own width. A panel
     * that already pads its sides — Settings pads 18dp so its rows line up — must
     * ask for 0 here, or the handle block inherits the panel padding AND adds
     * its own, and the pill ends up centred inside a narrower box than the sheet.
     * The pill is centred either way on a symmetric inset, so this only matters
     * for the touch target's extent, not the pill's position.
     *
     * @param sideInset dp of horizontal padding for this block
     */
    static SheetPanel header(Activity a, int sideInset) {
        // A SheetPanel, not a bare LinearLayout: the header is a drag target, and
        // a plain container cannot be intercepted — its OnTouchListener would
        // receive one DOWN and then nothing, the same dead end the panel was in.
        SheetPanel head = new SheetPanel(a);
        head.setOrientation(LinearLayout.VERTICAL);
        // Top padding only. The handle's own touch target carries the vertical
        // breathing room now, so a second helping of padding here would detach
        // the pill from the rounded top edge.
        head.setPadding(dp(a, sideInset), 0, dp(a, sideInset), 0);
        HandleBar bar = new HandleBar(a);
        head.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(a, HANDLE_TOUCH_H)));
        return head;
    }

    /**
     * The 36×4dp grab bar, painted by the view itself.
     *
     * <h3>Why a custom ViewGroup and not a 36×4dp View with padding</h3>
     * The pill has to be small (36×4dp reads as a handle; anything bigger reads
     * as a button) while the thing you can actually hit has to be large — at
     * 4dp tall the pill is a two-pixel target on a 3× screen and nobody lands on
     * it. Padding on a 36dp-wide View widens only that View; the handle needs the
     * full sheet width, because that is where the eye reads a drag surface. So
     * this is a full-width, 44dp-tall ViewGroup that draws a 36×4dp pill in its
     * own centre and reports its own press state back to the caller.
     *
     * <p>Painting in {@code dispatchDraw()} rather than swapping a background
     * drawable matters for the brighten: a background swap re-allocates a
     * GradientDrawable on every touch-down, and at the start of a drag that
     * allocation lands in the same frame as the first translation. Setting one
     * int and invalidating is a single paint property change.
     */
    static final class HandleBar extends ViewGroup {

        private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int pillW;
        private final int pillH;
        private final int pillR;
        private boolean pressed;

        HandleBar(Activity a) {
            super(a);
            pillW = dp(a, HANDLE_W);
            pillH = dp(a, HANDLE_H);
            pillR = dp(a, HANDLE_R);
            pillPaint.setColor(HANDLE_COLOR);
        }

        /** Paints the pill at the current press state. Reported by the gesture. */
        void setHandlePressed(boolean p) {
            if (pressed == p) return;
            pressed = p;
            pillPaint.setColor(p ? HANDLE_COLOR_ACTIVE : HANDLE_COLOR);
            invalidate();
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            // No children. A drag bar's width is whatever the sheet gives it.
            setMeasuredDimension(
                    MeasureSpec.getSize(wSpec),
                    MeasureSpec.getSize(hSpec));
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            // no children to place
        }

        @Override protected void dispatchDraw(Canvas c) {
            final float cx = getWidth() / 2f;
            final float cy = getHeight() / 2f;
            c.drawRoundRect(cx - pillW / 2f, cy - pillH / 2f,
                    cx + pillW / 2f, cy + pillH / 2f, pillR, pillR, pillPaint);
        }
    }

    // ------------------------------------------------------------------ present

    /**
     * Shows a sheet.
     *
     * @param panel   the panel from {@link #panel(Activity)}
     * @param header  the header from {@link #header(Activity)}, or null to omit it
     * @param rows    the scrollable body, or null when the panel already IS the body
     * @param maxPct  fraction of screen height the window may occupy
     * @param onClose run when the sheet is dismissed, from any gesture or programmatically
     * @return the dialog, already showing
     */
    static AlertDialog show(final Activity a, LinearLayout panel, View header,
                            LinearLayout rows, float maxPct, final Runnable onClose) {
        if (header != null) {
            // INSERTED at the top, never added. Two callers hand this presenter a
            // panel they have already filled — the ••• sheet's builder and
            // showSheet() for every other panel — and addView() would put the
            // drag handle at the BOTTOM of the sheet, under the title and the
            // rows. The handle is the one element that must be first in every
            // sheet, so it goes in at index 0 unless it is somehow already there.
            if (header.getParent() != panel) {
                panel.addView(header, 0, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        }

        if (rows != null) {
            // weight=1: the list takes whatever the pinned header leaves, so a
            // long list scrolls INSIDE the sheet instead of pushing the header
            // up and under the rounded top edge.
            panel.addView(containBody(a, rows), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }

        // A full-bleed host. This is the view handed to setView(), and it MUST
        // be MATCH_PARENT tall — see forceFullHeight() below for why.
        final FrameLayout flushHost = new FrameLayout(a);
        flushHost.setClipToPadding(false);
        final FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        panelLp.gravity = Gravity.BOTTOM;
        flushHost.addView(panel, panelLp);

        AlertDialog.Builder b = new AlertDialog.Builder(a);
        b.setView(flushHost);
        final AlertDialog dialog = b.create();
        dialog.show();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dialog.getWindow().setFlags(
                    android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            dialog.getWindow().setGravity(Gravity.BOTTOM);
            android.util.DisplayMetrics dm = a.getResources().getDisplayMetrics();
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    (int) (dm.heightPixels * maxPct));
            dialog.getWindow().getDecorView().setPadding(0, 0, 0, 0);
        }

        // THE ACTUAL FIX.
        //
        // Everything above this line — BOTTOM gravity on the window, an 88%
        // height, a bottom-gravity child — was already in place two rounds ago
        // and the sheets still floated. The reason is AlertDialog's own view
        // tree, which is fixed and which we do not control:
        //
        //   alert_dialog_material.xml:
        //     parentPanel   layout_height="wrap_content"   <- LinearLayout
        //     customPanel   layout_height="wrap_content"
        //     custom        layout_height="wrap_content"   <- FrameLayout
        //
        //   AlertController.setupCustomContent():
        //     custom.addView(customView, new LayoutParams(MATCH_PARENT, MATCH_PARENT));
        //
        // So our host goes into `custom`, and EVERY ancestor above it is
        // wrap_content. A wrap_content chain measures to its content and stops:
        // no ancestor ever has a millimetre of slack, so the MATCH_PARENT we set
        // on `custom` collapses, and a BOTTOM gravity anywhere inside it has
        // nothing to push against. The panel therefore sat wherever the
        // wrap_content stack happened to place it — floating, on every sheet,
        // which is exactly what the screenshots show.
        //
        // The fix is to give that chain a height: walk from our view up to the
        // decor and pin every wrap_content ancestor to MATCH_PARENT. Then the
        // BOTTOM gravity on the panel finally has a full-height parent and the
        // sheet lands on the physical bottom edge.
        forceFullHeight(flushHost);

        // Clearance INSIDE the sheet: system gesture inset + 16dp, applied after
        // show() because the inset only exists once the window is attached.
        // It goes on the panel itself — the #16161B surface — so the surface
        // still reaches the bottom edge while the content stops above the
        // gesture handle. Settings' panel carries horizontal padding of its own,
        // so the existing sides are preserved rather than zeroed.
        final int nav = navInset(dialog);
        panel.setPadding(panel.getPaddingLeft(), panel.getPaddingTop(),
                panel.getPaddingRight(), nav + dp(a, 16));

        attachDragToDismiss(a, dialog, panel, onClose);
        dialog.setOnDismissListener(d -> { if (onClose != null) onClose.run(); });
        return dialog;
    }

    /**
     * Puts a body into the sheet so that it can scroll.
     *
     * <h3>A ScrollView does not always belong here</h3>
     * Most bodies are a plain stack of rows: give them a ScrollView and they
     * scroll inside the sheet. Two sheets are different — Playing Next and Add
     * songs show a LIST (a {@code ListView} with recycling), and wrapping it in a
     * ScrollView is two nested scrollers agreeing to break each other: the
     * ListView never gets a bounded height, so it measures every row and stops
     * recycling exactly when the queue is long enough to need it.
     *
     * <p>Detected structurally rather than by a flag, so a caller cannot forget:
     * a body that already contains an {@code AbsListView} keeps its own scrolling
     * and is added with a weight instead.
     */
    static View containBody(Activity a, LinearLayout rows) {
        if (rows == null) return null;
        if (hasOwnScroller(rows)) {
            // A ListView measures itself against the space it is given; the
            // weighted parent gives it exactly that, and it scrolls.
            return rows;
        }
        ScrollView sc = new ScrollView(a);
        sc.setClipToPadding(false);
        sc.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sc.setFillViewport(true);
        sc.addView(rows, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return sc;
    }

    /** True when this subtree scrolls by itself — currently, holds a ListView. */
    static boolean hasOwnScroller(View v) {
        if (v instanceof android.widget.AbsListView) return true;
        if (!(v instanceof ViewGroup)) return false;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) {
            if (hasOwnScroller(g.getChildAt(i))) return true;
        }
        return false;
    }

    /**
     * Pins every ancestor of {@code v} up to (not including) the decor to
     * MATCH_PARENT height.
     *
     * <p>Necessary because {@code AlertDialog} installs the caller's view into a
     * chain of {@code wrap_content} parents (`parentPanel` → `customPanel` →
     * `custom`). Until one of those has a height, nothing below it can be
     * bottom-anchored: a {@code FrameLayout} child with {@code gravity=BOTTOM}
     * inside a wrap_content parent is positioned at the top, because there is no
     * spare height for the gravity to act on.
     *
     * <p>Walking the actual parent chain rather than looking the panels up by id
     * keeps this working across OEM skinning — the ids are
     * {@code com.android.internal.R.id}, which is not public API, but the
     * structure ("our view has parents up to the decor") always is.
     */
    private static void forceFullHeight(View v) {
        if (v == null) return;
        ViewParent p = v.getParent();
        int guard = 0;
        while (p instanceof ViewGroup && guard++ < 16) {
            ViewGroup vg = (ViewGroup) p;
            // Stop at the decor: its own LayoutParams belong to WindowManager.
            if (vg.getId() == android.R.id.content || !(p.getParent() instanceof ViewGroup)) break;
            ViewGroup.LayoutParams lp = vg.getLayoutParams();
            if (lp != null && lp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                vg.setLayoutParams(lp);
            }
            p = vg.getParent();
        }
    }

    /** The system navigation-bar inset for a dialog window, or 0. */
    static int navInset(AlertDialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return 0;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 20) {
                android.view.WindowInsets wi =
                        dialog.getWindow().getDecorView().getRootWindowInsets();
                if (wi != null) return Math.max(0, wi.getSystemWindowInsetBottom());
            }
        } catch (Exception ignored) { }
        return 0;
    }

    // ------------------------------------------------------- swipe to dismiss

    /**
     * Drag the sheet down to close it.
     *
     * <h3>How the gesture is arbitrated</h3>
     * The panel is inside a dialog, so there is no scrolling parent to fight for
     * the gesture vertically — but the body of a list sheet IS a ScrollView, and
     * dragging on a list must scroll it rather than move the sheet. The rule
     * here is the one every bottom sheet uses:
     *
     * <ul>
     *   <li>Only a downward drag moves the sheet. Upward is left entirely to the
     *       child, so a list still scrolls under the finger.</li>
     *   <li>Once the sheet has been moved at all, the parent is told to stop
     *       intercepting until the finger lifts — without that the ScrollView
     *       takes the gesture back mid-drag and the sheet snaps.</li>
     *   <li>A drag that started while the list was scrolled away from its top is
     *       not a sheet drag at all. That is what keeps "scroll the list up"
     *       from closing the sheet halfway through.</li>
     * </ul>
     *
     * <h3>Why translationY and not a layout parameter</h3>
     * Moving a view by translation does not re-measure or re-layout anything, so
     * the finger gets a new frame for every move event. Margin or height changes
     * would each force a layout pass and visibly lag behind the finger.
     */
    static void attachDragToDismiss(final Activity a, final AlertDialog dialog,
                                    final View panel, final Runnable onClose) {
        if (panel == null || dialog == null) return;

        final ViewConfiguration cfg = ViewConfiguration.get(a);
        final int touchSlop = cfg.getScaledTouchSlop();
        final int dismissPx = dp(a, DISMISS_SLOP);

        // The handle bar is the drag target. It is the one part of the sheet
        // that is unambiguously chrome, so a touch that lands on it can never be
        // confused with a touch meant for a row or a list — which is what makes
        // a 1:1 translation safe here and not on the whole panel.
        final HandleBar bar = findHandleBar(panel);

        // TWO instances, not one shared listener. A listener carries the whole
        // gesture in its fields (downY, dragging, tracker); installing one
        // object on two views means a touch that lands on the handle and a
        // touch that lands on the panel write to the same state, and the second
        // one's DOWN silently re-bases the first one's origin mid-drag.
        if (bar != null) {
            DragGesture onBar = new DragGesture(a, dialog, panel, bar,
                    dismissPx, touchSlop, onClose);
            onBar.bindBackdrop();
            bar.setOnTouchListener(onBar);
            bar.setClickable(true);
        }
        // The header counts as part of the handle. A finger that lands on the
        // title is reaching for the same thing a finger on the pill is — the
        // whole block is chrome, nothing in it scrolls or taps — and a sheet
        // where only the 4dp pill is draggable feels broken.
        //
        // The kit's header() returns a SheetPanel, so this takes the interception
        // route for free. A header built by a caller is still a plain container
        // and cannot be intercepted from without, so the bar's own listener is
        // the guarantee and this is the bonus.
        if (bar != null && bar.getParent() instanceof View
                && bar.getParent() != panel) {
            DragGesture onHeader = new DragGesture(a, dialog, panel, bar,
                    dismissPx, touchSlop, onClose);
            onHeader.bindBackdrop();
            View head = (View) bar.getParent();
            if (head instanceof SheetPanel) {
                ((SheetPanel) head).setDrag(onHeader);
            } else {
                // A header built by a caller, not by header(). Best effort: a
                // bare container cannot be intercepted, so this only works when
                // whatever it contains forwards its stream. The bar's listener
                // above is the guarantee.
                head.setOnTouchListener(onHeader);
            }
        }

        // ...and the panel itself, through interception rather than a listener.
        //
        // A plain OnTouchListener on a ViewGroup is nearly always dead code: the
        // default onTouchEvent() returns false, the listener return value is then
        // ignored for the whole stream, and the container is never re-dispatched
        // MOVE events — so the sheet silently does not drag. (It happened to
        // half-work before only because every sheet's body is a list, and the
        // list's own MOVE handling forwarded events up.) Intercepting means the
        // panel sees DOWN→MOVE→UP reliably and does not have to fight a child.
        DragGesture onPanel = new DragGesture(a, dialog, panel, null,
                dismissPx, touchSlop, onClose);
        onPanel.bindBackdrop();
        if (panel instanceof SheetPanel) ((SheetPanel) panel).setDrag(onPanel);
    }

    /** Finds the handle bar inside a header, wherever the caller nested it. */
    private static HandleBar findHandleBar(View root) {
        if (root instanceof HandleBar) return (HandleBar) root;
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup g = (ViewGroup) root;
        for (int i = 0; i < g.getChildCount(); i++) {
            HandleBar found = findHandleBar(g.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    /**
     * One gesture, shared by the handle bar and the panel fallback.
     *
     * <p>Split out of {@code attachDragToDismiss} because the listener is now
     * installed on two views and each needs its own down/move/up bookkeeping —
     * a single shared mutable state would let a touch on the handle and a
     * simultaneous touch on the panel corrupt each other's {@code downY}.
     */
    static final class DragGesture implements View.OnTouchListener {

        private final Activity a;
        private final AlertDialog dialog;
        private final View panel;
        private final HandleBar bar;
        private final int dismissPx;
        private final int touchSlop;
        private final Runnable onClose;

        private float downY, downX;
        private boolean dragging;
        private boolean eligible;
        private VelocityTracker tracker;

        /** Window dim, mirrored so the fade does not have to re-read it per move. */
        private float backdropBase = 0.32f;

        DragGesture(Activity a, AlertDialog dialog, View panel, HandleBar bar,
                    int dismissPx, int touchSlop, Runnable onClose) {
            this.a = a;
            this.dialog = dialog;
            this.panel = panel;
            this.bar = bar;
            this.dismissPx = dismissPx;
            this.touchSlop = touchSlop;
            this.onClose = onClose;
        }

        /**
         * Reads the dialog's own dim amount and keeps it.
         *
         * <p>Hard-coding 0.32f would be wrong the moment a sheet asks for a
         * different window dim: the fade would start from the wrong alpha and
         * the first MOVE would visibly jump the backdrop. Whatever the window
         * already has is the value the fade must return to.
         */
        void bindBackdrop() {
            try {
                android.view.Window w = dialog.getWindow();
                if (w != null) {
                    android.view.WindowManager.LayoutParams lp = w.getAttributes();
                    if (lp.dimAmount > 0f) backdropBase = lp.dimAmount;
                }
            } catch (Exception ignored) { }
        }

        @Override public boolean onTouch(View v, MotionEvent e) {
            // The panel-level listener must not steal touches that began on the
            // handle: both are installed, and the handle's own listener returns
            // true so the panel never sees them. But a touch that starts on the
            // handle and is reported to the panel as CANCEL would leave the pill
            // lit, so the two stay strictly separate per-view.
            final boolean fromBar = v instanceof HandleBar;

            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downY = e.getRawY();
                    downX = e.getRawX();
                    dragging = false;
                    // Brighten on touch-down, not on first move: the pill is the
                    // affordance, so it has to acknowledge the finger before the
                    // finger has decided whether it is dragging at all.
                    if (fromBar) {
                        bar.setHandlePressed(true);
                    }
                    // The handle sits ABOVE the list, so its eligibility can
                    // never depend on the list's scroll position — dragging it
                    // is unambiguous however far down the rows are. Only a body
                    // drag has to check, because there the same finger could be
                    // scrolling back up.
                    eligible = fromBar || atTop(panel);
                    if (tracker != null) tracker.recycle();
                    tracker = VelocityTracker.obtain();
                    tracker.addMovement(e);
                    // The handle consumes its own touch outright; the panel only
                    // observes so that a gesture starting in the body still works.
                    return fromBar;

                case MotionEvent.ACTION_MOVE: {
                    if (tracker != null) tracker.addMovement(e);
                    float dy = e.getRawY() - downY;
                    float dx = Math.abs(e.getRawX() - downX);
                    if (!dragging) {
                        if (!eligible) return false;
                        // downward, and more vertical than horizontal
                        if (dy <= touchSlop || dy < dx) return false;
                        dragging = true;
                        ViewParent p = v.getParent();
                        if (p != null) p.requestDisallowInterceptTouchEvent(true);
                    }
                    // Resist upward travel past the rest position, so the sheet
                    // does not detach upwards.
                    float travel = Math.max(0f, dy);
                    panel.setTranslationY(travel);
                    fadeBackdrop(travel);
                    // true while dragging, on every target. For the handle and
                    // header it also keeps the stream; for the panel it is what
                    // makes onInterceptTouchEvent actually intercept — returning
                    // false here would leave the panel translating while a child
                    // list kept receiving the same finger, and the release would
                    // be delivered to the child instead of deciding the dismiss.
                    return true;
                }

                case MotionEvent.ACTION_UP: {
                    float dy = Math.max(0f, e.getRawY() - downY);
                    float velocity = 0f;
                    if (tracker != null) {
                        tracker.addMovement(e);
                        tracker.computeCurrentVelocity(1000);
                        velocity = tracker.getYVelocity();
                        tracker.recycle();
                        tracker = null;
                    }
                    if (fromBar) {
                        bar.setHandlePressed(false);
                    }
                    boolean wasDragging = dragging;
                    dragging = false;
                    if (!wasDragging) return fromBar;
                    if (dy > dismissPx || velocity > FLING_VELOCITY) {
                        // The sheet flies off; the backdrop goes with it rather
                        // than snapping back to full opacity behind a leaving
                        // panel, which would read as a flash.
                        dismiss(dialog, panel, onClose, this);
                    } else {
                        springBack(panel, this);
                    }
                    return fromBar;
                }

                case MotionEvent.ACTION_CANCEL: {
                    if (tracker != null) { tracker.recycle(); tracker = null; }
                    if (fromBar) {
                        bar.setHandlePressed(false);
                    }
                    if (dragging) {
                        dragging = false;
                        springBack(panel, this);
                        return fromBar;
                    }
                    return fromBar;
                }
            }
            return false;
        }

        /**
         * Softens the dim as the sheet travels, down to 25% of its base at full
         * travel. Not to zero: an undimmed page behind a half-visible sheet
         * looks like two screens stacked, and the eye cannot tell which is on
         * top. A quarter-strength dim keeps the sheet foregrounded while making
         * the page visibly "come back" as it is revealed.
         */
        private void fadeBackdrop(float travel) {
            if (panel.getHeight() <= 0) return;
            float t = Math.min(1f, travel / (float) panel.getHeight());
            setDim(backdropBase * (1f - 0.75f * t));
        }

        /** Writes one dim value to the window. Cheap; called per animation frame. */
        void setDim(float dim) {
            try {
                android.view.Window w = dialog.getWindow();
                if (w == null) return;
                android.view.WindowManager.LayoutParams lp = w.getAttributes();
                lp.dimAmount = dim;
                w.setAttributes(lp);
            } catch (Exception ignored) { }
        }

        float backdropBase() { return backdropBase; }
    }

    /**
     * True when the panel has no scrollable list, or the list is at its top.
     *
     * <h3>ListViews count, and had to be added</h3>
     * This only ever looked for a ScrollView. That was true of every sheet when
     * it was written — {@link #show} wrapped every body in one — but Playing Next
     * and Add songs put a real ListView in the body (see {@link #containBody}).
     * With only the ScrollView check, a ListView body reported "no scroller, so
     * it must be at the top", which made a downward drag on a scrolled queue
     * move the SHEET instead of the list. One check, both kinds of scroller.
     */
    private static boolean atTop(View panel) {
        View sc = findScroller(panel);
        if (sc == null) return true;
        if (sc instanceof android.widget.AbsListView) {
            android.widget.AbsListView lv = (android.widget.AbsListView) sc;
            return !lv.canScrollVertically(-1) && lv.getFirstVisiblePosition() <= 0;
        }
        return sc.getScrollY() <= 0;
    }

    /**
     * The first scroller in the panel: a ScrollView, or a ListView/GridView.
     *
     * <p>One lookup for both, because {@link #atTop} must treat them the same way
     * and two separate lookups would let this sheet and that gate disagree about
     * which view owns the gesture.
     */
    private static View findScroller(View v) {
        if (v instanceof ScrollView || v instanceof android.widget.AbsListView) return v;
        if (!(v instanceof ViewGroup)) return null;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) {
            View found = findScroller(g.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    /**
     * Slides a presented sheet off the bottom edge, then closes it.
     *
     * <h3>Why callers need this at all</h3>
     * {@code Dialog.dismiss()} removes the window. It does not move anything:
     * the panel is simply gone between one frame and the next, which is fine
     * when the sheet was opened by mistake and wrong every time the tap meant
     * something. "Add to Playlist" and "Show artist" both end with the app
     * navigating — to a playlist's new contents, or to an artist page — and a
     * panel that vanishes on the same frame the page arrives reads as a glitch
     * in the transition rather than as two deliberate steps.
     *
     * <p>This is the same motion the swipe-to-dismiss gesture uses: the panel
     * travels its own height, accelerating away, over {@link #DISMISS_MS}. The
     * {@code after} runnable — typically the navigation — is posted when the
     * window is actually gone, so the new page can never be drawn underneath a
     * dialog that has not finished leaving. That ordering is the whole point:
     * it is the difference between "the sheet closed and the page opened" and
     * "the sheet is sitting on top of the page you asked for".
     *
     * <p>Safe on a null or already-dismissed dialog: {@code after} still runs,
     * so a caller's navigation cannot be swallowed by a sheet that had already
     * closed itself.
     */
    static void close(final AlertDialog dialog, final Runnable after) {
        final Runnable done = () -> { if (after != null) after.run(); };
        if (dialog == null || !dialog.isShowing()) { done.run(); return; }

        View panel = panelOf(dialog);
        if (panel == null || panel.getHeight() <= 0) {
            // not laid out (or already animating away): close outright rather
            // than animate a zero-height view for 180ms
            dialog.dismiss();
            done.run();
            return;
        }
        // its own height is enough: the panel is bottom-anchored, so travelling
        // by exactly its height puts its top edge on the bottom edge of the screen
        final float target = panel.getHeight();
        if (android.os.Build.VERSION.SDK_INT >= 26
                && !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            if (dialog.isShowing()) dialog.dismiss();
            done.run();
            return;
        }
        final boolean[] closed = {false};
        final Runnable finish = () -> {
            if (closed[0]) return;
            closed[0] = true;
            if (dialog.isShowing()) dialog.dismiss();
            done.run();
        };
        panel.animate().cancel();
        panel.animate()
                .translationY(target)
                .setDuration(DISMISS_MS)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> finish.run())
                .start();
        panel.postDelayed(finish, DISMISS_MS + 60L);
    }

    /**
     * The sheet panel inside a presented dialog.
     *
     * <p>The presenter wraps the panel in a full-bleed FrameLayout so the panel
     * can sit at the bottom edge; the panel is that host's first child. Walked
     * rather than stored because a caller in another class holds only the
     * dialog, and a second field to keep in sync is a second thing that can go
     * stale.
     */
    private static View panelOf(AlertDialog dialog) {
        if (dialog.getWindow() == null) return null;
        View content = dialog.getWindow().findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup)) return null;
        // content -> flushHost -> panel, but walked rather than assumed. The
        // one-level version returned "the first thing with children inside the
        // content view", which is the flush host itself on a dialog whose host
        // happens to be the content view's direct child — and animating THAT
        // translates the whole window instead of the sheet.
        return deepestSingleChild((ViewGroup) content, 0);
    }

    /**
     * Follows a chain of single-child containers down to the panel.
     *
     * <p>The presenter builds content -> flushHost -> panel, where each level
     * holds exactly one child. A level with two or more children is not part of
     * that chain (a caller's own wrapping), so the walk stops there and hands
     * back the level above it. The depth cap is a guard against a pathological
     * tree, not an expected limit.
     */
    private static View deepestSingleChild(ViewGroup g, int depth) {
        if (depth > 6) return g;
        if (g.getChildCount() != 1) return g;
        View only = g.getChildAt(0);
        if (!(only instanceof ViewGroup)) return g;
        return deepestSingleChild((ViewGroup) only, depth + 1);
    }

    /**
     * Animates the sheet back to its rest position.
     *
     * <p>{@code DecelerateInterpolator}: the sheet was moving under the finger
     * and has to come to rest. Accelerating it back would look like the panel
     * was being yanked, and a linear return reads mechanically.
     */
    private static void springBack(View panel, final DragGesture g) {
        panel.animate().cancel();
        final float h = panel.getHeight() > 0 ? panel.getHeight() : 1f;
        final float from = panel.getTranslationY();
        final float base = g.backdropBase();
        panel.animate().translationY(0f)
                .setDuration(RETURN_MS)
                .setInterpolator(new DecelerateInterpolator())
                .setUpdateListener(a -> {
                    // The dim has to travel WITH the panel, not snap to its
                    // resting value the moment the finger lets go. Snapping was
                    // the first draft: the sheet spent 160ms sliding back up
                    // while the backdrop was already fully opaque again, which
                    // reads as a flash of darkness behind a moving panel.
                    float travel = Math.abs(a.getAnimatedValue() == null
                            ? 0f : (Float) a.getAnimatedValue());
                    g.setDim(base * (1f - 0.75f * Math.min(1f, travel / h)));
                })
                .withEndAction(() -> {
                    // Land exactly on the base value; the last update frame can
                    // be one pixel short of zero.
                    g.setDim(base);
                }).start();
    }

    /**
     * Carries the sheet the rest of the way off the bottom edge, then closes.
     *
     * <p>{@code AccelerateInterpolator}: the opposite of the return. This one is
     * being thrown away, so it should leave — slow at first (it is still under
     * the finger's momentum) and then gone. 180ms is long enough to see the
     * movement and short enough that the next tap does not have to wait.
     */
    private static void dismiss(final AlertDialog dialog, View panel,
                                final Runnable onClose, final DragGesture g) {
        panel.animate().cancel();
        final float target = panel.getHeight() > 0 ? panel.getHeight() : panel.getY() + 10;
        final float start = panel.getTranslationY();
        final float base = g.backdropBase();
        panel.animate().translationY(target)
                .setDuration(DISMISS_MS)
                .setInterpolator(new AccelerateInterpolator())
                .setUpdateListener(a -> {
                    // Dim continues to fall linearly with travel — the shadow
                    // lightens as the sheet leaves, so the page does not go
                    // abruptly bright the instant the dialog window is torn down.
                    float travel = start + Math.max(0f,
                            (a.getAnimatedValue() == null ? 0f
                                    : (Float) a.getAnimatedValue()) - start);
                    g.setDim(base * (1f - 0.75f * Math.min(1f, travel / target)));
                })
                .withEndAction(() -> {
                    // The dismiss listener runs onClose; do not run it twice.
                    if (dialog.isShowing()) dialog.dismiss();
                    else if (onClose != null) onClose.run();
                }).start();
    }

    // ------------------------------------------------------------------- helpers

    static int dp(Activity a, float v) {
        return (int) (v * a.getResources().getDisplayMetrics().density + 0.5f);
    }

    /**
     * A full-width divider that starts at the label column.
     *
     * Derived from {@link #LABEL_X} rather than hard-coded, so a change to the
     * icon column cannot leave every divider in the app two dp out.
     */
    static View divider(Activity a) {
        View d = new View(a);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(a, 1)));
        lp.leftMargin = dp(a, LABEL_X);
        d.setLayoutParams(lp);
        d.setBackgroundColor(0x12FFFFFF);
        return d;
    }

    /** A right chevron with a fixed box so it lands on the same x in every row. */
    static TextView chevron(Activity a) {
        TextView t = new TextView(a);
        t.setText("\u203A");
        t.setTextSize(17);
        t.setTextColor(0x59FFFFFF);
        t.setIncludeFontPadding(false);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setLayoutParams(new LinearLayout.LayoutParams(
                dp(a, 12), ViewGroup.LayoutParams.MATCH_PARENT));
        return t;
    }

    /** A value pill: 11.5sp bold on #14FFFFFF, capped so it never pushes the chevron out. */
    static TextView pill(Activity a, String value) {
        TextView pill = new TextView(a);
        pill.setText(value);
        pill.setTextSize(11.5f);
        pill.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        pill.setTextColor(0xCCFFFFFF);
        pill.setSingleLine(true);
        pill.setGravity(Gravity.CENTER);
        pill.setIncludeFontPadding(false);
        pill.setPadding(dp(a, 8), dp(a, 4), dp(a, 8), dp(a, 4));
        pill.setMaxWidth(dp(a, 132));
        pill.setEllipsize(android.text.TextUtils.TruncateAt.END);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(a, 7));
        g.setColor(0x14FFFFFF);
        pill.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(a, 8);
        lp.gravity = Gravity.CENTER_VERTICAL;
        pill.setLayoutParams(lp);
        return pill;
    }
}
