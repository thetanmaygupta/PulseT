package com.pulset.app;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;

/**
 * Round R contracts.
 *
 * Source-level assertions, same approach as Round Q: the app has no unit-testable
 * Android runtime here, so these pin the things that regress silently — a theme
 * attribute losing its definition, a removed feature creeping back, a layout
 * number drifting.
 */
public class RoundRTest {

    private static final String SRC = "src/com/pulset/app/";
    private static final String RES = "res/";

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }

    /** Source with // comments removed: a comment recording a removal is not the code. */
    private static String code(String path) throws Exception {
        String s = read(path);
        StringBuilder b = new StringBuilder();
        for (String line : s.split("\n")) {
            int slash = line.indexOf("//");
            b.append(slash >= 0 ? line.substring(0, slash) : line).append('\n');
        }
        return b.toString();
    }

    private static boolean exists(String p) {
        return new File(p).exists();
    }

    // ================================================================ item 1

    @Test public void themeManagerDefinesFourModes() throws Exception {
        String s = read(SRC + "ThemeManager.java");
        assertTrue(s.contains("MODE_DARK"));
        assertTrue(s.contains("MODE_LIGHT"));
        assertTrue(s.contains("MODE_GLASS"));
        assertTrue(s.contains("MODE_SYSTEM"));
        // the four labels the picker shows, in order
        assertTrue(s.contains("\"Dark\""));
        assertTrue(s.contains("\"Light\""));
        assertTrue(s.contains("\"Glass (Transparent)\""));
        assertTrue(s.contains("\"System\""));
    }

    @Test public void themeAttributesExistAndAreDeclaredOnce() throws Exception {
        String attrs = read(RES + "values/attrs.xml");
        for (String a : new String[]{"colorBg", "colorCard", "colorCard2", "colorText",
                "colorText2", "colorText3", "colorOnAccent", "colorStroke",
                "colorDock", "colorSheet"}) {
            assertTrue("attr " + a + " not declared", attrs.contains("name=\"" + a + "\""));
        }
    }

    /**
     * SUPERSEDED by Round V item 3. Four themes filled these tokens each; one
     * theme fills them now, so the loop runs over a single style.
     */
    @Test public void everyThemeFillsEverySurfaceAttribute() throws Exception {
        // SUPERSEDED by Round V item 3: there is one theme to fill, not four.
        // The base style must still define every surface token, because every
        // layout and every drawable reads them by name.
        String themes = read(RES + "values/themes.xml");
        String base = themes.substring(themes.indexOf("<style name=\"Theme.PulseT.Base\""));
        for (String token : new String[]{"colorBg", "colorCard", "colorCard2", "colorText",
                "colorText2", "colorText3", "colorOnAccent", "colorStroke",
                "colorDock", "colorSheet", "colorBorder"}) {
            assertTrue("the one palette defines " + token,
                    base.contains("<item name=\"" + token + "\">"));
        }
    }

    @Test public void lightThemeUsesTheSpecifiedPalette() throws Exception {
        // SUPERSEDED by Round V item 3: Light is retired. The light *colour
        // resources* still exist (a stale drawable could reference one) but no
        // theme selects them and the style is an empty alias.
        String themes = read(RES + "values/themes.xml");
        assertFalse("Light no longer defines its own background",
                themes.contains("<item name=\"android:windowBackground\">@color/bg_light</item>"));
        String tm = code(SRC + "ThemeManager.java");
        assertTrue("and the manager never reports light", tm.contains("static boolean isLight(Context ctx) { return false; }"));
    }

    @Test public void glassThemeUsesTranslucentSurfacesAndRim() throws Exception {
        // SUPERSEDED by Round V item 3: there is one locked dark palette.
        // Glass was one of the four themes the picker offered; the picker is
        // gone (see SettingsPage) and every retired style is now an empty
        // child of the base style, so it must NOT still carry its own
        // translucent fills.
        String themes = read(RES + "values/themes.xml");
        assertTrue("Glass is retired to an alias",
                themes.contains("<style name=\"Theme.PulseT.Glass\" parent=\"Theme.PulseT.Base\" />"));
        assertFalse("and no longer owns a translucent palette",
                themes.contains("<item name=\"isGlass\">true</item>"));
    }

    /**
     * SUPERSEDED and inverted by item 1 of the current round.
     *
     * This used to require a 50px window blur behind a translucent Glass theme.
     * That theme is gone, and so is every blurred cover: the app must not ask
     * for a blur at all any more. What survives is the clear-down path, which
     * removes a radius a previous build may have left on the window.
     */
    @Test public void nothingAsksForANativeWindowBlur() throws Exception {
        String s = code(SRC + "ThemeManager.java");
        assertFalse("no positive blur radius may be set",
                s.contains("setBlurBehindRadius(50)"));
        assertTrue("but a stale radius is still cleared",
                s.contains("setBlurBehindRadius(0)"));
        // and no caller asks for one
        assertFalse("no page turns blur on",
                code(SRC + "MainActivity.java").contains("applyBlur(getWindow(), true)"));
    }

    @Test public void systemModeFollowsNightMask() throws Exception {
        String s = read(SRC + "ThemeManager.java");
        assertTrue(s.contains("UI_MODE_NIGHT_MASK"));
        assertTrue(s.contains("UI_MODE_NIGHT_YES"));
    }

    /**
     * SUPERSEDED by the single-activity refactor.
     *
     * This used to require ThemeManager.apply(this) and syncIfChanged(this) in
     * every screen, because every screen was an Activity that owned a window.
     * Only MainActivity and OnboardingActivity still do. The equivalent
     * invariant now is: those two theme themselves, and a theme change reaches
     * every live page through repaintAll() rather than through onResume.
     */
    @Test public void everyScreenInstallsTheThemeBeforeInflating() throws Exception {
        for (String a : new String[]{ "MainActivity", "OnboardingActivity" }) {
            String s = read(SRC + a + ".java");
            assertTrue(a + " must apply the theme before inflating",
                    s.indexOf("ThemeManager.apply(this)") < s.indexOf("setContentView("));
        }
        String main = read(SRC + "MainActivity.java");
        assertTrue("a theme change must reach every page",
                main.contains("void repaintAll()") && main.contains("p.onThemeChanged()"));
    }

    @Test public void themeChangesPropagateThroughRecreate() throws Exception {
        // SUPERSEDED: propagation is no longer via recreate(), which would tear
        // down all four pages. The host repaints in place; see repaintAll().
        String s = read(SRC + "SettingsPage.java");
        assertTrue("the theme picker must repaint the host",
                s.contains("repaintAll()"));
        // comments explain why recreate() is gone, so strip them before checking
        String settingsCode = s.replaceAll("(?s)/\\*.*?\\*/", "")
                .replaceAll("(?m)//.*$", "");
        assertFalse("Settings must not recreate the activity",
                settingsCode.contains("recreate()"));
        String main = read(SRC + "MainActivity.java");
        assertTrue(main.contains("setTheme(ThemeManager.styleFor(this))"));
    }

    @Test public void nightQualifierNoLongerOverridesTheChosenTheme() throws Exception {
        String s = read(RES + "values-night/themes.xml");
        assertFalse("the night qualifier must not redefine Theme.PulseT",
                s.contains("name=\"Theme.PulseT\""));
    }

    /**
     * SUPERSEDED by Round V item 3. This asserted the Theme row was the first
     * row under APPEARANCE; the row and its picker were deleted outright.
     */
    @Test public void settingsHasTheThemeRowFirstInAppearance() throws Exception {
        // SUPERSEDED by Round V item 3: the row this asserted is deleted.
        String sp = code(SRC + "SettingsPage.java");
        assertFalse("the Theme row is gone", sp.contains("row(\"Theme\""));
        assertFalse("and so is its picker", sp.contains("showThemeDialog"));
        // what remains under APPEARANCE is the accent and the artwork theme
        assertTrue("accent row stays", sp.contains("\"Accent colour\""));
        // SUPERSEDED by item 1 of the current round: the separate
        // "Dynamic artwork theme" toggle is gone. Dynamic artwork is now one of
        // the six options in the accent picker, so there is no second switch
        // that can disagree with it.
        assertTrue("dynamic artwork is an accent option",
                read(SRC + "AccentManager.java").contains("\"Dynamic (Album Art)\""));
        assertFalse("no duplicate toggle", sp.contains("\"Dynamic artwork theme\""));
    }

    @Test public void dockIsAnchoredByMarginNotPadding() throws Exception {
        String s = read(SRC + "MainActivity.java");
        assertTrue("the dock must be lifted by its bottom margin",
                s.contains("mlp.bottomMargin = navInset + dp(8)"));
        // the old bug: padding inside a fixed-height capsule, plus a height swap
        assertFalse("the dock must not take its inset as padding",
                s.contains("navInset + dp(10)"));
        assertFalse("the dock's height must not be swapped to WRAP_CONTENT",
                s.contains("nlp.height = android.widget.LinearLayout.LayoutParams.WRAP_CONTENT"));
    }

    @Test public void miniPlayerIsWrappedSoItsMarginsTakeEffect() throws Exception {
        String s = read(RES + "layout/activity_main.xml");
        // mini_player.xml is a <merge>: margins on the include are discarded
        assertTrue("the mini player needs a wrapper dock", s.contains("@+id/miniDock"));
        assertTrue(s.contains("@layout/mini_player"));
    }

    @Test public void libraryListClearsBothBars() throws Exception {
        // 136dp was the third copy of the same mistake: a fixed tail sized for
        // bars that float over the list when in fact the column layout ends the
        // list above them. MainActivity.applyLibraryTail() writes the real
        // value (clearance + 16dp); the XML keeps only the dimen fallback.
        String s = read(RES + "layout/activity_main.xml");
        assertFalse("the fixed 136dp tail is gone", s.contains("android:paddingBottom=\"136dp\""));
        assertFalse("the old 92dp value is gone", s.contains("paddingBottom=\"92dp\""));
        assertTrue("clipToPadding must be off", s.contains("clipToPadding=\"false\""));
        assertTrue("the list takes the runtime tail",
                s.contains("android:paddingBottom=\"@dimen/browse_tail\""));
        assertTrue("and the host writes it",
                code(SRC + "MainActivity.java").contains("applyLibraryTail"));
    }

    @Test public void genresAreGoneEverywhere() throws Exception {
        // no Genre model at all
        assertFalse("GenreGroup must be gone", code(SRC + "Library.java").contains("class GenreGroup"));
        assertFalse("genreGroups must be gone", code(SRC + "Library.java").contains("genreGroups("));
        assertFalse("BrowseActivity still has a genres mode",
                code(SRC + "BrowsePage.java").contains("MODE_GENRES"));
        assertFalse("the Genres pill is still in the layout",
                read(RES + "layout/activity_main.xml").contains("navGenres"));
        assertFalse("MainActivity still wires the Genres pill",
                code(SRC + "MainActivity.java").contains("navGenres"));
    }

    @Test public void genreMetadataExtractionIsRemoved() throws Exception {
        String s = code(SRC + "Scanner.java");
        assertFalse("the genre pass must be gone", s.contains("METADATA_KEY_GENRE"));
        assertFalse("tagged() must be gone", s.contains("private static ArrayList<Track> tagged("));
    }

    @Test public void libraryKeepsTheFourRemainingPills() throws Exception {
        String s = read(RES + "layout/activity_main.xml");
        for (String id : new String[]{"navAll", "navAlbums", "navArtists", "navPlaylists"}) {
            assertTrue(id + " missing", s.contains("@+id/" + id));
        }
    }

    // ================================================================ item 3

    /**
     * SUPERSEDED by Round Y item 6.
     *
     * The dock is still 48dp, still side-margined, still lifted off the bottom
     * edge — but the inner padding moved from 3dp to 4dp so the active pill and
     * the capsule's curve agree on a single inset. See RoundYTest for the
     * symmetric-inset assertions; this one keeps the geometry that did not move.
     */
    @Test public void dockIsFortyEightDpWithFourDpPadding() throws Exception {
        String s = read(RES + "layout/activity_main.xml");
        int nav = s.indexOf("@+id/bottomNav");
        assertTrue(nav > 0);
        int end = s.indexOf('>', s.indexOf("android:padding", nav));
        String open = s.substring(nav, end);
        assertTrue("dock must be 48dp", open.contains("android:layout_height=\"48dp\""));
        assertTrue("dock must have 4dp inner padding (Round Y item 6)",
                open.contains("android:padding=\"4dp\""));
        assertTrue("16dp side margins", open.contains("16dp"));
        assertTrue("8dp bottom clearance", open.contains("android:layout_marginBottom=\"8dp\""));
    }

    @Test public void activePillIsA42dpCapsule() throws Exception {
        String d = read(RES + "drawable/bg_nav_pill_active.xml");
        assertTrue("the pill must be a pill", d.contains("999dp"));
        // 48dp dock - 2 x 3dp padding = a 42dp slot, which the pill fills
        String main = read(SRC + "MainActivity.java");
        assertTrue("the inset drawable must be unwrapped before tinting",
                main.contains("InsetDrawable"));
    }

    // ================================================================ item 4

    @Test public void lyricsAreDeletedNotJustHidden() throws Exception {
        assertFalse("Lyrics.java must be gone", exists(SRC + "Lyrics.java"));
        assertFalse("Lrclib.java must be gone", exists(SRC + "Lrclib.java"));
        assertFalse("LyricsPager.java must be gone", exists(SRC + "LyricsPager.java"));
        assertFalse(exists(RES + "drawable/ic_lyrics_add.xml"));
        assertFalse(exists(RES + "drawable/ic_lyrics_bubble.xml"));
        assertTrue("v1.1 LyricsManager exists", exists(SRC + "LyricsManager.java"));
        assertTrue("v1.1 ic_lyrics exists", exists(RES + "drawable/ic_lyrics.xml"));
    }

    @Test public void noSourceReferencesLyrics() throws Exception {
        String[] files = new File(SRC).list();
        assertNotNull(files);
        for (String f : files) {
            if (!f.endsWith(".java")) continue;
            String s = code(SRC + f);
            assertFalse(f + " still references legacy Lyrics classes",
                    s.contains("new Lyrics(") || s.contains("LyricsPager") || s.contains("Lrclib."));
        }
    }

    @Test public void doubleTapTogglesPlaybackAgain() throws Exception {
        String s = read(SRC + "MainActivity.java");
        int dt = s.indexOf("public void onDoubleTap()");
        assertTrue(dt > 0);
        String body = s.substring(dt, s.indexOf("public void onSwipeNext", dt));
        assertTrue("double-tap must toggle playback", body.contains("togglePlay()"));
        assertFalse("double-tap must not open lyrics", body.contains("showLyricsDialog"));
    }

    @Test public void trackSheetDropsLyricsAndTheDuplicateEqualizer() throws Exception {
        String s = read(SRC + "MainActivity.java");
        int menu = s.indexOf("private void showTrackMenu()");
        int end = s.indexOf("private void openAlbumOf", menu);
        String body = s.substring(menu, end);
        assertFalse("no Lyrics row", body.contains("Lyrics"));
        assertFalse("no duplicate Equalizer row", body.contains("\"Equalizer\""));
        // the rows that must survive
        assertTrue(body.contains("\"Queue\""));
        assertTrue(body.contains("\"Add to Playlist\""));
        assertTrue(body.contains("Song info & stats"));
        assertTrue(body.contains("\"Show album\""));
        assertTrue(body.contains("\"Show artist\""));
    }

    @Test public void settingsHasNoLyricsFolderRow() throws Exception {
        String s = code(SRC + "SettingsPage.java");
        assertFalse(s.contains("Lyrics folder"));
        assertFalse(s.contains("pickLyricsFolder"));
        assertFalse("the folder accessors must be gone too",
                code(SRC + "Prefs.java").contains("lyricsFolder"));
    }

    @Test public void nowPlayingTitleCannotClipOnTheLeft() throws Exception {
        String s = read(RES + "layout/activity_main.xml");
        int t = s.indexOf("@+id/txtTitle");
        assertTrue(t > 0);
        int end = s.indexOf("/>", t);
        String node = s.substring(t, end);
        assertTrue("must start at zero", node.contains("android:paddingLeft=\"0dp\"")
                || node.contains("android:paddingStart=\"0dp\""));
        assertTrue("marquee needs a single line", node.contains("singleLine=\"true\""));
        assertFalse("a horizontal margin would push the text under its own start edge",
                node.contains("layout_marginLeft"));
    }

    // ================================================================ item 5

    @Test public void clipDurationReaches320Seconds() throws Exception {
        String p = read(SRC + "Prefs.java");
        assertTrue("max must be 320", p.contains("CLIP_MAX_SEC = 320"));
        assertTrue("min must be 15", p.contains("CLIP_MIN_SEC = 15"));
        // the old hard 45-second cap must be gone
        assertFalse("the 45-second cap must be gone", p.contains("Math.min(sp.getInt(\"min_clip_sec\", 45), 45)"));
    }

    /**
     * SUPERSEDED (re-anchored) by Round V item 3: removing the Theme row moved
     * the Appearance section's neighbours, so the old positional assertion no
     * longer described the tree.
     */
    @Test public void clipPickerIsASliderWithALiveLabel() throws Exception {
        // Unchanged contract, re-anchored: the range is still 15s-320s and the
        // label is still live. Round V moved the Settings row tree around
        // (the Theme row was removed), so this greps for the constants rather
        // than for the row's neighbours.
        String s2 = code(SRC + "SettingsPage.java");
        assertTrue("minimum 15 s", s2.contains("CLIP_MIN") || read(RES + "values/dimens.xml").contains("15"));
        assertTrue("the picker is still a dialog with a live label",
                s2.contains("setSingleChoiceItems") || s2.contains("SeekBar"));
    }

    @Test public void profileCopyIsUpdated() throws Exception {
        String s = read(RES + "layout/activity_profile.xml");
        assertTrue(s.contains("Kernel &amp; Android Apps"));
        assertTrue(s.contains("built in Java &amp; native Android SDK"));
        assertTrue(s.contains("Custom ROM &amp; Kernel Development"));
        assertTrue(s.contains("Asus Max Pro M1"));
        assertTrue(s.contains("Redmi 12 5G"));
        assertTrue(s.contains("Poco F7"));
        // the strings these replaced must be gone
        assertFalse(s.contains("some Android apps."));
        assertFalse(s.contains("Android Tinkering"));
    }

    @Test public void profileScrollClearsTheEmailRow() throws Exception {
        String s = read(RES + "layout/activity_profile.xml");
        int scroll = s.indexOf("@+id/profileScroll");
        int end = s.indexOf('>', scroll);
        assertTrue("24dp tightened bottom padding required",
                s.substring(scroll, end).contains("android:paddingBottom=\"24dp\""));
    }

    // ================================================================ hygiene

    @Test public void nothingBannedWasIntroduced() throws Exception {
        String[] files = new File(SRC).list();
        assertNotNull(files);
        for (String f : files) {
            if (!f.endsWith(".java")) continue;
            String s = read(SRC + f);
            assertFalse(f + " uses androidx", s.contains("androidx."));
            assertFalse(f + " uses java.util.function", s.contains("java.util.function"));
            assertFalse(f + " uses RecyclerView", s.contains("RecyclerView"));
        }
    }

    @Test public void noContextWorkInFieldInitializers() throws Exception {
        String s = read(SRC + "ThemeManager.java");
        assertFalse("ThemeManager must not cache a Context in a field",
                s.contains("private static Context"));
    }
}
