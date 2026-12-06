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
 * Round V: the seven polish and latency fixes.
 *
 * <ol>
 *   <li>play/pause paints before it commands, and FLAC prep is off the UI thread</li>
 *   <li>all four pages pre-inflated, INVISIBLE not GONE, 110ms hardware fade</li>
 *   <li>theme picker removed, one locked dark OLED palette</li>
 *   <li>the duplicate Shuffle row is gone from the track options sheet</li>
 *   <li>bold headings and track titles</li>
 *   <li>status-bar inset on all five page headers</li>
 *   <li>mini dock hidden on Settings and Profile; eq pill follows the accent</li>
 * </ol>
 */
public class RoundVTest {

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

    /** The body of a method, bounded by the next method declaration. */
    private static String body(String src, String signature, String... boundaries) {
        int i = src.indexOf(signature);
        assertTrue("not found: " + signature, i >= 0);
        int end = src.length();
        for (String b : boundaries) {
            int k = src.indexOf(b, i + signature.length());
            if (k > i && k < end) end = k;
        }
        return src.substring(i, end);
    }

    private static int count(String hay, String needle) {
        int n = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    // ================================================== 1. instant transport

    @Test public void theGlyphFlashesBeforeTheServiceIsTold() throws Exception {
        String m = code(SRC + "MainActivity.java");
        String toggle = body(m, "private void togglePlay()", "private boolean serviceIsPlaying()");

        int paint = toggle.indexOf("setPlayGlyph(target)");
        int mini = toggle.indexOf("renderMiniPlayGlyph(target)");
        int command = toggle.indexOf("service.play()");
        int pause = toggle.indexOf("service.pause()");

        assertTrue("the glyph is flipped", paint > 0);
        assertTrue("the mini player is flipped too", mini > 0);
        assertTrue("the command is sent", command > 0 && pause > 0);
        assertTrue("paint happens before play()", paint < command);
        assertTrue("paint happens before pause()", paint < pause);
        assertTrue("and before the slower no-queue path",
                paint < toggle.indexOf("ensureMusicThenPlay"));
    }

    @Test public void theMiniPlayerSharesThatOneToggle() throws Exception {
        String m = code(SRC + "MainActivity.java");
        assertTrue("the docked play button routes through togglePlay",
                m.contains(".onPlayToggle(this::togglePlay)"));
        assertFalse("it no longer calls the service directly",
                m.contains(".onPlayToggle(() -> {"));
    }

    @Test public void pauseDuringPreparationIsHonouredNotDropped() throws Exception {
        String s = code(SRC + "PlayerService.java");
        String play = body(s, "void play() {", "void pause() {");
        String pause = body(s, "void pause() {", "void toggle()");

        assertFalse("play() no longer gives up while preparing",
                play.contains("if (!prepared) return;"));
        assertTrue("it records the intent instead", play.contains("startWhenReady = true;"));

        assertTrue("pause() cancels the pending start", pause.contains("startWhenReady = false;"));
    }

    @Test public void heavyReadsLiveOnOneOffThreadWorker() throws Exception {
        String s = code(SRC + "PlayerService.java");
        assertTrue("a dedicated decode worker exists", s.contains("ExecutorService decodePool"));
        assertTrue("single threaded, so it cannot fight the player for the file",
                s.contains("newSingleThreadExecutor"));
        assertTrue("daemon", s.contains("setDaemon(true)"));
        assertTrue("the notification artwork load runs on it",
                s.contains("decodePool.execute"));
        assertFalse("no raw thread left in the artwork path",
                s.contains("new Thread(() -> {\n            try {\n                // same embedded-bytes"));

        // a stale decode must not repaint over the track that replaced it
        assertTrue("the decode is tagged with the track it belongs to",
                s.contains("String wanted = t.key();"));
        assertTrue("and checked before it paints", s.contains("wanted.equals(now.key())"));
    }

    // ================================================ 2. zero-lag switching

    @Test public void everyTabIsBuiltBeforeTheFirstFrame() throws Exception {
        String m = code(SRC + "MainActivity.java");
        String onCreate = body(m, "protected void onCreate(", "private void bindViews(");
        assertTrue("all four pages are pre-built in onCreate",
                onCreate.contains("prewarmPages();"));
        assertTrue("prewarm walks every tab index",
                m.contains("for (int i = 0; i <= TAB_SETTINGS; i++)"));
    }

    @Test public void aHiddenPageIsInvisibleAndInert() throws Exception {
        String m = code(SRC + "MainActivity.java");
        String pre = body(m, "private void prewarmPages()", "private void setPageInteractive(");
        assertTrue("inactive pages are INVISIBLE", pre.contains("View.INVISIBLE"));
        assertFalse("never GONE, which would force a re-measure", pre.contains("View.GONE"));
        assertTrue("and made non-interactive", pre.contains("setPageInteractive(p.view, active)"));

        String inter = body(m, "private void setPageInteractive(", "private Page page(");
        assertTrue("touches are blocked", inter.contains("v.setClickable(yes)"));
        assertTrue("and accessibility focus is blocked",
                inter.contains("FOCUS_BLOCK_DESCENDANTS"));

        // the page itself agrees
        String page = code(SRC + "Page.java");
        String hide = body(page, "void onHide() {", "void onResume()");
        assertTrue("Page.onHide keeps the view measured", hide.contains("View.INVISIBLE"));
    }

    @Test public void theSwitchIsAFadeAndNothingElse() throws Exception {
        String m = code(SRC + "MainActivity.java");
        String fade = body(m, "private void crossFade(final Page outgoing, final Page incoming)",
                "private void prewarmPages(");
        assertTrue("110ms", fade.contains("setDuration(110)"));
        assertTrue("decelerating", fade.contains("DecelerateInterpolator"));
        assertTrue("on a hardware layer", fade.contains("LAYER_TYPE_HARDWARE"));
        assertTrue("alpha 0 -> 1", fade.contains("setAlpha(0f)") && fade.contains("alpha(1f)"));
        assertFalse("no layout is requested during the switch",
                fade.contains("requestLayout(") || fade.contains("measure("));
        assertFalse("and no inflation", fade.contains("inflate("));
    }

    @Test public void hiddenPagesStopTheirLoops() throws Exception {
        String m = code(SRC + "MainActivity.java");
        assertTrue("a gate exists", m.contains("private boolean nowPlayingLoopsOn"));
        // SUPERSEDED. The ticker used to gate on Now Playing alone, which froze
        // the capsule's bar and clocks on every other page. It now runs while
        // EITHER readout is visible, decided in one place.
        String ticker = body(m, "private final Runnable ticker", "private void updateProgress()");
        assertTrue("the ticker asks whether anything is visible",
                ticker.contains("if (!progressVisible()) return;"));
        assertFalse("and no longer keys on the page alone",
                ticker.contains("if (!nowPlayingLoopsOn) return;"));

        String vis = body(m, "private boolean progressVisible()", "private void updateProgress()");
        assertTrue("the page counts", vis.contains("nowPlayingLoopsOn"));
        assertTrue("and so does the capsule", vis.contains("miniDock"));

        String np = body(m, "final class NowPlayingPage extends Page",
                "final class LibraryPage extends Page");
        assertTrue("Now Playing starts its loops on show", np.contains("startNowPlayingLoops()"));
        assertTrue("and stops them on hide", np.contains("stopNowPlayingLoops()"));
    }

    // ================================================ 3. one locked palette

    @Test public void theThemePickerIsGone() throws Exception {
        String sp = code(SRC + "SettingsPage.java");
        assertFalse("no Theme row", sp.contains("row(\"Theme\""));
        assertFalse("no theme dialog", sp.contains("showThemeDialog"));
        assertTrue("the accent row is still there", sp.contains("\"Accent colour\""));
        // SUPERSEDED by item 1 of the current round: the toggle was folded into
        // the accent picker, which now includes Dynamic (Album Art).
        assertTrue("dynamic artwork is an accent option",
                read(SRC + "AccentManager.java").contains("\"Dynamic (Album Art)\""));
        assertFalse("and there is no separate toggle",
                sp.contains("\"Dynamic artwork theme\""));

        // APPEARANCE now has exactly those two entries
        int ap = sp.indexOf("section(\"APPEARANCE\")");
        int next = sp.indexOf("section(\"PLAYER & AUDIO\")");
        String block = sp.substring(ap, next);
        // One row now: the accent picker. The Dynamic artwork toggle was folded
        // into it as a sixth option, so APPEARANCE has a single control.
        assertEquals("one row under APPEARANCE", 1, count(block, "row(\"Accent"));
        assertEquals("and no dynamic toggle", 0, count(block, "switchRow(\"Dynamic"));
    }

    @Test public void thePaletteIsTheSpecifiedOledSet() throws Exception {
        String c = read(RES + "values/colors.xml");
        // Opaque entries are written #FFRRGGBB; translucent ones carry their own
        // alpha byte, which is why the expected value is matched in full rather
        // than with a fixed prefix.
        String[][] want = {
                {"bg", "FF0B0B0E"}, {"card", "FF16161B"}, {"dock", "FF1C1C22"},
                {"text", "FFF5F5F7"}, {"text2", "FF8E8E9A"}, {"accent", "FFF5A623"},
                {"dock_stroke", "26FFFFFF"},
        };
        for (String[] pair : want) {
            String tag = "<color name=\"" + pair[0] + "\">#" + pair[1].toUpperCase() + "</color>";
            assertTrue("colors.xml must define " + pair[0] + " as #" + pair[1],
                    c.contains(tag));
        }
        // The rim spec moved with item 3 of the current round: 1dp #26FFFFFF on
        // both floating bars, up from #22FFFFFF. Asserted once, by the table
        // above — the duplicate check that used to sit here is gone.
    }

    @Test public void everyRetiredThemeIsAnEmptyAlias() throws Exception {
        String t = read(RES + "values/themes.xml");
        for (String retired : new String[]{"Light", "Glass", "System"}) {
            assertTrue("Theme.PulseT." + retired + " must be an empty child of the base",
                    t.contains("<style name=\"Theme.PulseT." + retired
                            + "\" parent=\"Theme.PulseT.Base\" />"));
        }
        assertFalse("Light's window background is no longer wired up",
                t.contains("@color/bg_light</item>"));
    }

    @Test public void theManagerOnlyEverReportsDark() throws Exception {
        String tm = code(SRC + "ThemeManager.java");
        assertTrue("mode() is constant", tm.contains("static int mode(Context ctx) { return MODE_DARK; }"));
        assertTrue("resolved() is constant too",
                tm.contains("static int resolved(Context ctx) { return MODE_DARK; }"));
        assertTrue("and the style is a single resource",
                tm.contains("static int styleRes(Context ctx) { return R.style.Theme_PulseT; }"));
        assertTrue("glass reports false", tm.contains("static boolean isGlass(Context ctx) { return false; }"));
        assertTrue("light reports false", tm.contains("static boolean isLight(Context ctx) { return false; }"));
    }

    @Test public void dynamicAccentSitsInTheTighterBand() throws Exception {
        String ex = read(SRC + "CoverColorExtractor.java");
        assertTrue("sat 0.50", ex.contains("SAT_MIN = 0.50f"));
        assertTrue("sat 0.78", ex.contains("SAT_MAX = 0.78f"));
        assertTrue("value 0.82", ex.contains("VAL_MIN = 0.82f"));
        assertTrue("value 0.94", ex.contains("VAL_MAX = 0.94f"));
    }

    // =========================================== 4. six-item options sheet

    /**
     * SUPERSEDED by Round Y item 3.
     *
     * Round V's requirement was that the ••• sheet offer exactly six options
     * and no Shuffle row. Round Y rebuilt the sheet into tiles plus a grouped
     * card, so the six options are no longer six calls to sheetOption() — they
     * are two sheetTile() calls and four sheetRow() calls. What survives, and is
     * what this test now guards, is the absence of a Shuffle row and the
     * presence of all six destinations.
     */
    @Test public void theTrackSheetHasNoShuffleRow() throws Exception {
        String m = code(SRC + "MainActivity.java");
        assertFalse("no dynamic shuffle label", m.contains("\"Shuffle \" + (service != null"));
        assertFalse("no shuffle toast from the sheet",
                m.contains("toast(service.isShuffle() ? \"Shuffle on\""));

        int start = m.indexOf("private void showTrackMenu() {");
        assertTrue(start > 0);
        int end = m.indexOf("private void openAlbumOf(Track t) {", start);
        assertTrue(end > start);
        String sheet = m.substring(start, end);
        String[] want = {"Queue", "Add to Playlist", "Playback speed", "Song info & stats",
                         "Show album", "Show artist"};
        for (String w : want) {
            assertTrue("sheet must offer " + w, sheet.contains("\"" + w + "\""));
        }
        assertFalse("no Shuffle row in the rebuilt sheet", sheet.contains("\"Shuffle\""));
        // two verbs as tiles, four destinations as grouped rows. The call
        // shape includes the icon, so the private builder's own declaration
        // (which takes five args and no R.drawable) is not counted.
        assertEquals("two action tiles", 2, count(sheet, "= sheetTile(R.drawable."));
        assertEquals("four grouped rows", 4, count(sheet, "sheetRow(R.drawable."));
    }

    // ================================================= 5. bold typography

    @Test public void theNowPlayingHeadlineIsBoldAndSized() throws Exception {
        String x = read(RES + "layout/activity_main.xml");
        int t = x.indexOf("android:id=\"@+id/txtTitle\"");
        String block = x.substring(t, x.indexOf("/>", t));
        assertTrue("22sp", block.contains("android:textSize=\"22sp\""));
        assertTrue("bold", block.contains("android:textStyle=\"bold\""));
        assertTrue("#F5F5F7", block.contains("android:textColor=\"@color/text\""));

        int a = x.indexOf("android:id=\"@+id/txtArtist\"");
        String ablock = x.substring(a, x.indexOf("/>", a));
        assertTrue("artist is sans-serif-medium", ablock.contains("android:fontFamily=\"sans-serif-medium\""));
        assertTrue("15sp", ablock.contains("android:textSize=\"15sp\""));
        assertTrue("#D0D0D8", ablock.contains("android:textColor=\"@color/text_artist\""));
    }

    @Test public void everyPageHeaderIsBold() throws Exception {
        String[][] headers = {
                {RES + "layout/activity_main.xml", "@+id/libraryTitle"},
                {RES + "layout/activity_equalizer.xml", "@+id/eqTitle"},
                {RES + "layout/activity_browse.xml", "@+id/browseTitle"},
        };
        for (String[] h : headers) {
            String x = read(h[0]);
            int i = x.indexOf("android:id=\"" + h[1] + "\"");
            assertTrue("missing header " + h[1], i > 0);
            String block = x.substring(i, x.indexOf("/>", i));
            assertTrue(h[1] + " must be bold", block.contains("android:textStyle=\"bold\""));
        }

        String sp = code(SRC + "SettingsPage.java");
        assertTrue("the Settings title is bold",
                sp.contains("title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD)"));
        assertTrue("so are its row titles",
                sp.contains("t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD)"));

        assertTrue("track rows are bold",
                code(SRC + "TrackAdapter.java").contains("DEFAULT_BOLD"));
        assertTrue("the mini player title is bold",
                code(SRC + "MiniPlayer.java").contains("DEFAULT_BOLD"));
        assertTrue("album cards are bold",
                code(SRC + "AlbumGridAdapter.java").contains("DEFAULT_BOLD"));

        String profile = read(RES + "layout/activity_profile.xml");
        int p = profile.indexOf("android:text=\"Tanmay Gupta\"");
        // attributes may sit on either side of android:text, so the whole
        // element is the window, not the lines before it
        int open = profile.lastIndexOf("<TextView", p);
        String pblock = profile.substring(open, profile.indexOf("/>", p));
        assertTrue("the profile name is bold", pblock.contains("android:textStyle=\"bold\""));
    }

    // =================================================== 6. status-bar inset

    @Test public void allFivePageHeadersTakeTheInset() throws Exception {
        String host = code(SRC + "MainActivity.java");
        assertTrue("the host caches the inset", host.contains("statusBarInset = top"));
        assertTrue("and adds the design gap", host.contains("statusBarInset + dp(8)"));

        // every page header the round names
        String[][] pages = {
                {SRC + "BrowsePage.java", "R.id.browseHeaderRow"},
                {SRC + "ProfilePage.java", "R.id.profileHeader"},
                {SRC + "EqualizerPage.java", "R.id.eqHeaderRow"},
                {SRC + "SettingsPage.java", "title.setPadding"},
                {SRC + "MainActivity.java", "R.id.libraryTitle"},
        };
        for (String[] p : pages) {
            String s = code(p[0]);
            assertTrue(p[0] + " must implement applyTopInset", s.contains("applyTopInset(int px)"));
            assertTrue(p[0] + " must pad " + p[1], s.contains(p[1]));
        }
    }

    @Test public void theHostPushesTheInsetToEveryTab() throws Exception {
        String m = code(SRC + "MainActivity.java");
        String push = body(m, "private void onStatusBarInset(int top)",
                "int topInset()");
        assertTrue("Equalizer", push.contains("TAB_EQUALIZER"));
        assertTrue("Library", push.contains("TAB_LIBRARY"));
        assertTrue("Settings", push.contains("TAB_SETTINGS"));
        assertTrue("and the top overlay", push.contains("overlay.get(overlay.size() - 1)"));
    }

    // ============================================ 7. dock matrix + eq pill

    /**
     * SUPERSEDED in form by Round Z item 2.
     *
     * The matrix itself is unchanged — visible on Library, Equalizer and the
     * browse overlays, hidden on Now Playing, Settings and Profile — but it no
     * longer lives in showDockFor(tab). That method and showDockForOverlay(p)
     * both delegate to one updateMiniDockVisibility(), because having the rule
     * in two places is what let a stale copy in renderQuality() bring the dock
     * back on Settings. The assertions now read the switch in that helper.
     */
    @Test public void theMiniDockFollowsTheMatrix() throws Exception {
        String m = code(SRC + "MainActivity.java");
        String rule = body(m, "void updateMiniDockVisibility()",
                "private static final int SCREEN_NOW_PLAYING");
        assertTrue("shown on Equalizer", rule.contains("SCREEN_EQUALIZER:"));
        assertTrue("shown on Library", rule.contains("SCREEN_LIBRARY:"));
        assertTrue("shown on the browse overlays", rule.contains("SCREEN_BROWSE:"));
        assertTrue("Settings is a hidden screen", rule.contains("SCREEN_SETTINGS:"));
        assertTrue("and Now Playing", rule.contains("SCREEN_NOW_PLAYING:"));
        assertTrue("and Profile", rule.contains("SCREEN_PROFILE:"));

        // Profile resolution moved into currentScreen(), which is the single
        // place that answers "what is the user looking at".
        int cs = m.indexOf("private int currentScreen()");
        assertTrue(cs > 0);
        String resolver = m.substring(cs, m.indexOf("\n    }", cs));
        assertTrue("Profile resolves to its own hidden screen",
                resolver.contains("instanceof ProfilePage")
                && resolver.contains("SCREEN_PROFILE"));
        assertFalse("and never to a shown screen",
                resolver.contains("SCREEN_LIBRARY") && resolver.contains("instanceof ProfilePage")
                && resolver.indexOf("SCREEN_LIBRARY") < resolver.indexOf("instanceof ProfilePage"));
    }

    @Test public void theEqualizerPillUsesTheLiveAccent() throws Exception {
        String eq = code(SRC + "EqualizerPage.java");
        String paint = body(eq, "private void paintPill(", "private int accentOf()");
        assertTrue("reads the accent", paint.contains("accentOf()"));
        assertTrue("builds its own fill", paint.contains("GradientDrawable"));
        assertTrue("with an accent-tinted body", paint.contains("setColor(ThemeManager.alpha(accent"));
        assertTrue("and a 1dp accent rim", paint.contains("setStroke"));
        assertFalse("no longer trusts the baked-in drawable for the ON state",
                paint.contains("pill.setBackgroundResource(on ? R.drawable.bg_eq_pill_on"));
    }
}
