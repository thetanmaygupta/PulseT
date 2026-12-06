package com.pulset.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Where a track row was opened from.
 *
 * <h3>Why the remote matters</h3>
 * Six of the seven options are the same wherever the sheet is opened. The
 * seventh is not: "Remove" only exists when the track has a membership to give
 * up, and what it is called — and what it does — depends entirely on the list
 * behind the row. Passing the context in, rather than sniffing at it later,
 * keeps that decision at the call site where it is actually known.
 */
final class TrackOptions {

    /** The list a track row belongs to. */
    static final class Remote {
        /** Null for library lists (All songs, an album, an artist). */
        final String playlist;
        final boolean liked;

        private Remote(String playlist, boolean liked) {
            this.playlist = playlist;
            this.liked = liked;
        }

        static final Remote LIBRARY = new Remote(null, false);

        static Remote playlist(String name) { return new Remote(name, false); }

        static Remote liked() { return new Remote(null, true); }

        /** True when this row has something to be removed from. */
        boolean removable() { return liked || (playlist != null && !playlist.isEmpty()); }

        /** What the row is called. */
        String removeLabel() {
            return liked ? "Remove from Liked Songs" : "Remove from playlist";
        }
    }

    /** Told when the sheet wants the track removed from the list it came from. */
    interface OnRemove { void remove(Track t); }

    private TrackOptions() { }

    // ------------------------------------------------------------------ rows

