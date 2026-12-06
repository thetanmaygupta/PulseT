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
 * Round Y: eleven items — a floating mini-player capsule, a re-tuned swipe,
 * a modernised track sheet, and a handful of contrast and geometry fixes.
 *
 * <ol>
 *   <li>floating capsule mini player: 20dp, frosted, transport row + 3dp bar</li>
 *   <li>0.35x swipe follow, 48dp/200dp/s thresholds, 150ms decelerate exit</li>
 *   <li>••• sheet: handle, identity card, two tiles, one grouped card</li>
 *   <li>album line #B8B8C4 14sp medium; the title marquee untouched</li>
 *   <li>no transport toasts at all</li>
 *   <li>symmetric dock pill: 4dp everywhere</li>
 *   <li>settings inset + 16dp, 16dp scroll tail, no overscroll</li>
 *   <li>profile role pill 11sp bold #E6E6EC</li>
 *   <li>no y=0 hairline (verified, carried from Round X)</li>
 *   <li>onboarding badges 36dp / 10dp / 16% with stroked glyphs</li>
 *   <li>settings section headers follow the accent</li>
 * </ol>
 */
public class RoundYTest {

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

    private static String block(String src, String open, String nextMarker) {
        int a = src.indexOf(open);
        assertTrue(open + " not found", a > 0);
        int b = src.indexOf(nextMarker, a + open.length());
        assertTrue(nextMarker + " not found after " + open, b > a);
        return src.substring(a, b);
    }

    // ======================================================== 1 · the capsule

    @Test public void theMiniPlayerIsAFloatingCapsule() throws Exception {
        String d = xml(RES + "drawable/bg_mini_capsule.xml");
        assertTrue("20dp corner", d.contains("android:radius=\"20dp\""));
        assertTrue("frosted fill", d.contains("@color/dock_frost"));
        assertTrue("1dp rim", d.contains("android:width=\"1dp\""));
        assertTrue("rim is 15% white", d.contains("@color/dock_frost_rim"));

        String m = xml(RES + "layout/activity_main.xml");
        String dock = block(m, "@+id/miniDock", "</FrameLayout>");
        assertTrue("16dp start margin", dock.contains("android:layout_marginStart=\"16dp\""));
        assertTrue("16dp end margin", dock.contains("android:layout_marginEnd=\"16dp\""));
        assertTrue("8dp gap above the dock", dock.contains("android:layout_marginTop=\"8dp\""));
    }

    @Test public void theCapsuleIsTwoRowsNotTwoBands() throws Exception {
        String l = xml(RES + "layout/mini_player.xml");

        // one body, not the old miniTop/miniBottom pair
        assertTrue("one capsule background", l.contains("@drawable/bg_mini_capsule"));
        assertFalse("no two-band split", l.contains("bg_mini_top"));
        assertFalse("no second band", l.contains("bg_mini_bottom"));

        // row 1: 38dp thumb, bold 14sp title, 11.5sp artist+codec line
        assertTrue("38dp thumb", l.contains("android:id=\"@+id/miniThumb\""));
        String thumb = block(l, "@+id/miniThumb", "/>");
        assertTrue("38dp", thumb.contains("android:layout_width=\"38dp\"")
                && thumb.contains("android:layout_height=\"38dp\""));
        assertTrue("8dp thumb radius", thumb.contains("@drawable/bg_thumb"));
        String title = block(l, "@+id/miniTitle", "/>");
        assertTrue("14sp title", title.contains("android:textSize=\"14sp\""));
        assertTrue("bold title", title.contains("android:textStyle=\"bold\""));
        assertTrue("marquee kept", title.contains("ellipsize=\"marquee\""));
        String sub = block(l, "@+id/miniFormat", "/>");
        assertTrue("11.5sp subtitle", sub.contains("android:textSize=\"11.5sp\""));
        assertTrue("9A9AA4 subtitle", sub.contains("#FF9A9AA4"));

        // three borderless transport buttons, no accent disc
        assertTrue("prev button", l.contains("@+id/miniPrevBtn"));
        assertTrue("next button", l.contains("@+id/miniNextBtn"));
        assertTrue("play button", l.contains("@+id/miniPlayBtn"));
        assertFalse("no circle background on the transport",
                l.contains("bg_circle_accent"));

        // row 2: drawn progress line flanked by 10sp clocks.
        // SUPERSEDED twice. Round Y used a 3dp ProgressBar (not hittable, no
        // drag); Round Z used a thumbless SeekBar with a custom LayerDrawable.
        // Round AC draws the line itself in MiniProgressView, so there is no
        // widget contract to assert — only the touch target and the fact that
        // the element is ours.
        // the block() helper starts at the id attribute, which sits INSIDE the
        // element, so the tag is checked on the document rather than the slice
        String bar = block(l, "@+id/miniSeek", "/>");
        assertTrue("a 24dp touch target", bar.contains("android:layout_height=\"24dp\""));
        assertTrue("the element is MiniProgressView",
                l.contains("<com.pulset.app.MiniProgressView")
                        && l.contains("@+id/miniSeek"));
        assertFalse("and no SeekBar is left in the capsule", l.contains("<SeekBar"));
        String el = block(l, "@+id/miniElapsed", "/>");
        String rm = block(l, "@+id/miniRemain", "/>");
        assertTrue("10sp elapsed", el.contains("android:textSize=\"10sp\""));
        assertTrue("10sp remaining", rm.contains("android:textSize=\"10sp\""));
        assertTrue("remaining counts down", rm.contains("android:text=\"-0:00\""));
    }

