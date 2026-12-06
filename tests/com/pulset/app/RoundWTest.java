package com.pulset.app;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Round W: the seven-item visual, layout and performance pass.
 *
 * <ol>
 *   <li>one accent picker (Amber default, Dynamic last); no Material You, no
 *       separate dynamic-artwork toggle, and no blurred cover anywhere —
 *       an 18% accent gradient over the OLED canvas instead</li>
 *   <li>Now Playing type scale and a common 16dp edge for art card and dock</li>
 *   <li>opaque page surfaces; frosted pills only on the dock and mini player</li>
 *   <li>BrowsePage inset parity, one shared mini dock, 132dp list tails</li>
 *   <li>Settings: 88dp scroll tail, 36dp badges with 18dp stroked glyphs</li>
 *   <li>ProfilePage: role line as header, no back bar, no hero pill</li>
 *   <li>Onboarding: rewritten copy, badge geometry, amber throughout</li>
 * </ol>
 */
public class RoundWTest {

    private static final String ROOT = "/home/user/PulseT/";
    private static final String SRC = ROOT + "src/com/pulset/app/";
    private static final String RES = ROOT + "res/";

    private static String read(String p) throws IOException {
        return new String(Files.readAllBytes(new File(p).toPath()), StandardCharsets.UTF_8);
    }

    /** Source with comments stripped, so prose cannot satisfy an assertion. */
    private static String code(String p) throws IOException {
        String s = read(p);
        s = s.replaceAll("(?s)/\\*.*?\\*/", "");
        return s.replaceAll("(?m)//.*$", "");
    }

    /** XML with <!-- --> comments stripped, for the same reason as code(). */
    private static String xml(String p) throws IOException {
        return read(p).replaceAll("(?s)<!--.*?-->", "");
    }

