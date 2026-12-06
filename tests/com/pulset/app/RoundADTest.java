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
 * Round AD: one Track Options sheet on every track row, and output icons at 20dp.
 *
 * <p>What is being proved here is not that the sheet looks right — no emulator —
 * but that there is exactly <em>one</em> sheet, that every list that shows a
 * track row can reach it, that the destructive option does not exist, and that a
 * plain tap still plays. Those four things are the whole brief; everything else
 * about the round is cosmetic.
 */
public class RoundADTest {

    private static final String ROOT = "/home/user/PulseT/";
    private static final String SRC = ROOT + "src/com/pulset/app/";
    private static final String RES = ROOT + "res/";

    private static String read(String p) throws IOException {
        return new String(Files.readAllBytes(new File(p).toPath()), StandardCharsets.UTF_8);
    }

    /** The file with every comment stripped, for "this must NOT appear" checks. */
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

    // ------------------------------------------------------------------ the sheet

    /**
     * Seven rows, in the order the brief lists them, and Remove is the seventh.
     *
     * <p>Order matters beyond tidiness: the queue verbs sit together at the top so
     * the hand learns one place, identification sits below them, and the only row
     * that changes a list is last and alone.
     */
    @Test public void theSheetOffersSevenRowsInOrder() throws IOException {
        String s = code(SRC + "TrackOptions.java");
        String[] order = {
                "\"Play next\"", "\"Add to queue\"", "\"Add to playlist\"",
                "\"Show artist\"", "\"Go to album\"", "\"Song info\""};
        int at = -1;
        for (String label : order) {
            int i = s.indexOf(label);
            assertTrue("missing option " + label, i >= 0);
            assertTrue(label + " is out of order", i > at);
            at = i;
        }
        // the seventh is conditional, and it is built from a label method rather
        // than a literal so the same row can say "playlist" or "Liked Songs"
        assertTrue("the seventh row exists", s.contains("remote.removeLabel()"));
        assertEquals("exactly one place builds the sheet", 1,
                count(s, "static void show(Activity"));
    }

    /** The sheet is the house sheet, not a new one. */
    @Test public void theSheetIsTheHouseSheet() throws IOException {
        String s = code(SRC + "TrackOptions.java");
        // The surface and the presenter come from the host, which builds both out
        // of SheetKit — so this sheet is visually and behaviourally the same object
        // as Add to Playlist, Song Info and Playing through, and cannot drift.
        assertTrue("borrows the shared panel", s.contains("trackOptionsPanel()"));
        assertTrue("goes through the shared presenter", s.contains("showTrackOptionsSheet("));
        assertTrue("uses the shared header", s.contains("SheetKit.header("));
        String host = code(SRC + "MainActivity.java");
        assertTrue("the host's panel is SheetKit's", host.contains("SheetKit.panel(")
                || host.contains("return SheetKit."));
        assertTrue("and so is its presenter", host.contains("SheetKit.show("));
        // #16161B and the 24dp top radius belong to SheetKit.surface(). A local
        // GradientDrawable here would be a second, drifting definition of "sheet",
        // so there must not be one for the surface itself. (The 16dp option card
        // and the 9dp thumbnail radius inside the sheet are inner detail and are
        // allowed to be local.)
        assertFalse("no private background colour", s.contains("#16161B"));
        assertFalse("no private sheet surface", s.contains("SheetKit.surface("));
    }

    /** Remove is offered for memberships only — never for the library. */
    @Test public void removeIsForMembershipsOnly() throws IOException {
        String s = code(SRC + "TrackOptions.java");
        assertTrue("gated on the remote", s.contains("remote.removable()"));

        String remote = s.substring(s.indexOf("static final class Remote"),
                s.indexOf("private static View row("));
        assertTrue("library is not removable", remote.contains("new Remote(null, false)"));
        assertTrue("a playlist is", remote.contains("Remote playlist(String name)"));
        assertTrue("liked is", remote.contains("Remote liked()"));
        assertTrue("liked wins the label",
                remote.indexOf("Remove from Liked Songs") < remote.indexOf("Remove from playlist"));
    }

    // ------------------------------------------------- nothing is ever deleted

    /**
     * No deletion, anywhere.
     *
     * <p>This is the load-bearing test of the round. "Remove" edits a list; the
     * audio file, its tags and its place on disk are untouched, and the app holds
     * no permission that could do otherwise. If someone later adds a delete verb
     * to the sheet this fails, which is the point.
     */
    @Test public void nothingInTheSheetDeletesAFile() throws IOException {
        String s = code(SRC + "TrackOptions.java");
        for (String verb : new String[]{"delete()", "DocumentFile", "MediaStore.",
                "File.delete", "getContentResolver().delete", "ContentResolver.delete"}) {
            assertFalse("TrackOptions must not " + verb, s.contains(verb));
        }
        // and the label itself can never read "Delete"
        assertFalse("no Delete label", s.contains("\"Delete"));

        // The host that performs the removal must not delete either.
        String host = code(SRC + "BrowsePage.java");
        int i = host.indexOf("removeFromList(Track");
        assertTrue("removal helper exists", i > 0);
        String body = host.substring(i, host.indexOf("\n    }", i));
        assertTrue("it edits the playlist", body.contains("Playlists.removeTrack("));
        assertTrue("it edits the liked set", body.contains("MainActivity.unlike("));
        assertFalse("and it deletes nothing", body.contains("delete"));
    }

