package com.pulset.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Library list with artwork thumbnails, codec badges and now-playing highlight. */
final class TrackAdapter extends BaseAdapter {

    private final Context ctx;

    /**
     * The accent, read from the manager on every bind.
     *
     * <h3>Why this is no longer a cached field</h3>
     * It was {@code private int accent = AccentManager.DEFAULT}, refreshed only
     * when the host remembered to call {@code setAccent()}. {@code DEFAULT} is
     * Amber — so any adapter that was constructed and then bound its first row
     * before the host's accent pass ran painted the playing title and its bars in
     * Amber, which is exactly the colour the whole accent system exists to
     * replace. It was also stale for the life of the adapter once Dynamic artwork
     * pushed a new colour, because the only writer was
     * {@code MainActivity.applyAccent()} and that reaches the LIBRARY adapter, not
     * the ones built on BrowsePage.
     *
     * <p>{@code getAccentColor()} is a cheap read: one field for Dynamic mode and
     * one SharedPreferences hit for a fixed swatch (cached inside the manager).
     * Reading it per bind costs nothing next to the bitmap lookups this method
     * already does, and it makes "the row is on the current accent" true by
     * construction rather than by remembering to tell it.
     */
    private int liveAccent() {
        return AccentManager.getAccentColor(ctx);
    }

    private final ArrayList<Track> data = new ArrayList<>();
    /** Key of the playing track — identity, not a row position. */
    private String currentKey;
    private boolean playing = false;
    private final Map<String, Bitmap> cache = new HashMap<>();
    private final Map<String, String> badge = new HashMap<>();

    /**
     * What to do when a row's options are requested.
     *
     * The adapter does not know how to open a sheet — it is an adapter, and the
     * one thing worse than two sheets is an adapter that owns one. The host
     * decides; this only reports which track was asked about and how it was
     * asked (tap on ••• or long-press).
     */
    interface OnOptions {
        void options(Track t, boolean longPress);
    }

    private OnOptions onOptions;

    /**
     * What to do when the row itself is tapped.
     *
     * <h3>Why the row reports its own tap</h3>
     * These rows used to rely entirely on the {@code ListView}'s
     * {@code OnItemClickListener}. That works — until anything inside the row can
     * take focus. {@code AbsListView.performItemClick()} is reached from the
     * list's own {@code onTouchEvent}, and a <em>clickable or focusable</em>
     * descendant consumes the DOWN before the list ever sees it, so the list
     * never reaches the click. The row then looks alive (its background is a
     * selector and it flashes) and does nothing. That is the failure that reads
     * as "tapping a song does not play it", and it is silent: no exception, no
     * log, just a dead row.
     *
     * <p>So the row owns its tap. The adapter reports which track was pressed —
     * captured at bind time, never read back from a position — and the host
     * decides what playing it means. The item click stays wired as a backstop
     * for the rows that are not clickable, and neither path can double-fire
     * because a clickable row consumes its own gesture.
     */
    interface OnRowTap {
        void rowTapped(Track t);
    }

    private OnRowTap onRowTap;

    /**
     * The list these rows belong to, for the Remove row.
     *
     * Null means a library list — All songs, an album, an artist — where there
     * is no membership to give up and therefore no Remove row at all.
     */
    private TrackOptions.Remote remote = TrackOptions.Remote.LIBRARY;