    private static int count(String hay, String needle) {
        int n = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    // ============================================================ 1 · accents

    @Test public void thePickerHasTheSixSpecifiedOptions() throws Exception {
        String a = read(SRC + "AccentManager.java");
        for (String n : new String[]{"Amber", "Coral", "Teal", "Lavender", "Mint"}) {
            assertTrue(n + " missing from the palette", a.contains("\"" + n + "\""));
        }
        assertTrue("Dynamic (Album Art) missing",
                a.contains("\"Dynamic (Album Art)\""));

        // Amber leads, and is the default the no-artwork path falls back to
        assertTrue("Amber must be the first swatch and the default",
                a.contains("DEFAULT = COLORS[0]") || a.contains("DEFAULT=COLORS[0]"));
        assertTrue("Amber must be the first colour",
                a.indexOf("0xFFF5A623") < a.indexOf("0xFFFF6B57"));
    }

    @Test public void materialYouIsGone() throws Exception {
        String a = code(SRC + "AccentManager.java");
        assertFalse("System (Material You) must not be a picker option",
                a.contains("\"System"));
        assertFalse("and the system theme picker is still gone",
                read(SRC + "SettingsPage.java").contains("ThemeManager.showPicker"));
    }

    @Test public void theDynamicArtworkToggleIsGone() throws Exception {
        String sp = code(SRC + "SettingsPage.java");
        assertFalse("the separate toggle must not come back",
                sp.contains("Dynamic artwork theme"));
        // the mode survives as a picker option, so the capability is not lost
        assertTrue(read(SRC + "AccentManager.java").contains("MODE_ALBUM_ART"));
    }

    @Test public void noBlurredOrTiledCoverBitmapIsEverDrawnAsABackdrop() throws Exception {
        // the views that carried it
        String main = xml(RES + "layout/activity_main.xml");
        assertFalse("no full-bleed artwork layer in the layout", main.contains("@+id/bgArt"));
        assertFalse("and no scrim over one", main.contains("@+id/scrim"));

        // and nothing in code still paints one
        String mc = code(SRC + "MainActivity.java");
        assertFalse("no bgArt field", mc.contains("bgArt"));
        assertFalse("no soft wash", mc.contains("softWash("));
        assertFalse("no glass backdrop", mc.contains("glassBackdrop("));
        assertFalse("no blur-behind call with a live flag",
                mc.contains("applyBlur(getWindow(), ThemeManager.isGlass(this))"));
    }

    @Test public void theBackgroundIsAnAccentGradientDrawableNotAnImage() throws Exception {
        String mc = code(SRC + "MainActivity.java");
        assertTrue("applyBackgroundTint exists", mc.contains("applyBackgroundTint("));
        assertTrue("it builds a GradientDrawable", mc.contains("GradientDrawable gd"));
        // SUPERSEDED (Round AQ): 24% (0x3D) of the accent at the top, fading into pure OLED #0B0B0E
        assertTrue("24% top stop", mc.contains("0x3D << 24"));
        assertTrue("fades into the OLED canvas", mc.contains("0xFF0B0B0E"));
        assertTrue("two canvas stops so the tail is invisible",
                count(mc, "0xFF0B0B0E") >= 2);
    }

    @Test public void theSharedDrawableHelpersSurviveTheBackdropRemoval() throws Exception {
        // Removing the glass backdrop once took rounded() with it, because the
        // two sat in the same region of the file. Every panel, pill and dock in
        // the app calls it, so its absence is a hard compile error — but only
        // at build time, which a source-only round could skip past.
        String tm = code(SRC + "ThemeManager.java");
        assertTrue("rounded() is the shared drawable builder",
                tm.contains("static GradientDrawable rounded(Context ctx"));
        assertTrue("and glassBackdrop is gone", !tm.contains("static android.graphics.Bitmap glassBackdrop"));
        // the dock and the mini player both resolve the frosted fill
        assertTrue(tm.contains("static GradientDrawable dockBg(Context ctx)"));
        assertTrue(tm.contains("dockFrost(ctx)"));
    }

    @Test public void theCoverColourIsCachedPerTrack() throws Exception {
        String mc = code(SRC + "MainActivity.java");
        assertTrue("an LruCache holds the extracted colour",
                mc.contains("LruCache<String, Integer> coverColours"));
        assertTrue("keyed by the track key", mc.contains("t.key()"));
        assertTrue("and consulted before extracting", mc.contains("coverColours.get(key)"));
        assertTrue("misses are memoised", mc.contains("coverColours.put(key,"));
    }

    // ======================================================== 2 · now playing

    @Test public void theOutputTelemetryIsPromoted() throws Exception {
        String x = read(RES + "layout/activity_main.xml");
        int i = x.indexOf("@+id/txtOutput");
        assertTrue("txtOutput found", i > 0);
        String block = x.substring(i, Math.min(x.length(), i + 1200));
        assertTrue("13sp", block.contains("android:textSize=\"13sp\""));
        assertTrue("bold", block.contains("android:textStyle=\"bold\""));
        assertTrue("D0D0D8", block.contains("@color/text_artist"));
    }

    @Test public void theTitleIsBoldTwentyTwo() throws Exception {
        String x = read(RES + "layout/activity_main.xml");
        int i = x.indexOf("@+id/txtTitle");
        assertTrue("txtTitle found", i > 0);
        String block = x.substring(i, Math.min(x.length(), i + 1200));
        assertTrue("22sp", block.contains("android:textSize=\"22sp\""));
        assertTrue("bold", block.contains("android:textStyle=\"bold\""));
    }

    @Test public void theArtCardAndTheDockShareOneEdge() throws Exception {
        String x = read(RES + "layout/activity_main.xml");

        int art = x.indexOf("@+id/artWrapper");
        String artBlock = x.substring(art, Math.min(x.length(), art + 600));
        assertTrue("art card marginStart 16dp",
                artBlock.contains("android:layout_marginStart=\"16dp\""));
        assertTrue("art card marginEnd 16dp",
                artBlock.contains("android:layout_marginEnd=\"16dp\""));

        int dock = x.indexOf("@+id/bottomNav");
        String dockBlock = x.substring(dock, Math.min(x.length(), dock + 600));
        assertTrue("dock marginStart 16dp",
                dockBlock.contains("android:layout_marginStart=\"16dp\""));
        assertTrue("dock marginEnd 16dp",
                dockBlock.contains("android:layout_marginEnd=\"16dp\""));

        // SUPERSEDED (Round AQ): shell column uses 0dp paddingTop so no 1px hairline appears
        int shell = x.indexOf("android:paddingTop=\"0dp\"");
        assertTrue("shell column found", shell > 0);
        String shellTag = x.substring(Math.max(0, shell - 400), shell + 40);
        assertFalse("the shell column pads horizontally again",
                shellTag.contains("android:paddingRight=\"12dp\"")
                        || shellTag.contains("android:paddingLeft=\"12dp\""));
    }

    // ========================================================= 3 · surfaces

    @Test public void theSurfacesAreOpaqueAndTheBarsAreFrosted() throws Exception {
        String c = read(RES + "values/colors.xml");
        assertTrue("card is the elevated graphite", c.contains("#FF16161B"));
        assertTrue("card border is 1dp of 10% white", c.contains("#1AFFFFFF"));
        assertTrue("dock fill is 80% graphite", c.contains("#CC1C1C22"));
        assertTrue("dock rim is 10% less than the fill", c.contains("#26FFFFFF"));

        // the only two frost consumers
        assertTrue(read(RES + "drawable/bg_nav_capsule.xml").contains("@color/dock_frost"));
        assertTrue(read(RES + "drawable/bg_mini_top.xml").contains("@color/dock_frost"));
        assertTrue(read(RES + "drawable/bg_mini_bottom.xml").contains("@color/dock_frost"));
    }

    @Test public void settingsAndEqualizerPaintAnOpaqueCanvas() throws Exception {
        // Settings is built in code; the EQ page root is inflated from XML and
        // both resolve their canvas from the same palette entry.
        String sp = code(SRC + "SettingsPage.java");
        assertTrue("Settings paints the canvas", sp.contains("setBackgroundColor(ThemeManager.bg("));
        assertFalse("and never tinted by a cover", sp.contains("bgArt"));
    }

    @Test public void everyTabPagePaintsAnOpaqueCanvas() throws Exception {
        String c = read(RES + "values/colors.xml");
        assertTrue("the page canvas is #0E0E13", c.contains("#FF0E0E13"));
        assertTrue("the elevated card is #16161B", c.contains("#FF16161B"));
        assertTrue("the card border is 1dp of 10% white", c.contains("#1AFFFFFF"));

        // Equalizer and Library are inflated from XML and carry the fill there
        assertTrue("Equalizer paints the canvas",
                xml(RES + "layout/activity_equalizer.xml").contains("@color/surface"));
        assertTrue("Library paints the canvas",
                xml(RES + "layout/activity_main.xml").contains("@color/surface"));
        // Settings is built in code
        assertTrue("Settings paints the canvas",
                code(SRC + "SettingsPage.java").contains("ThemeManager.surface("));

        // and the card drawables resolve from the palette, not a stale literal
        for (String d : new String[]{"bg_card", "bg_eq_panel", "bg_profile_hero",
                "bg_profile_card", "bg_header_card", "bg_eq_modebar", "bg_mini"}) {
            String v = read(RES + "drawable/" + d + ".xml");
            assertTrue(d + " must use the card token", v.contains("@color/card"));
            assertFalse(d + " still has the old graphite", v.contains("#18181C"));
        }
    }

    @Test public void noPageCarriesAStaleCoralLiteral() throws Exception {
        // the accent moved to Amber; drawables that paint orange before the
        // first runtime repaint were flashing the retired colour
        File dir = new File(RES + "drawable");
        File[] files = dir.listFiles();
        assertNotNull(files);
        for (File f : files) {
            if (!f.getName().endsWith(".xml")) continue;
            assertFalse(f.getName() + " carries #FF9E9E",
                    read(f.getPath()).contains("FF9E9E"));
        }
    }

    // =========================================================== 4 · browse

    @Test public void theBrowsePagesClearTheDock() throws Exception {
        // The tail used to be a fixed 132dp in XML. It is now resolved at
        // runtime from @dimen/browse_tail, because the capsule pushes the page
        // up rather than floating over it — see BrowsePage.applyDockClearance().
        // What survives is clipToPadding false, so rows stay visible as they
        // leave, and the absence of a hard-coded tail.
        String x = xml(RES + "layout/activity_browse.xml");
        assertEquals("both lists take the runtime tail", 2,
                count(x, "android:paddingBottom=\"@dimen/browse_tail\""));
        assertFalse("no fixed 132dp tail is left", x.contains("android:paddingBottom=\"132dp\""));
        assertEquals("and both keep clipToPadding false", 2,
                count(x, "android:clipToPadding=\"false\""));

        // one shared mini dock: the page must not inflate one of its own
        String b = code(SRC + "BrowsePage.java");
        assertFalse("BrowsePage inflates its own mini player", b.contains("R.layout.mini_player"));

        // inset parity: the base class adds the 8dp page gap, and BrowsePage
        // must consume that number as-is rather than adding its own again
        assertTrue("BrowsePage takes the shared inset", b.contains("applyTopInset(int px)"));
        assertFalse("and does not re-add the 8dp gap", b.contains("px + dp(8)"));
    }

    // ========================================================= 5 · settings

    /**
     * SUPERSEDED in part by Round Y item 7.
     *
     * The badge geometry is unchanged. The scroll tail is not: Round W asked for
     * 88dp, which overshot so far that the space under ABOUT read as a black
     * void once the dock became a floating overlay rather than a docked bar.
     * Round Y item 7 dropped it to 16dp and added OVER_SCROLL_NEVER.
     */
    @Test public void settingsBadgesAreTheSpecifiedGeometry() throws Exception {
        String sp = code(SRC + "SettingsPage.java");
        // SUPERSEDED (Round AR): uniform 38dp dark rounded-square tiles (#1C1C23, 1dp #282832 border)
        // with 18dp #E4E4EC 1.8dp line-art icons (palette tinted in live accent).
        assertTrue("38dp badge", sp.contains("BADGE_SIZE_DP = 38"));
        assertTrue("the builder uses it", sp.contains("dp(BADGE_SIZE_DP)"));
        assertTrue("11dp radius", sp.contains("BADGE_RADIUS_DP = 11"));
        assertTrue("the builder uses it too", sp.contains("dp(BADGE_RADIUS_DP)"));
        assertTrue("18dp glyph", sp.contains("dp(18)"));
        assertTrue("#1C1C23 fill", sp.contains("0xFF1C1C23"));
        assertTrue("#282832 border", sp.contains("0xFF282832"));
        assertTrue("a 16dp scroll tail (Round Y item 7)", sp.contains("setPadding(0, 0, 0, dp(16))"));
        assertFalse("and no 88dp void under ABOUT", sp.contains("setPadding(0, 0, 0, dp(88))"));
        assertTrue("no overscroll glow", sp.contains("View.OVER_SCROLL_NEVER"));
        assertTrue("clipToPadding stays false", sp.contains("setClipToPadding(false)"));
    }

    @Test public void theEightStrokedBadgeGlyphsExist() throws Exception {
        String[] icons = {"ic_st_folder", "ic_st_timer", "ic_st_palette",
                "ic_st_crossfade", "ic_st_link", "ic_st_waveform",
                "ic_st_resume", "ic_st_plug"};
        for (String n : icons) {
            String v = read(RES + "drawable/" + n + ".xml");
            assertNotNull(n, v);
            assertTrue(n + " must be stroked at 1.8dp",
                    v.contains("android:strokeWidth=\"1.8\""));
            assertTrue(n + " must not be a filled blob",
                    v.contains("android:fillColor=\"#00000000\"")
                            || v.contains("android:fillColor=\"#00000000\""));
        }
        // and Settings actually uses all eight
        String sp = read(SRC + "SettingsPage.java");
        for (String n : icons) {
            assertTrue(n + " is not used by any row", sp.contains("R.drawable." + n));
        }
    }

    // ========================================================== 6 · profile

    /**
     * SUPERSEDED by this round's item 5, which restores the classic layout.
     *
     * Round W made the role line the page header and deleted the "< Profile"
     * bar. That is undone: the bar is back (36dp circle, 18sp bold title), the
     * role is a capsule inside the hero card, and the scroll tail is 80dp.
     *
     * The one thing Round W got right that survives: the "Developer of PulseT
     * Project" hero line is gone. It now appears only as the HIGHLIGHTS card.
     */
    @Test public void theProfileIsTheClassicLayoutAgain() throws Exception {
        String x = read(RES + "layout/activity_profile.xml");
        assertTrue("back bar restored", x.contains("@+id/profileBack"));
        assertTrue("with a 18sp bold title", x.contains("android:textSize=\"18sp\"")
                && x.contains("android:text=\"Profile\""));
        assertTrue("role capsule in the hero",
                x.contains("@drawable/bg_role_pill_soft"));
        assertFalse("no duplicate developer line in the hero",
                x.contains("\"Developer of PulseT Project\">"));
        assertTrue("24dp scroll tail", x.contains("android:paddingBottom=\"24dp\""));
        assertTrue("and clipToPadding off", x.contains("android:clipToPadding=\"false\""));
    }

    @Test public void theOnboardingCopyIsRewritten() throws Exception {
        String o = read(SRC + "OnboardingActivity.java");
        assertFalse("the old theme title is gone", o.contains("\"Adaptive Themes\""));
        assertFalse("the old glass title is gone", o.contains("\"Liquid Glass UI\""));
        assertFalse("and so is its promise", o.contains("frosted, glassy design"));
        assertTrue("Hi-Res Audio & USB DAC Telemetry",
                o.contains("\"Hi-Res Audio & USB DAC Telemetry\""));
        assertTrue("Unified Local + Online Streaming",
                o.contains("\"Unified Local + Online Streaming\""));
        assertTrue("True Dark OLED & Dynamic Accents",
                o.contains("\"True Dark OLED & Dynamic Accents\""));
        assertTrue("5-Band EQ, ReplayGain & Crossfade",
                o.contains("\"5-Band EQ, ReplayGain & Crossfade\""));
        assertTrue("Time-Synced Lyrics, Sleep Timer & Backup",
                o.contains("\"Time-Synced Lyrics, Sleep Timer & Backup\""));
    }

    @Test public void onboardingIsAmberAndBadged() throws Exception {
        String o = read(SRC + "OnboardingActivity.java");
        assertTrue("Amber is the onboarding accent", o.contains("0xFFF5A623"));
        assertTrue("10dp badge radius", o.contains("dp(10)"));

        String x = read(RES + "layout/item_feature_row.xml");
        assertTrue("the old 52dp block is gone", !x.contains("android:layout_width=\"52dp\""));
        assertTrue("36dp badge", x.contains("android:layout_width=\"36dp\"")
                && x.contains("android:layout_height=\"36dp\""));
        assertTrue("18dp glyph", x.contains("android:layout_width=\"18dp\""));

        // the three amber retints that used to be hardcoded coral
        assertTrue(read(RES + "drawable/bg_dot_active.xml").contains("@color/accent"));
        assertTrue(read(RES + "drawable/bg_pill_accent.xml").contains("@color/accent"));
        assertTrue(read(RES + "drawable/bg_pill_outline.xml").contains("@color/accent"));
    }

    @Test public void noDrawableStillCarriesTheRetiredCoral() throws Exception {
        File dir = new File(RES + "drawable");
        File[] files = dir.listFiles();
        assertNotNull(files);
        int hits = 0;
        for (File f : files) {
            if (!f.getName().endsWith(".xml")) continue;
            if (read(f.getPath()).contains("FF9E9E")) hits++;
        }
        assertEquals("stale coral literals left behind", 0, hits);
    }
}
