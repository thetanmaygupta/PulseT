package com.pulset.app;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Round AM: the brand pass and the six behavioural fixes.
 *
 * <p>Same convention as the rest of the suite — source and resource assertions,
 * because there is no emulator. What is provable here is that the geometry is
 * inside the safe zone, that the identically-named sizes are identical, and that
 * the orderings are written down where the defects were.
 */
public class RoundAMTest {

    private static final String SRC = "src/com/pulset/app/";
    private static final String RES = "res/";

    private String read(String p) throws IOException {
        return new String(Files.readAllBytes(new java.io.File(p).toPath()),
                StandardCharsets.UTF_8);
    }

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

    private static int count(String hay, String needle) {
        int n = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    // =========================================== 1 · the launcher icon

    /**
     * The emblem is inside the 66% window, not merely inside the 72 safe zone.
     *
     * <p>Parses the real path data: M/L pairs are coordinates, and an arc's
     * endpoint is the second pair after rotation and both flags. Radii are not
     * coordinates — a naive number scan fails on them, which is why this walks
     * the commands.
     */
    @Test public void theEmblemSurvivesEveryMask() throws IOException {
        String fg = read(RES + "drawable/ic_launcher_foreground.xml");
        double minX = 1e9, maxX = -1e9, minY = 1e9, maxY = -1e9;
        int coords = 0;

        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("pathData=\"([^\"]+)\"").matcher(fg);
        while (m.find()) {
            String d = m.group(1).replace("\n", " ");
            java.util.regex.Matcher c = java.util.regex.Pattern
                    .compile("([ML])\\s*(-?\\d+(?:\\.\\d+)?),\\s*(-?\\d+(?:\\.\\d+)?)")
                    .matcher(d);
            while (c.find()) {
                double x = Double.parseDouble(c.group(2));
                double y = Double.parseDouble(c.group(3));
                minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                minY = Math.min(minY, y); maxY = Math.max(maxY, y);
                coords++;
            }
            java.util.regex.Matcher a = java.util.regex.Pattern
                    .compile("A\\s*-?\\d+(?:\\.\\d+)?,-?\\d+(?:\\.\\d+)?\\s+-?\\d+"
                            + "(?:\\.\\d+)?\\s+[01]\\s*,?\\s*[01]\\s*,?\\s*"
                            + "(-?\\d+(?:\\.\\d+)?),\\s*(-?\\d+(?:\\.\\d+)?)")
                    .matcher(d);
            while (a.find()) {
                double x = Double.parseDouble(a.group(1));
                double y = Double.parseDouble(a.group(2));
                minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            }
        }
        assertTrue("the mark has geometry", coords >= 8);

        // 66% of a 108 foreground maps into 72dp, i.e. the visible window is
        // 18..90, and the shrink clips anything outside 22..86.
        double pad = 2.0;   // bars are 4 wide, arcs round by 2
        assertTrue("left " + minX, minX - pad >= 22);
        assertTrue("right " + maxX, maxX + pad <= 86);
        assertTrue("top " + minY, minY - pad >= 22);
        assertTrue("bottom " + maxY, maxY + pad <= 86);
    }

    /** SUPERSEDED: off-white #F4F4F6 background for the (P|T) emblem. */
    @Test public void theBackgroundIsCrispWhite() throws IOException {
        String bg = read(RES + "drawable/ic_launcher_background.xml")
                .replaceAll("(?s)<!--.*?-->", "");
        assertTrue("off-white #F4F4F6 fill", bg.contains("android:fillColor=\"#FFF4F4F6\""));
        // the old obsidian tile and its amber glow are gone from the ART
        assertFalse("no obsidian", bg.contains("#0B0B0E"));
        assertFalse("no amber glow", bg.contains("F5A623"));
    }

    /** The monochrome layer keeps the counter as a hole. */
    @Test public void theMonochromeKeepsTheCounter() throws IOException {
        String mono = read(RES + "drawable/ic_launcher_monochrome.xml");
        assertTrue("the counter is cut, not painted", mono.contains("evenOdd"));
        // SUPERSEDED: (P|T) monochrome silhouette — parentheses, P, 2 center bars, T
        assertTrue("the P", mono.contains("M33.00,43.00"));
        assertTrue("the T", mono.contains("M61.20,43.00"));
        assertTrue("center pulse bars", mono.contains("A1.80,1.80 0 0,1"));
        // one colour only: a themed icon is tinted to a single value
        assertFalse("no amber in the silhouette", mono.contains("E5A032"));
        // and both adaptive entries declare it
        for (String f : new String[]{"ic_launcher.xml", "ic_launcher_round.xml"}) {
            assertTrue(f + " declares the mono layer",
                    read(RES + "mipmap-anydpi-v26/" + f)
                            .contains("@drawable/ic_launcher_monochrome"));
        }
    }

    /** Legacy densities exist, so a pre-26 launcher is not left with a hole. */
    @Test public void theLegacyDensitiesExist() throws IOException {
        for (String d : new String[]{"mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"}) {
            java.io.File png = new java.io.File(RES + "mipmap-" + d + "/ic_launcher.png");
            assertTrue(d + " has a legacy tile", png.isFile() && png.length() > 200);
        }
    }

    /** SUPERSEDED: in-app tile uses the new (P|T) mark on #F4F4F6 squircle. */
    @Test public void theBrandTileIsTheSameMark() throws IOException {
        String logo = read(RES + "drawable/logo_tile_new.xml");
        assertTrue("counter cut", logo.contains("evenOdd"));
        assertTrue("charcoal ink #141416", logo.contains("#FF141416"));
        assertTrue("amber bars #E5A032", logo.contains("#FFE5A032"));
        assertTrue("off-white #F4F4F6 ground", logo.contains("#FFF4F4F6"));
        assertTrue("squircle corner", logo.contains("13.89"));
    }

    // =========================================== 2 · the ABOUT badges

    @Test public void theAboutBadgesAlign() throws IOException {
        String s = code(SRC + "SettingsPage.java");

        // SUPERSEDED (Round AR): uniform 38dp tiles across all rows + ABOUT card
        assertTrue("38dp", s.contains("BADGE_SIZE_DP = 38"));
        assertTrue("11dp", s.contains("BADGE_RADIUS_DP = 11"));
        assertTrue("the brand radius is the same number",
                s.contains("BRAND_TILE_RADIUS_DP = 11"));

        // both badges are built from BADGE_SIZE_DP, so they cannot drift
        assertEquals("three consumers of the shared size", 3,
                count(s, "dp(BADGE_SIZE_DP), dp(BADGE_SIZE_DP)"));
        assertTrue("and its radius", s.contains("setCornerRadius(dp(BRAND_TILE_RADIUS_DP))"));
        assertTrue("clipped to that outline", s.contains("logo.setClipToOutline(true)"));

        assertTrue("the hairline follows the badge column",
                s.contains("lp.leftMargin = dp(60)"));

        // and the off-white ground is behind the vector, so the corner is real
        assertTrue("an off-white badge ground", s.contains("tileBg.setColor(0xFFF4F4F6)"));
    }

    // =========================================== 3 · the transport glyph

    /** The glyph follows the service on every bind, not only on a callback. */
    @Test public void theGlyphFollowsTheServiceOnBind() throws IOException {
        String m = code(SRC + "MainActivity.java");

        String restore = fn(m, "private void restoreUiFromService()");
        assertTrue("the bind path syncs it", restore.contains("syncPlayGlyphFromService()"));

        String sync = fn(m, "private void syncPlayGlyphFromService()");
        assertTrue("it reads the service", sync.contains("service.isPlaying()"));
        assertTrue("and paints the transport", sync.contains("setPlayGlyph(playing)"));
        assertTrue("and the mini player", sync.contains("renderMiniPlayGlyph(playing)"));
        assertTrue("and the library row", sync.contains("adapter.setCurrent("));
        assertTrue("and records it for the optimistic path",
                sync.contains("glyphShowingPause = playing"));
        assertTrue("and it is guarded on a live service", sync.contains("service == null"));

        // onServiceConnected is what calls restoreUiFromService
        String conn = m.substring(m.indexOf("public void onServiceConnected"));
        conn = conn.substring(0, conn.indexOf("onServiceDisconnected"));
        assertTrue("the connection restores the whole UI",
                conn.contains("restoreUiFromService()"));
    }

    // ====================================== 4 + 5 · sheets that linger

    /**
     * A meaningful tap closes the sheet by SLIDING, and the follow-up runs after.
     *
     * <p>The kit animates the panel off in 180ms and runs the caller's work from
     * the end-action, which is what orders "the sheet left" before "the page
     * arrived". A null or already-closed dialog still runs the work, so a tap can
     * never be swallowed.
     */
    @Test public void sheetTapsCloseBySliding() throws IOException {
        String kit = code(SRC + "SheetKit.java");
        String close = fn(kit, "static void close(final AlertDialog dialog, final Runnable after)");

        assertTrue("it moves the panel off the bottom",
                close.contains("translationY(target)"));
        assertTrue("on the dismiss duration", close.contains("DISMISS_MS"));
        assertTrue("accelerating away, like the swipe",
                close.contains("new AccelerateInterpolator()"));
        assertTrue("and the follow-up is in the end action",
                close.contains("withEndAction") && close.contains("done.run()"));
        assertTrue("a closed sheet still runs the follow-up",
                close.contains("!dialog.isShowing()"));
        assertTrue("the panel is found inside the host", close.contains("panelOf(dialog)"));

        String m = code(SRC + "MainActivity.java");
        String helper = fn(m, "private void closeSheetThen(Runnable after)");
        assertTrue("the field is cleared before the call",
                helper.indexOf("sheetDialog = null") < helper.indexOf("SheetKit.close"));
        assertTrue("and it delegates", helper.contains("SheetKit.close(d, after)"));
    }

    /** Show artist: the pill closes the sheet, and navigation waits for it. */
    @Test public void showArtistClosesFirst() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String open = fn(m, "private void openArtistOf(Track t)");
        assertTrue("sequenced on the slide",
                open.contains("closeSheetThen(() -> goToArtist(name))"));
        assertFalse("no dismiss that can race the page", open.contains("dismissSheet();"));
    }

