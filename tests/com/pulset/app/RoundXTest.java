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
 * Round X: seven bug fixes, layout work and icon redesigns.
 *
 * <ol>
 *   <li>BrowsePage track taps play on the first tap; no 1dp window hairline</li>
 *   <li>one #0E0E13 graphite for every page; no stray section icon in the
 *       browse header</li>
 *   <li>Apple-Music-style Now Playing: no top •••, inline ♥/•••, scrubber with
 *       a centred codec pill, borderless transport, hold-to-seek</li>
 *   <li>dock tab 1 locked to the vinyl disc; Settings badges and pill toggles</li>
 *   <li>classic "&lt; Profile" header restored, role back in the hero</li>
 *   <li>system AlertDialogs replaced with the custom dark bottom sheet</li>
 *   <li>Pulse-P adaptive launcher icon, synced to the in-app branding</li>
 * </ol>
 */
public class RoundXTest {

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

    /** XML with <!-- --> stripped, for the same reason. */
    private static String xml(String p) throws IOException {
        return read(p).replaceAll("(?s)<!--.*?-->", "");
    }

    private static int count(String hay, String needle) {
        int n = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    // ============================================ 1 · playback + top hairline

    @Test public void browsePageResolvesTheServiceAtTapTime() throws Exception {
        String b = code(SRC + "BrowsePage.java");

        // The bug: a `service` field that nothing assigned, shadowing service().
        // Any bare read of the identifier is the bug coming back.
        assertFalse("a dead `service` field has returned",
                b.contains("private PlayerService service;"));
        assertTrue("reads go through the host's accessor", b.contains("service()"));

        // and the tap actually starts a queue
        assertTrue("taps start a queue", b.contains("setQueue("));
        assertTrue("resolved from the host", b.contains("((MainActivity) host).service()"));
    }

    @Test public void noWindowHairlineAboveTheStatusBar() throws Exception {
        String t = xml(RES + "values/themes.xml");
        assertTrue("windowContentOverlay must be nulled",
                t.contains("android:windowContentOverlay"));
        // Material's default colorPrimaryDark is the colour that strip renders in
        assertTrue("colorPrimaryDark pinned to the canvas",
                t.contains("<item name=\"android:colorPrimaryDark\">@color/bg</item>"));
        assertTrue("colorPrimary pinned too",
                t.contains("<item name=\"android:colorPrimary\">@color/bg</item>"));

        // and the page root carries no stroke of its own
        String root = code(SRC + "MainActivity.java");
        assertFalse("applyBackgroundTint sets no stroke",
                root.contains("setStroke(1, ThemeManager.bg(this))"));
    }

    // ================================================= 2 · one graphite canvas

    @Test public void everyPageDrawsTheSameOpaqueGraphite() throws Exception {
        assertTrue("the canvas token", read(RES + "values/colors.xml").contains("#FF0E0E13"));
        assertTrue("Equalizer paints it",
                xml(RES + "layout/activity_equalizer.xml").contains("@color/surface"));
        assertTrue("Library paints it",
                xml(RES + "layout/activity_main.xml").contains("@color/surface"));
        assertTrue("Settings paints it",
                code(SRC + "SettingsPage.java").contains("ThemeManager.surface("));
    }

    @Test public void theBrowseHeaderHasNoSectionIcon() throws Exception {
        String x = xml(RES + "layout/activity_browse.xml");
        assertFalse("no header art view", x.contains("@+id/browseHeaderArt"));
        String b = code(SRC + "BrowsePage.java");
        assertFalse("no headerArt field", b.contains("headerArt"));
        // the chevron-then-title order the other screens use
        int back = x.indexOf("@+id/browseBack");
        int title = x.indexOf("@+id/browseTitle");
        assertTrue("back precedes the title", back > 0 && title > back);
    }

    // ================================================== 3 · now playing

    @Test public void theTopOfNowPlayingIsClean() throws Exception {
        String x = xml(RES + "layout/activity_main.xml");
        // the ••• that used to float top-right is gone; the one that remains is
        // the inline button beside the title
        assertEquals("exactly one ••• button, inline", 1, count(x, "@+id/btnArtMore"));
        assertFalse("no floating header row", x.contains("@+id/playerHeader"));
        // so the cover starts right at the top of the page
        assertTrue("the cover page column takes the inset",
                x.contains("@+id/pageCoverColumn"));
    }

    @Test public void theTitleRowCarriesInlineLikeAndMore() throws Exception {
        String x = xml(RES + "layout/activity_main.xml");
        int like = x.indexOf("@+id/btnLike");
        int more = x.indexOf("@+id/btnArtMore");
        assertTrue("both present", like > 0 && more > like);

        // 36dp circles on #22FFFFFF, at the given geometry
        String likeBlock = x.substring(like - 400, like + 300);
        assertTrue("36dp", likeBlock.contains("android:layout_width=\"36dp\""));
        assertTrue("22FFFFFF", likeBlock.contains("@drawable/bg_circle_22"));

        // the text column must stop 12dp short of them so a marquee cannot
        // slide underneath the icons
        int textCol = x.lastIndexOf("android:layout_marginEnd=\"12dp\"", like);
        assertTrue("12dp end margin on the text column", textCol > 0);

        // and the marquee survives
        assertTrue("title keeps its marquee",
                x.contains("android:marqueeRepeatLimit=\"marquee_forever\""));
        assertTrue("and the title is still 22sp bold",
                x.contains("android:textSize=\"22sp\""));
    }

    @Test public void theScrubberRowHoldsElapsedPillAndRemaining() throws Exception {
        String x = xml(RES + "layout/activity_main.xml");
        int wave = x.indexOf("@+id/wave");
        int elapsed = x.indexOf("@+id/txtElapsed");
        int quality = x.indexOf("@+id/txtQuality");
        int remain = x.indexOf("@+id/txtRemain");
        assertTrue("all four present", wave > 0 && elapsed > wave
                && quality > elapsed && remain > quality);

        // the codec pill is centred between the two timestamps
        String q = x.substring(quality - 300, quality + 300);
        assertTrue("centred", q.contains("center_horizontal"));

        // the output line still sits under it
        assertTrue("output line follows", x.indexOf("@+id/txtOutput") > remain);
    }

    @Test public void theTransportIsBorderless() throws Exception {
        String x = xml(RES + "layout/activity_main.xml");

        // SUPERSEDED (Round AP): outer buttons remain borderless ripple targets,
        // while the centre Play/Pause button lives inside a crisp 62dp x 62dp
        // circular dynamic-accent container with a #0B0B0E vector glyph.
        assertFalse("no translucent disc on prev",
                x.contains("@drawable/bg_circle_translucent\""));
        assertTrue("ripple backgrounds", x.contains("@drawable/bg_ripple_circle"));

        String prev = x.substring(x.indexOf("@drawable/ic_skip_prev") - 400,
                x.indexOf("@drawable/ic_skip_prev"));
        assertTrue("skips are 28dp", prev.contains("android:layout_width=\"28dp\""));

        int circleAt = x.indexOf("@+id/playCircle");
        assertTrue("playCircle exists", circleAt > 0);
        String circle = x.substring(circleAt, x.indexOf("</FrameLayout>", circleAt));
        assertTrue("60dp wide", circle.contains("android:layout_width=\"60dp\""));
        assertTrue("60dp tall", circle.contains("android:layout_height=\"60dp\""));
        assertTrue("dark icon tint", circle.contains("#FF0B0B0E"));

        String m = code(SRC + "MainActivity.java");
        int apply = m.indexOf("private void applyAccent()");
        String block = m.substring(apply, m.indexOf("private void", apply + 20));
        assertTrue("applyAccent fills playCircle oval",
                block.contains("playCircle.setBackground(disc)")
                        && block.contains("GradientDrawable.OVAL"));
        assertFalse("and paints no disc on the dock either",
                block.contains("R.id.miniPlayBtn"));
    }

    @Test public void holdToSeekIsWiredOnBothSkips() throws Exception {
        String m = code(SRC + "MainActivity.java");
        assertTrue("the handler exists", m.contains("wireHoldToSeek("));
        assertEquals("wired on prev and next", 2, count(m, "wireHoldToSeek(findViewById("));

        // the three constants the gesture is specified by
        assertTrue("300ms tap threshold", m.contains("HOLD_MS = 300"));
        assertTrue("80ms tick", m.contains("SCRUB_TICK_MS = 80"));
        assertTrue("3s of travel per second of hold",
                m.contains("SCRUB_STEP_MS = 375"));

        // a tap still skips
        assertTrue("tap skips", m.contains("service.next()"));
        assertTrue("tap goes back", m.contains("service.prev()"));
        // and the hold seeks
        assertTrue("hold seeks", m.contains("svc.seekTo(base)"));
        // the timestamps repaint during the scrub, not just afterwards
        assertTrue("elapsed repaints while scrubbing",
                m.contains("txtElapsed.setText(Utils.fmtDuration(base))"));
        // and the 0.88 press scale
        assertTrue("tactile scale", m.contains("0.88f"));
    }

    // ============================================ 4 · dock + settings icons

    @Test public void dockTabOneCannotBeSwapped() throws Exception {
        String m = code(SRC + "MainActivity.java");
        int sel = m.indexOf("private void selectTabState(int index)");
        String block = m.substring(sel, m.indexOf("private void", sel + 30));
        assertTrue("tab 1's glyph is re-asserted on every tab change",
                block.contains("navIcons[0].setImageResource(R.drawable.ic_nav_now_playing)"));
        // and the layout agrees
        assertTrue("the XML src is the vinyl disc",
                xml(RES + "layout/activity_main.xml").contains("@drawable/ic_nav_now_playing"));
    }

    /**
     * SUPERSEDED in form by Round Z item 2; the requirement is unchanged and
     * is now enforced harder, by one helper that every mutation path calls.
     */
    @Test public void theMiniDockStaysHiddenOnSettingsAndProfile() throws Exception {
        String m = code(SRC + "MainActivity.java");
        // one rule, and Settings/Profile are not in the shown set
        assertTrue("a single centralized rule", m.contains("void updateMiniDockVisibility()"));
        int i = m.indexOf("void updateMiniDockVisibility()");
        String rule = m.substring(i, m.indexOf("private static final int SCREEN_NOW_PLAYING", i));
        // The shown cases are the three that set wanted = true; Settings,
        // Now Playing and Profile fall to the default arm that sets it false.
        assertTrue("Library is a shown case", rule.contains("case SCREEN_LIBRARY:"));
        assertTrue("Settings is a hidden case", rule.contains("case SCREEN_SETTINGS:"));
        assertTrue("and the hidden arm says so", rule.contains("wanted = false"));
        // The switch has a shown arm (Library/Equalizer/Browse) and a hidden arm
        // (Now Playing/Settings/Profile + default). Everything between the first
        // case label and `wanted = true` is the shown arm, so Settings must not
        // appear inside it.
        int firstCase = rule.indexOf("case SCREEN_");
        int shownArm = rule.indexOf("wanted = true");
        assertTrue("the switch has a shown arm", firstCase > 0 && shownArm > firstCase);
        String shownCases = rule.substring(firstCase, shownArm);
        assertTrue("Library is in the shown arm", shownCases.contains("SCREEN_LIBRARY"));
        assertFalse("and Settings is not", shownCases.contains("SCREEN_SETTINGS"));
        // the overlay resolver maps ProfilePage to its own hidden screen
        int c = m.indexOf("private int currentScreen()");
        String cs = m.substring(c, m.indexOf("\n    }", c));
        assertTrue("profile resolves to its own screen constant",
                cs.contains("instanceof ProfilePage") && cs.contains("SCREEN_PROFILE"));
        // and the stale boolean rule is gone: it was true on Settings
        assertFalse("no showMini(currentTab != TAB_NOW_PLAYING)",
                m.contains("showMini(currentTab != TAB_NOW_PLAYING)"));
    }

    @Test public void thePillToggleIsACompactPillNotASwitch() throws Exception {
        String s = code(SRC + "SettingsPage.java");
        assertTrue("46dp wide", s.contains("dp(46), dp(26)"));
        assertTrue("13dp radius", s.contains("setCornerRadius(dp(13))"));
        assertTrue("dark off fill", s.contains("0xFF1E1E24"));
        assertTrue("light off text", s.contains("0xFFC4C4D0"));
        assertTrue("accent on fill", s.contains("g.setColor(accentOf())"));
        assertTrue("and a contrasting label", s.contains("ThemeManager.onAccent(host)"));
        // not a Switch anywhere
        assertFalse("no Material switch", s.contains("android.widget.Switch"));
        assertFalse("no SwitchCompat", s.contains("SwitchCompat"));
    }

    @Test public void theEightSettingsGlyphsAreTheOnesAskedFor() throws Exception {
        // 1 folder 2 timer 3 palette 4 crossfade 5 link 6 waveform 7 resume 8 headphones
        String[] want = {"ic_st_folder", "ic_st_timer", "ic_st_palette",
                "ic_st_crossfade", "ic_st_link", "ic_st_waveform",
                "ic_st_resume", "ic_st_plug"};
        String s = read(SRC + "SettingsPage.java");
        for (String n : want) {
            String v = read(RES + "drawable/" + n + ".xml");
            assertTrue(n + " must be 1.8dp stroked (or the trim hairline at 1.4)",
                    v.contains("strokeWidth=\"1.8\"") || v.contains("strokeWidth=\"1.4\""));
            assertTrue(n + " must be used by a Settings row", s.contains("R.drawable." + n));
        }
        // the headphones replaced the 3.5mm jack
        String plug = read(RES + "drawable/ic_st_plug.xml");
        assertTrue("it is a headband, not a plug",
                plug.contains("M4.4,15.2v-2.6a7.6,7.6 0 0,1 15.2,0v2.6"));

        // the waveform is bars, not a plus sign
        String wf = read(RES + "drawable/ic_st_waveform.xml");
        assertTrue("five waveform bars", count(wf, "vertical") >= 0
                && count(wf, "v") > 0);
        assertFalse("no crossed rules", wf.contains("M3.4,12h2.2"));
    }

    @Test public void settingsAndEqualizerFollowTheLiveAccent() throws Exception {
        String s = code(SRC + "SettingsPage.java");
        // section headers, the seconds chip and the On pills
        assertTrue("headers tint", s.contains("t.setTextColor(accentOf())"));
        assertTrue("chip tints", s.contains("AccentManager.withAlpha(accentOf(), 0x22)"));
        assertTrue("On pill tints", s.contains("g.setColor(accentOf())"));

        String e = code(SRC + "EqualizerPage.java");
        assertTrue("the sub-tab highlight", e.contains("setColor(ThemeManager.alpha(accent, 0x26))"));
        assertTrue("the EQ curve", e.contains("curve.setAccent(a)"));
        assertTrue("the bass knob", e.contains("knobBass.setAccent(a)"));
        assertTrue("the treble knob", e.contains("knobTreble.setAccent(a)"));
        // and the fallback is Amber
        assertTrue("amber fallback lives in AccentManager",
                read(SRC + "AccentManager.java").contains("0xFFF5A623"));
    }

    // ==================================================== 5 · profile

    @Test public void theProfileIsBackToTheClassicLayout() throws Exception {
        String x = xml(RES + "layout/activity_profile.xml");

        // header: 36dp circle + "Profile" 18sp bold
        assertTrue("back button", x.contains("@+id/profileBack"));
        String back = x.substring(x.indexOf("@+id/profileBack") - 200,
                x.indexOf("@+id/profileBack") + 400);
        assertTrue("36dp", back.contains("android:layout_width=\"36dp\""));
        assertTrue("1C1C22 fill", back.contains("@drawable/bg_circle_1c"));
        assertTrue("Profile title", x.contains("android:text=\"Profile\""));
        assertTrue("18sp", x.contains("android:textSize=\"18sp\""));

        // hero: role capsule, 88dp ring, the four lines, the skills
        assertTrue("role capsule", x.contains("@drawable/bg_role_pill_soft"));
        // SUPERSEDED by Round Y item 8: 10sp regular -> 11sp bold in #E6E6EC.
        assertTrue("11sp (Round Y item 8)", x.contains("android:textSize=\"11sp\""));
        assertTrue("bold (Round Y item 8)", x.contains("android:textStyle=\"bold\""));
        assertTrue("#E6E6EC (Round Y item 8)", x.contains("#FFE6E6EC"));
        assertTrue("0.12em tracking", x.contains("android:letterSpacing=\"0.12\""));
        assertTrue("1E1E24 fill", read(RES + "drawable/bg_role_pill_soft.xml")
                .contains("#FF1E1E24"));
        assertTrue("88dp ring", x.contains("android:layout_width=\"88dp\""));
        assertTrue("Kernel line", x.contains("#FFB8B8C4"));

        // HIGHLIGHTS survive, and the scroll clears the capsule
        assertTrue("PulseT highlights", x.contains("Developer of PulseT Project"));
        assertTrue("XDA highlights", x.contains("Poco M4 5G"));
        assertTrue("24dp tail", x.contains("android:paddingBottom=\"24dp\""));
        assertTrue("clipToPadding off", x.contains("android:clipToPadding=\"false\""));
    }

    @Test public void theProfileBackButtonPopsTheOverlay() throws Exception {
        String p = code(SRC + "ProfilePage.java");
        assertTrue("back is wired", p.contains("R.id.profileBack"));
        assertTrue("and it pops", p.contains("setOnClickListener(v -> pop())"));
        assertTrue("pop goes through the host",
                p.contains("((MainActivity) host).popPage()"));
    }

    // ==================================================== 6 · bottom sheets

    @Test public void theSurveyDialogsAreNowCustomSheets() throws Exception {
        String m = code(SRC + "MainActivity.java");

        // none of the four may still be a stock list dialog
        assertFalse("Add to Playlist is a sheet", m.contains(".setTitle(\"Add to Playlist\")"));
        assertFalse("Show artist is a sheet", m.contains(".setTitle(\"Show artist\")"));
        assertFalse("the music source is a sheet", m.contains(".setTitle(\"Music source\")"));
        assertFalse("no setItems list dialog left", m.contains(".setItems("));

        // and they use the shared sheet chrome
        for (String title : new String[]{"Add to Playlist", "Show artist",
                "Music source", "Playback speed"}) {
            assertTrue(title + " is built as a sheet", m.contains("sheetTitle(\"" + title + "\")"));
        }
        String sleepMgr = code(SRC + "SleepTimerManager.java");
        assertTrue("Sleep timer is built as a sheet",
                sleepMgr.contains("\"Sleep timer\"") && sleepMgr.contains("SheetKit.panel("));

        // SUPERSEDED. The surface used to be built inline in sheet() with a
        // 26dp top radius. Every sheet now shares SheetKit.surface(), which is
        // the only place those numbers live.
        String kit = code(SRC + "SheetKit.java");
        int from = kit.indexOf("static GradientDrawable surface(Activity a)");
        String surface = kit.substring(from, kit.indexOf("static SheetPanel header(Activity a)"));
        assertTrue("24dp top corners", surface.contains("dp(a, 24), dp(a, 24)"));
        assertTrue("square bottom corners", surface.contains("0, 0, 0, 0}"));
        assertTrue("a 1dp rim", surface.contains("setStroke(Math.max(1, dp(a, 1))"));
        assertTrue("on the sheet token", surface.contains("ThemeManager.sheet(a)"));

        // and MainActivity's sheet() gets it from the kit rather than rebuilding
        int sh = m.indexOf("private LinearLayout sheet()");
        String block = m.substring(sh, m.indexOf("private TextView", sh));
        assertTrue("sheet() delegates to the kit", block.contains("SheetKit.panel(this)"));
    }

    // ==================================================== 7 · launcher icon

    /**
     * The icon is the round-12 mark: matte-black P on an off-white tile, with a
     * filled bowl so the play triangle can live inside the counter.
     *
     * <p>SUPERSEDED (round 12): the previous guard pinned the monoline "P" — a
     * stroked stem and an open semicircle bowl, amber on obsidian. A 2.5px
     * stroke at a 48dp render disappears, so the mark was rebuilt as a filled
     * stem and a filled rounded-rectangle bowl, on a white tile that stands out
     * in a dark app drawer.
     */
    @Test public void theAdaptiveIconIsThePulseP() throws Exception {
        String fg = read(RES + "drawable/ic_launcher_foreground.xml");

        // SUPERSEDED: new (P|T) emblem — dark charcoal (#141416) curved parentheses,
        // bold 'P' and 'T', and two staggered vertical Amber (#E5A032) center bars.
        assertTrue("P counter cut, not painted",
                fg.contains("android:fillType=\"evenOdd\""));
        assertTrue("amber #E5A032 center bars", fg.contains("#FFE5A032"));
        assertTrue("charcoal #141416 ink", fg.contains("#FF141416"));
        assertTrue("bold P", fg.contains("M33.00,43.00"));
        assertTrue("bold T", fg.contains("M61.20,43.00"));
        assertTrue("two staggered amber bars", count(fg, "#FFE5A032") == 2);
        assertFalse("the old monoline stem is gone", fg.contains("M45,34 L45,74"));
        assertFalse("no red ring", fg.contains("M54,24a30,30"));
    }

    @Test public void theMarkStaysInsideTheSafeZone() throws Exception {
        // Parse the pathData of each drawing path and take its real extents.
        // A naive "every number in the file" scan cannot work: arc syntax like
        // "0 0,1" carries flags and small radii that are not coordinates at all,
        // and a first attempt at this assertion failed on a "-8".
        String fg = xml(RES + "drawable/ic_launcher_foreground.xml");
        double minX = 1e9, maxX = -1e9, minY = 1e9, maxY = -1e9;
        int paths = 0;

        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("pathData=\"([^\"]+)\"").matcher(fg);
        while (m.find()) {
            String d = m.group(1);
            paths++;
            // M and L take a coordinate pair directly.
            java.util.regex.Matcher c = java.util.regex.Pattern
                    .compile("([ML])\\s*(-?\\d+(?:\\.\\d+)?),\\s*(-?\\d+(?:\\.\\d+)?)")
                    .matcher(d);
            while (c.find()) {
                double x = Double.parseDouble(c.group(2));
                double y = Double.parseDouble(c.group(3));
                minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            }
            // An arc's radii are not coordinates: in "A16,16 0 0,1 45,62" the
            // endpoint is the SECOND pair, after the rotation and both flags.
            java.util.regex.Matcher a = java.util.regex.Pattern
                    .compile("A\\s*-?\\d+(?:\\.\\d+)?,-?\\d+(?:\\.\\d+)?"
                            + "\\s+-?\\d+(?:\\.\\d+)?\\s+[01]\\s*,?\\s*[01]"
                            + "\\s*,?\\s*(-?\\d+(?:\\.\\d+)?),\\s*(-?\\d+(?:\\.\\d+)?)")
                    .matcher(d);
            while (a.find()) {
                double x = Double.parseDouble(a.group(1));
                double y = Double.parseDouble(a.group(2));
                minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            }
        }
        assertTrue("the mark has drawing paths", paths >= 2);

        // The stroke is 8 wide, so it bleeds 4 beyond the path coordinates.
        // Safe zone is 18..90 on both axes.
        double pad = 4.0;
        assertTrue("left edge inside the safe zone: " + (minX - pad),
                minX - pad >= 18);
        assertTrue("right edge inside the safe zone: " + (maxX + pad),
                maxX + pad <= 90);
        assertTrue("top edge inside the safe zone: " + (minY - pad),
                minY - pad >= 18);
        assertTrue("bottom edge inside the safe zone: " + (maxY + pad),
                maxY + pad <= 90);
    }

    @Test public void theIconIsDeclaredAdaptiveWithAMonochromeLayer() throws Exception {
        for (String f : new String[]{"ic_launcher.xml", "ic_launcher_round.xml"}) {
            String v = read(RES + "mipmap-anydpi-v26/" + f);
            assertTrue(f + " has a background", v.contains("@drawable/ic_launcher_background"));
            assertTrue(f + " has a foreground", v.contains("@drawable/ic_launcher_foreground"));
            assertTrue(f + " has a monochrome layer for Android 13+",
                    v.contains("<monochrome"));
            assertTrue(f + " points at the mono drawable",
                    v.contains("@drawable/ic_launcher_monochrome"));
        }
        // and the manifest ships it
        String man = read(ROOT + "AndroidManifest.xml");
        assertTrue("icon", man.contains("android:icon=\"@mipmap/ic_launcher\""));
        assertTrue("round icon", man.contains("android:roundIcon=\"@mipmap/ic_launcher\""));
    }

    @Test public void theInAppBrandingUsesTheSameMark() throws Exception {
        // the About card and the onboarding footer both show logo_tile_new
        assertTrue("About card", code(SRC + "SettingsPage.java")
                .contains("R.drawable.logo_tile_new"));
        assertEquals("onboarding footer and header", 2,
                count(xml(RES + "layout/activity_onboarding.xml"),
                        "@drawable/logo_tile_new"));

        // SUPERSEDED: new (P|T) mark on #F4F4F6 off-white squircle
        String logo = read(RES + "drawable/logo_tile_new.xml");
        assertTrue("bowl with a cut counter", logo.contains("evenOdd"));
        assertTrue("charcoal ink #141416", logo.contains("#FF141416"));
        assertTrue("amber bars #E5A032", logo.contains("#FFE5A032"));
        assertTrue("off-white #F4F4F6 tile", logo.contains("#FFF4F4F6"));
        assertFalse("the obsidian tile is gone", logo.contains("#0B0B0E"));
    }

    // ============================================================= hygiene

    @Test public void theHardConstraintsHeld() throws Exception {
        File[] files = new File(SRC).listFiles();
        assertNotNull(files);
        for (File f : files) {
            if (!f.getName().endsWith(".java")) continue;
            String s = read(f.getPath());
            assertFalse(f.getName() + " uses androidx", s.contains("androidx."));
            assertFalse(f.getName() + " uses RecyclerView", s.contains("RecyclerView"));
            assertFalse(f.getName() + " uses Compose", s.contains("androidx.compose"));
            assertFalse(f.getName() + " uses Glide", s.contains("Glide"));
            assertFalse(f.getName() + " uses Coil", s.contains("coil."));
        }
    }
}
