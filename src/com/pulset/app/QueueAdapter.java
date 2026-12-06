package com.pulset.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;

/**
 * The rows of the Playing Next sheet.
 *
 * <h3>Two sections, one list</h3>
 * Apple Music's queue splits what you queued by hand from what the source album
 * or playlist is going to play anyway. That split is a property of the TRACK —
 * see {@code PlayerService.manuallyQueued} — but it has to render as a list, so
 * the adapter flattens the sections into one sequence of typed rows: a header row,
 * then its tracks, then another header row. A ListView with two adapters and a
 * separator view would mean two scroll positions to keep in sync; a sectioned
 * adapter keeps one finger and one scroll.
 *
 * <h3>Recycling</h3>
 * Every per-row control captures its own QUEUE index at bind time. Reading the
 * adapter position inside a listener is wrong twice over here: rows are recycled,
 * and the adapter's positions shift every time a section header is inserted or a
 * track is removed. {@link Row#queueIndex} is resolved once, in {@link #setSections},
 * and is what the listeners use.
 */
final class QueueAdapter extends BaseAdapter {

    /** Told about a row tap and about the three per-row controls. */
    interface Host {
        /** @param queueIndex absolute position in the service's queue */
        void onQueueRowTap(int queueIndex);
        void onQueueRemove(int queueIndex);
    }

    /** How many "Continue Playing" rows the sheet will show at most. */
    static final int CONTINUE_CAP = 10;

    /**
     * One rendered line: either a section title or a track.
     *
     * <p>A single type with a nullable track, rather than two adapter types or two
     * layouts, because the alternative is an {@code instanceof} at every call site.
     */
    static final class Row {
        /** Null on a header row. */
        final Track track;
        /** The section title, on a header row. */
        final String header;
        /** Absolute index in the service's queue; -1 on a header row. */
        final int queueIndex;
        /** True when this row is the last of its section, so it can carry the gap. */
        boolean lastOfSection;

        private Row(Track track, String header, int queueIndex) {
            this.track = track;
            this.header = header;
            this.queueIndex = queueIndex;
        }

        static Row header(String title) { return new Row(null, title, -1); }
        static Row track(Track t, int qIndex) { return new Row(t, null, qIndex); }
        boolean isHeader() { return track == null; }
    }

    private final Context ctx;
    private final ArrayList<Row> rows = new ArrayList<>();
    private final Host host;
    private int accent;
    private Bitmap[] thumbs;

    QueueAdapter(Context ctx, Host host) {
        this.ctx = ctx;
        this.host = host;
        this.accent = AccentManager.getAccentColor(ctx);
    }

    /**
     * Rebuilds the visible rows from the two sections.
     *
     * @param queued       hand-queued tracks, in playback order; may be empty
     * @param queuedIndex  queue index of each entry in {@code queued}
     * @param continues    the source context carrying on, in playback order
     * @param contIndex    queue index of each entry in {@code continues}
     */
    void setSections(ArrayList<Track> queued, ArrayList<Integer> queuedIndex,
                     ArrayList<Track> continues, ArrayList<Integer> contIndex) {
        rows.clear();
        if (queued != null && !queued.isEmpty()) {
            rows.add(Row.header("Queued"));
            int last = rows.size() - 1;
            for (int i = 0; i < queued.size(); i++) {
                int qi = queuedIndex != null && i < queuedIndex.size() ? queuedIndex.get(i) : -1;
                rows.add(Row.track(queued.get(i), qi));
            }
            rows.get(last + queued.size()).lastOfSection = true;
        }
        if (continues != null && !continues.isEmpty()) {
            // CAP: Continue Playing shows at most the next ten tracks. This is not
            // a storage limit — the queue behind it is untouched and playback will
            // run to the end of it. It is a display limit, because "the rest of
            // this album" is context, not a plan: showing all 40 rows pushes the
            // Queued section off-screen and buries the thing you came to edit.
            int shown = Math.min(continues.size(), CONTINUE_CAP);
            String title = continues.size() > shown
                    ? "Continue Playing \u00B7 " + shown + " of " + continues.size()
                    : "Continue Playing";
            rows.add(Row.header(title));
            for (int i = 0; i < shown; i++) {
                int qi = contIndex != null && i < contIndex.size() ? contIndex.get(i) : -1;
                rows.add(Row.track(continues.get(i), qi));
            }
            rows.get(rows.size() - 1).lastOfSection = true;
        }
        thumbs = new Bitmap[rows.size()];
        notifyDataSetChanged();
    }