    TrackAdapter(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    void setOnOptions(OnOptions l) { this.onOptions = l; }

    void setOnRowTap(OnRowTap l) { this.onRowTap = l; }

    void setRemote(TrackOptions.Remote r) {
        this.remote = r == null ? TrackOptions.Remote.LIBRARY : r;
    }

    TrackOptions.Remote remote() { return remote; }

    /**
     * Repaints the rows in the current accent.
     *
     * <p>The colour argument is now advisory — {@link #liveAccent()} is the source
     * of truth, so a stale argument cannot leave a row painted in the previous
     * track's colour. The method is kept because its callers are correct to say
     * "something accent-related changed, repaint".
     */
    void setAccent(int color) {
        notifyDataSetChanged();
    }

    /**
     * Replaces the rows.
     *
     * @param currentKey the key of the track that is playing, or null for none
     *
     * <h3>Why a KEY and not an index</h3>
     * This used to take {@code service.index()} and compare it to the row
     * position. Those are two different coordinate systems: the service's index
     * is a position in the QUEUE, and this adapter's rows are a FILTERED, SORTED
     * view of the library. The moment the two disagreed — a search filter, a
     * sort by artist, a queue built from one album and a library list showing all
     * of them — the playing-bars indicator landed on whatever track happened to
     * sit at that number, so rows that were merely queued showed the animated
     * bars of the track that was actually playing.
     *
     * <p>Keying by identity makes the indicator mean what it looks like: only the
     * one row whose track is the current track gets the bars, wherever it has
     * been sorted to, and no row gets them when the playing track is not in this
     * list at all.
     */
    void setData(ArrayList<Track> tracks, String currentKey, boolean isPlaying) {
        data.clear();
        if (tracks != null) data.addAll(tracks);
        this.currentKey = currentKey;
        playing = isPlaying;
        notifyDataSetChanged();
    }

    /** Updates just the playhead, after a track change with the same rows. */
    void setCurrent(String key, boolean isPlaying) {
        this.currentKey = key;
        playing = isPlaying;
        notifyDataSetChanged();
    }

    ArrayList<Track> items() { return new ArrayList<>(data); }

    @Override public int getCount() { return data.size(); }
    @Override public Track getItem(int i) { return data.get(i); }
    @Override public long getItemId(int i) { return i; }

    @Override public View getView(int pos, View v, ViewGroup parent) {
        if (v == null) v = LayoutInflater.from(ctx).inflate(R.layout.item_track, parent, false);
        Track t = data.get(pos);
        // Identity, not position: see setData(). No key means nothing here is
        // playing, which is the correct answer when the queue is elsewhere.
        boolean isCurrent = currentKey != null && currentKey.equals(t.key());

        TextView title = v.findViewById(R.id.itemTitle);
        TextView sub = v.findViewById(R.id.itemSub);
        TextView durView = v.findViewById(R.id.itemDur);
        TextView badgeView = v.findViewById(R.id.itemBadge);
        ImageView thumb = v.findViewById(R.id.itemThumb);
        ImageView fallback = v.findViewById(R.id.itemThumbFallback);
        ImageView playingIcon = v.findViewById(R.id.itemPlayingIcon);
        View more = v.findViewById(R.id.itemMore);

        title.setText(t.title);
        title.setTextColor(isCurrent ? liveAccent() : ThemeManager.text(ctx));
        // Round V item 5: track titles are bold everywhere they appear. The
        // typeface is set once per bind, not in the XML, because the same row
        // is reused and a recycled view must not keep an older track's weight.
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);

        // artist on its own line; the duration moved to its own view so a long
        // artist name ellipsises instead of eating the time and the badge
        sub.setText(t.artist.isEmpty() ? "Unknown artist" : t.artist);
        durView.setText(t.durationMs > 0 ? Utils.fmtDuration(t.durationMs) : "");

        // The bars follow the same accent as the title above them.
        //
        // Both were tinted from @color/accent — the compile-time amber — at
        // inflation, so on a Dynamic cover the playing row stayed amber while
        // every other accent in the app moved. The title is set from the bound
        // colour a few lines up; this is the glyph that sits beside it and had
        // never been re-tinted once in its life.
        playingIcon.setColorFilter(isCurrent ? liveAccent() : ThemeManager.text3(ctx));
        playingIcon.setVisibility(isCurrent && playing ? View.VISIBLE : View.GONE);

        // Both affordances report the row's own track, captured at bind time.
        // Reading `data.get(getPosition())` inside the listener would report
        // whichever row the ListView happens to think is selected — wrong on a
        // scrolling list, and wrong on every recycled view after a scroll.
        final Track row = t;
        if (more != null) {
            // clickable, NOT focusable. A focusable child inside a ListView row
            // takes the row out of the list's own selection model on some OEM
            // builds, and the row's tap then goes nowhere — which reads as "only
            // the ••• button works". The XML states both flags; this listener is
            // the only thing that opens the sheet from this button.
            more.setClickable(true);
            more.setFocusable(false);
            more.setFocusableInTouchMode(false);
            more.setOnClickListener(vv -> {
                // consume it: the row underneath must not also start playback
                vv.setPressed(false);
                if (onOptions != null) onOptions.options(row, false);
            });
        }
        // The ROW plays itself.
        //
        // Clickable so the press is ours and the existing bg_row selector paints
        // it; NOT focusable, and NOT focusable in touch mode, so it can never
        // take the list's selection the way the ••• button once did; and
        // descendants are blocked from taking focus at all, which is the one
        // setting that makes a row's tap unconditionally reliable.
        //
        // A clickable row consumes its own DOWN, so the ListView never reaches
        // performItemClick() for it — which is why the item-click listener in the
        // host and this listener cannot both fire for one tap.
        v.setClickable(true);
        v.setFocusable(false);
        v.setFocusableInTouchMode(false);
        if (v instanceof ViewGroup) {
            ((ViewGroup) v).setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        }
        v.setOnClickListener(vv -> {
            if (onRowTap != null) onRowTap.rowTapped(row);
        });

        v.setOnLongClickListener(vv -> {
            if (onOptions == null) return false;
            onOptions.options(row, true);
            return true;      // handled: do not also start the track
        });

        // codec pill sits beside the time now, not over the artwork
        if (t.isOnline) {
            badgeView.setText("");
            badgeView.setVisibility(View.GONE);
        } else {
            badgeView.setBackgroundResource(R.drawable.bg_badge_soft);
            badgeView.setTextColor(0xFFB9B4C0);
            badgeView.setTypeface(android.graphics.Typeface.DEFAULT);
            String ext = extOf(t.uri);
            String codec = badge.get(t.key());
            if (codec != null && !codec.isEmpty()) {
                String shortCodec = codec.split("\u00B7")[0].trim();
                if (!shortCodec.isEmpty()) ext = shortCodec;
            }
            boolean showBadge = ext != null && !ext.isEmpty();
            badgeView.setText(showBadge ? ext.toUpperCase() : "");
            badgeView.setVisibility(showBadge ? View.VISIBLE : View.GONE);
        }

        Bitmap bmp = cache.get(t.key());
        if (bmp != null) {
            thumb.setImageBitmap(bmp);
            fallback.setVisibility(View.GONE);
        } else {
            thumb.setImageDrawable(null);
            fallback.setVisibility(View.VISIBLE);
            loadThumb(t, thumb, t.key(), fallback);
            if (!t.isOnline && badge.get(t.key()) == null) loadCodecLine(t);
        }
        return v;
    }

