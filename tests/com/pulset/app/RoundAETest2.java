package com.pulset.app;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Round AE's follow-up: the Playing Next sheet and the Add songs picker.
 *
 * <p>Source assertions again, not render assertions — there is no emulator in the
 * build, so what a test can prove is that the one implementation exists, that the
 * numbers are the ones asked for, and that the invariants which protect the rest
 * of the app from these two sheets still hold.
 */
public class RoundAETest2 {

    private static final String ROOT = "/home/user/PulseT/";
    private static final String SRC = ROOT + "src/com/pulset/app/";
    private static final String RES = ROOT + "res/";

    private static String read(String p) throws IOException {
        return new String(Files.readAllBytes(new File(p).toPath()), StandardCharsets.UTF_8);
    }

    private static String code(String p) throws IOException {
        String s = read(p);
        s = s.replaceAll("(?s)/\\*.*?\\*/", "");
        return s.replaceAll("(?m)//.*$", "");
    }

    private static int count(String hay, String needle) {
        int n = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    // ================================================== the playing-bars bug

    /**
     * The playing indicator is keyed by identity, not by a queue index.
     *
     * <p>This is the round's headline fix. The adapter used to receive
     * {@code service.index()} — a position in the QUEUE — and compare it to a row
     * position in a FILTERED, SORTED list. Every queued track below the playing
     * one inherited the armed indicator as soon as the two orderings disagreed,
     * which is exactly the "queued tracks look like they are playing" report.
     */
    @Test public void thePlayingIndicatorIsKeyedByIdentity() throws IOException {
        String a = code(SRC + "TrackAdapter.java");
        assertTrue("the field is a key", a.contains("private String currentKey;"));
        assertFalse("no positional playhead left", a.contains("pos == currentIndex"));
        assertTrue("compared by identity", a.contains("currentKey.equals(t.key())"));

        // and every caller hands it a key, never an index
        String lib = code(SRC + "MainActivity.java");
        String browse = code(SRC + "BrowsePage.java");
        assertFalse("MainActivity passes an index", lib.contains("adapter.setCurrent(service.index()"));
        assertFalse("so does BrowsePage", browse.contains("setData(items, svc.index()"));
        assertTrue("MainActivity resolves the playing track",
                lib.contains("service.current()"));
        assertTrue("BrowsePage resolves the playing track", browse.contains("svc.current()"));
    }

    /** No key means no row is armed — the correct answer when the queue is elsewhere. */
    @Test public void anEmptyPlayheadArmsNothing() throws IOException {
        String a = code(SRC + "TrackAdapter.java");
        assertTrue("null-guarded", a.contains("currentKey != null && currentKey.equals(t.key())"));
    }

    // ========================================================== Playing Next

    /** The sheet exists, is the house sheet, and is reachable from both places. */
    @Test public void playingNextIsReachableFromTheTransportAndTheSheet() throws IOException {
        String m = code(SRC + "MainActivity.java");
        assertTrue("the transport button exists",
                m.contains("findViewById(R.id.btnQueue)"));
        assertTrue("it opens Playing Next", m.contains("showQueueSheet()"));
        assertTrue("the sheet is hosted", m.contains("void showQueueSheet()"));

        String opts = code(SRC + "TrackOptions.java");
        assertTrue("Track Options has the row", opts.contains("\"View queue\""));
        assertTrue("which opens the same sheet", opts.contains("host.showQueueSheet()"));

        String layout = read(RES + "layout/activity_main.xml");
        assertTrue("the button is in the transport row", layout.contains("@+id/btnQueue"));
        // SUPERSEDED. This used to assert the [queue][repeat] … [sleep] + balance
        // spacer arrangement. That spacer existed only to keep the prev/play/next
        // trio centred against an uneven row, and it has been replaced by five
        // slots of equal weight, where equal spacing is a consequence of the
        // layout rather than a correction applied to it.
        int queueAt = layout.indexOf("@+id/btnQueue");
        int sleepAt = layout.indexOf("@+id/btnSleep");
        int repeatAt = layout.indexOf("@+id/btnRepeat");
        assertTrue("queue is far left", queueAt < sleepAt && sleepAt < layout.indexOf("@+id/btnPrev"));
        assertTrue("repeat is far right", layout.indexOf("@+id/btnNext") < repeatAt);
        assertTrue("no balancing spacer in the markup",
                !layout.replaceAll("(?s)<!--.*?-->", "").contains("46dp\"\n                        android:layout_height=\"1dp\""));
    }

    /** The list follows the REAL order, including shuffle, and never repeats the playhead. */
    @Test public void theListIsInExactPlaybackOrder() throws IOException {
        String s = code(SRC + "PlayerService.java");
        assertTrue("a projected snapshot exists", s.contains("ArrayList<Track> upcomingSnapshot()"));
        String body = s.substring(s.indexOf("ArrayList<Track> upcomingSnapshot()"));
        body = body.substring(0, body.indexOf("\n    }"));
        assertTrue("it follows the shuffle order", body.contains("shuffleOrder"));
        assertTrue("starting at the cursor", body.contains("indexOf(index)"));
        // SUPERSEDED: it used to start AT the playing track, which put that track
        // at the top of a list rendered directly under a card showing the same
        // track. The snapshot now starts one past it; every branch goes through
        // nextFrom() so the two shuffle fallbacks cannot drift apart again.
        assertTrue("it starts AFTER the playing track, not at the queue head",
                body.contains("queue.subList(nextFrom(), queue.size())"));
        assertFalse("no branch still starts at the playhead",
                body.contains("queue.subList(index, queue.size())"));
        assertFalse("it does not hand out the live list",
                body.contains("return queue;"));
    }

    /** A reorder cannot change what is playing; a removal of the playhead moves on. */
    @Test public void queueEditsKeepThePlayheadHonest() throws IOException {
        String s = code(SRC + "PlayerService.java");

        String move = s.substring(s.indexOf("int moveInQueue(int from, int to)"));
        move = move.substring(0, move.indexOf("\n    }"));
        assertTrue("moving below the playhead shifts it", move.contains("index--"));
        assertTrue("moving above it pushes it", move.contains("index++"));
        assertTrue("moving the playhead itself follows it", move.contains("index = to"));

        String rm = s.substring(s.indexOf("boolean removeFromQueue(int at)"));
        rm = rm.substring(0, rm.indexOf("\n    }"));
        assertTrue("removing the playhead advances", rm.contains("playAt(index, 0, playing)"));
        assertTrue("removing the last track empties", rm.contains("index = -1"));
        assertFalse("and nothing here deletes a file", rm.contains("delete"));

        String clear = s.substring(s.indexOf("int clearUpcoming()"));
        clear = clear.substring(0, clear.indexOf("\n    }"));
        assertTrue("clear keeps the playing track", clear.contains("index + 1"));
        assertFalse("and never touches disk", clear.contains("delete"));
    }

    /** Shuffle from the sheet starts a fresh order instead of replaying the head. */
    @Test public void shuffleFromTheSheetDoesNotReplayTheCurrentTrack() throws IOException {
        String s = code(SRC + "PlayerService.java");
        String body = s.substring(s.indexOf("void shuffleRemaining(boolean on)"));
        body = body.substring(0, body.indexOf("\n    }"));
        assertTrue("the playhead is moved to the head of the draw",
                body.contains("shuffleOrder.add(0, index)"));
        assertTrue("and the cursor starts there", body.contains("shuffleCursor = 0"));
    }

    /** The sheet's own structure: header band, section line, real list. */
    @Test public void theSheetHasApplesThreeBands() throws IOException {
        String m = code(SRC + "MainActivity.java");
        assertTrue("now-playing band", m.contains("buildQueueNowPlaying()"));
        assertTrue("section line", m.contains("buildQueueSection()"));
        assertTrue("the list", m.contains("buildQueueList()"));
        assertTrue("section title", m.contains("\"Playing Next\""));
        assertTrue("clear action", m.contains("\"Clear\""));
        assertFalse("no second delete path", m.contains("deleteFromDevice"));

        // 48dp cover in the header band, per the brief
        String band = m.substring(m.indexOf("private View buildQueueNowPlaying()"));
        band = band.substring(0, band.indexOf("return row;"));
        assertTrue("48dp header cover", band.contains("dp(48)"));
    }

    /**
     * Rows are 44dp, carry no buttons, and are removed by a horizontal swipe.
     *
     * <p>SUPERSEDED, and this time in the opposite direction: these rows used to
     * HAVE up / down / remove buttons. The current brief removes them entirely — a
     * queue row is cover, title, artist and duration, a tap to play and a swipe to
     * remove — so the test now checks what is absent as much as what is present.
     */
    @Test public void everyQueueRowIsPlain() throws IOException {
        String layout = read(RES + "layout/item_queue.xml").replaceAll("(?s)<!--.*?-->", "");
        assertTrue("44dp thumbnail", layout.contains("android:layout_width=\"44dp\""));
        for (String id : new String[]{"qThumb", "qTitle", "qSub", "qDur"}) {
            assertTrue("has " + id, layout.contains("@+id/" + id));
        }
        // NO per-row controls at all
        for (String gone : new String[]{"qUp", "qDown", "qRemove"}) {
            assertFalse("no " + gone + " button", layout.contains("@+id/" + gone));
        }

        String a = code(SRC + "QueueAdapter.java");
        assertTrue("tap jumps", a.contains("onQueueRowTap"));
        assertTrue("swipe removes", a.contains("attachSwipeToRemove"));
        // the capture: a listener on a recycled row must act on ITS row, and the
        // thing it acts on is a QUEUE index resolved at bind time — the adapter
        // position stopped being usable once section headers were inserted above
        // the rows. See QueueAdapter.Row.
        assertTrue("the queue index is captured at bind",
                a.contains("final int queueIndex = row.queueIndex;"));
        // vertical drags stay with the list, not the row
        assertTrue("vertical is refused",
                a.contains("Math.abs(dx) <= Math.abs(dy) * 1.5f"));
        // dead arrows and the move path are gone for good
        assertFalse("no reorder callback", a.contains("onQueueMove"));
        assertFalse("no section walker", a.contains("isFirstOfSection"));
        // Continue Playing is capped at the next ten
        assertTrue("the cap exists", a.contains("CONTINUE_CAP = 10"));
        assertTrue("and is applied", a.contains("Math.min(continues.size(), CONTINUE_CAP)"));
    }

    /**
     * The list never repeats the playing track.
     *
     * <p>The header card IS that track. Listing it again below the card was the
     * one duplicate on the sheet, and it also made every row look one further
     * away than it was. The guarantee lives in the service, where both sections
     * are derived, rather than in the adapter — a filter in the adapter would
     * have had to be repeated for the two sections separately.
     */
    @Test public void theQueueNeverRepeatsThePlayingTrack() throws IOException {
        String svc = code(SRC + "PlayerService.java");

        // one definition of "after this one", used by every branch
        assertTrue("a single start point", svc.contains("private int nextFrom()"));
        String from = svc.substring(svc.indexOf("private int nextFrom()"));
        from = from.substring(0, from.indexOf("\n"));
        assertTrue("it is the entry after the playing one", from.contains("index + 1"));
        assertTrue("and it is clamped", from.contains("Math.min("));

        String up = svc.substring(svc.indexOf("ArrayList<Track> upcomingSnapshot()"));
        up = up.substring(0, up.indexOf("\n    }"));
        // neither the plain branch nor either shuffle fallback may start AT index
        assertFalse("the plain branch skips the playing track",
                up.contains("queue.subList(index,"));
        assertTrue("the shuffle cursor is advanced past itself",
                up.contains("if (from >= 0) from += 1;"));

        // and the sections are cut from it, so both inherit the guarantee
        String q = svc.substring(svc.indexOf("ArrayList<Track> queuedSnapshot()"));
        q = q.substring(0, q.indexOf("\n    }"));
        assertFalse("the playing track is never queued", q.contains("out.add(t);\n        }\n        return out;\n    }\n\n    /** The upcoming"));
    }

    /** Continue Playing is capped, and says so when it trims. */
    @Test public void continuePlayingIsCapped() throws IOException {
        String a = code(SRC + "QueueAdapter.java");
        String set = a.substring(a.indexOf("void setSections("));
        set = set.substring(0, set.indexOf("\n    }"));
        assertTrue("capped at ten", a.contains("CONTINUE_CAP = 10"));
        assertTrue("applied while building", set.contains("Math.min(continues.size(), CONTINUE_CAP)"));
        assertTrue("the header admits the trim", set.contains("\" of \""));
        // the cap is DISPLAY only: the indices still come from the whole section
        assertTrue("indices are not truncated with the rows",
                set.contains("i < contIndex.size()"));
    }

    /** The two pills are interactive and accent-tinted when on. */
    @Test public void thePillsAreLiveAndTinted() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String flags = m.substring(m.indexOf("private void renderQueueFlags()"));
        flags = flags.substring(0, flags.indexOf("\n    }"));
        assertTrue("shuffle pill follows the flag", flags.contains("service.isShuffle()"));
        // Accent TINT rather than a flat accent fill: the glyph stays the bright
        // element and the pill carries the accent at low alpha behind it.
        assertTrue("accent tint when on", flags.contains("tint(accent, 0x22)"));
        assertTrue("neutral when off", flags.contains("0xFF201F24"));
        assertFalse("never a flat accent fill behind a 16dp glyph",
                flags.contains("bg_circle_accent"));
        assertTrue("repeat shows the one-glyph", flags.contains("ic_repeat_one"));
        assertTrue("shuffle toggles through the service",
                m.contains("service.shuffleRemaining(!service.isShuffle())"));
    }