    /**
     * SUPERSEDED again, by Round AC.
     *
     * Round Y made the bar a ProgressBar (it lost the drag); Round Z made it a
     * thumbless SeekBar with a hand-built LayerDrawable (it worked, but only
     * because of two framework layer ids). Round AC replaces the widget with a
     * View that draws the line and reads the touch itself, so this asserts the
     * drawing contract instead of a widget's.
     */
    @Test public void theCapsuleBarIsDrawnAndDraggable() throws Exception {
        String v = code(SRC + "MiniProgressView.java");
        assertTrue("it is a View", v.contains("public class MiniProgressView extends View"));
        assertTrue("3.5dp line", v.contains("LINE_DP = 3.5f"));
        assertTrue("26FFFFFF track", v.contains("TRACK_COLOR = 0x26FFFFFF"));
        assertTrue("accent fill paint", v.contains("fillPaint.setColor(color)"));
        assertTrue("a 24dp minimum height", v.contains("setMinimumHeight(Math.round(24 * d))"));
        assertTrue("down starts the drag", v.contains("case MotionEvent.ACTION_DOWN:"));
        assertTrue("move follows the finger", v.contains("case MotionEvent.ACTION_MOVE:"));
        assertTrue("up commits", v.contains("case MotionEvent.ACTION_UP:"));
        assertTrue("and the parent must not steal the drag",
                v.contains("requestDisallowInterceptTouchEvent(true)"));

        String m = code(SRC + "MiniPlayer.java");
        assertTrue("a MiniProgressView field", m.contains("private final MiniProgressView seek"));
        assertFalse("no SeekBar left", m.contains("SeekBar seek"));
        assertFalse("no LayerDrawable to mistag", m.contains("trackDrawable("));
        assertFalse("no ClipDrawable either", m.contains("ClipDrawable"));
        assertTrue("the drag commits through the service", m.contains("seekToAndSave"));

        // the host must wire it
        String a = code(SRC + "MainActivity.java");
        assertTrue("the capsule is scrubbable", a.contains("mini.scrubbable("));
    }

    @Test public void theCapsuleSkipsTapAndHoldScrubs() throws Exception {
        String m = code(SRC + "MiniPlayer.java");
        assertTrue("a skip entry point", m.contains("MiniPlayer onSkip("));
        assertTrue("long-press starts the wind", m.contains("setOnLongClickListener"));
        assertTrue("release commits one seek", m.contains("s.seekToAndSave(target)"));
        assertTrue("5s per tick", m.contains("HOLD_STEP_MS = 5000L"));
        // and the host passes real skips, not no-ops
        String a = code(SRC + "MainActivity.java");
        assertTrue("prev wired", a.contains("service.prev()"));
        assertTrue("next wired", a.contains("service.next()"));
    }