    private static String extOf(android.net.Uri uri) {
        String p = uri == null ? null : uri.getLastPathSegment();
        if (p == null) return "";
        int dot = p.lastIndexOf('.');
        if (dot < 0 || dot == p.length() - 1) return "";
        return p.substring(dot + 1).toUpperCase(Locale.US);
    }

    /**
     * Loads a 48dp thumbnail. Falls back to the embedded cover when the album
     * provider has nothing, and hides the note glyph only once real art lands —
     * so a missing cover shows a note instead of a blank dark square.
     */
    private void loadThumb(final Track t, final ImageView view, final String key,
                           final ImageView fallback) {
        view.setTag(key);
        AlbumArtHelper.submit(() -> {
            // same source chain as Now Playing, sampled for a 48dp row:
            // embedded bytes first, then a sidecar cover, provider last
            Bitmap b = AlbumArtHelper.thumb(ctx, t, 112);
            final Bitmap bmp = b;
            if (bmp == null) return;
            cache.put(key, bmp);
            view.post(() -> {
                if (key.equals(view.getTag())) {
                    view.setImageBitmap(bmp);
                    if (fallback != null) fallback.setVisibility(View.GONE);
                }
            });
        });
    }

    /** Reads the real codec line lazily, once per track, off the UI thread. */
    private void loadCodecLine(final Track t) {
        badge.put(t.key(), t.title == null ? "" : "\u2026");
        final String key = t.key();
        AlbumArtHelper.submit(() -> {
            AudioInfo info = AudioInfo.read(ctx, t);
            String line = info.shortLine();
            badge.put(key, line);
            postNotify();
        });
    }

    private void postNotify() {
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.post(this::notifyDataSetChanged);
    }
}
