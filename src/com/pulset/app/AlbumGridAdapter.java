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
 * 2-column card grid shared by Albums and Artists. A plain {@link BaseAdapter}
 * over a {@link android.widget.GridView}, with no external image library.
 *
 * The square is enforced by measuring the art against the column width rather
 * than by an aspect-ratio attribute (which plain ImageView does not have), and
 * the 12dp corners come from a {@link android.view.ViewOutlineProvider}.
 */
final class AlbumGridAdapter extends BaseAdapter {

    static final class Card {
        /**
         * Key handed to the detail screen: "al:" for an album, "ar:" for an
         * artist, "ge:" for a genre. One adapter serves all three grids, so the
         * card has to carry the prefix rather than assume albums.
         */
        final String key;
        final String title;
        final String subtitle;
        final int trackCount;
        final Track coverFrom;       // a representative track to pull art from
        final int fallbackIcon;
        /**
         * Albums show the number in a pill because their subtitle is the
         * artist. Artists and genres put the count in the subtitle itself
         * ("19 tracks"), so the pill there would just repeat it.
         */
        final boolean showCountPill;
        final String remoteArtUrl;
        final OnlineCatalogClient.AlbumCard onlineAlbum;

        Card(String key, String title, String subtitle, int trackCount,
             Track coverFrom, int fallbackIcon) {
            this(key, title, subtitle, trackCount, coverFrom, fallbackIcon, false, "", null);
        }

        Card(String key, String title, String subtitle, int trackCount,
             Track coverFrom, int fallbackIcon, boolean showCountPill) {
            this(key, title, subtitle, trackCount, coverFrom, fallbackIcon, showCountPill, "", null);
        }

        Card(String key, String title, String subtitle, int trackCount,
             Track coverFrom, int fallbackIcon, boolean showCountPill,
             String remoteArtUrl, OnlineCatalogClient.AlbumCard onlineAlbum) {
            this.key = key;
            this.title = title;
            this.subtitle = subtitle;
            this.trackCount = trackCount;
            this.coverFrom = coverFrom;
            this.fallbackIcon = fallbackIcon;
            this.showCountPill = showCountPill;
            this.remoteArtUrl = remoteArtUrl == null ? "" : OnlineCatalogClient.upgradeArtworkUrl(remoteArtUrl);
            this.onlineAlbum = onlineAlbum;
        }
    }

    /** 450px is the art target the grid was specified around. */
    private static final int ART_PX = 450;

    private final Context ctx;
    private final ArrayList<Card> cards = new ArrayList<>();
    private final int radiusPx;
    private final float density;

    AlbumGridAdapter(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.density = ctx.getResources().getDisplayMetrics().density;
        this.radiusPx = Math.round(12 * density);
    }

    /**
     * Width of one column inside the grid, or 0 before the grid is measured.
     *
     * avail = grid width − its own padding; then the inter-column spacing is
     * removed before the remainder is split across the columns, which is what
     * GridView does internally.
     */
    private static int columnWidth(ViewGroup parent) {
        if (parent == null || parent.getWidth() <= 0) return 0;
        int avail = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
        int cols = 2, spacing = 0;
        if (parent instanceof android.widget.GridView) {
            android.widget.GridView g = (android.widget.GridView) parent;
            cols = Math.max(1, g.getNumColumns());
            spacing = g.getHorizontalSpacing();
        }
        return (avail - spacing * (cols - 1)) / cols;
    }

    void setData(java.util.Collection<Card> data) {
        cards.clear();
        cards.addAll(data);
        notifyDataSetChanged();
    }

    @Override public int getCount() { return cards.size(); }
    @Override public Card getItem(int i) { return cards.get(i); }
    @Override public long getItemId(int i) { return i; }

    @Override public View getView(int pos, View convert, ViewGroup parent) {
        View v = convert;
        if (v == null) {
            v = LayoutInflater.from(ctx).inflate(R.layout.item_album_card, parent, false);
        }
        Card c = cards.get(pos);

        final ImageView art = v.findViewById(R.id.cardArt);
        ImageView fallback = v.findViewById(R.id.cardFallback);
        TextView count = v.findViewById(R.id.cardCount);
        TextView title = v.findViewById(R.id.cardTitle);
        if (title != null) title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        TextView sub = v.findViewById(R.id.cardSub);

        title.setText(c.title);
        sub.setText(c.subtitle);
        count.setText(String.valueOf(c.trackCount));
        count.setVisibility(c.showCountPill ? View.VISIBLE : View.GONE);
        fallback.setImageResource(c.fallbackIcon);

        // Square art: the height follows the real column width.
        //
        // The width has to be derived from the GridView's own metrics, not a
        // flat half of the parent, because the grid carries 16dp of padding and
        // 14dp between columns. Ignoring either made the square wider than the
        // card's content box and the art bled out of the rounded container.
        ViewGroup.LayoutParams lp = art.getLayoutParams();
        int side = columnWidth(parent) - Math.round(16 * density);
        if (side > 0 && (lp.width != side || lp.height != side)) {
            lp.width = side;
            lp.height = side;
            art.setLayoutParams(lp);
        }

        // 12dp round-rect outline, set once
        if (art.getOutlineProvider() == null
                || !(art.getOutlineProvider() instanceof RoundRectProvider)) {
            art.setOutlineProvider(new RoundRectProvider(radiusPx));
            art.setClipToOutline(true);
        }

        art.setTag(c.key);
        art.setImageDrawable(null);
        fallback.setVisibility(View.VISIBLE);

        final String directRemoteUrl = !c.remoteArtUrl.isEmpty()
                ? c.remoteArtUrl
                : (c.coverFrom != null && c.coverFrom.isOnline ? c.coverFrom.artworkUrl : "");

        if (!directRemoteUrl.isEmpty()) {
            final String tag = c.key;
            final String upgraded = OnlineCatalogClient.upgradeArtworkUrl(directRemoteUrl);
            AlbumArtHelper.submit(() -> {
                Bitmap b = AlbumArtHelper.remoteThumb(tag, upgraded, AlbumArtHelper.ONLINE_THUMB_PX);
                if (b == null) return;
                art.post(() -> {
                    if (tag.equals(art.getTag())) {
                        art.setImageBitmap(b);
                        fallback.setVisibility(View.GONE);
                    }
                });
            });
        } else if (c.coverFrom != null) {
            final String tag = c.key;
            AlbumArtHelper.submit(() -> {
                Bitmap b = AlbumArtHelper.thumb(ctx, c.coverFrom, ART_PX);
                if (b == null) return;
                art.post(() -> {
                    if (tag.equals(art.getTag())) {
                        art.setImageBitmap(b);
                        fallback.setVisibility(View.GONE);
                    }
                });
            });
        }
        return v;
    }

    /** Corners for the art, applied as a real clip rather than a soft shadow. */
    private static final class RoundRectProvider extends android.view.ViewOutlineProvider {
        private final float r;
        RoundRectProvider(float r) { this.r = r; }
        @Override public void getOutline(View v, android.graphics.Outline o) {
            o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r);
        }
    }
}