    /**
     * SUPERSEDED in form by Round Z item 2: the rule is now one helper,
     * updateMiniDockVisibility(), that every mutation path calls.
     */
    @Test public void theCapsuleIsGoneOnTheCleanScreens() throws Exception {
        String a = code(SRC + "MainActivity.java");
        String rule = block(a, "void updateMiniDockVisibility() {",
                "private static final int SCREEN_NOW_PLAYING");
        assertTrue("Library shows it", rule.contains("case SCREEN_LIBRARY:"));
        assertTrue("Equalizer shows it", rule.contains("case SCREEN_EQUALIZER:"));
        assertTrue("Browse overlays show it", rule.contains("case SCREEN_BROWSE:"));
        assertTrue("Settings is a hidden screen", rule.contains("case SCREEN_SETTINGS:"));
        assertTrue("Now Playing is a hidden screen", rule.contains("case SCREEN_NOW_PLAYING:"));
        assertTrue("Profile is a hidden screen", rule.contains("case SCREEN_PROFILE:"));
        // the stale second rule that re-showed it on Settings is gone
        assertFalse("no showMini(currentTab != TAB_NOW_PLAYING)",
                a.contains("showMini(currentTab != TAB_NOW_PLAYING)"));
        // and the pages defer to the helper rather than deciding locally
        assertTrue("Now Playing defers to the helper",
                a.contains("m.updateMiniDockVisibility()"));
    }

    // ========================================================= 2 · the swipe

    /**
     * SUPERSEDED TWICE. 0.35 was the first answer to "the card is too light";
     * 0.78 is the second. 0.35 lagged so far behind the finger that the card
     * felt detached and people pushed harder than the gesture needed. 0.78 still
     * reads as resistance — the card is visibly behind the thumb — while the
     * motion stays attached to the hand doing it.
     */
    @Test public void theSwipeFollowsAtSeventyEightPercent() throws Exception {
        String g = code(SRC + "ArtGestures.java");
        // SUPERSEDED (Round AQ): direct 1.0x finger tracking without drag resistance
        assertTrue("1.0 follow", g.contains("FOLLOW = 1.0f"));
        assertTrue("direct delta tracking", g.contains("card.setTranslationX(dx);"));
        // scale 1.0 -> 0.96 is 0.04 of shrink
        assertTrue("shrinks by 4%", g.contains("1f - 0.04f * progress"));
        assertTrue("keeps a hardware layer", g.contains("LAYER_TYPE_HARDWARE"));
    }

    @Test public void theSwipeCommitsAtFortyTwoPercentOfTheArt() throws Exception {
        String g = code(SRC + "ArtGestures.java");
        // SUPERSEDED (Round AQ): snappier 24% card width, touchSlop * 2f floor, 220dp/s fling
        assertTrue("24% of the width", g.contains("COMMIT_FRACTION = 0.24f"));
        assertTrue("measured on the finger", g.contains("Math.abs(dx) > commitPx()"));
        String helper = block(g, "private float commitPx()", "\n    }");
        assertTrue("reads the card's live width", helper.contains("card.getWidth()"));
        assertTrue("and floors it above the slop", helper.contains("touchSlop * 2f"));
        assertTrue("220dp/s flick", g.contains("FLING_DP_S = 220f"));
        assertTrue("the flick still needs real travel",
                g.contains("Math.abs(dx) > touchSlop * 2f"));
        assertFalse("the flat 48dp is gone for good", g.contains("COMMIT_DP"));
        assertFalse("the platform fling is gone", g.contains("getScaledMinimumFlingVelocity"));
    }

    @Test public void theSwipeExitsDeceleratingThenEnters() throws Exception {
        String g = code(SRC + "ArtGestures.java");
        // SUPERSEDED (Round AQ): brisk 180ms transition
        assertTrue("180ms, both directions", g.contains("TRANSITION_MS = 180L"));
        assertFalse("no separate exit duration", g.contains("EXIT_MS"));
        assertFalse("no separate enter duration", g.contains("ENTER_MS"));
        assertEquals("used for out, in and spring-back", 3,
                count(g, "setDuration(TRANSITION_MS)"));
        assertFalse("no accelerate curve anywhere", g.contains("AccelerateInterpolator"));
        // the exit animation itself
        String out = block(g, "card.animate()\n                .translationX(left", ".withEndAction");
        assertTrue("decelerate on the way out", out.contains("DecelerateInterpolator"));
        assertTrue("starts its shrink from 1.0 to 0.96", out.contains("scaleX(0.96f)"));
        // and the decode is off the UI thread
        assertTrue("decode on the worker", g.contains("decoder.execute("));
    }

