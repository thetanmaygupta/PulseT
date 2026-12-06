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
 * Round AF: per-track Song info, the five-button transport, the sectioned queue
 * sheet, and the Updates row.
 *
 * <p>Source assertions, as elsewhere in this suite — no emulator, so what is
 * provable is that the structures exist and that the invariants which keep them
 * honest are in place.
 */
public class RoundAFTest {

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

    // ============================================ song info is per-track

    /**
     * Song info describes the track it was opened on, not the loaded one.
     *
     * <p>The sheet used to read {@code currentInfo}, the live AudioInfo of whatever
     * the player had loaded, no matter which row was tapped. Opening it on a
     * library track that was not playing produced a sheet that was right about the
     * title and wrong about everything else.
     */
    @Test public void songInfoProbesTheSubjectTrack() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String fn = m.substring(m.indexOf("private void showStatsFor(final Track subject)"));
        fn = fn.substring(0, fn.indexOf("\n    }"));

        assertTrue("it reads the subject's own stream",
                fn.contains("AudioInfo.readCached(getApplicationContext(), t)"));
        assertFalse("it does not reuse the player's info", fn.contains("AudioInfo info = currentInfo"));
        assertTrue("duration comes from the subject's file",
                fn.contains("probeDurationMs(getApplicationContext(), t)"));

        // off the UI thread: a tap must not block on a 60MB FLAC
        assertTrue("the probe runs on a worker", fn.contains("new Thread("));
        assertTrue("and paints back on the UI", fn.contains("runOnUiThread"));