    void setAccent(int color) {
        accent = color;
        notifyDataSetChanged();
    }

    @Override public int getCount() { return rows.size(); }
    @Override public Row getItem(int i) { return rows.get(i); }
    @Override public long getItemId(int i) { return i; }

    @Override public int getViewTypeCount() { return 2; }

    @Override public int getItemViewType(int position) {
        return rows.get(position).isHeader() ? 0 : 1;
    }

    @Override public boolean areAllItemsEnabled() { return false; }

    @Override public boolean isEnabled(int position) {
        return !rows.get(position).isHeader();
    }

    @Override public View getView(int position, View convertView, ViewGroup parent) {
        final Row row = rows.get(position);
        if (row.isHeader()) return header(convertView, parent, row.header);
        return track(convertView, parent, row, position);
    }

    /**
     * A section title: 15sp semibold, left-aligned, with the sheet's own inset.
     *
     * <p>Not a {@code TextView} inflated once and cached: the type is cheap and
     * the two sections are never more than a handful of views.
     */
    private View header(View convertView, ViewGroup parent, String title) {
        TextView tv;
        if (convertView instanceof TextView) {
            tv = (TextView) convertView;
        } else {
            tv = new TextView(ctx);
            int l = (int) (2 * ctx.getResources().getDisplayMetrics().density + 0.5f);
            int t = (int) (16 * ctx.getResources().getDisplayMetrics().density + 0.5f);
            int b = (int) (6 * ctx.getResources().getDisplayMetrics().density + 0.5f);
            tv.setPadding(l, t, l, b);
            tv.setTextSize(13f);
            tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            tv.setTextColor(ThemeManager.text2(ctx));
            tv.setBackground(null);
        }
        tv.setText(title);
        return tv;
    }

    private View track(View convertView, ViewGroup parent, Row row, int position) {
        View v = convertView;
        if (v == null || v.findViewById(R.id.qTitle) == null) {
            v = LayoutInflater.from(ctx).inflate(R.layout.item_queue, parent, false);
        }
        final Track t = row.track;
        final int queueIndex = row.queueIndex;

        TextView title = v.findViewById(R.id.qTitle);
        TextView sub = v.findViewById(R.id.qSub);
        TextView dur = v.findViewById(R.id.qDur);
        ImageView thumb = v.findViewById(R.id.qThumb);
        ImageView fallback = v.findViewById(R.id.qThumbFallback);

        title.setText(t.title);
        sub.setText(t.artist.isEmpty() ? "Unknown artist" : t.artist);
        dur.setText(t.durationMs > 0 ? Utils.fmtDuration(t.durationMs) : "");

        // The first row of the QUEUED section is what plays next, so it takes the
        // accent. Nothing in Continue Playing is next: it is what would play if the
        // queue were never touched.
        boolean isNext = position > 0 && rows.get(position - 1).isHeader()
                && "Queued".equals(rows.get(position - 1).header);
        title.setTextColor(isNext ? accent : ThemeManager.text(ctx));

        v.setOnClickListener(vv -> {
            if (queueIndex >= 0) host.onQueueRowTap(queueIndex);
        });

        // A recycled row must not keep the previous track's swipe offset.
        v.setTranslationX(0f);
        v.setAlpha(1f);

        attachSwipeToRemove(v, queueIndex);
        bindThumb(t, thumb, fallback, position);
        return v;
    }