    // ========================================================= 3 · the sheet

    @Test public void theTrackSheetIsTheModernShape() throws Exception {
        String m = code(SRC + "MainActivity.java");
        String sheet = block(m, "private void showTrackMenu() {", "private void openAlbumOf(Track t) {");

        // panel — SUPERSEDED: the surface and the handle are SheetKit's now, so
        // the builder is asserted to use those rather than to re-state their
        // numbers. Re-stating them was the bug: a private copy of the rim could
        // (and did) drift from the shared one.
        assertTrue("the shared panel", sheet.contains("SheetKit.panel(this)"));
        assertTrue("the shared handle block", sheet.contains("SheetKit.header(this)"));
        assertFalse("no private copy of the handle", sheet.contains("0x33FFFFFF"));
        String kit = code(SRC + "SheetKit.java");
        assertTrue("SheetKit still draws 16161B", kit.contains("ThemeManager.sheet(a)"));
        assertTrue("a 36x4 handle", kit.contains("HANDLE_W = 36") && kit.contains("HANDLE_H = 4"));
        // header
        assertTrue("52dp cover", sheet.contains("dp(52), dp(52)"));
        assertTrue("a header builder", sheet.contains("trackSheetHeader(t)"));
        // tiles
        assertEquals("two action tiles", 2, count(sheet, "= sheetTile(R.drawable."));
        assertTrue("1E1E24 tile", m.contains("0xFF1E1E24"));
        assertTrue("14dp tile radius", m.contains("g.setCornerRadius(dp(14))"));
        // grouped card
        assertEquals("four grouped rows", 4, count(sheet, "sheetRow(R.drawable."));
        assertTrue("1C1C22 group", sheet.contains("0xFF1C1C22"));
        assertTrue("16dp group radius", sheet.contains("gg.setCornerRadius(dp(16))"));
        // three dividers between four rows; the builder's own declaration
        // (private View sheetDivider()) is not a call, so it is not counted
        assertEquals("three dividers between four rows", 3, count(sheet, "group.addView(sheetDivider())"));
        assertTrue("12FFFFFF dividers", m.contains("0x12FFFFFF"));
        // value pills and chevrons
        assertTrue("a value pill", m.contains("pill.setMaxWidth(dp(132))"));
        assertTrue("a chevron", m.contains("\\u203A"));
    }

    @Test public void theFormatPillNamesTheCodec() throws Exception {
        String m = code(SRC + "MainActivity.java");
        String head = block(m, "private View trackSheetHeader(Track t) {", "private LinearLayout sheetTile(");
        assertTrue("reads the codec", head.contains("info.formatLabel()"));
        assertTrue("a pill", head.contains("pg.setCornerRadius(dp(5))"));
        // SUPERSEDED: this pinned the amber literal (12% #F5A623 wash, #FFC978
        // ink). On a Dynamic cover the badge was then the only element in the
        // sheet that did not follow the artwork. It is the track's format, so it
        // wears the track's colour.
        assertTrue("accent-tinted", head.contains("ThemeManager.alpha(accent, 0x1F)"));
        assertTrue("with accent ink", head.contains("pill.setTextColor(accent)"));
        assertFalse("and no amber literal survives", head.contains("0x1FF5A623"));
        assertTrue("only when known", head.contains("codec != null && !codec.isEmpty()"));
    }

    // ================================================ 4 · album line, 5 · toasts