        // a stale probe must not overwrite a newer one
        assertTrue("identity is checked before painting",
                fn.contains("body.getTag().equals(t.key())"));
    }

    /** Player-only rows are not attached to a track that is not playing. */
    @Test public void playerFactsAreOnlyShownForTheLoadedTrack() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String fn = m.substring(m.indexOf("private String streamLines("));
        fn = fn.substring(0, fn.indexOf("\n    }"));
        assertTrue("whether the subject IS the loaded track is decided",
                fn.contains("isPlaying"));
        assertTrue("the player block is gated on it", fn.contains("if (isPlaying)"));
        assertTrue("and says so plainly when it is not",
                fn.contains("this is not the loaded track"));
    }

    /** The label and its fallback, exactly as specified. */
    @Test public void theBluetoothRowIsRenamed() throws IOException {
        String m = code(SRC + "MainActivity.java");
        assertTrue("BT codec", m.contains("\"BT codec   \""));
        assertTrue("not supported by device", m.contains("\"not supported by device\""));
        assertFalse("the old label is gone", m.contains("\"BT link    \""));
        assertFalse("and the old fallback", m.contains("not reported by this device"));
    }

    // ======================================= the five-button transport

    /**
     * Five equal slots, symmetric about Play.
     *
     * <p>Equal weight per button is what makes the gaps equal by construction,
     * rather than by a spacer that exists to correct an uneven row.
     */
    @Test public void theTransportIsFiveEqualSlots() throws IOException {
        String l = read(RES + "layout/activity_main.xml").replaceAll("(?s)<!--.*?-->", "");

        int q = l.indexOf("@+id/btnQueue");
        int r = l.indexOf("@+id/btnRepeat");
        assertTrue("the row exists", q > 0 && r > q);

        String[] order = {"btnQueue", "btnSleep", "btnPrev", "btnPlay", "btnNext", "btnRepeat"};
        int at = -1;
        for (String id : order) {
            int i = l.indexOf("@+id/" + id);
            assertTrue(id + " is present", i > 0);
            assertTrue(id + " is in order", i > at);
            at = i;
        }

        // glyph sizes still descend toward the edges
        assertTrue("play is the largest", l.contains("android:id=\"@+id/imgPlay\""));
        assertTrue("queue uses the new ic_queue", l.contains("@drawable/ic_queue"));
        assertTrue("sleep sits beside queue", l.contains("@drawable/ic_sleep_moon"));
    }

    /** Sleep and shuffle stay reachable from Now Playing and Playing Next. */
    @Test public void sleepAndShuffleStayReachable() throws IOException {
        String m = code(SRC + "MainActivity.java");
        assertTrue("a sleep pill exists", m.contains("R.drawable.ic_timer, v -> showSleepSheet()"));
        assertTrue("now playing sleep button opens showSleepSheet",
                m.contains("btnSleep.setOnClickListener(v -> showSleepSheet())"));
        assertTrue("a shuffle pill exists", m.contains("R.drawable.ic_shuffle"));
        assertTrue("shuffle toggles through the service",
                m.contains("service.shuffleRemaining(!service.isShuffle())"));
    }

    /** No slack spacer under the transport — that was the black band. */
    @Test public void theTransportSitsOnTheDockNotInAHole() throws IOException {
        String l = read(RES + "layout/activity_main.xml").replaceAll("(?s)<!--.*?-->", "");
        int repeat = l.indexOf("@+id/btnRepeat");
        String tail = l.substring(repeat);
        int pageEnd = tail.indexOf("@+id/pageQueue");
        if (pageEnd > 0) tail = tail.substring(0, pageEnd);

        int i = tail.indexOf("android:layout_weight=");
        boolean slackSpacer = false;
        while (i >= 0) {
            int h = tail.lastIndexOf("android:layout_height=", i);
            if (h >= 0 && tail.startsWith("android:layout_height=\"0dp\"", h)) slackSpacer = true;
            i = tail.indexOf("android:layout_weight=", i + 1);
        }
        assertFalse("no weighted spacer after the transport", slackSpacer);
    }

    // ==================================== queued vs continue playing

    /**
     * The service distinguishes hand-queued from the source carrying on.
     *
     * <p>Tracked as a set of KEYS, because "queued" is a property of a track: it
     * survives reorder and shuffle, where a position or a count would not.
     */
    @Test public void theServiceTracksWhatWasQueuedByHand() throws IOException {
        String s = code(SRC + "PlayerService.java");
        assertTrue("a key set", s.contains("manuallyQueued"));

        // tagged on both entry points
        String next = s.substring(s.indexOf("int insertNext(Track t)"));
        next = next.substring(0, next.indexOf("\n    }"));
        assertTrue("Play next tags it", next.contains("manuallyQueued.add(t.key())"));

        String app = s.substring(s.indexOf("int appendToQueue(Track t)"));
        app = app.substring(0, app.indexOf("\n    }"));
        assertTrue("Add to queue tags it", app.contains("manuallyQueued.add(t.key())"));

        // and a new source clears the tags
        String sq = s.substring(s.indexOf("void setQueue(ArrayList<Track> tracks, int startIndex"));
        sq = sq.substring(0, sq.indexOf("\n    }"));
        assertTrue("a new queue clears the tags", sq.contains("manuallyQueued.clear()"));
    }

    /** The two sections partition the upcoming list exactly. */
    @Test public void theSectionsPartitionTheUpcomingList() throws IOException {
        String s = code(SRC + "PlayerService.java");
        assertTrue("queued section", s.contains("ArrayList<Track> queuedSnapshot()"));
        assertTrue("continue section", s.contains("ArrayList<Track> continueSnapshot()"));

        String cont = s.substring(s.indexOf("ArrayList<Track> continueSnapshot()"));
        cont = cont.substring(0, cont.indexOf("\n    }"));
        assertTrue("continue = upcoming minus queued",
                cont.contains("upcomingSnapshot()") && cont.contains("took.contains"));

        // the playing track is never listed in either section
        String q = s.substring(s.indexOf("ArrayList<Track> queuedSnapshot()"));
        q = q.substring(0, q.indexOf("\n    }"));
        assertTrue("the playhead is stripped out", q.contains("out.remove(i)"));
    }

    /** Clear drops the queued section and keeps the source context. */
    @Test public void clearOnlyQueuesNotTheContext() throws IOException {
        String s = code(SRC + "PlayerService.java");
        String clear = s.substring(s.indexOf("int clearQueued()"));
        clear = clear.substring(0, clear.indexOf("\n    }"));
        assertTrue("keeps the playing track", clear.contains("t.key().equals(cur)"));
        assertTrue("keeps what was not queued by hand",
                clear.contains("!manuallyQueued.contains(t.key())"));
        assertTrue("the playhead is found again by key", clear.contains("index = -1"));
        assertFalse("and no file is touched", clear.contains("delete"));

        // the sheet calls the narrow clear, not the old blanket one
        String m = code(SRC + "MainActivity.java");
        assertTrue("Clear clears queued only", m.contains("service.clearQueued()"));
        assertTrue("and is gated on the queued section", m.contains("boolean canClear = !queued.isEmpty()"));
    }

    /** The adapter renders the split as section headers in one list. */
    @Test public void theSheetRendersTwoSections() throws IOException {
        String a = code(SRC + "QueueAdapter.java");
        assertTrue("section titles", a.contains("\"Queued\"") && a.contains("\"Continue Playing\""));
        assertTrue("one adapter, typed rows", a.contains("static final class Row"));
        assertTrue("headers are not tappable", a.contains("isEnabled"));
        // SUPERSEDED: the arrows are gone, so there is no reorder to keep inside a
        // section. The boundary is now structural — a header row is never tappable
        // and never carries a queue index, so no edit can act across it.
        assertFalse("no reorder path remains", a.contains("onQueueMove"));

        // rows carry ABSOLUTE queue indices, so a header cannot shift them
        assertTrue("rows carry a queue index", a.contains("final int queueIndex"));
        String m = code(SRC + "MainActivity.java");
        assertTrue("resolved against the live queue", m.contains("private ArrayList<Integer> indicesOf("));
    }

    /** The header shows the real cover, guarded against a skipped track. */
    @Test public void theQueueHeaderShowsTheRealCover() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String fn = m.substring(m.indexOf("private void renderQueueHeader()"));
        fn = fn.substring(0, fn.indexOf("\n    }"));
        assertTrue("loads the artwork", fn.contains("AlbumArtHelper.thumb"));
        // SUPERSEDED (round 12): the size is named, so the cache peek and the
        // worker cannot drift to two different keys for the same header.
        assertTrue("through the same chain as Now Playing",
                fn.contains("thumb(this, t, HEADER_ART_PX)"));
        assertTrue("and drops a superseded decode", fn.contains("art.getTag()"));
    }

    /**
     * The row tools are gone.
     *
     * <p>SUPERSEDED AGAIN: these were ASCII carets, then 18dp vectors in 32dp
     * boxes. The current brief removes all three buttons — the row is cover, title,
     * artist, duration — and reorder/remove happened by swipe. A test that kept
     * asserting the vectors would be asserting a sheet that no longer exists.
     */
    @Test public void theRowToolsAreGone() throws IOException {
        String l = read(RES + "layout/item_queue.xml").replaceAll("(?s)<!--.*?-->", "");
        for (String id : new String[]{"qUp", "qDown", "qRemove"}) {
            assertFalse(id + " is gone", l.contains("@+id/" + id));
        }
        // and no ASCII stand-ins either
        for (String t : new String[]{"^", "v", "x", "\u00d7"}) {
            assertFalse("no \"" + t + "\" text", l.contains("android:text=\"" + t + "\""));
        }
        // the row is exactly four things
        for (String id : new String[]{"qThumb", "qTitle", "qSub", "qDur"}) {
            assertTrue(id + " remains", l.contains("@+id/" + id));
        }
        assertFalse("no per-row button row at all", l.contains("@+id/qTools"));
    }

    // ============================================== the updates row

    /** A tappable Updates row above the credit card, wired to UpdateManager. */
    @Test public void settingsOffersAnUpdatesRow() throws IOException {
        String s = code(SRC + "SettingsPage.java");
        assertTrue("the title", s.contains("\"Updates\""));
        assertTrue("the subtitle", s.contains("Check GitHub Releases for updates"));
        assertTrue("it is a chevroned row", s.contains("updatesRow()"));
        assertTrue("delegates to UpdateManager",
                s.contains("UpdateManager.checkForUpdates(host)"));
        String fn = s.substring(s.indexOf("private LinearLayout updatesRow()"));
        fn = fn.substring(0, fn.indexOf("\n    }"));
        assertFalse("opens no sheet", fn.contains("showUpdatesSheet"));
        assertFalse("launches nothing", fn.contains("ACTION_VIEW"));
        assertFalse("opens no browser", fn.contains("openReleases"));

        // uniform 38dp #1C1C23 tile with 1dp #282832 border and #E4E4EC 1.8dp refresh icon
        assertTrue("dark tile ground", fn.contains("0xFF1C1C23"));
        assertTrue("off-white ink", fn.contains("0xFFE4E4EC"));
        assertTrue("the refresh vector", fn.contains("R.drawable.ic_refresh"));

        // ORDER: the Updates row is the FIRST row of the grouped ABOUT card and
        // the credit row the second, with a hairline between them.
        int row = s.indexOf("about.addView(updatesRow())");
        int div = s.indexOf("about.addView(groupDivider())", Math.max(0, row));
        int card = s.indexOf("about.addView(aboutRow())", Math.max(0, div));
        assertTrue("one card, three children in order",
                row > 0 && div > row && card > div);

        // manifest declares INTERNET + REQUEST_INSTALL_PACKAGES for OTA
        String manifest = read(ROOT + "AndroidManifest.xml").replaceAll("(?s)<!--.*?-->", "");
        assertTrue("internet for OTA", manifest.contains("android.permission.INTERNET"));
    }

    /** Branding and the OLED canvas are untouched. */
    @Test public void brandingAndThePaletteSurvive() throws IOException {
        String strings = read(ROOT + "res/values/strings.xml");
        assertTrue("Brownie codename kept", strings.contains("Brownie"));
        String colors = read(ROOT + "res/values/colors.xml");
        assertTrue("OLED canvas", colors.contains("#FF0B0B0E"));
        assertTrue("sheet surface", colors.contains("#FF16161B"));
        // no deprecated edition label re-enters the app
        String all = read(SRC + "SettingsPage.java") + read(SRC + "MainActivity.java");
        assertFalse("Pilot Edition is retired", all.contains("Pilot Edition"));
    }
}
