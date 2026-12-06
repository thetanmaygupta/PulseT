package com.pulset.app;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Round AJ: the four list-and-sheet fixes that came out of the ninth brief.
 *
 * <p>Source assertions again — there is no emulator here, so what can be proved
 * is that the invariants are written down where the defect was, and that the
 * collections which once disagreed are now single-sourced.
 */
public class RoundAJTest {

    private static final String SRC = "src/com/pulset/app/";
    private static final String RES = "res/";

    private String read(String p) throws IOException {
        return new String(Files.readAllBytes(new java.io.File(p).toPath()),
                StandardCharsets.UTF_8);
    }

    /** Strips comments, but never a URL: `//` inside quotes is left alone. */
    private String code(String p) throws IOException {
        String s = read(p).replaceAll("(?s)/\\*.*?\\*/", "");
        StringBuilder b = new StringBuilder();
        for (String line : s.split("\n", -1)) {
            String t = line.trim();
            b.append(t.startsWith("//") ? "" : line).append('\n');
        }
        return b.toString();
    }

    private String fn(String src, String header) {
        int i = src.indexOf(header);
        assertTrue(header + " exists", i >= 0);
        int j = src.indexOf("\n    }", i);
        return src.substring(i, j < 0 ? src.length() : j);
    }

    // =========================================== item 1: one collection

    /**
     * The playlist grid's count and its cover come from the same list.
     *
     * <p>The defect was exactly this: the count was read from the stored key set
     * while the cover was read from the resolved tracks, so a playlist whose media
     * had been re-scanned showed "3 tracks" beside an empty well — or, worse, the
     * well of a track it no longer contained. Two collections, one truth.
     */
    @Test public void theGridCountsWhatItDraws() throws IOException {
        String b = code(SRC + "BrowsePage.java");
        String build = fn(b, "private void buildPlaylists(ArrayList<Track> all)");

        assertTrue("the resolved lookup is used", build.contains("Playlists.tracks("));
        assertTrue("the count comes from it", build.contains("inList.size()"));
        // the old source of the count must not survive anywhere in the method
        assertFalse("no count straight off the stored keys", build.contains("p.size()"));
        assertFalse("no size() folded into a label from the key set",
                build.contains("String.valueOf(p.size())"));
        // the cover comes from the same list, through the null-safe helper
        assertTrue("the cover is the first resolved track",
                build.contains("firstOrNull(inList)"));
        assertTrue("an empty list cannot index into nothing",
                b.contains("firstOrNull("));

        // and the grid follows a change made on another screen
        assertTrue("a rebuild entry point exists", b.contains("rebuildKeepingScroll()"));
        assertTrue("the scroll position is preserved", b.contains("getFirstVisiblePosition()"));
        assertTrue("it only rebuilds once from onShow", b.contains("builtOnce"));
        assertTrue("a targeted refresh exists", b.contains("void refreshIfPlaylists()"));
        assertTrue("guarded on the mode", b.contains("MODE_PLAYLISTS"));
    }

    /** Adding to a playlist closes the sheet and repaints the counts behind it. */
    /**
     * The Add-to-Playlist tap writes, refreshes and slides the sheet away.
     *
     * <p>SUPERSEDED (round 12): the guard used to require the "Added to
     * <playlist>" toast. That toast is deleted — the row carries the playlist's
     * name and its count, and the count that updates behind the closing sheet is
     * the confirmation. What replaces the assertion is the ordering that matters:
     * the write and the count refresh happen on the tap, and the sheet is closed
     * by SLIDING, not removed between frames.
     */
    @Test public void addingDismissesAndRefreshes() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String add = fn(m, "private void showAddToPlaylist(");
        assertTrue("the sheet is closed by sliding", add.contains("closeSheet()"));
        assertTrue("the track is added", add.contains("Playlists.addTrack("));
        assertFalse("and no longer toasts its own success",
                add.contains("\"Added to \\u201C\""));
        assertTrue("the visible grid is refreshed", add.contains("refreshPlaylistCounts()"));
        // the sheet must not just hide itself and leave the grid stale
        assertTrue("one refresh entry point", m.contains("void refreshPlaylistCounts()"));

        String refresh = fn(m, "void refreshPlaylistCounts()");
        assertTrue("the overlay wins when open", refresh.contains("overlay"));
        assertTrue("otherwise the tab page", refresh.contains("pages[currentTab]"));