    @Test public void theAlbumLineIsBrighterButTheTitleMarqueeIsUntouched() throws Exception {
        String l = xml(RES + "layout/activity_main.xml");
        String album = block(l, "@+id/txtAlbum", "/>");
        assertTrue("B8B8C4", album.contains("#FFB8B8C4"));
        assertTrue("14sp", album.contains("android:textSize=\"14sp\""));
        assertTrue("sans-serif-medium", album.contains("fontFamily=\"sans-serif-medium\""));

        String title = block(l, "@+id/txtTitle", "/>");
        assertTrue("title still marquees", title.contains("ellipsize=\"marquee\""));
        assertTrue("title still 22sp", title.contains("android:textSize=\"22sp\""));
        assertTrue("title still bold", title.contains("android:textStyle=\"bold\""));
        assertTrue("title still full white", title.contains("@color/text\""));
        String artist = block(l, "@+id/txtArtist", "/>");
        assertTrue("artist still 15sp medium (Round V)",
                artist.contains("fontFamily=\"sans-serif-medium\"")
                && artist.contains("android:textSize=\"15sp\""));
    }

    @Test public void noTransportToastSurvives() throws Exception {
        String m = code(SRC + "MainActivity.java");
        assertFalse("\"Rewind\" is gone", m.contains("\"Rewind\""));
        assertFalse("\"Fast-forward\" is gone", m.contains("\"Fast-forward\""));
        assertFalse("\"Repeat off\" is gone", m.contains("\"Repeat off\""));
        // the hold still has to do its job without the toast
        assertTrue("hold-scrub still ticks", m.contains("ui.post(scrubTick)"));
        assertTrue("and repaints both clocks", m.contains("txtElapsed.setText"));
        assertTrue("and the remaining clock", m.contains("txtRemain.setText"));
    }

    // ========================================================= 6 · dock pill

    @Test public void theDockPillIsSymmetric() throws Exception {
        String d = xml(RES + "drawable/bg_nav_pill_active.xml");
        assertTrue("left inset", d.contains("android:insetLeft=\"4dp\""));
        assertTrue("right inset", d.contains("android:insetRight=\"4dp\""));
        assertTrue("top inset", d.contains("android:insetTop=\"4dp\""));
        assertTrue("bottom inset", d.contains("android:insetBottom=\"4dp\""));
        assertFalse("the 6dp horizontal inset is gone", d.contains("6dp"));
        assertTrue("still a pill", d.contains("999dp"));

        String m = xml(RES + "layout/activity_main.xml");
        String nav = block(m, "@+id/bottomNav", "</LinearLayout>");
        assertTrue("capsule padding now 4dp", nav.contains("android:padding=\"4dp\""));
        // all four tabs are equal-weight
        assertEquals("four weighted tabs", 4, count(nav, "android:layout_weight=\"1\""));
        assertEquals("four 0dp widths", 4, count(nav, "android:layout_width=\"0dp\""));
    }

    // ==================================================== 7 · settings page

    @Test public void theSettingsPageClearsTheSystemBarAndTheDock() throws Exception {
        String s = code(SRC + "SettingsPage.java");
        String inset = block(s, "@Override void applyTopInset(int px) {", "@Override void onShow() {");
        assertTrue("inset + 16dp", inset.contains("px + dp(16)"));
        assertFalse("not a floor", inset.contains("Math.max(px, dp(10))"));

        assertTrue("no overscroll glow", s.contains("setOverScrollMode(View.OVER_SCROLL_NEVER)"));
        assertTrue("16dp tail", s.contains("setPadding(0, 0, 0, dp(16))"));
        assertFalse("the 88dp void is gone", s.contains("dp(88)"));

        String show = block(s, "@Override void onShow() {", "private View build() {");
        assertTrue("opens at the top", show.contains("scroll.scrollTo(0, 0)"));
        assertTrue("a SettingsPage override", show.contains("super.onShow()"));
    }

    // ==================================================== 8 · the role pill

    @Test public void theRolePillIsBoldElevenSp() throws Exception {
        String p = xml(RES + "layout/activity_profile.xml");
        String pill = block(p, "@+id/rolePill", "/>");
        assertTrue("11sp", pill.contains("android:textSize=\"11sp\""));
        assertTrue("bold", pill.contains("android:textStyle=\"bold\""));
        assertTrue("E6E6EC", pill.contains("#FFE6E6EC"));
        assertTrue("0.12em tracking kept", pill.contains("android:letterSpacing=\"0.12\""));
        assertTrue("still the soft capsule", pill.contains("@drawable/bg_role_pill_soft"));
        // centred in the hero card, not left-aligned
        String hero = p.substring(0, p.indexOf("@+id/rolePill"));
        assertTrue("centred by the hero column",
                hero.contains("android:gravity=\"center_horizontal\"")
                || hero.contains("android:gravity=\"center\""));
    }

