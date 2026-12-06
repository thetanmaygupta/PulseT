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
import java.util.HashSet;
import java.util.Set;

/**
 * The rows of the Add songs picker.
 *
 * <h3>The one rule this class enforces</h3>
 * A track already in the playlist is checked and dimmed, and tapping it does
 * nothing. It is not "selected" — it is membership, shown so the picker can tell
 * you "you already have this one" without hiding the track. Keeping the two
 * concepts apart matters: if an existing track were merely pre-selected, tapping
 * it would try to add a duplicate and the Add button's count would claim to be
 * adding things it is not.
 *
 * <p>Selection is held as a set of track keys rather than positions, because the
 * live filter rebuilds the visible list on every keystroke and a key survives
 * that where an index would not.
 */
final class SongPickerAdapter extends BaseAdapter {

    /** Told when the selection changes, so the pill can count. */
    interface Host {
        void onSelectionChanged(int selectedCount);
    }

    private final Context ctx;
    private final ArrayList<Track> all = new ArrayList<>();      // full library
    private final ArrayList<Track> shown = new ArrayList<>();    // after the filter
    private final HashSet<String> inPlaylist = new HashSet<>();
    private final HashSet<String> selected = new HashSet<>();
    private final Host host;
    private String filter = "";
    private int accent;
    private Bitmap[] thumbs;

    SongPickerAdapter(Context ctx, Host host) {
        this.ctx = ctx;
        this.host = host;
        this.accent = AccentManager.getAccentColor(ctx);
    }

    void setLibrary(ArrayList<Track> library, Set<String> alreadyIn) {
        all.clear();
        if (library != null) all.addAll(library);
        inPlaylist.clear();
        if (alreadyIn != null) inPlaylist.addAll(alreadyIn);
        selected.clear();
        applyFilter();
    }

    /** Applies the live search filter. Keys survive; positions do not. */
    void setFilter(String q) {
        filter = q == null ? "" : q.trim().toLowerCase(java.util.Locale.US);
        applyFilter();
    }

    private void applyFilter() {
        shown.clear();
        for (Track t : all) {
            if (t == null) continue;
            // Already-in-playlist tracks stay visible. Hiding them would make the
            // list jump around as songs are added, and the whole point of the
            // dimmed check is to show what is already there.
            if (filter.isEmpty()
                    || t.title.toLowerCase(java.util.Locale.US).contains(filter)
                    || t.artist.toLowerCase(java.util.Locale.US).contains(filter)
                    || t.album.toLowerCase(java.util.Locale.US).contains(filter)) {
                shown.add(t);
            }
        }
        thumbs = new Bitmap[shown.size()];
        notifyDataSetChanged();
    }

    void setAccent(int color) {
        accent = color;
        notifyDataSetChanged();
    }

    /** Flips selection for a visible row. Existing members are inert. */
    void toggle(int position) {
        if (position < 0 || position >= shown.size()) return;
        String key = shown.get(position).key();
        if (inPlaylist.contains(key)) return;          // already in: nothing to add
        if (!selected.remove(key)) selected.add(key);
        notifyDataSetChanged();
        host.onSelectionChanged(selected.size());
    }

    /** The selected tracks, in library order, ready to hand to Playlists. */
    ArrayList<Track> selection() {
        ArrayList<Track> out = new ArrayList<>();
        for (Track t : shown) {
            if (t != null && selected.contains(t.key())) out.add(t);
        }
        // Anything selected and then filtered out of view is still selected, so
        // sweep the full list as well rather than trusting the visible window.
        for (Track t : all) {
            if (t != null && selected.contains(t.key())) {
                boolean seen = false;
                for (Track o : out) { if (o.key().equals(t.key())) { seen = true; break; } }
                if (!seen) out.add(t);
            }
        }
        return out;
    }

    int selectedCount() { return selected.size(); }

    @Override public int getCount() { return shown.size(); }
    @Override public Track getItem(int i) { return shown.get(i); }
    @Override public long getItemId(int i) { return i; }

    @Override public View getView(int position, View convertView, ViewGroup parent) {
        View v = convertView;
        if (v == null) {
            v = LayoutInflater.from(ctx).inflate(R.layout.item_picker, parent, false);
        }
        Track t = shown.get(position);
        String key = t.key();

        TextView title = v.findViewById(R.id.pTitle);
        TextView sub = v.findViewById(R.id.pSub);
        TextView dur = v.findViewById(R.id.pDur);
        ImageView thumb = v.findViewById(R.id.pThumb);
        ImageView fallback = v.findViewById(R.id.pThumbFallback);
        ImageView check = v.findViewById(R.id.pCheck);

        boolean already = inPlaylist.contains(key);
        boolean picked = selected.contains(key);

        title.setText(t.title);
        sub.setText(t.artist.isEmpty() ? "Unknown artist" : t.artist);
        dur.setText(t.durationMs > 0 ? Utils.fmtDuration(t.durationMs) : "");

        if (already) {
            // Dimmed AND checked: membership, not a pending choice. The tick is
            // neutral rather than accent so it cannot be mistaken for a
            // selection the Add button is about to act on.
            title.setAlpha(0.45f);
            sub.setAlpha(0.45f);
            dur.setAlpha(0.45f);
            thumb.setAlpha(0.45f);
            check.setAlpha(0.55f);
            check.setImageResource(R.drawable.ic_check_circle_on);
            check.setColorFilter(ThemeManager.text3(ctx));
        } else {
            title.setAlpha(1f);
            sub.setAlpha(1f);
            dur.setAlpha(1f);
            thumb.setAlpha(1f);
            check.setAlpha(1f);
            if (picked) {
                check.setImageResource(R.drawable.ic_check_circle_on);
                check.setColorFilter(accent);
            } else {
                check.setImageResource(R.drawable.ic_check_circle_off);
                check.clearColorFilter();
            }
        }

        final int pos = position;
        v.setOnClickListener(vv -> toggle(pos));

        bindThumb(t, thumb, fallback, position);
        return v;
    }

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
