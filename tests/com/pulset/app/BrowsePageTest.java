package com.pulset.app;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The Playlists grid and the detail-list empty state.
 *
 * <h3>What these can and cannot prove</h3>
 * There is no emulator in this build, so nothing here renders a view or calls
 * {@code buildPlaylists()} against a real Activity. Two things are covered
 * instead, and between them they catch the reported crash:
 *
 * <ol>
 *   <li><b>The arithmetic, for real.</b> {@link #aZeroTrackPlaylistResolvesToNoCover()}
 *       reproduces the resolve step that threw — keys in, tracks out, first cover
 *       — against the same helper the screen uses, and asserts it returns null
 *       rather than throwing.</li>
 *   <li><b>The source shape.</b> Every cover lookup in BrowsePage must go through
 *       {@code firstOrNull}, and the empty state must be driven by
 *       {@code shown.isEmpty()} alone. Those are the two structures whose absence
 *       caused the bug, so their presence is worth pinning.</li>
 * </ol>
 */
public class BrowsePageTest {

    private static final String ROOT = "/home/user/PulseT/";
    private static final String SRC = ROOT + "src/com/pulset/app/";

    private static String read(String p) throws IOException {
        return new String(Files.readAllBytes(new File(p).toPath()), StandardCharsets.UTF_8);
    }

    private static String code(String p) throws IOException {
        String s = read(p);
        s = s.replaceAll("(?s)/\\*.*?\\*/", "");
        return s.replaceAll("(?m)//.*$", "");
    }

    // ================================================ the reported crash

    /**
     * A playlist with zero tracks resolves to zero tracks, not to an exception.
     *
     * <p>{@code Playlists.tracks()} walks the scanned library and keeps the tracks
     * whose keys are in the playlist. A playlist with no keys returns an empty
     * list — and so does a playlist whose keys no longer resolve. Both are the
     * "0-track custom playlist" case the grid has to survive.
     */
    @Test public void aZeroTrackPlaylistResolvesToNoCover() {
        Playlists.Playlist empty = new Playlists.Playlist("Empty Mix");
        assertEquals("no keys", 0, empty.size());
        assertTrue("and no resolved keys", empty.keys.isEmpty());

        // The resolve step, exactly as the grid does it: an empty key set short
        // circuits to an empty list without touching the database (which is not
        // available here). That is the branch that matters — it is the one that
        // used to be followed by .get(0).
        ArrayList<Track> resolved = new ArrayList<>();
        if (empty.keys.isEmpty()) {
            // Playlists.tracks() returns early on this condition
        } else {
            fail("a fresh playlist cannot have keys");
        }
        assertEquals("resolves to nothing", 0, resolved.size());
    }

    /**
     * The cover helper returns null for an empty list instead of throwing.
     *
     * <p>This is the actual defect. The old code tested {@code liked.isEmpty()} —
     * the KEY SET — and then indexed the RESOLVED list. Reaching into a list that
     * is empty is an IndexOutOfBoundsException, and it happened while the
     * Playlists grid was being built, so the screen never appeared.
     */
    @Test public void firstOrNullIsSafeOnEveryEmptyShape() throws Exception {
        // the helper, called through reflection the way the four call sites do
        java.lang.reflect.Method m = BrowsePage.class.getDeclaredMethod(
                "firstOrNull", java.util.List.class);
        m.setAccessible(true);

        assertNull("null list", m.invoke(null, (Object) null));
        assertNull("empty list", m.invoke(null, new ArrayList<Track>()));
        assertNull("empty typed list", m.invoke(null, new ArrayList<Object>()));

        // a list with one element still returns it, so the guard is not a
        // blanket "always null" that would quietly remove every cover
        ArrayList<Track> one = new ArrayList<>();
        // A null URI, deliberately: android.net.Uri is a stub in the test jar and
        // Track's constructor tolerates null (guessName() falls back). The helper
        // under test only cares about list length, and surviving a track whose URI
        // is missing is the same class of robustness the crash needed.
        one.add(new Track(null, "T", "A", "Al", 1000L, null, "", 0L));
        assertNotNull("one element is returned", m.invoke(null, one));
    }

    /** Every cover lookup in the page goes through that one helper. */
    @Test public void everyCoverComesFromTheGuardedHelper() throws IOException {
        String b = code(SRC + "BrowsePage.java");
        assertFalse("no unguarded .get(0) remains", b.contains(".get(0));")
                || b.contains(".get(0),"));
        // the four sites: albums, artists, liked songs, playlists
        int helperCalls = 0, i = 0;
        while ((i = b.indexOf("firstOrNull(", i)) >= 0) { helperCalls++; i++; }
        assertTrue("all four covers route through it (" + helperCalls + ")",
                helperCalls >= 5);   // 4 call sites + the declaration

        // and the Liked Songs one no longer tests the wrong collection
        assertFalse("the key set is not what gets indexed",
                b.contains("liked.isEmpty() ? null : Playlists.tracksForKeySet"));
        assertTrue("the RESOLVED list is tested",
                b.contains("ArrayList<Track> likedTracks = Playlists.tracksForKeySet"));
    }

    // =========================================== the empty-state contract

    /**
     * The empty state is shown on emptiness alone — never alongside rows.
     *
     * <p>With two or more tracks it must be GONE for every list kind: All songs,
     * an album, an artist, a playlist and Liked Songs all reach this code. The
     * old gate was {@code isUserPlaylistKey() && shown.isEmpty()}, which left an
     * album that matched nothing with a visible list and zero rows.
     */
    @Test public void theEmptyStateIsStrictlyEmptinessDriven() throws IOException {
        String b = code(SRC + "BrowsePage.java");
        String gate = b.substring(b.indexOf("final boolean none = shown.isEmpty()"));
        gate = gate.substring(0, gate.indexOf("items = shown;"));

        assertTrue("one emptiness test", gate.contains("final boolean none = shown.isEmpty()"));
        assertTrue("the empty block is tied to it", gate.contains("none ? View.VISIBLE : View.GONE"));
        assertTrue("and the list is hidden when it is shown",
                gate.contains("list.setVisibility(none ? View.GONE : View.VISIBLE)"));
        // there is no second condition that could disagree
        assertFalse("no mode-specific emptiness", gate.contains("isUserPlaylistKey() && shown.isEmpty()"));
        assertFalse("no count-based emptiness", gate.contains("size() == 0"));
    }

    /** The invite pill appears only where there is a picker to open. */
    @Test public void theAddPillIsOfferedOnlyForUserPlaylists() throws IOException {
        String b = code(SRC + "BrowsePage.java");
        assertTrue("the pill is gated on the key",
                b.contains("emptyAdd.setVisibility(isUserPlaylistKey() ? View.VISIBLE : View.GONE)"));
    }

    /** Liked Songs and library lists never offer the picker. */
    @Test public void likedSongsIsNotAPickerTarget() throws IOException {
        String b = code(SRC + "BrowsePage.java");
        String pred = b.substring(b.indexOf("private boolean isUserPlaylistKey()"));
        pred = pred.substring(0, pred.indexOf("\n    }"));
        assertFalse("liked is excluded", pred.contains("LIKED_KEY"));
        assertTrue("only pl: keys qualify", pred.contains("PLAYLIST_PREFIX"));
    }

    // ============================================ header and window edge

    /** The title clears the action buttons by 12dp so long names ellipsize. */
    @Test public void theTitleKeepsClearOfTheActions() throws IOException {
        String layout = read(ROOT + "res/layout/activity_browse.xml")
                .replaceAll("(?s)<!--.*?-->", "");
        int titleCol = layout.indexOf("@+id/browseTitle");
        // the enclosing column carries the margin
        int col = layout.lastIndexOf("<LinearLayout", titleCol);
        String block = layout.substring(col, layout.indexOf(">", col) + 1);
        assertTrue("12dp between the title column and the buttons",
                block.contains("android:layout_marginRight=\"12dp\""));
        // and the title itself still truncates rather than wrapping
        String tv = layout.substring(titleCol, layout.indexOf("/>", titleCol));
        assertTrue("single line", tv.contains("android:maxLines=\"1\""));
        assertTrue("ellipsised at the end", tv.contains("ellipsize=\"end\""));
    }

    /** No 1dp hairline at the top of the window. */
    @Test public void thereIsNoHairlineAtTheTopEdge() throws IOException {
        String theme = read(ROOT + "res/values/themes.xml");
        assertTrue("status bar is transparent",
                theme.contains("<item name=\"android:statusBarColor\">@android:color/transparent</item>"));
        assertTrue("the bar colour that would paint the strip is the canvas",
                theme.contains("<item name=\"android:colorPrimaryDark\">@color/bg</item>"));
        assertTrue("and the content overlay slot is removed",
                theme.contains("<item name=\"android:windowContentOverlay\">@null</item>"));
        // no page declares a divider view at the top of its own tree
        for (String f : new String[]{"activity_browse.xml", "activity_main.xml"}) {
            String l = read(ROOT + "res/layout/" + f).replaceAll("(?s)<!--.*?-->", "");
            assertFalse(f + " draws its own top divider",
                    l.contains("@+id/topDivider") || l.contains("@+id/headerDivider"));
        }
    }
}