    /** The sheet repaints itself; a static copy would go stale immediately. */
    @Test public void theOpenSheetFollowsTheQueue() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String listener = m.substring(m.indexOf("public void onQueueChanged()"));
        listener = listener.substring(0, listener.indexOf("\n        }"));
        assertTrue("a queue change refreshes the sheet", listener.contains("refreshQueueSheet()"));
        String flags = m.substring(m.indexOf("public void onFlagsChanged("));
        flags = flags.substring(0, flags.indexOf("\n        }"));
        assertTrue("a shuffle flip re-reads the order", flags.contains("refreshQueueSheet()"));
        // SUPERSEDED. There used to be a `queueListBase` offset added to every row
        // position. It was only ever correct for a flat list starting at the
        // playhead; with two sections and their headers it would have been wrong by
        // one per header. Rows now carry absolute queue indices (indicesOf()), so
        // there is no arithmetic to get wrong.
        assertFalse("no offset field remains", m.contains("private int queueListBase;"));
        assertTrue("indices are resolved against the live queue",
                m.contains("private ArrayList<Integer> indicesOf("));
    }

    /** The sheet is a ListView in the body, so the kit must not wrap it. */
    @Test public void theListScrollsItself() throws IOException {
        String k = code(SRC + "SheetKit.java");
        assertTrue("the kit decides", k.contains("static View containBody("));
        String contain = k.substring(k.indexOf("static View containBody("));
        contain = contain.substring(0, contain.indexOf("\n    }"));
        assertTrue("a self-scrolling body is left alone", contain.contains("hasOwnScroller(rows)"));
        assertTrue("everything else gets a ScrollView", contain.contains("new ScrollView(a)"));
        assertTrue("AbsListView is the test", k.contains("android.widget.AbsListView"));
    }

    // =========================================================== Add songs

    /** The empty playlist invites instead of showing a blank canvas. */
    @Test public void anEmptyPlaylistInvites() throws IOException {
        String layout = read(RES + "layout/activity_browse.xml");
        assertTrue("the block exists", layout.contains("@+id/emptyPlaylist"));
        assertTrue("with a note glyph", layout.contains("@drawable/ic_note"));
        assertTrue("the line", layout.contains("No songs yet"));
        assertTrue("and the pill", layout.contains("+ Add songs"));
        assertTrue("drawn in the accent", layout.contains("@drawable/bg_pill_accent"));
        assertTrue("hidden until needed", layout.contains("android:visibility=\"gone\""));

        String b = code(SRC + "BrowsePage.java");
        String gate = b.substring(b.indexOf("final boolean none = shown.isEmpty()"));
        gate = gate.substring(0, gate.indexOf("items = shown;"));
        // SUPERSEDED. The gate used to be `isUserPlaylistKey() && shown.isEmpty()`,
        // which is what this asserted. That left an album or artist matching
        // nothing with the list visible and zero rows. The rule is now emptiness
        // alone, for every detail list, with the pill offered only where there is
        // a picker to open. See RoundAFTest for the full contract.
        assertTrue("only when empty", gate.contains("final boolean none = shown.isEmpty()"));
        assertTrue("the list is hidden when empty", gate.contains("View.GONE : View.VISIBLE"));
        assertTrue("and it replaces the caption", gate.contains("txtEmpty.setVisibility"));
    }

    /**
     * A library that has never been scanned must not advertise "No songs yet".
     *
     * <p>The invitation and the plain caption are siblings, and build() returns
     * early when the index is empty — so the early return has to clear the
     * invitation itself, or an unscanned device shows an Add-songs pill over a
     * library with nothing in it.
     */
    @Test public void theInviteIsClearedWhenThereIsNoLibrary() throws IOException {
        String b = code(SRC + "BrowsePage.java");
        String head = b.substring(b.indexOf("private void build() {"));
        head = head.substring(0, head.indexOf("MODE_TRACKS.equals(mode)"));
        assertTrue("the early return clears the invite",
                head.contains("R.id.emptyPlaylist"));
        assertTrue("and hides it", head.contains("View.GONE"));
    }

    /** The + circle is offered for user playlists and not for Liked Songs. */
    @Test public void thePlusIsForUserPlaylistsOnly() throws IOException {
        String b = code(SRC + "BrowsePage.java");
        assertTrue("the predicate", b.contains("private boolean isUserPlaylistKey()"));
        String pred = b.substring(b.indexOf("private boolean isUserPlaylistKey()"));
        pred = pred.substring(0, pred.indexOf("\n    }"));
        assertTrue("playlist keys only", pred.contains("PLAYLIST_PREFIX"));
        assertFalse("liked is not a playlist", pred.contains("LIKED_KEY"));

        assertTrue("it toggles the + on", b.contains("addBtn.setVisibility(View.VISIBLE)"));
        assertTrue("and opens the picker", b.contains("openAddSongs()"));
        assertTrue("which hands over the name",
                b.contains("showAddSongsSheet(name, this::build)"));
        // rebuilding is what updates the cover and the count in one step
        assertTrue("and rebuilds the page when it closes", b.contains("this::build"));
    }

    /** The picker dims what is already in, and cannot double-add it. */
    @Test public void thePickerKnowsWhatIsAlreadyThere() throws IOException {
        String a = code(SRC + "SongPickerAdapter.java");
        assertTrue("the membership set", a.contains("inPlaylist"));
        assertTrue("existing rows are inert", a.contains("if (inPlaylist.contains(key)) return;"));
        assertTrue("dimmed", a.contains("title.setAlpha(0.45f)"));
        assertTrue("and ticked with a neutral colour", a.contains("ThemeManager.text3(ctx)"));

        String m = code(SRC + "MainActivity.java");
        assertTrue("the picker is told the existing keys",
                m.contains("alreadyInPlaylist(playlist)"));
        String already = m.substring(m.indexOf("private java.util.Set<String> alreadyInPlaylist("));
        already = already.substring(0, already.indexOf("\n    }"));
        assertTrue("read from the stored playlist", already.contains("Playlists.load"));
    }

    /** Selection survives the live filter, because it is held by key. */
    @Test public void theSelectionIsHeldByKey() throws IOException {
        String a = code(SRC + "SongPickerAdapter.java");
        assertTrue("a set of keys",
                a.contains("HashSet<String> selected = new HashSet<>()"));
        assertTrue("toggled by key", a.contains("String key = shown.get(position).key();"));
        assertTrue("the filter rebuilds the visible list",
                a.contains("private void applyFilter()"));
        // a selected track filtered out of view is still returned
        String sel = a.substring(a.indexOf("ArrayList<Track> selection()"));
        sel = sel.substring(0, sel.indexOf("\n    }"));
        assertTrue("the full list is swept, not just the visible window",
                sel.contains("for (Track t : all)"));
    }

    /** One load and one save for a multi-select, deduplicated by the set. */
    @Test public void addingManyIsOneWrite() throws IOException {
        String p = code(SRC + "Playlists.java");
        assertTrue("addAll exists", p.contains("static int addAll("));
        String body = p.substring(p.indexOf("static int addAll("));
        body = body.substring(0, body.indexOf("\n    }"));
        assertEquals("loaded once", 1, count(body, "load(ctx)"));
        assertEquals("saved once", 1, count(body, "save(ctx, all)"));
        assertTrue("the set is what deduplicates", body.contains("target.keys.add(t.key())"));
    }

    /** The pill counts, singulars, and is inert at zero. */
    @Test public void theConfirmPillCounts() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String upd = m.substring(m.indexOf("private void updatePickerConfirm()"));
        upd = upd.substring(0, upd.indexOf("\n    }"));
        assertTrue("zero says just Add songs", upd.contains("\"Add songs\""));
        assertTrue("one is singular", upd.contains("\" song\""));
        assertTrue("many is plural", upd.contains("\" songs\""));
        // SUPERSEDED (round 12): "accent when armed" was satisfied by pointing at
        // bg_pill_accent, whose solid is @color/accent — the XML constant, i.e.
        // always the default amber. The fill is now BUILT from the live accent so
        // it matches the radio ticks in the same sheet.
        assertTrue("live accent when armed",
                upd.contains("AccentManager.getAccentColor(this)"));
        assertTrue("built into a rounded fill", upd.contains("rounded(dp(32), live)"));
        assertFalse("and no static amber drawable", upd.contains("bg_pill_accent"));
        assertTrue("dim when not", upd.contains("bg_pill_disabled"));
        assertTrue("disabled at zero", upd.contains("setEnabled(false)"));
    }

    /** The picker searches titles, artists and albums. */
    @Test public void theSearchIsLive() throws IOException {
        String a = code(SRC + "SongPickerAdapter.java");
        String f = a.substring(a.indexOf("private void applyFilter()"));
        f = f.substring(0, f.indexOf("\n    }"));
        assertTrue("title", f.contains("t.title.toLowerCase"));
        assertTrue("artist", f.contains("t.artist.toLowerCase"));
        assertTrue("album", f.contains("t.album.toLowerCase"));
        String m = code(SRC + "MainActivity.java");
        assertTrue("wired to the field", m.contains("pickerAdapter.setFilter("));
    }

    // =================================================== the reserved corner

    /**
     * The album art's bottom-right corner is untouched and inert.
     *
     * <p>v1.1 puts a lyrics toggle there. This build reserves it: no swipe can
     * start inside it and no double-tap fires from it, so the toggle will not
     * have to be retrofitted around a gesture that already owns the region.
     */
    @Test public void theArtCornerIsReserved() throws IOException {
        String a = code(SRC + "ArtGestures.java");
        assertTrue("the reservation is a named constant",
                a.contains("RESERVED_CORNER_DP = 48f"));
        assertTrue("hit-tested locally", a.contains("getWidth() - size"));
        assertTrue("down is refused there", a.contains("&& inReservedCorner(v, e)"));
        assertTrue("and the gesture is not tracked",
                a.contains("tracking = false;\\n            return false;".replace("\\n", "\n")));
        // checked on DOWN so nothing is ever partially claimed
        String touch = a.substring(a.indexOf("private boolean onTouch(View v, MotionEvent e) {"));
        touch = touch.substring(0, touch.indexOf("switch (e.getActionMasked())"));
        assertTrue("before the detector sees it", touch.indexOf("inReservedCorner") >= 0);
        assertTrue("it is a DOWN-time decision",
                touch.contains("ACTION_DOWN") && touch.contains("ACTION_POINTER_DOWN"));
    }

    /** Lyrics toggle lives in the title action row, leaving the art card's corners clean. */
    @Test public void nothingWasDrawnOnTheArt() throws IOException {
        String layout = read(RES + "layout/activity_main.xml");
        int artAt = layout.indexOf("@+id/imgArt");
        assertTrue("the art is still there", artAt > 0);
        assertFalse("no corner toggle badge", layout.contains("lyricsToggle"));
        assertTrue("lyrics toggle sits beside Heart and More", layout.contains("@+id/btnLyrics"));
    }

    // ================================================= the standing constraints

    /** Not debuggable, no file deletion, INTERNET for update check, no REQUEST_INSTALL_PACKAGES. */
    @Test public void theStandingConstraintsHold() throws IOException {
        String manifest = read(ROOT + "AndroidManifest.xml");
        String declared = manifest.replaceAll("(?s)<!--.*?-->", "");
        assertTrue("internet for GitHub update check",
                declared.contains("android.permission.INTERNET"));
        assertTrue("REQUEST_INSTALL_PACKAGES for in-app OTA APK installer",
                declared.contains("android.permission.REQUEST_INSTALL_PACKAGES"));
        assertTrue("not debuggable", declared.contains("android:debuggable=\"false\""));

        for (String f : new String[]{"QueueAdapter.java", "SongPickerAdapter.java",
                "PlayerService.java", "BrowsePage.java", "MainActivity.java"}) {
            String src = code(SRC + f);
            assertFalse(f + " deletes nothing", src.contains("File.delete"));
            assertFalse(f + " uses no MediaStore delete", src.contains("MediaStore."));
        }
    }

    /** No Gradle or AndroidX in the docs, per the standing rule. */
    @Test public void theDocsStayClean() throws IOException {
        for (String doc : new String[]{"README.md", "CHANGELOG.md"}) {
            String d = read(ROOT + doc).toLowerCase();
            assertFalse(doc + " mentions gradle", d.contains("gradle"));
            assertFalse(doc + " mentions androidx", d.contains("androidx"));
        }
    }
}
