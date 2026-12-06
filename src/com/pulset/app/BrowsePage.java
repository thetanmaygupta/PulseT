package com.pulset.app;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.view.ViewGroup;
import android.widget.ListView;
import android.net.Uri;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * One reusable browser: Albums, Artists, Playlists or the tracks inside one of
 * them. Opening a card replaces the current level; the in-app back arrow (and
 * the system back gesture) walks back up.
 *
 * Albums and Artists render as the same 2-column card grid, so the two sections
 * are visually identical and the only difference is the key prefix the cards
 * carry into the detail screen.
 */
public class BrowsePage extends Page {

    static final String EXTRA_MODE = "mode";
    static final String EXTRA_KEY = "key";
    static final String EXTRA_TITLE = "title";

    static final String MODE_ALBUMS = "albums";
    static final String MODE_ARTISTS = "artists";
    static final String MODE_PLAYLISTS = "playlists";
    static final String MODE_TRACKS = "tracks";

    /** Sent back when the playlist list needs rebuilding after an edit. */
    static final String ACTION_LIBRARY_CHANGED = "com.pulset.app.LIBRARY_CHANGED";

    private final String mode;
    private final String key;
    private final String title;
    private ArrayList<Track> items = new ArrayList<>();

    private ListView list;
    private AlbumGridAdapter albumGrid;
    private android.widget.GridView albumGridView;
    private TrackAdapter tracks;
    private TextView txtTitle, txtSub, txtEmpty;

    // There is deliberately NO `service` field here. One used to exist, was
    // never assigned by anything, and shadowed service() — so playFrom() read a
    // field that was permanently null and refused to start a track with
    // "Player is still starting — tap again" even while the mini player was
    // playing. Every read must go through service(), which asks the host.
    private final android.os.Handler ticker =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private ServiceConnection conn;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final AccentManager.AccentListener accentListener = color -> ui.post(this::onThemeChanged);
    private android.widget.EditText edtSearch;
    private String query = "";
    private OnlineHubView onlineHub;
    private OnlineHubView.ModeSwitcher modeSwitcher;
    private final ArrayList<TextView> onlineSectionHeaders = new ArrayList<>();
    private android.widget.FrameLayout onlineSlot;
    private boolean onlineMode = false;

    /**
     * A browser over the library, pushed into MainActivity's overlay stack.
     *
     * @param mode  albums, artists, playlists or tracks
     * @param key   for tracks: {@code al:}, {@code ar:}, {@code pl:} or the
     *              Liked Songs sentinel
     * @param title the heading a detail screen shows
     */
    BrowsePage(String mode, String key, String title) {
        super(-1);   // not a dock tab: this is a drilled-in sub-screen
        this.mode = mode == null ? MODE_ALBUMS : mode;
        this.key = key;
        this.title = title;
    }

    /** The title the navigation stack shows for this screen. */
    String title() {
        if (MODE_TRACKS.equals(mode)) {
            return title == null || title.isEmpty() ? "Tracks" : title;
        }
        return labelFor(mode);
    }