    // ======================================================= 9 · the hairline

    @Test public void theZeroHairlineIsStillKilled() throws Exception {
        String t = xml(RES + "values/themes.xml");
        assertTrue("no content overlay", t.contains("android:windowContentOverlay\">@null"));
        assertTrue("colorPrimary is the canvas", t.contains("android:colorPrimary\">@color/bg"));
        assertTrue("and so is the dark variant", t.contains("android:colorPrimaryDark\">@color/bg"));
        assertTrue("transparent status bar", t.contains("android:statusBarColor\">@android:color/transparent"));

        String m = code(SRC + "MainActivity.java");
        assertTrue("runtime status bar", m.contains("setStatusBarColor(Color.TRANSPARENT)"));
        assertTrue("runtime nav bar", m.contains("setNavigationBarColor(Color.TRANSPARENT)"));
        String bg = xml(RES + "values/colors.xml");
        assertTrue("canvas is 0B0B0E", bg.contains("<color name=\"bg\">#FF0B0B0E</color>"));
    }

    // ================================================= 10 · onboarding badges

    @Test public void thePermissionBadgesMatchTheFeatureRows() throws Exception {
        String o = xml(RES + "layout/activity_onboarding.xml");
        // no 52dp solid-colour blocks anywhere
        assertFalse("52dp tiles are gone", o.contains("android:layout_width=\"52dp\""));
        assertFalse("tile_pink is gone", o.contains("@drawable/tile_pink"));
        assertFalse("tile_orange is gone", o.contains("@drawable/tile_orange"));

        String notif = block(o, "@+id/badgeNotif", "</FrameLayout>");
        assertTrue("notif badge 36dp", notif.contains("android:layout_width=\"36dp\""));
        assertTrue("notif icon 18dp", notif.contains("android:layout_width=\"18dp\""));
        assertTrue("a stroked bell", notif.contains("@drawable/ic_badge_bell"));
        String media = block(o, "@+id/badgeMedia", "</FrameLayout>");
        assertTrue("media badge 36dp", media.contains("android:layout_width=\"36dp\""));
        assertTrue("a stroked note", media.contains("@drawable/ic_badge_music"));

        for (String n : new String[]{"ic_badge_bell", "ic_badge_music"}) {
            String v = xml(RES + "drawable/" + n + ".xml");
            assertNotNull(n, v);
            assertTrue(n + " is 18dp", v.contains("android:width=\"18dp\""));
            assertTrue(n + " is stroked at 1.8", v.contains("android:strokeWidth=\"1.8\""));
            assertFalse(n + " is not a filled blob",
                    v.contains("android:fillColor=\"#FFFFFFFF\""));
        }

        String a = code(SRC + "OnboardingActivity.java");
        assertTrue("wired at runtime", a.contains("wirePermissionBadges()"));
        assertTrue("10dp radius", a.contains("g.setCornerRadius(dp(10))"));
        assertTrue("16% tint", a.contains("(0x29 << 24)"));
        assertTrue("reads the live accent", a.contains("accentOf()"));
    }

    // ============================================ 11 · section header accents

    @Test public void theSectionHeadersFollowTheAccent() throws Exception {
        String s = code(SRC + "SettingsPage.java");
        String sec = block(s, "private void section(String label) {", "private interface RowAction");
        assertTrue("painted from the accent", sec.contains("t.setTextColor(accentOf())"));

        // a swatch change rebuilds the pages
        String m = code(SRC + "MainActivity.java");
        String repaint = block(m, "void repaintAll() {", "void repaintSurfaces(View v)");
        assertTrue("repaintAll rebuilds the pages",
                repaint.contains("onThemeChanged()"));

        // and so does a cover-driven accent, which applyAccent() alone misses
        String dyn = block(m, "int next = AccentManager.getAccentColor(MainActivity.this);",
                "coverColours");
        assertTrue("dynamic accent triggers a page rebuild",
                dyn.contains("for (Page p : pages)") && dyn.contains("onThemeChanged()"));
    }
}