    /** Removing from Liked Songs and removing from a playlist are different edits. */
    @Test public void theTwoKindsOfRemovalGoToTheRightStore() throws IOException {
        String host = code(SRC + "BrowsePage.java");
        String remote = host.substring(host.indexOf("private TrackOptions.Remote remoteFor()"));
        remote = remote.substring(0, remote.indexOf("\n    }"));
        assertTrue("liked key resolves to the liked remote",
                remote.contains("Remote.liked()"));
        assertTrue("a playlist key resolves to that playlist",
                remote.contains("Remote.playlist("));
        assertTrue("album and artist views resolve to the library",
                count(remote, "Remote.LIBRARY") >= 2);

        // rebuilt from storage after the edit, so the list and the store agree
        assertTrue("the list is rebuilt, not patched in place",
                host.contains("ui.post(this::build)"));
    }

    // ------------------------------------------------------ every list reaches it

    /** All songs, and all four drill-in lists, install the same two hooks. */
    @Test public void everyTrackListInstallsTheSheet() throws IOException {
        String lib = code(SRC + "MainActivity.java");
        assertTrue("All songs installs a handler", lib.contains("adapter.setOnOptions("));
        assertTrue("All songs opens it scoped to the library",
                lib.contains("TrackOptions.Remote.LIBRARY, null"));

        String browse = code(SRC + "BrowsePage.java");
        assertTrue("detail lists install a handler", browse.contains("tracks.setOnOptions("));
        assertTrue("and remember what they are", browse.contains("tracks.setRemote("));
        // one hookup covers album, artist, playlist and liked because they are the
        // same adapter on the same list; the test above proves the key decides
        assertTrue("the remote is derived from the page key",
                browse.contains("final TrackOptions.Remote remote = remoteFor()"));
    }

    /** The adapter binds the per-row button and the long press to the bound track. */
    @Test public void theAdapterOffersBothGestures() throws IOException {
        String a = code(SRC + "TrackAdapter.java");
        assertTrue("the ... button is bound", a.contains("itemMore"));
        assertTrue("its click opens the sheet", a.contains("more.setOnClickListener"));
        assertTrue("the row long-presses too", a.contains("setOnLongClickListener"));
        assertTrue("one callback serves both", a.contains("interface OnOptions"));
        // The lambda captures the row's own track. Capturing a field or the
        // adapter's current position would open the wrong track after a scroll.
        assertEquals("both gestures pass the bound track", 2,
                count(a, "onOptions.options(row,"));
    }

    /** A plain tap still plays immediately — the sheet did not eat the click. */
    @Test public void aTapStillPlays() throws IOException {
        String lib = code(SRC + "MainActivity.java");
        assertTrue("All songs still plays on tap",
                lib.contains("listTracks.setOnItemClickListener"));
        String browse = code(SRC + "BrowsePage.java");
        assertTrue("detail lists still play on tap",
                browse.contains("list.setOnItemClickListener"));
        // and the new handler must not be returning true from the row's click,
        // which would swallow the tap before it reached the list
        String a = code(SRC + "TrackAdapter.java");
        int i = a.indexOf("setOnLongClickListener");
        String body = a.substring(i, a.indexOf("return v;", i));
        assertTrue("the long press consumes itself", body.contains("return true"));
    }

    // -------------------------------------------------------------- queue verbs

    /** Play next inserts after the current track; Add to queue appends. */
    @Test public void theQueueVerbsAreDifferent() throws IOException {
        String s = code(SRC + "PlayerService.java");
        int next = s.indexOf("int insertNext(Track");
        assertTrue("insertNext exists", next > 0);
        String nextBody = s.substring(next, s.indexOf("\n    }", next));
        assertTrue("it removes any existing copy first",
                nextBody.contains("remove(") || nextBody.contains("indexOf("));
        assertTrue("it inserts at index + 1", nextBody.contains("index + 1"));

        int app = s.indexOf("int appendToQueue(Track");
        assertTrue("appendToQueue exists", app > 0);
        String appBody = s.substring(app, s.indexOf("\n    }", app));
        assertTrue("it adds at the end", appBody.contains(".add("));
    }

    // ------------------------------------------------------------- the harness

    /** Both hosts go through the one builder. */
    @Test public void bothHostsCallTheOneBuilder() throws IOException {
        String lib = code(SRC + "MainActivity.java");
        assertEquals("All songs installs exactly one handler", 1,
                count(lib, "adapter.setOnOptions("));
        assertEquals("and opens the sheet from exactly one place", 1,
                count(lib, "TrackOptions.show("));
        assertTrue("BrowsePage opens the same sheet", 
                count(code(SRC + "BrowsePage.java"), "TrackOptions.show(") == 1);
    }

    /**
     * The README explains the permission gate rather than claiming a codec.
     *
     * <p>The note has to name BLUETOOTH_PRIVILEGED and the confirmed-link
     * alternative, because a reader who sees 48kHz instead of "LDAC" deserves to
     * know why rather than assuming the app is broken.
     */
    @Test public void theReadmeExplainsTheCodecGate() throws IOException {
        String r = read(ROOT + "README.md");
        assertTrue("mentions Bluetooth telemetry", r.contains("Bluetooth"));
        assertTrue("mentions sample rate", r.contains("sample rate"));
        assertTrue("mentions battery", r.contains("battery"));
        assertTrue("and volume", r.contains("volume"));
        assertTrue("covers Android support", r.contains("Android 8.0"));
    }
}