    /** Add to Playlist: slide, refresh, and no success toast anywhere. */
    @Test public void addToPlaylistClosesAndStaysQuiet() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String add = fn(m, "private void showAddToPlaylist(Track t)");

        assertTrue("it slides shut", add.contains("closeSheet()"));
        assertTrue("the track is written", add.contains("Playlists.addTrack("));
        assertTrue("and the counts refresh", add.contains("refreshPlaylistCounts()"));
        // the write happens before the animation, so it cannot be lost
        assertTrue("write before close",
                add.indexOf("Playlists.addTrack(") < add.indexOf("closeSheet()"));

        // the toast is gone from BOTH paths that add a track
        assertFalse("no toast on the pick path", add.contains("toast(\"Added to"));
        String create = fn(m, "private void promptNewPlaylist(Track trackToAdd, Runnable after)");
        assertFalse("no toast on the create path", create.contains("toast(\"Added to"));
        // and no U+201C-quoted "Added to" survives anywhere in the class
        assertFalse("the phrase is gone from the file", m.contains("\"Added to \\u201C\""));
    }

    // =========================================== 6 · the header cover

    /**
     * The header is repainted only when its BITMAP is wrong.
     *
     * <p>Two questions that were being confused: "is the cover decoded at this
     * size" (a cache question, answered per-size in a shared LruCache) and "is
     * the cover on screen" (a question about this ImageView). The header asked
     * the first, so a cold 144px entry made it hide a correct 96px-adjacent
     * bitmap and show the glyph. It now compares identity first.
     */
    @Test public void theHeaderComparesBitmapsNotCacheKeys() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String head = fn(m, "private void renderQueueHeader()");

        assertTrue("the on-screen bitmap is read",
                head.contains("BitmapDrawable) art.getDrawable()"));
        assertTrue("and compared by identity", head.contains("onScreen == cached"));
        // both operands are read before they are compared, and the comparison
        // short-circuits BEFORE anything is hidden or re-decoded
        assertTrue("the on-screen bitmap is read first",
                head.indexOf("Bitmap onScreen =") < head.indexOf("Bitmap cached ="));
        assertTrue("nothing is hidden until the comparison has run",
                head.indexOf("onScreen == cached") < head.indexOf("View.INVISIBLE"));

        assertTrue("the glyph is only for a header with nothing",
                head.contains("if (onScreen == null)"));
        assertTrue("the decode is still tag-guarded", head.contains("art.getTag()"));

        // one size constant, used by both the peek and the decode
        assertTrue("144 stated once", m.contains("HEADER_ART_PX = 144"));
        assertEquals("two consumers", 2, count(head, "HEADER_ART_PX"));
    }

    // =========================================== 7 · the picker CTA

    /** The Add N songs pill is filled from the live accent, like its ticks. */
    @Test public void thePickerPillIsLiveAccent() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String upd = fn(m, "private void updatePickerConfirm()");

        assertTrue("the live accent", upd.contains("AccentManager.getAccentColor(this)"));
        assertTrue("built, not referenced from a drawable",
                upd.contains("rounded(dp(32), live)"));
        assertTrue("ink is the on-accent", upd.contains("ThemeManager.onAccentFor(this, live)"));
        assertFalse("the static amber fill is gone", upd.contains("bg_pill_accent"));

        // and the adapter's ticks get the same colour
        assertTrue("the ticks are kept in step", upd.contains("pickerAdapter.setAccent(live)"));
        String open = fn(m, "void showAddSongsSheet(String playlist, Runnable onDone)");
        assertTrue("seeded from the same read",
                open.contains("setAccent(AccentManager.getAccentColor(this))"));

        // the disabled state is unchanged
        assertTrue("still dims at zero", upd.contains("bg_pill_disabled"));
    }
}