    @Override void onCreate(Activity host) {
        this.host = host;
        view = inflate(R.layout.activity_browse);

        list = view.findViewById(R.id.browseList);
        albumGrid = new AlbumGridAdapter(host);
        tracks = new TrackAdapter(host);
        txtTitle = view.findViewById(R.id.browseTitle);
        txtSub = view.findViewById(R.id.browseSub);
        txtEmpty = view.findViewById(R.id.browseEmpty);
        edtSearch = view.findViewById(R.id.browseSearch);
        if (edtSearch != null) {
            edtSearch.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
                @Override public void afterTextChanged(android.text.Editable e) {
                    query = e.toString().trim().toLowerCase(java.util.Locale.US);
                    build();
                }
            });
        }

        // back pops this screen off the stack rather than finishing a window
        view.findViewById(R.id.browseBack).setOnClickListener(v -> pop());

        view.findViewById(R.id.browseSearchBtn).setOnClickListener(v -> focusSearch());
        AnimHelper.attachPressScale(view.findViewById(R.id.browseSearchBtn));
        AnimHelper.attachPressScale(view.findViewById(R.id.browseAddBtn));
        AnimHelper.attachPressScale(view.findViewById(R.id.browseBack));

        View addBtn = view.findViewById(R.id.browseAddBtn);
        if (addBtn != null) {
            boolean playlists = MODE_PLAYLISTS.equals(mode);
            addBtn.setVisibility(playlists ? View.VISIBLE : View.GONE);
            if (playlists) addBtn.setOnClickListener(v -> promptCreatePlaylist());
        }

        // The same "+" circle serves a user playlist: create-a-list on the
        // Playlists grid, add-songs inside one list. Liked Songs is excluded —
        // it is a heart set filled from the player, not a list you curate by
        // hand, and a "+" there would promise an editor that does not exist.
        if (addBtn != null && isUserPlaylistKey()) {
            addBtn.setVisibility(View.VISIBLE);
            addBtn.setContentDescription("Add songs");
            addBtn.setOnClickListener(v -> openAddSongs());
        }

        View emptyAdd = view.findViewById(R.id.emptyPlaylistAdd);
        if (emptyAdd != null) {
            emptyAdd.setOnClickListener(v -> openAddSongs());
            AnimHelper.attachPressScale(emptyAdd);
        }

        list.setOnItemClickListener((AdapterView<?> av, View v, int pos, long id) -> {
            if (!onlineMode && MODE_TRACKS.equals(mode)) playFrom(pos);
        });

        // ORDER MATTERS: this assignment has to come BEFORE any listener is
        // attached to albumGridView. It used to sit *after* the long-press
        // listener, so that listener dereferenced a null field and the app
        // crashed with an NPE at the top of onCreate, before a single card had
        // been drawn.
        albumGridView = view.findViewById(R.id.browseGrid);
        wireGrid();

        android.widget.FrameLayout switcherSlot = view.findViewById(R.id.browseModeSwitcherSlot);
        onlineSlot = view.findViewById(R.id.browseOnlineSlot);
        if (switcherSlot != null && onlineSlot != null) {
            onlineHub = new OnlineHubView(host, 16);
            onlineHub.setOnTrackTap((t, queue, index) -> playQueue(queue, index));
            onlineSlot.addView(onlineHub.view());
            onlineSectionHeaders.clear();
            onlineSectionHeaders.addAll(onlineHub.sectionHeaders());
            applyOnlineSectionHeaderAccent(AccentManager.getAccentColor(host));
            modeSwitcher = OnlineHubView.buildModeSwitcher(host, false, this::setOnlineMode);
            modeSwitcher.setOnOnlineReselect(() -> {
                if (onlineHub != null) onlineHub.scrollToTopAndRefresh();
            });
            switcherSlot.addView(modeSwitcher.view);
            switcherSlot.setVisibility(View.GONE);
            onlineSlot.setVisibility(View.GONE);
        }

        showLoading();
        AccentManager.addListener(accentListener);
        ui.post(this::build);
    }

    private void setOnlineMode(boolean online) {
        onlineMode = online;
        if (view == null) return;
        View searchBtn = view.findViewById(R.id.browseSearchBtn);
        View addBtn = view.findViewById(R.id.browseAddBtn);
        View emptyPl = view.findViewById(R.id.emptyPlaylist);
        if (online) {
            if (onlineSlot != null) onlineSlot.setVisibility(View.VISIBLE);
            if (list != null) list.setVisibility(View.GONE);
            if (albumGridView != null) albumGridView.setVisibility(View.GONE);
            if (txtEmpty != null) txtEmpty.setVisibility(View.GONE);
            if (emptyPl != null) emptyPl.setVisibility(View.GONE);
            if (edtSearch != null) edtSearch.setVisibility(View.GONE);
            if (searchBtn != null) searchBtn.setVisibility(View.GONE);
            if (addBtn != null) addBtn.setVisibility(View.GONE);
            if (txtTitle != null) txtTitle.setText("Explore");
            if (txtSub != null) txtSub.setText("Online stream");
            int acc = AccentManager.getAccentColor(host);
            applyOnlineSectionHeaderAccent(acc);
            if (onlineHub != null) onlineHub.onActivated();
        } else {
            if (onlineSlot != null) onlineSlot.setVisibility(View.GONE);
            if (searchBtn != null) searchBtn.setVisibility(View.VISIBLE);
            if (addBtn != null) {
                boolean showAdd = MODE_PLAYLISTS.equals(mode) || isUserPlaylistKey();
                addBtn.setVisibility(showAdd ? View.VISIBLE : View.GONE);
            }
            build();
        }
    }

    /**
     * The header takes the status-bar inset.
     *
     * The rest of the page does not: the back chevron and the title are the only
     * things under the clock, and padding the whole scroll region would push
     * the grid down for no reason.
     */
    @Override void applyTopInset(int px) {
        super.applyTopInset(px);
        if (view == null) return;
        View header = view.findViewById(R.id.browseHeaderRow);
        if (header == null) return;
        header.setPadding(header.getPaddingLeft(), px,
                header.getPaddingRight(), header.getPaddingBottom());
    }

    /**
     * Sets the tail under the last card so it stops cleanly above the bar.
     *
     * <h3>The bug this fixes</h3>
     * Both scroll views carried a hard-coded {@code 132dp} bottom padding. It
     * was derived from the capsule's height, its lift and its margin — on the
     * assumption that {@code miniDock} floats OVER this page. It does not.
     * {@code pageSlot}, {@code miniDock} and {@code bottomNav} are three
     * siblings in one vertical column, so the framework already measures this
     * page to end above whichever bars are visible. The 132dp was therefore
     * inside an already-shortened list: a fixed ~132dp of empty canvas between
     * the last card and the top edge of the capsule, every time.
     *
     * <h3>What replaces it</h3>
     * {@code clearancePx} is the blank space the host leaves below the page —
     * zero, because the bars sit below it rather than over it, and non-zero if
     * a future layout floats anything. The tail is that clearance plus the 16dp
     * the brief asks for, and 16dp on its own when nothing is below the page,
     * which is a readable tail rather than a gap.
     *
     * Both scroll views are written even though only one is visible: switching
     * between the grid and the list modes does not re-inflate the page, so
     * leaving one stale would reintroduce the gap on the next mode.
     */
    @Override void applyDockClearance(int clearancePx) {
        dockClearancePx = Math.max(0, clearancePx);
        if (view == null) return;
        final int tail = Tail.px(dockClearancePx, dp(TAIL_DP));
        if (list != null) list.setPadding(list.getPaddingLeft(), list.getPaddingTop(),
                list.getPaddingRight(), tail);
        if (albumGridView != null) albumGridView.setPadding(albumGridView.getPaddingLeft(),
                albumGridView.getPaddingTop(), albumGridView.getPaddingRight(), tail);
        if (onlineHub != null) onlineHub.applyDockClearance(tail);
    }

    /** The readable tail the brief specifies, in dp. */
    static final int TAIL_DP = 16;

    private int dockClearancePx = 0;

    /** The one place the tail arithmetic lives, so a test can pin it. */
    static final class Tail {
        private Tail() { }

        /**
         * @param clearancePx space the host leaves below the page
         * @param tailPx      the page's own comfortable tail
         * @return padding to put under the last card
         */
        static int px(int clearancePx, int tailPx) {
            return Math.max(0, clearancePx) + Math.max(0, tailPx);
        }
    }

    /**
     * Applies the tail the first time the page is shown.
     *
     * {@link #applyDockClearance} is pushed by the host on every dock change,
     * but the page may be built while the capsule is already up and no toggle
     * follows. Asking once on show closes that hole without the host having to
     * remember which pages exist.
     */
    @Override void onShow() {
        super.onShow();
        if (host instanceof MainActivity) {
            applyDockClearance(((MainActivity) host).dockClearancePx());
        }
        applyOnlineSectionHeaderAccent(AccentManager.getAccentColor(host));
        // EVERY return to this page rebuilds it.
        //
        // A detail screen is pushed OVER this one and popped off again, so this
        // page's view is never recreated and build() is never called a second
        // time on its own. Anything that changed while the detail screen was on
        // top — a track removed from a playlist, a song added through the picker,
        // the like set — therefore left the grid showing the state it had when it
        // was first drawn. That is why a playlist could read "0 tracks" here and
        // list three songs one tap away.
        //
        // Rebuilding from storage on show is cheap (Playlists.load is one small
        // JSON read, the cards are rebuilt from an in-memory index) and it makes
        // "the grid agrees with the detail screen" a property of the code rather
        // than of who remembered to call a refresh.
        ui.post(this::rebuildKeepingScroll);
    }

    /**
     * build(), but only when there is a view to build into.
     *
     * <p>onShow() fires during onCreate's push as well, before the first build has
     * run; posting a rebuild then would double every grid animation on first open.
     * The flag is set by build() itself, so the two calls can never interleave into
     * two visible animations.
     */
    private boolean builtOnce;

    /**
     * Rebuilds this page if it is showing the Playlists grid.
     *
     * <p>Called by the host after anything changes playlist membership. Guarded on
     * the mode because a detail screen has no grid to refresh and rebuilding it
     * mid-tap would fight the list the person is looking at.
     */
    void refreshIfPlaylists() {
        if (!MODE_PLAYLISTS.equals(mode) || view == null) return;
        rebuildKeepingScroll();
    }

    private void rebuildKeepingScroll() {
        if (view == null || !builtOnce) return;
        // Preserve the scroll position: a rebuild that jumps the grid back to the
        // top when you pop out of a playlist and back is worse than a stale count.
        final int first = albumGridView != null && albumGridView.getVisibility() == View.VISIBLE
                ? albumGridView.getFirstVisiblePosition()
                : (list != null ? list.getFirstVisiblePosition() : 0);
        build();
        if (albumGridView != null && albumGridView.getVisibility() == View.VISIBLE) {
            albumGridView.setSelection(first);
        } else if (list != null) {
            list.setSelection(first);
        }
    }

    /** Pops this page off the host's stack with the shared fade. */
    private void pop() {
        ((MainActivity) host).popPage();
    }

    /**
     * The host owns the service connection now.
     *
     * This page used to bind its own, which was correct for a separate
     * Activity and wrong inside MainActivity: two connections to one service,
     * and an unbind that ran on the wrong lifecycle edge. The page borrows the
     * host's connection and repaints from it.
     */
    private PlayerService service() {
        return ((MainActivity) host).service();
    }

    /**
     * Insets belong to the host: the page fills pageSlot, which MainActivity
     * already insets, and the dock underneath clears the gesture bar for it.
     * This page used to set its own listener because it owned a window.
     */

    /** Brings the search field into focus with the keyboard up. */
    private void focusSearch() {
        if (edtSearch == null) return;
        edtSearch.setVisibility(android.view.View.VISIBLE);
        edtSearch.requestFocus();
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        host.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(edtSearch,
                android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
    }

    /**
     * Playing a track lands on Now Playing.
     *
     * The stack is torn down rather than left behind: the user asked to hear
     * that track, and the screen that shows what is playing is one tab away,
     * not one back-press away.
     */
    private void openPlayer() {
        ((MainActivity) host).popToRoot();
    }

    // ------------------------------------------------------------------ building

    private void showLoading() {
        txtTitle.setText(labelFor(mode));
        txtSub.setText("Reading library\u2026");
        list.setAdapter(null);
    }

    private static String labelFor(String m) {
        switch (m) {
            case MODE_ARTISTS: return "Artists";
            case MODE_PLAYLISTS: return "Playlists";
            case MODE_TRACKS: return "Tracks";
            default: return "Albums";
        }
    }

    private void build() {
        if (onlineMode) {
            int acc = AccentManager.getAccentColor(host);
            applyOnlineSectionHeaderAccent(acc);
            if (onlineHub != null) onlineHub.applyAccent(acc);
            return;
        }
        builtOnce = true;
        final ArrayList<Track> all = Database.all(host);
        if (all.isEmpty()) {
            txtTitle.setText(labelFor(mode));
            txtSub.setText("No audio indexed yet");
            // The user-playlist empty state is a SIBLING of txtEmpty, so returning
            // early without clearing it would leave "No songs yet" and the Add
            // pill showing on a library that has never been scanned — an
            // invitation to add songs from a library that has none.
            View invite = view.findViewById(R.id.emptyPlaylist);
            if (invite != null) invite.setVisibility(View.GONE);
            txtEmpty.setVisibility(View.VISIBLE);
            txtEmpty.setText("Run a scan from Settings \u203A Library, then come back.");
            return;
        }
        txtEmpty.setVisibility(View.GONE);
        if (MODE_TRACKS.equals(mode)) { buildTracks(all); return; }

        txtTitle.setText(labelFor(mode));
        // Artists render through the same GridView as Albums,
        // so the ListView is only ever used by the track detail screen.
        list.setVisibility(View.GONE);
        list.setAdapter(null);
        if (albumGridView.getAdapter() != albumGrid) albumGridView.setAdapter(albumGrid);

        if (MODE_PLAYLISTS.equals(mode)) { buildPlaylists(all); return; }


        ArrayList<AlbumGridAdapter.Card> cards = new ArrayList<>();
        boolean artists = MODE_ARTISTS.equals(mode);
        if (artists) {
            for (Library.Artist a : Library.artists(all).values()) {
                Track cover = firstOrNull(a.tracks);
                cards.add(new AlbumGridAdapter.Card("ar:" + a.name, a.name,
                        count(a.tracks.size()), a.tracks.size(), cover, R.drawable.ic_artist));
            }
        } else {
            for (Library.Album a : Library.albums(all).values()) {
                Track cover = firstOrNull(a.tracks);
                cards.add(new AlbumGridAdapter.Card("al:" + a.name, a.name, a.artist,
                        a.tracks.size(), cover, R.drawable.ic_note, true));
            }
            for (Playlists.SavedAlbum sa : Playlists.loadSavedOnlineAlbums(host)) {
                if (sa == null || sa.browseId.isEmpty()) continue;
                OnlineCatalogClient.AlbumCard oc = sa.toAlbumCard();
                cards.add(new AlbumGridAdapter.Card(
                        "onl_al:" + sa.browseId,
                        sa.title.isEmpty() ? "Online Album" : sa.title,
                        sa.artist.isEmpty() ? "Online Album" : sa.artist,
                        0, null, R.drawable.ic_album_round, false,
                        sa.artworkUrl, oc));
            }
        }
        // The unit HAS to follow the mode. Both branches used to fall through to
        // "album", which is why the Artists header read "189 albums · 128 tracks".
        if (artists) showCards(all, cards, "artist", "artists");
        else showCards(all, cards, "album", "albums");
    }

    /**
     * The Playlists screen: Liked Songs pinned first, then the user's lists,
     * then a New Playlist tile.
     *
     * Liked Songs is rebuilt from the hearts on every visit rather than stored,
     * so it can never disagree with the like button.
     */
    private void buildPlaylists(ArrayList<Track> all) {
        java.util.HashSet<String> liked = MainActivity.likedSet(host);
        ArrayList<AlbumGridAdapter.Card> cards = new ArrayList<>();
        // a null key marks the synthesised Liked Songs list
        // The cover is the FIRST TRACK THAT RESOLVES, not the first key.
        //
        // This is the crash that was reported here. `liked` is a set of keys and
        // tracksForKeySet() resolves them against the scanned library — so a
        // non-empty heart set on a library that has not been scanned yet, or that
        // has since lost/renamed those files, resolves to an EMPTY list. Tested
        // for `liked.isEmpty()` and then calling .get(0) was checking the wrong
        // collection: the set had content, the resolved list did not, and the card
        // threw IndexOutOfBoundsException while the Playlists grid was building.
        ArrayList<Track> likedTracks = Playlists.tracksForKeySet(host, liked);
        cards.add(new AlbumGridAdapter.Card(LIKED_KEY, "Liked Songs",
                count(liked.size()), liked.size(),
                firstOrNull(likedTracks),
                R.drawable.ic_heart_filled));
        for (final Playlists.Playlist p : Playlists.load(host)) {
            ArrayList<Track> inList = Playlists.tracks(host, p);
            // BOTH the count and the cover now come from `inList` — the same
            // resolved list the detail screen shows. They used to come from two
            // different places: the cover from inList, the count from p.size().
            //
            // p.size() is the number of STORED KEYS. inList.size() is the number
            // of keys that actually resolve to a track in the current scan. They
            // agree until they don't — a file that has not been indexed yet, a key
            // written by an older build, a rename — and when they disagree the
            // grid says "3 tracks" (or "0 tracks") while the detail screen lists a
            // different number. That is the reported mismatch, and the fix is not
            // to make the two agree by luck: it is to read ONE list and use it for
            // both numbers.
            int resolved = inList.size();
            cards.add(new AlbumGridAdapter.Card(PLAYLIST_PREFIX + p.name, p.name,
                    count(resolved), resolved,
                    firstOrNull(inList), R.drawable.ic_playlist));
        }
        albumGrid.setData(cards);
        albumGridView.setVisibility(View.VISIBLE);
        AnimHelper.animateListIn(albumGridView);
        txtEmpty.setVisibility(View.GONE);
        txtSub.setText(cards.size() + (cards.size() == 1 ? " list" : " lists")
                + " \u00B7 " + count(all.size()));
    }

    /**
     * The cover for a list: its first track, or null when it has none.
     *
     * <h3>One definition, because there were four</h3>
     * Every card in this page takes its artwork from the first track of the list
     * it represents, and each of those four call sites used to do its own
     * {@code x.isEmpty() ? null : x.get(0)}. Three of them were right and one was
     * not — the Liked Songs one tested the key set for emptiness and then indexed
     * the RESOLVED track list, which is a different collection and can be empty
     * while the set is not. Routing all four through this method means the
     * question "is there a first track?" is answered in exactly one place, and
     * that place cannot be asked about the wrong collection.
     */
    private static Track firstOrNull(java.util.List<Track> list) {
        if (list == null || list.isEmpty()) return null;
        return list.get(0);
    }

    /** The synthesised Liked Songs entry, distinguishable from a real list. */
    private static final String LIKED_KEY = "liked:__all";
    private static final String PLAYLIST_PREFIX = "pl:";

    /**
     * Filters, sorts and paints one card grid for any of the three sections.
     *
     * @param unit  singular noun for the subtitle ("album", "artist")
     * @param units plural noun
     */
    private void showCards(ArrayList<Track> all, ArrayList<AlbumGridAdapter.Card> cards,
                           String unit, String units) {
        if (!query.isEmpty()) {
            ArrayList<AlbumGridAdapter.Card> kept = new ArrayList<>();
            for (AlbumGridAdapter.Card c : cards) {
                if (c.title != null
                        && c.title.toLowerCase(java.util.Locale.US).contains(query)) {
                    kept.add(c);
                }
            }
            cards = kept;
        }
        // every section is alphabetical: with the sort button gone there is no
        // longer any way to ask for another order, and A–Z is the one that
        // makes a grid of covers scannable
        java.util.Collections.sort(cards,
                (x, y) -> x.title == null || y.title == null ? 0
                        : x.title.compareToIgnoreCase(y.title));

        albumGrid.setData(cards);
        // 2-column grids get the same fade-and-rise as lists: the effect is on
        // the child views, so a grid animates exactly like a list
        AnimHelper.animateListIn(albumGridView);
        boolean empty = cards.isEmpty();
        albumGridView.setVisibility(empty ? View.GONE : View.VISIBLE);
        txtEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty && !query.isEmpty()) {
            txtEmpty.setText("No " + unit + " matches \u201C" + query + "\u201D");
        } else if (empty) {
            txtEmpty.setText("Nothing here yet");
        }
        // "189 artists · 128 tracks" — the count is the number of CARDS, i.e.
        // artists for that grid, which is why it must never say "albums" here
        txtSub.setText(cards.size() + " " + (cards.size() == 1 ? unit : units)
                + " \u00B7 " + count(all.size()));
    }

    private void buildTracks(ArrayList<Track> all) {
        String showTitle = title == null || title.isEmpty() ? "Tracks" : title;
        txtTitle.setText(showTitle);
        list.setVisibility(View.VISIBLE);
        txtEmpty.setVisibility(View.GONE);
        list.setAdapter(tracks);

        ArrayList<Track> shown = new ArrayList<>();
        if (key != null) {
            if (key.startsWith("al:")) {
                String body = key.substring(3);
                int bar = body.lastIndexOf('|');
                String album = bar > 0 ? body.substring(0, bar) : body;
                // albums now merge by title, so the detail screen must too
                for (Track t : all) {
                    String name = Library.albumNameFor(t);
                    if (name.equalsIgnoreCase(album)) shown.add(t);
                }
            } else if (key.startsWith("ar:")) {
                // same split + normalise matcher that built the list, so
                // "A. R. Rahman" shows every track he is credited on
                String artist = key.substring(3);
                for (Track t : all) if (Library.creditedTo(t, artist)) shown.add(t);
            } else if (key.startsWith(PLAYLIST_PREFIX)) {
                String name = key.substring(PLAYLIST_PREFIX.length());
                for (Playlists.Playlist p : Playlists.load(host)) {
                    if (p.name.equals(name)) { shown.addAll(Playlists.tracks(host, p)); break; }
                }
            } else if (LIKED_KEY.equals(key)) {
                shown.addAll(Playlists.tracksForKeySet(host, MainActivity.likedSet(host)));
            }
        } else {
            shown.addAll(all);
        }
        // The user-playlist empty state replaces the blank canvas AND the empty
        // caption line: "Nothing here yet" with no way forward is the screen this
        // round exists to remove. Every other mode keeps the caption.
        // ------------------------------------------------------------------
        // One rule for every detail list: All songs, an album, an artist, a
        // playlist and Liked Songs all pass through here, and the empty state is
        // shown on EMPTINESS ALONE.
        //
        // It used to be gated on `isUserPlaylistKey() && shown.isEmpty()`, which
        // meant an album or artist that matched nothing rendered the list view as
        // visible with zero rows and the "Nothing here yet" caption floating 60dp
        // down the screen — a blank canvas with a caption, and in the playlist
        // case the invite block left GONE while txtEmpty stayed VISIBLE. Two
        // containers, two conditions, one of them wrong.
        //
        // Now: exactly one of the three surfaces is visible at any time.
        //   shown.isEmpty() -> the empty block (the invite pill appears only when
        //                      the list is one you can add to)
        //   otherwise       -> the list, and both empty surfaces are GONE.
        // ------------------------------------------------------------------
        final boolean none = shown.isEmpty();
        View emptyState = view.findViewById(R.id.emptyPlaylist);
        View emptyAdd = view.findViewById(R.id.emptyPlaylistAdd);
        if (emptyAdd != null) {
            // Liked Songs and album/artist detail have no picker to open, so the
            // pill is not offered there; the block then reads as a plain caption.
            emptyAdd.setVisibility(isUserPlaylistKey() ? View.VISIBLE : View.GONE);
        }
        if (emptyState != null) {
            emptyState.setVisibility(none ? View.VISIBLE : View.GONE);
            txtEmpty.setVisibility(none && !isUserPlaylistKey() ? View.VISIBLE : View.GONE);
            list.setVisibility(none ? View.GONE : View.VISIBLE);
        } else {
            txtEmpty.setVisibility(none ? View.VISIBLE : View.GONE);
        }

        items = shown;
        final PlayerService svc = service();
        Track playingNow = svc == null ? null : svc.current();
        tracks.setData(items, playingNow == null ? null : playingNow.key(),
                svc != null && svc.isPlaying());

        // One place builds the options hookup for all four detail lists —
        // album, artist, playlist and Liked Songs — because they are all this
        // same adapter on this same ListView. Only the Remove row differs, and
        // that is decided by what this page's key says it is looking at.
        final TrackOptions.Remote remote = remoteFor();
        tracks.setRemote(remote);
        tracks.setOnOptions((t, longPress) -> TrackOptions.show(
                host, t, remote, tr -> removeFromList(t, remote)));
        // The row plays ITSELF, through the same door the item click uses, so a
        // row that has lost its item-click (see TrackAdapter.OnRowTap) still
        // plays and both paths cannot disagree about which track was pressed.
        tracks.setOnRowTap(this::playTrack);
        txtSub.setText(shown.size() + (shown.size() == 1 ? " track" : " tracks"));
        if (isUserPlaylistKey() && shown.isEmpty()) {
            txtSub.setText("Empty playlist");   // a count of 0 reads as a bug
        }

        // The section icon that used to sit in the header here is gone: the
        // header is now chevron-then-title on every screen, as in Library and
        // Profile. iconFor() still serves the grid tiles.
    }

    /**
     * What this detail list is, for the Remove row.
     *
     * {@code al:} and {@code ar:} are library views: the track is in them
     * because of its own tags, and there is nothing to remove it from.
     * {@code pl:} is a user playlist and {@link #LIKED_KEY} is the heart set —
     * both are memberships that can be given up.
     */
    /**
     * True when this page is a playlist the person can edit.
     *
     * <p>Liked Songs is excluded on purpose: {@code liked()} is a Remote that can
     * remove, but there is no membership to ADD through a picker — a track joins
     * it by being hearted — so it gets no "+".
     */
    private boolean isUserPlaylistKey() {
        return key != null && key.startsWith(PLAYLIST_PREFIX);
    }

    /** The playlist's name, or null when this page is not a user playlist. */
    private String playlistName() {
        return isUserPlaylistKey() ? key.substring(PLAYLIST_PREFIX.length()) : null;
    }

    /**
     * Opens the picker, and rebuilds this page when it closes with an add.
     *
     * <p>The rebuild is the whole point of the callback: the playlist's cover is
     * its first track and its count is a heading, so both are stale the instant
     * the picks are written. build() re-reads from storage, which is why the
     * cover and the count are right without any of it being patched here.
     */
    private void openAddSongs() {
        String name = playlistName();
        if (name == null) return;
        ((MainActivity) host).showAddSongsSheet(name, this::build);
    }

    private TrackOptions.Remote remoteFor() {
        if (key == null) return TrackOptions.Remote.LIBRARY;
        if (LIKED_KEY.equals(key)) return TrackOptions.Remote.liked();
        if (key.startsWith(PLAYLIST_PREFIX)) {
            return TrackOptions.Remote.playlist(key.substring(PLAYLIST_PREFIX.length()));
        }
        return TrackOptions.Remote.LIBRARY;
    }

    /**
     * Takes a track out of the list it was opened from.
     *
     * <h3>This deletes nothing from the device</h3>
     * It edits a membership: the key comes out of a playlist's list, or out of
     * the liked set. The audio file, its tags and its location on disk are all
     * untouched, and PulseT holds no permission that could change them. The
     * sheet's row is named after the list for exactly this reason — "Remove from
     * playlist" says what it does, and "Delete" would not.
     */
    private void removeFromList(Track t, TrackOptions.Remote remote) {
        if (t == null || remote == null || !remote.removable()) return;
        if (remote.liked) {
            MainActivity.unlike(host, t);
        } else {
            Playlists.removeTrack(host, remote.playlist, t.key());
        }
        // Rebuild from storage rather than mutating `items`: the list is a
        // derived view of the playlist, and editing the view would leave the
        // stored list and the screen disagreeing until the next visit.
        ui.post(this::build);
    }

    // ------------------------------------------------------------------ playlists

    /**
     * Attaches the grid's tap and long-press handlers.
     *
     * Every lookup here is guarded. The crash this fixes was an unguarded
     * listener attached to a field that had not been assigned yet; the guard is
     * the belt to the reordering's braces, so a future edit that moves the
     * assignment again degrades to "long-press does nothing" instead of killing
     * the screen on entry.
     */
    private void wireGrid() {
        if (albumGridView == null) return;

        // tap a card: open its detail screen
        albumGridView.setOnItemClickListener((AdapterView<?> av, View v, int pos, long id) -> {
            if (albumGrid == null) return;
            AlbumGridAdapter.Card c = albumGrid.getItem(pos);
            if (c == null || c.key == null) return;
            if (c.onlineAlbum != null && host instanceof MainActivity) {
                ((MainActivity) host).pushAlbum(c.onlineAlbum);
                return;
            }
            if (c.key.startsWith("al:") && host instanceof MainActivity) {
                ((MainActivity) host).pushLocalAlbum(c.key, c.title);
                return;
            }
            ((MainActivity) host).pushBrowse(MODE_TRACKS, c.key, c.title);
        });

        // long-press a user playlist card to rename or delete it. Liked Songs is
        // synthesised and pinned first, so it is deliberately excluded.
        albumGridView.setOnItemLongClickListener((AdapterView<?> av, View v, int pos, long id) -> {
            if (albumGrid == null) return false;
            AlbumGridAdapter.Card c = albumGrid.getItem(pos);
            if (c == null || c.key == null) return false;
            if (LIKED_KEY.equals(c.key)) {
                toasts("Liked Songs cannot be renamed");
                return true;
            }
            if (!c.key.startsWith(PLAYLIST_PREFIX)) return false;
            showPlaylistActions(c.title);
            return true;
        });
    }

    private void toasts(String msg) {
        android.widget.Toast.makeText(host, msg, android.widget.Toast.LENGTH_SHORT).show();
    }

    // ---------------------------------------------------------------- sheets
    //
    // These three used to be AlertDialogs. AlertDialog on this app is always
    // wrong: its window is the platform's grey slab with square corners, a
    // title in the platform's own type, and buttons in the platform's own
    // colour — none of which is #16161B, 24dp, Jost, or the accent. Every other
    // panel in PulseT is a SheetKit sheet that meets the bottom edge and shares
    // one drag gesture, so these were the only three screens that looked like
    // they belonged to a different app.
    //
    // They now build with the same kit. The geometry, the grabber, the surface
    // and the dismiss gesture are the kit's; what is local here is only the
    // content, which is the one thing that genuinely differs between them.

    /** The active accent, read at build time so a sheet always opens current. */
    private int accent() {
        return AccentManager.getAccentColor(host);
    }

    /** A sheet panel with the kit's grabber and a title, ready for content. */
    private LinearLayout sheetPanel(String title) {
        LinearLayout col = SheetKit.panel(host);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackground(SheetKit.surface(host));
        col.setPadding(dp(18), 0, dp(18), dp(16));
        // The kit's real handle: 36x4dp #484852, a 48dp touch target, and the
        // drag target for swipe-to-dismiss. A sheet that draws its own pill is
        // a sheet that will drift from the other fourteen.
        col.addView(SheetKit.header(host));

        TextView t = new TextView(host);
        t.setText(title);
        t.setTextSize(17f);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(ThemeManager.text(host));
        t.setIncludeFontPadding(false);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = dp(14);
        t.setLayoutParams(tlp);
        col.addView(t);
        return col;
    }

    /**
     * The dark input field.
     *
     * <p>#1E1E24 with 12dp corners — one step above the sheet's #16161B so the
     * field reads as a well rather than a line, and quiet enough that the accent
     * pill under it is obviously the thing to press.
     */
    private android.widget.EditText sheetInput(String text, String hint) {
        android.widget.EditText input = new android.widget.EditText(host);
        if (text != null) input.setText(text);
        input.setHint(hint);
        input.setSingleLine(true);
        input.setTextSize(15f);
        input.setTextColor(ThemeManager.text(host));
        input.setHintTextColor(ThemeManager.text3(host));
        input.setIncludeFontPadding(false);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        g.setColor(0xFF1E1E24);
        g.setStroke(dp(1), 0x22FFFFFF);
        input.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        input.setLayoutParams(lp);
        return input;
    }

    /** The accent-filled action pill at the foot of a sheet. */
    private TextView sheetPill(String label, Runnable onClick) {
        TextView pill = new TextView(host);
        pill.setText(label);
        pill.setTextSize(14f);
        pill.setTypeface(Utils.font(host, Utils.JOST_MEDIUM));
        pill.setGravity(android.view.Gravity.CENTER);
        pill.setTextColor(ThemeManager.onAccentFor(host, accent()));
        pill.setIncludeFontPadding(false);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(24));
        g.setColor(accent());
        pill.setBackground(g);
        pill.setPadding(dp(18), dp(14), dp(18), dp(14));
        pill.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pill.setClickable(true);
        AnimHelper.attachPressScale(pill);
        pill.setOnClickListener(v -> onClick.run());
        return pill;
    }

    /** A 52dp row inside a sheet: bold label, optional trailing caption. */
    private LinearLayout sheetAction(String label, String trailing, int color,
                                     Runnable onClick) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), 0, dp(6), 0);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        row.setClickable(true);
        row.setFocusable(false);
        row.setBackground(pressableRow());

        TextView t = new TextView(host);
        t.setText(label);
        t.setTextSize(14.5f);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        row.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (trailing != null) {
            TextView c = new TextView(host);
            c.setText(trailing);
            c.setTextSize(12f);
            c.setTextColor(ThemeManager.text3(host));
            c.setIncludeFontPadding(false);
            row.addView(c);
        }
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    /** A 1dp hairline between rows, inset to the text column. */
    private View sheetDivider() {
        View v = new View(host);
        v.setBackgroundColor(0x14FFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.leftMargin = dp(6);
        v.setLayoutParams(lp);
        return v;
    }

    /** A rounded pressed state for a sheet row, in the app's own vocabulary. */
    private android.graphics.drawable.StateListDrawable pressableRow() {
        android.graphics.drawable.StateListDrawable sd =
                new android.graphics.drawable.StateListDrawable();
        GradientDrawable on = new GradientDrawable();
        on.setCornerRadius(dp(12));
        on.setColor(0x14FFFFFF);
        GradientDrawable off = new GradientDrawable();
        off.setCornerRadius(dp(12));
        off.setColor(Color.TRANSPARENT);
        sd.addState(new int[]{android.R.attr.state_pressed}, on);
        sd.addState(new int[0], off);
        return sd;
    }

    /** Presents a sheet through the one presenter, and clears local state on close. */
    private void presentSheet(LinearLayout panel) {
        dismissSheet();
        final int token = ++sheetToken;
        playlistSheet = SheetKit.show((Activity) host, panel, null, null, 0.7f,
                () -> { if (sheetToken == token) playlistSheet = null; });
    }

    /** The open playlist sheet, so a rename can replace it rather than stack on it. */
    private android.app.AlertDialog playlistSheet;
    private int sheetToken;

    /** Closes the playlist sheet if one is open. */
    private void dismissSheet() {
        android.app.AlertDialog d = takeSheet();
        if (d != null) d.dismiss();
    }

    /**
     * Slides the open sheet away, then runs {@code after} once it is gone.
     *
     * <p>The counterpart of {@link #dismissSheet()} for taps that DO something.
     * A plain dismiss removes the window between two frames, so the delete
     * happened while the confirmation panel was still the topmost thing on
     * screen, and the grid rebuilt underneath it — which reads as "I tapped
     * delete and the sheet froze". Here the panel leaves first (the same 180ms
     * slide a swipe gives it) and the caller's work runs from the end-action,
     * on the surface the person can actually see.
     */
    private void closeSheetThen(Runnable after) {
        // take() is the one place that names the type a second time, and it is
        // the field's own declaration site — see the guard in RoundAKTest.
        SheetKit.close(takeSheet(), after);
    }

    /** The open sheet, cleared from the field, or null. */
    private android.app.AlertDialog takeSheet() {
        android.app.AlertDialog d = playlistSheet;
        playlistSheet = null;
        return d;
    }

    /** Slides the open sheet away with nothing to do afterwards. */
    private void closeSheet() {
        closeSheetThen(null);
    }

    /**
     * Asks for a name and creates the playlist.
     *
     * The grid is rebuilt from scratch (ui.post(this::build)) rather than
     * patched, so the subtitle count and the new tile can never disagree.
     */
    private void promptCreatePlaylist() {
        final LinearLayout panel = sheetPanel("New playlist");
        final android.widget.EditText input = sheetInput(null, "Playlist name");
        panel.addView(input);
        panel.addView(sheetPill("Create", () -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                input.setError("Give the playlist a name");
                return;
            }
            Playlists.create(host, name);
            dismissSheet();
            toasts("Created " + name);
            ui.post(this::build);
        }));
        presentSheet(panel);
        // Auto-focused, with the keyboard up: the sheet exists to ask one
        // question and the answer is typing, so making the person tap the field
        // first is a step that only exists to be a step.
        input.requestFocus();
        input.post(() -> {
            android.view.inputmethod.InputMethodManager ime =
                    (android.view.inputmethod.InputMethodManager)
                            host.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (ime != null) ime.showSoftInput(input,
                    android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
    }

    /**
     * Rename or delete a user playlist.
     *
     * <p>Opened by long-pressing a card. The header carries the count as well as
     * the name because the two questions this sheet answers — "is this the list
     * I think it is" and "did I mean to keep it" — are both about identifying
     * the thing under your finger.
     */
    private void showPlaylistActions(final String name) {
        final LinearLayout panel = sheetPanel(name);

        int count = 0;
        for (Playlists.Playlist pl : Playlists.load(host)) {
            if (pl.name.equals(name)) { count = Playlists.tracks(host, pl).size(); break; }
        }
        TextView sub = new TextView(host);
        sub.setText(count + (count == 1 ? " track" : " tracks"));
        sub.setTextSize(12f);
        sub.setTextColor(ThemeManager.text2(host));
        sub.setIncludeFontPadding(false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.bottomMargin = dp(10);
        sub.setLayoutParams(slp);
        panel.addView(sub);

        panel.addView(sheetAction("Rename", null, ThemeManager.text(host),
                () -> { dismissSheet(); promptRenamePlaylist(name); }));
        panel.addView(sheetDivider());
        // Soft crimson, not the accent: deleting is the one row on this sheet
        // that destroys something, and it must not be the colour the app uses to
        // mean "this is on" everywhere else.
        panel.addView(sheetAction("Delete playlist", null, 0xFFE5484D,
                () -> { dismissSheet(); promptDeletePlaylist(name); }));

        presentSheet(panel);
    }

    /** The rename sheet, matching the create sheet exactly. */
    private void promptRenamePlaylist(final String oldName) {
        final LinearLayout panel = sheetPanel("Rename playlist");
        final android.widget.EditText input = sheetInput(oldName, "Playlist name");
        input.setSelection(input.getText().length());
        panel.addView(input);
        panel.addView(sheetPill("Save", () -> {
            String next = input.getText().toString().trim();
            if (next.isEmpty()) { input.setError("Give the playlist a name"); return; }
            if (next.equals(oldName)) { dismissSheet(); return; }
            if (!Playlists.rename(host, oldName, next)) {
                input.setError("A playlist with that name already exists");
                return;
            }
            dismissSheet();
            toasts("Renamed to " + next);
            ui.post(this::build);
        }));
        presentSheet(panel);
        input.requestFocus();
        input.setSelection(input.getText().length());
        input.post(() -> {
            android.view.inputmethod.InputMethodManager ime =
                    (android.view.inputmethod.InputMethodManager)
                            host.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (ime != null) ime.showSoftInput(input,
                    android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
    }

    /**
     * Delete, confirmed.
     *
     * <p>A confirm step and not a single tap: the row above it is Rename, and a
     * fat-finger between the two must not be able to empty a list. The copy says
     * plainly that the files are untouched, because that is the fear the word
     * "delete" creates in a music player.
     */
    private void promptDeletePlaylist(final String name) {
        final LinearLayout panel = sheetPanel("Delete \u201C" + name + "\u201D?");

        TextView msg = new TextView(host);
        msg.setText("The playlist is removed. The songs themselves are not affected.");
        msg.setTextSize(13f);
        msg.setTextColor(ThemeManager.text2(host));
        msg.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.bottomMargin = dp(16);
        msg.setLayoutParams(mlp);
        panel.addView(msg);

        TextView del = sheetPill("Delete playlist", () -> {
            // ORDER: delete, close, THEN rebuild.
            //
            // This used to build() on a ui.post while dismissSheet() was still
            // tearing the dialog down. build() re-reads Playlists from storage
            // and repopulates the grid behind the panel, so on a large playlist
            // the grid could finish rebuilding and repaint underneath a sheet
            // that had not left — the panel sat over the screen for as long as
            // the rebuild took. Closing by sliding and rebuilding in the
            // end-action makes the panel's exit the first thing that happens,
            // and the grid the last.
            Playlists.delete(host, name);
            closeSheetThen(() -> {
                toasts("Deleted " + name);
                build();
            });
        });
        // The destructive pill carries the crimson, not the accent.
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(24));
        g.setColor(0xFFE5484D);
        del.setBackground(g);
        del.setTextColor(0xFFFFF5F5);
        panel.addView(del);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(8);
        TextView cancel = sheetPill("Cancel", this::dismissSheet);
        GradientDrawable cg = new GradientDrawable();
        cg.setCornerRadius(dp(24));
        cg.setColor(0x1AFFFFFF);
        cg.setStroke(dp(1), 0x22FFFFFF);
        cancel.setBackground(cg);
        cancel.setTextColor(ThemeManager.text(host));
        cancel.setLayoutParams(clp);
        panel.addView(cancel);

        presentSheet(panel);
    }

    /**
     * Follows a Dynamic-accent change.
     *
     * <h3>Why this page needs its own hook</h3>
     * {@code MainActivity.applyAccent()} repaints the Now Playing chrome and
     * hands the new colour to the LIBRARY adapter — the one on the library tab.
     * The adapters on these pages are separate instances, so a cover-driven
     * accent pushed while an album or a playlist was open repainted everything
     * underneath it and left the visible list on the previous track's colour:
     * the playing title and its bars stayed amber over a list that had become
     * violet. This is the missing half of that call.
     *
     * <p>The rows are NOT rebuilt: the adapter caches its colour in a field and
     * {@code setAccent()} re-binds the visible views, so this is a repaint rather
     * than a re-scan. Rebuilding here would also reset the scroll position every
     * time a track ended.
     */
    @Override void onThemeChanged() {
        if (tracks == null) return;
        int acc = AccentManager.getAccentColor(host);
        tracks.setAccent(AccentManager.getAccentColor(host));
        applyOnlineSectionHeaderAccent(acc);
        if (modeSwitcher != null) modeSwitcher.refreshAccent(acc);
        if (onlineHub != null) onlineHub.applyAccent(acc);
        if (playlistSheet != null) {
            // An open sheet drew its accent pill with the old colour; closing it
            // is the honest answer, because the alternative is a half-repainted
            // sheet and there is no state in these three panels worth preserving.
            dismissSheet();
        }
    }

    private void applyOnlineSectionHeaderAccent(int currentAccentColor) {
        int acc = currentAccentColor != 0 ? currentAccentColor : 0xFFF5A623;
        for (TextView header : onlineSectionHeaders) {
            if (header != null) header.setTextColor(acc);
        }
    }

    @Override void onDestroy() {
        AccentManager.removeListener(accentListener);
        super.onDestroy();
    }

    /** A page leaving the screen cannot leave a sheet floating over the last one. */
    @Override void onHide() {
        dismissSheet();
        super.onHide();
    }

    private int iconFor(String k) {
        if (k == null) return R.drawable.ic_library_round;
        if (k.startsWith("al:")) return R.drawable.ic_album_round;
        if (k.startsWith("ar:")) return R.drawable.ic_artist;
        return R.drawable.ic_library_round;
    }

    private static String count(int n) {
        return n + (n == 1 ? " track" : " tracks");
    }

    private static Uri firstArt(ArrayList<Track> list) {
        for (Track t : list) if (t.artworkUri != null) return t.artworkUri;
        return null;
    }

    // ------------------------------------------------------------------ actions

    /**
     * Starts a tapped track.
     *
     * The tap resolves the service at click time rather than caching it at bind
     * time. A cached copy goes stale the moment the process is recreated
     * without the page, and a stale copy is exactly what made this button lie
     * about the player being "still starting".
     */
    /**
     * Plays one row, in the context of the list it is sitting in.
     *
     * <p>The position is resolved from the TRACK, not taken from the row, so it
     * cannot be off by one after a filter or a rebuild — and if the track is no
     * longer in the list the queue is replaced at index 0 rather than silently
     * playing whatever moved into that slot.
     */
    void syncOnlinePlayhead() {
        if (onlineHub != null) onlineHub.syncPlayhead();
    }

    void syncOnlinePlaylists() {
        applyOnlineSectionHeaderAccent(AccentManager.getAccentColor(host));
        if (onlineHub != null) onlineHub.refreshOnlinePlaylists();
    }

    void setModeSwitcherVisible(boolean visible) {
        if (view == null) return;
        View switcherSlot = view.findViewById(R.id.browseModeSwitcherSlot);
        if (switcherSlot != null) {
            switcherSlot.setVisibility(View.GONE);
        }
    }

    private void playTrack(Track t) {
        if (t == null) return;
        if (onlineMode) {
            ArrayList<Track> onlineRows = onlineHub != null
                    ? onlineHub.items() : new ArrayList<>();
            int pos = -1;
            for (int i = 0; i < onlineRows.size(); i++) {
                if (onlineRows.get(i).key().equals(t.key())) {
                    pos = i;
                    break;
                }
            }
            if (pos < 0) {
                onlineRows.add(0, t);
                pos = 0;
            }
            playQueue(onlineRows, pos);
            return;
        }
        int pos = -1;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).key().equals(t.key())) { pos = i; break; }
        }
        if (pos < 0) pos = 0;
        if (t.isOnline || (t.videoId != null && !t.videoId.isEmpty())) {
            playQueue(items, pos);
            return;
        }
        playFrom(pos);
    }

    static List<Track> filterOnlineTeasers(List<Track> candidates) {
        return OnlineCatalogClient.filterTeasers(candidates);
    }

    static List<Track> resolveOnlineCandidates(List<Track> candidates, long expectedDurationMs) {
        return OnlineCatalogClient.rankByExpectedDuration(candidates, expectedDurationMs);
    }

    static Track selectBestOnlineTrack(List<Track> candidates, long expectedDurationMs) {
        return OnlineCatalogClient.selectBestTrackMatch(candidates, expectedDurationMs);
    }

    void playQueue(List<Track> queue, int index) {
        if (queue == null || queue.isEmpty()) return;
        int pos = Math.max(0, Math.min(index, queue.size() - 1));
        Track target = queue.get(pos);
        if (target != null && (target.isOnline
                || (target.videoId != null && !target.videoId.isEmpty()))) {
            List<Track> resolvedQueue = filterOnlineTeasers(queue);
            int resolvedPos = resolvedQueue.indexOf(target);
            if (resolvedPos < 0) {
                resolvedQueue = queue;
                resolvedPos = pos;
            }
            if (host instanceof MainActivity) {
                ((MainActivity) host).playQueue(resolvedQueue, resolvedPos);
            }
            return;
        }
        final PlayerService svc = service();
        if (svc == null) {
            if (txtSub != null) txtSub.setText("Player is still starting \u2014 tap again");
            return;
        }
        svc.setQueue(new ArrayList<>(queue), pos, title == null ? "Library" : title, true, 0);
        Compat.sendToSelf(host, ACTION_LIBRARY_CHANGED);
        openPlayer();
    }

    private void playFrom(int pos) {
        if (pos < 0 || pos >= items.size()) return;
        final PlayerService svc = service();
        if (svc == null) {
            // Genuinely not bound yet. Say so once and stop — the next tap will
            // succeed because bindService() completes in milliseconds.
            txtSub.setText("Player is still starting \u2014 tap again");
            return;
        }
        ArrayList<Track> queue = new ArrayList<>(items);
        svc.setQueue(queue, pos, title == null ? "Library" : title, true, 0);
        Compat.sendToSelf(host, ACTION_LIBRARY_CHANGED);
        openPlayer();
    }
}