    /**
     * One row: icon, label, and nothing else.
     *
     * Deliberately not {@code MainActivity.sheetRow()}, which is a private
     * instance method on the activity and carries a value column and a speed
     * gauge. This sheet is built by a static helper because it is opened from
     * two different screens — the library list owned by MainActivity and the
     * drilled-in lists owned by BrowsePage — and a sheet that could only be
     * built from one of them is exactly the split this class exists to remove.
     */
    private static View row(Context ctx, int iconRes, String label, Runnable onClick) {
        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(ctx, 14), 0, dp(ctx, 12), 0);
        r.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 52)));
        r.setClickable(true);
        r.setBackground(ripple());

        if (iconRes != 0) {
            android.widget.FrameLayout box = new android.widget.FrameLayout(ctx);
            box.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)));
            ImageView ic = new ImageView(ctx);
            ic.setImageResource(iconRes);
            ic.setColorFilter(0xB3FFFFFF);
            android.widget.FrameLayout.LayoutParams ilp =
                    new android.widget.FrameLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15));
            ilp.gravity = Gravity.CENTER;
            box.addView(ic, ilp);
            r.addView(box);
        }

        TextView t = new TextView(ctx);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(ctx, 14);
        t.setLayoutParams(tlp);
        t.setText(label);
        t.setTextSize(14f);
        t.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        t.setTextColor(0xFFEDEDF2);
        r.addView(t);

        if (onClick != null) r.setOnClickListener(v -> onClick.run());
        return r;
    }

    private static View divider(Context ctx) {
        View v = new View(ctx);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 0.5f) == 0 ? 1 : dp(ctx, 1)));
        v.setLayoutParams(lp);
        v.setBackgroundColor(0x12FFFFFF);
        return v;
    }

    private static View card(Context ctx) {
        LinearLayout g = new LinearLayout(ctx);
        g.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(ctx, 16));
        bg.setColor(0xFF1C1C22);
        g.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 14);
        g.setLayoutParams(lp);
        return g;
    }

    private static android.graphics.drawable.Drawable ripple() {
        android.graphics.drawable.RippleDrawable rd =
                new android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(0x22FFFFFF),
                        null, null);
        return rd;
    }

    private static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------------ sheet

    /**
     * Builds the sheet's content and hands it to the host to show.
     *
     * <p>The seven options, in the order a listener actually reaches for them:
     * the two queue verbs first (they change what plays next), then the
     * navigation (artist, album), then the metadata, then removal last — a
     * destructive-looking row never sits above the ones people use daily.
     *
     * <p><b>There is no file deletion in this sheet, and no code behind it.</b>
     * "Remove" takes the track out of the list it was opened from; the audio
     * file on disk is untouched, and PulseT has no permission to touch it.
     */
    static void show(Activity act, Track t, Remote remote,
                     OnRemove onRemove) {
        if (act == null || t == null) return;
        if (!(act instanceof MainActivity)) return;
        MainActivity host = (MainActivity) act;

        LinearLayout col = host.trackOptionsPanel();
        col.setPadding(dp(act, 14), 0, dp(act, 14), dp(act, 10));
        col.addView(SheetKit.header(act));
        col.addView(header(act, t));

        View card = card(act);
        LinearLayout group = (LinearLayout) card;

        // "View queue" sits above the queue verbs because it is the one row here
        // that does not EDIT the queue: it opens the sheet that shows it. Putting
        // it first also matches where the queue icon lives on the transport row,
        // so the two ways into Playing Next read as the same control.
        group.addView(row(act, R.drawable.ic_queue_bars, "View queue",
                () -> {
                    host.dismissTrackOptions();
                    host.showQueueSheet();
                }));
        group.addView(divider(act));

        group.addView(row(act, R.drawable.ic_queue_next, "Play next",
                () -> {
                    host.dismissTrackOptions();
                    host.trackOptionsPlayNext(t);
                }));
        group.addView(divider(act));

        group.addView(row(act, R.drawable.ic_queue_list, "Add to queue",
                () -> {
                    host.dismissTrackOptions();
                    host.trackOptionsAppend(t);
                }));
        group.addView(divider(act));

        group.addView(row(act, R.drawable.ic_playlist, "Add to playlist",
                () -> {
                    host.dismissTrackOptions();
                    host.trackOptionsAddToPlaylist(t);
                }));
        group.addView(divider(act));

        group.addView(row(act, R.drawable.ic_artist, "Show artist",
                () -> {
                    host.dismissTrackOptions();
                    host.trackOptionsShowArtist(t);
                }));
        group.addView(divider(act));

        group.addView(row(act, R.drawable.ic_album_show, "Go to album",
                () -> {
                    host.dismissTrackOptions();
                    host.trackOptionsGoToAlbum(t);
                }));
        group.addView(divider(act));

        group.addView(row(act, R.drawable.ic_info_stats, "Song info",
                () -> {
                    host.dismissTrackOptions();
                    host.trackOptionsSongInfo(t);
                }));

        if (remote != null && remote.removable()) {
            group.addView(divider(act));
            group.addView(row(act, R.drawable.ic_minus_circle, remote.removeLabel(),
                    () -> {
                        host.dismissTrackOptions();
                        if (onRemove != null) onRemove.remove(t);
                    }));
        }

        col.addView(card);
        host.showTrackOptionsSheet(col);
    }

    /**
     * The identity header: cover, title, artist.
     *
     * Kept to two lines of text. The sheet is a list of things to do to a
     * track; the track only needs to be identifiable, and every extra line here
     * pushes the options down.
     */
    private static View header(Context ctx, Track t) {
        LinearLayout h = new LinearLayout(ctx);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 12);
        lp.bottomMargin = dp(ctx, 2);
        h.setLayoutParams(lp);
        h.setPadding(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4));

        android.widget.FrameLayout box = new android.widget.FrameLayout(ctx);
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44)));
        GradientDrawable tb = new GradientDrawable();
        tb.setCornerRadius(dp(ctx, 9));
        tb.setColor(0xFF23232A);
        box.setBackground(tb);

        ImageView art = new ImageView(ctx);
        art.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        box.addView(art);
        // Same chain the rows use: cached thumb, else load off the main thread.
        android.graphics.Bitmap hit = AlbumArtHelper.thumb(ctx, t, 108);
        if (hit != null) {
            art.setImageBitmap(hit);
        } else {
            final ImageView target = art;
            AlbumArtHelper.submit(() -> {
                android.graphics.Bitmap b = AlbumArtHelper.thumb(ctx, t, 108);
                if (b != null) target.post(() -> target.setImageBitmap(b));
            });
        }
        h.addView(box);

        LinearLayout text = new LinearLayout(ctx);
        text.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(ctx, 12);
        text.setLayoutParams(tlp);

        TextView title = new TextView(ctx);
        title.setText(t.title);
        title.setTextSize(15f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFF3F3F7);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.addView(title);

        TextView sub = new TextView(ctx);
        sub.setText(t.artist == null || t.artist.trim().isEmpty() ? "Unknown artist" : t.artist);
        sub.setTextSize(11.5f);
        sub.setTextColor(0xFF8A8A99);
        sub.setMaxLines(1);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(ctx, 2);
        sub.setLayoutParams(slp);
        text.addView(sub);

        h.addView(text);
        return h;
    }
}