        // creating a playlist and adding in one gesture behaves the same way —
        // and also no longer echoes the name back in a toast
        String create = fn(m, "private void promptNewPlaylist(");
        assertTrue("it refreshes", create.contains("refreshPlaylistCounts()"));
        assertFalse("it does not echo the name", create.contains("\"Added to \\u201C\""));
        assertTrue("it refreshes", create.contains("refreshPlaylistCounts()"));
    }

    // ======================================== item 2: rows vs the overflow

    /**
     * A row tap plays; only the overflow opens Track Options.
     *
     * <p>The bug was a focusable overflow: it swallowed the row's tap, so tapping
     * anywhere near the end of a row did nothing at all. Clicking is what makes it
     * a button; focus is what made it steal the press.
     */
    @Test public void theRowPlaysAndTheEllipsisOpensOptions() throws IOException {
        String layout = read(RES + "layout/item_track.xml")
                .replaceAll("(?s)<!--.*?-->", "");
        int i = layout.indexOf("@+id/itemMore");
        assertTrue("the overflow exists", i > 0);
        String block = layout.substring(Math.max(0, i - 400), Math.min(layout.length(), i + 500));
        assertTrue("it is clickable", block.contains("android:clickable=\"true\""));
        assertTrue("but not focusable", block.contains("android:focusable=\"false\""));

        String a = code(SRC + "TrackAdapter.java");
        assertTrue("the adapter agrees at runtime too", a.contains("more.setClickable(true)"));
        assertTrue("and keeps focus off it", a.contains("more.setFocusable(false)"));
        assertTrue("the overflow opens options", a.contains("onOptions.options("));
        // the row itself is still an OnItemClickListener, not a per-row click
        // The row's tap belongs to the ListView; BrowsePage owns every detail list.
        assertTrue("the row goes through the list",
                code(SRC + "BrowsePage.java").contains("setOnItemClickListener"));
    }

    // ======================================== item 3: pill + decoded path

    /** Every pinned header carries the kit's pill; the path is humanised. */
    @Test public void theArtistSheetLooksLikeEveryOtherSheet() throws IOException {
        String m = code(SRC + "MainActivity.java");

        // The Show artist sheet builds its header as a bare LinearLayout, which the
        // kit then hands back untouched — no grabber, no pill. It has to add one.
        String artist = fn(m, "private void openArtistOf(Track t)");
        assertTrue("the artist sheet asks the kit for a header",
                artist.contains("SheetKit.header(this)"));

        // No screen may draw its own pill now: one shape, one place.
        for (String f : new String[]{"MainActivity.java", "SettingsPage.java", "BrowsePage.java"}) {
            assertFalse(f + " draws its own pill",
                    code(SRC + f).contains("0xFF484852"));
        }

        // Song info: percent-decoded SAF paths
        // the Path row of the stats block, wherever the block is assembled
        String info = fn(m, "private String streamLines(");
        assertTrue("it goes through the readable form", info.contains("readablePath("));
        String rp = fn(m, "static String readablePath(");
        assertTrue("percent-decoding", rp.contains("Uri.decode("));
        assertTrue("SAF document paths are cut at /document/", rp.contains("/document/"));
        // "primary:" is stripped by FINDING the colon, not by matching the word:
        // any volume name has to go, not just the one that happens to be common.
        assertTrue("the volume is dropped at its colon", rp.contains("s.indexOf(':')"));
        assertTrue("and the space is normalised", rp.contains("\" / \""));
        assertTrue("and the slashes are spaced out", rp.contains("\" / \""));
        assertFalse("the old confusing helper is gone", m.contains("shortPath("));
    }

    // ============================================ item 4: updates, in-app

    /**
     * The Updates row reports that OTA is not here yet.
     *
     * <p>SUPERSEDED TWICE. It opened a browser, then an in-app sheet with a repo
     * URL and two pills. The brief now asks for the honest answer instead: the
     * feature does not exist, and a row that hands you to a web page is a
     * worse answer than a toast. The sheet, its pills and its launcher were
     * deleted rather than left unreachable, so nothing can call them by accident.
     */
    @Test public void theUpdatesRowToasts() throws IOException {
        String s = code(SRC + "SettingsPage.java");
        String row = fn(s, "private LinearLayout updatesRow()");

        assertTrue("the row exists", s.contains("updatesRow()"));
        assertTrue("delegates to UpdateManager", row.contains("UpdateManager.checkForUpdates(host)"));
        assertFalse("no sheet", row.contains("showUpdatesSheet"));
        assertFalse("no browser", row.contains("ACTION_VIEW"));
        assertFalse("the sheet is deleted", s.contains("private void showUpdatesSheet"));
        assertFalse("the launcher is deleted", s.contains("private void openReleases"));
        assertFalse("the pill helper is deleted", s.contains("private TextView actionPill"));
        assertFalse("and its URLs with it", s.contains("REPO_URL"));

        // uniform 38dp #1C1C23 tile + #E4E4EC 1.8dp ic_refresh
        assertTrue("dark tile ground", row.contains("0xFF1C1C23"));
        assertTrue("off-white ink", row.contains("0xFFE4E4EC"));
        assertTrue("the 1.8dp refresh vector", row.contains("R.drawable.ic_refresh"));

        // the vector itself: monochrome so the row decides the hue
        String v = read(RES + "drawable/ic_refresh.xml").replaceAll("(?s)<!--.*?-->", "");
        assertTrue("round caps", v.contains("android:strokeLineCap=\"round\""));
        assertTrue("1.8dp", v.contains("android:strokeWidth=\"1.8\""));
        assertFalse("not filled solid", v.contains("android:fillColor=\"#FFFFFF\""));
    }

    // ============================================== item 5: the queue

    /** The header card is larger than the rows, and shows the real cover. */
    @Test public void theHeaderCardLeadsTheSheet() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String band = fn(m, "private View buildQueueNowPlaying()");
        assertTrue("48dp", band.contains("dp(48)"));
        assertTrue("its own well", band.contains("bg_thumb_card"));

        String head = fn(m, "private void renderQueueHeader()");
        assertTrue("the real chain", head.contains("AlbumArtHelper.thumb(this, t,"));
        // SUPERSEDED (round 12): 144 is now HEADER_ART_PX, stated once, so the
        // cache peek and the decode ask for the same size.
        assertTrue("decoded for a 48dp box", head.contains("HEADER_ART_PX"));
        assertTrue("and 144 is that size", code(SRC + "MainActivity.java")
                .contains("HEADER_ART_PX = 144"));
        // the fallback glyph is only for tracks with no artwork at all
        assertTrue("it is hidden when art arrives", head.contains("fallback.setVisibility(View.GONE)"));
        assertTrue("and the stale decode is dropped", head.contains("art.getTag()"));

        String layout = read(RES + "layout/item_queue.xml");
        assertTrue("rows are 44dp", layout.contains("android:layout_width=\"44dp\""));
    }
}