    /**
     * Swipe a row left or right to remove it from the queue.
     *
     * <h3>Why a touch listener and not a custom ViewGroup</h3>
     * A real swipeable-list implementation subclasses AbsListView and overrides
     * onTouchEvent so the gesture survives recycling and vertical scroll. That is
     * several hundred lines of parenting for one interaction, and this list is
     * capped and short. The listener below is the honest small version: it tracks
     * the finger, refuses the gesture when the finger is moving vertically (the
     * list owns that), translates the row, and commits past a threshold.
     *
     * <h3>The vertical check is load-bearing</h3>
     * Without it the row would translate on the first MOVE of a vertical scroll —
     * a finger is always a few pixels sideways — and a queue could not be scrolled
     * without deleting things. The gesture only becomes horizontal once |dx|
     * exceeds the slop AND clearly exceeds |dy|.
     *
     * <h3>Returning false on DOWN</h3>
     * The listener observes DOWN without consuming it, so the ListView still
     * starts its own scroll; MOVE is consumed only after the gesture is known to be
     * horizontal, at which point the parent is told to stop intercepting. That is
     * the same arbitration the album-art swipe uses, and it is the reason both
     * work inside a scrolling parent.
     */
    private void attachSwipeToRemove(View v, final int queueIndex) {
        final float density = ctx.getResources().getDisplayMetrics().density;
        final int slop = android.view.ViewConfiguration.get(ctx).getScaledTouchSlop();
        final float commitPx = 96f * density;
        final float maxPx = 160f * density;

        final float[] downX = new float[1];
        final float[] downY = new float[1];
        final boolean[] dragging = new boolean[1];
        final boolean[] settled = new boolean[1];

        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    downX[0] = e.getRawX();
                    downY[0] = e.getRawY();
                    dragging[0] = false;
                    settled[0] = false;
                    return false;      // let the list own DOWN; observe only

                case android.view.MotionEvent.ACTION_MOVE: {
                    if (settled[0]) return true;
                    float dx = e.getRawX() - downX[0];
                    float dy = e.getRawY() - downY[0];
                    if (!dragging[0]) {
                        if (Math.abs(dx) <= slop) return false;
                        if (Math.abs(dx) <= Math.abs(dy) * 1.5f) {
                            // vertical: the list keeps it, and this row must not
                            // have moved at all
                            view.setTranslationX(0f);
                            return false;
                        }
                        dragging[0] = true;
                        // horizontal from here: the list must not steal it back
                        view.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    float clamped = Math.max(-maxPx, Math.min(maxPx, dx));
                    view.setTranslationX(clamped);
                    view.setAlpha(1f - 0.45f * Math.min(1f, Math.abs(clamped) / maxPx));
                    return true;
                }

                case android.view.MotionEvent.ACTION_UP: {
                    if (!dragging[0]) { view.setTranslationX(0f); return false; }
                    settled[0] = true;
                    float dx = view.getTranslationX();
                    if (Math.abs(dx) >= commitPx) {
                        // commit: slide the rest of the way out, then remove
                        final boolean left = dx < 0;
                        view.animate()
                                .translationX(left ? -view.getWidth() : view.getWidth())
                                .alpha(0f)
                                .setDuration(120)
                                .withEndAction(() -> {
                                    if (queueIndex >= 0) host.onQueueRemove(queueIndex);
                                })
                                .start();
                    } else {
                        view.animate().translationX(0f).alpha(1f).setDuration(140).start();
                    }
                    return true;
                }

                case android.view.MotionEvent.ACTION_CANCEL:
                    dragging[0] = false;
                    view.animate().translationX(0f).alpha(1f).setDuration(140).start();
                    return false;

                default:
                    return false;
            }
        });
    }

    /**
     * Loads a 40dp cover off the UI thread, once per row.
     *
     * <p>The cache is by position and is dropped whenever the section list is
     * rebuilt, because after any edit position 3 holds a different track.
     */
    private void bindThumb(final Track t, final ImageView view, final ImageView fallback,
                           final int position) {
        Bitmap cached = thumbs != null && position < thumbs.length ? thumbs[position] : null;
        if (cached != null) {
            view.setImageBitmap(cached);
            view.setVisibility(View.VISIBLE);
            if (fallback != null) fallback.setVisibility(View.GONE);
            return;
        }
        view.setVisibility(View.INVISIBLE);
        if (fallback != null) fallback.setVisibility(View.VISIBLE);
        final String tag = t.key() + "#" + position;
        view.setTag(tag);
        AlbumArtHelper.submit(() -> {
            final Bitmap b = AlbumArtHelper.thumb(ctx, t, 96);
            if (b == null) return;
            view.post(() -> {
                if (!tag.equals(view.getTag())) return;
                if (thumbs != null && position < thumbs.length) thumbs[position] = b;
                view.setImageBitmap(b);
                view.setVisibility(View.VISIBLE);
                if (fallback != null) fallback.setVisibility(View.GONE);
            });
        });
    }
}
