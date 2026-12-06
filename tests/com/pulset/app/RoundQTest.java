package com.pulset.app;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;

/**
 * Round Q contracts. These are source-level and pure-JVM assertions: the
 * app has no unit-testable Android runtime here, so the tests pin the parts
 * that are easy to regress silently — the filtering constants, the accent
 * mode arithmetic, the gesture timing numbers and the layout wiring.
 */
public class RoundQTest {

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }

    /** Source with // comments removed: comments that record a removal are not the code. */
    private static String code(String path) throws Exception {
        String s = read(path);
        StringBuilder b = new StringBuilder();
        for (String line : s.split("\n")) {
            int slash = line.indexOf("//");
            b.append(slash >= 0 ? line.substring(0, slash) : line).append('\n');
        }
        return b.toString();
    }

    private static final String SRC = "src/com/pulset/app/";
    private static final String RES = "res/";

    // ------------------------------------------------------------ item 1

    @Test public void scannerFiltersVoiceNotesUnconditionally() throws Exception {
        String s = read(SRC + "Scanner.java");
        assertTrue("skip constant missing", s.contains("SKIP_VOICE_FORMATS"));
        assertTrue("the .amr extension must still be listed", s.contains(".amr"));
        assertFalse("no pref gate allowed on voice filtering",
                s.contains("skipVoiceFormats()"));
    }

    @Test public void scannerHidesVideoUnconditionally() throws Exception {
        String s = read(SRC + "Scanner.java");
        assertTrue("HIDE_VIDEO constant missing", s.contains("HIDE_VIDEO"));
        assertTrue("video filter must be in effect", s.contains("HIDE_VIDEO"));
        assertFalse("no pref gate allowed on video filtering", s.contains("hideVideo()"));
    }

    @Test public void prefsNoLongerExposesDeadToggles() throws Exception {
        String s = read(SRC + "Prefs.java");
        // method declarations are gone; the explanatory comment stays
        assertFalse(s.contains("boolean skipVoiceFormats"));
        assertFalse(s.contains("boolean hideVideo()"));
        assertFalse(s.contains("void setHideVideo"));
        assertFalse(s.contains("void setSkipVoiceFormats"));
        assertTrue("the tree-scan voice preference must stay", s.contains("hideVoiceRecordings"));
    }

    @Test public void settingsGeneralSectionHasThreeRows() throws Exception {
        String s = code(SRC + "SettingsPage.java");
        assertFalse("voice row must be gone", s.contains("voice-note"));
        assertFalse("video row must be gone", s.contains("Hide video"));
        assertTrue(s.contains("Hide short clips"));
        // The Lyrics folder row was removed in Round R along with the rest of
        // the lyrics feature. GENERAL is now Library + Hide short clips.
        assertFalse(s.contains("Lyrics folder"));
    }

    // ------------------------------------------------------------ item 2

    @Test public void coverExtractorClampsIntoThePaletteRange() {
        // the extractor must never emit a colour the fixed palette cannot show:
        // that is the whole reason for the HSV clamp.
        //
        // The brand accent has moved twice: #FF9E9E -> #FF6B57 -> #F5A623.
        // Amber is now both the default pick and the fallback when a track has
        // no cover art. The clamp band is unchanged at sat 0.50-0.78 / value
        // 0.82-0.94.
        // Amber is the default and the no-artwork fallback now.
        assertEquals(0xFFF5A623, CoverColorExtractor.FALLBACK);
        assertEquals(AccentManager.DEFAULT, CoverColorExtractor.FALLBACK);
        // a neutral carries no hue, so it must not have one invented for it
        assertEquals("a grey cover keeps the brand accent",
                CoverColorExtractor.FALLBACK, CoverColorExtractor.normalize(0xFF808080));
        assertEquals(CoverColorExtractor.FALLBACK, CoverColorExtractor.normalize(0xFFFFFFFF));
        assertEquals(CoverColorExtractor.FALLBACK, CoverColorExtractor.normalize(0xFF000000));

        // pure blue sits at value 1.0, above the 0.94 ceiling, so it is pulled
        // down; the hue must still be blue, i.e. the blue channel leads
        int blue = CoverColorExtractor.normalize(0xFF0000FF);
        assertEquals(0xFF, blue >>> 24);
        assertTrue("hue must be preserved", (blue & 0xFF) > ((blue >> 16) & 0xFF));
        assertTrue("value must be clamped under the ceiling", (blue & 0xFF) < 0xFF);
        // android.graphics.Color is a compile stub in this harness, so HSV is
        // computed here rather than asked of the platform.
        float r = ((blue >> 16) & 0xFF) / 255f, g = ((blue >> 8) & 0xFF) / 255f,
                b2 = (blue & 0xFF) / 255f;
        float mx = Math.max(r, Math.max(g, b2)), mn = Math.min(r, Math.min(g, b2));
        float sat = mx <= 0f ? 0f : (mx - mn) / mx;
        // 0.94 * 255 rounds to 240, which reads back as 0.9412 — so the band
        // check needs one step of 8-bit quantisation of slack, not 1e-3.
        float quantum = 1f / 255f;
        assertTrue("saturation inside the band: " + sat,
                sat >= 0.50f - quantum && sat <= 0.78f + quantum);
        assertTrue("value inside the band: " + mx,
                mx >= 0.82f - quantum && mx <= 0.94f + quantum);

        // a washed-out pastel is below the saturation floor and must be pushed up
        int pastel = CoverColorExtractor.normalize(0xFFFFE0E0);
        int pr = (pastel >> 16) & 0xFF, pg = (pastel >> 8) & 0xFF, pb = pastel & 0xFF;
        assertTrue("saturation floor must widen the channel spread",
                (pr - pb) > (0xFF - 0xE0));
    }

    @Test public void accentManagerHasTheTwoExtraModes() throws Exception {
        String s = read(SRC + "AccentManager.java");
        assertTrue(s.contains("Dynamic (Album Art)"));
        assertTrue(s.contains("System (Material You)"));
        assertTrue("mode constant missing", s.contains("MODE_ALBUM_ART"));
        assertTrue("mode constant missing", s.contains("MODE_SYSTEM"));
        assertTrue("system accent only on 31+", s.contains("SDK_INT >= 31"));
        // resolved by name, never a compile-time R.color reference
        assertTrue("must be resolved by name at runtime",
                s.contains("getIdentifier("));
        assertTrue(s.contains("\"system_accent1_200\", \"color\", \"android\""));
    }

    @Test public void albumArtAccentFallsBackToCoralWithoutArtwork() throws Exception {
        String s = read(SRC + "MainActivity.java");
        assertTrue("artwork change must publish a colour",
                s.contains("AccentManager.publishAlbumArtAccent"));
        assertTrue("missing artwork must reset to coral",
                s.contains("CoverColorExtractor.FALLBACK"));
    }

    // ------------------------------------------------------------ item 3

    @Test public void navCapsuleMatchesTheSpec() throws Exception {
        String s = read(RES + "layout/activity_main.xml");
        int nav = s.indexOf("android:id=\"@+id/bottomNav\"");
        assertTrue("bottomNav missing", nav > 0);
        // Round R slimmed the capsule from 56dp to 48dp; the 16dp sides remain.
        String block = s.substring(nav, Math.min(s.length(), nav + 900));
        assertTrue(block.contains("48dp"));
        assertTrue(block.contains("16dp"));

        String bg = read(RES + "drawable/bg_nav_capsule.xml");
        assertTrue("999dp radius missing", bg.contains("999dp"));
        // SUPERSEDED by item 3 of the current round: the capsule is the one
        // frosted surface in the app — 80% graphite (#CC1C1C22) with a 1dp
        // #26FFFFFF specular rim. It used to be an opaque #18181C with an
        // #18FFFFFF hairline.
        assertTrue("frosted fill", bg.contains("@color/dock_frost")
                || bg.contains("#CC1C1C22"));
        assertTrue("specular rim", bg.contains("@color/dock_frost_rim")
                || bg.contains("#26FFFFFF"));
        assertFalse("no longer opaque", bg.contains("#18181C"));

        // four equal-weight slots inside the capsule itself
        int end = capsuleEnd(s, nav);
        assertTrue("capsule block not delimited", end > nav);
        String capsule = s.substring(nav, end);
        assertEquals("exactly four weighted slots in the bar", 4,
                count(capsule, "android:layout_weight=\"1\""));
        for (String id : new String[]{ "tabCover", "tabEq", "tabQueue", "tabSettings" }) {
            assertTrue(id + " slot missing", capsule.contains("@+id/" + id));
        }

        String main = read(SRC + "MainActivity.java");
        assertTrue(main.contains("selectTabState"));
    }

    // ------------------------------------------------------------ item 4

    /**
     * SUPERSEDED (Round Y/AL/AQ): exit and entrance use unified TRANSITION_MS (180L).
     */
    @Test public void artTransitionUsesTheSpecifiedTiming() throws Exception {
        String s = read(SRC + "ArtGestures.java");
        assertTrue("180ms transition missing", s.contains("TRANSITION_MS = 180L"));
        assertTrue("the whole card must move, not an inner child", s.contains("card"));
        assertTrue("entrance scale must start at 0.96", s.contains("0.96f"));
        assertTrue("background decode missing", s.contains("decodeNeighbour"));
        assertTrue("swap callback missing", s.contains("applyNeighbour"));
        assertTrue("hardware layer missing", s.contains("LAYER_TYPE_HARDWARE"));
        assertTrue("layer must be released", s.contains("LAYER_TYPE_NONE"));
        assertTrue("decoder must be shut down", s.contains("shutdown"));
    }

    /**
     * SUPERSEDED. Round Q specified a 180ms crossfade with a 16dp slide;
     * the single-activity refactor specifies a 140ms fade with no slide, and
     * only the INCOMING page animates (see SingleActivityTest).
     */
    @Test public void tabSwitchCrossfadesWithoutReordering() throws Exception {
        String s = read(SRC + "MainActivity.java");
        assertFalse("bringToFront reorders the dock out of place",
                s.replaceAll("(?s)/\\*.*?\\*/", "").contains("bringToFront()"));
        assertTrue("the 140ms fade is missing", s.contains("setDuration(140)"));
        assertTrue(s.contains("crossFade("));
    }

    /**
     * SUPERSEDED. The press was 0.93 for 120ms. A polish pass moved it to 0.95
     * at 80ms: at 0.93 the transport and the dock tabs jumped far enough to read
     * as a layout error, and 120ms is long enough to feel like a delay on a tap
     * whose action is already instant.
     */
    @Test public void pressScaleIsPointNineFive() throws Exception {
        String s = read(SRC + "AnimHelper.java");
        assertTrue("press scale must be 0.95", s.contains("0.95f"));
        assertFalse("the old 0.93 is gone", s.contains("0.93f"));
        assertTrue("duration must be 80ms", s.contains("PRESS_MS = 80L"));
        assertTrue("the listener must never consume the touch",
                s.contains("return false;"));
    }

    /**
     * SUPERSEDED. Browse and the profile used to be Activities with their own
     * window transitions. They are pushed pages now, so the fade happens inside
     * MainActivity and there is no overridePendingTransition to find.
     */
    @Test public void browseAndProfileFadeInAsPages() throws Exception {
        String main = read(SRC + "MainActivity.java");
        int i = main.indexOf("private void pushPage(Page p)");
        assertTrue(i > 0);
        String body = main.substring(i, main.indexOf("boolean popPage()", i));
        assertTrue("a pushed page must fade in", body.contains("alpha(1f)"));
        assertTrue("over 140ms", body.contains("setDuration(140)"));
        // and the helper keeps the window transitions for the screens that are
        // still activities
        String helper = read(SRC + "AnimHelper.java");
        assertTrue(helper.contains("android.R.anim.fade_in"));
    }

    // ------------------------------------------------------------ item 5

    /**
     * SUPERSEDED by Round U item 1. The browse screen used to carry its own
     * docked mini player, and this asserted its gravity and clearance. That card
     * was a duplicate of MainActivity's shared one — same view id, never bound
     * to the service — so it was deleted outright rather than re-anchored.
     * BrowsePage now has no mini player at all; MainActivity's miniDock sits
     * directly below pageSlot. See RoundUTest.noSecondMiniPlayerOnAnyPage.
     */
    @Test public void browseMiniPlayerIsBottomAnchored() throws Exception {
        String s = read(RES + "layout/activity_browse.xml");
        assertFalse("the duplicate dock is gone",
                s.contains("android:id=\"@+id/miniDock\""));
        assertFalse("and its include with it", s.contains("layout/mini_player"));
    }

    /**
     * SUPERSEDED by Round U item 1. The 88dp/96dp bottom padding existed to let
     * the last row scroll clear of the page's own docked card. With that card
     * gone, the page ends above MainActivity's miniDock and only needs a small
     * tail. Every list keeps clipToPadding off so the row runs to the edge.
     */
    /**
     * SUPERSEDED twice, most recently by the dynamic-tail round.
     *
     * The history is worth keeping because the reasoning flipped:
     *   · 96dp cleared the page's own docked card.
     *   · 132dp was meant to clear the shared mini capsule — on the assumption
     *     that the capsule floats over the list.
     *   · It does not. pageSlot, miniDock and bottomNav are weighted siblings in
     *     one column, so the page is measured to END above the capsule and the
     *     132dp became a band of empty canvas under the last card.
     *
     * The tail is now written at runtime by BrowsePage.applyDockClearance(),
     * seeded from @dimen/browse_tail. What this test protects is the two things
     * that must not come back: a hard-coded tail in XML, and clipToPadding on.
     */
    @Test public void browseListsClearTheMiniPlayer() throws Exception {
        String s = read(RES + "layout/activity_browse.xml");
        assertFalse("the 96dp that cleared the old card is gone", s.contains("\"96dp\""));
        assertFalse("and the 16dp tail is gone with it",
                s.contains("android:paddingBottom=\"16dp\""));
        assertFalse("the fixed 132dp tail is gone", s.contains("android:paddingBottom=\"132dp\""));
        assertEquals("both lists take the runtime tail", 2,
                count(s, "android:paddingBottom=\"@dimen/browse_tail\""));
        assertEquals("clipToPadding stays off on both", 2,
                count(s, "clipToPadding=\"false\""));
    }

    // ------------------------------------------------------------ item 6

    /**
     * SUPERSEDED by the single-activity refactor: the profile is no longer an
     * Activity and has no manifest entry. It is reachable as a Page pushed onto
     * MainActivity's overlay stack, which is what this asserts instead.
     */
    @Test public void profileIsReachable() throws Exception {
        String m = read("AndroidManifest.xml");
        assertFalse("the profile must not be an Activity any more",
                m.contains(".ProfileActivity"));
        String main = read(SRC + "MainActivity.java");
        assertTrue("the host must be able to push the profile",
                main.contains("void pushProfile()"));
        assertTrue(main.contains("new ProfilePage()"));
        String settings = read(SRC + "SettingsPage.java");
        assertTrue("the ABOUT card must open it",
                settings.contains("pushProfile()"));
    }

    @Test public void profileHasExactlyThreeLinkRows() throws Exception {
        String s = read(RES + "layout/activity_profile.xml");
        assertTrue(s.contains("@+id/rowWebsite"));
        assertTrue(s.contains("@+id/rowGithub"));
        assertFalse("Email row removed in v1.2", s.contains("@+id/rowEmail"));
        assertFalse("no share row allowed", s.contains("Share PulseT"));
        // visible rows say what they are, never the URL itself
        assertFalse(s.contains("thetanmaygupta.netlify.app"));
        assertFalse(s.contains("github.com"));
        assertFalse(s.contains("proton.me"));
        assertFalse(s.contains("thetanmaygupta\"><"));
    }

    /**
     * SUPERSEDED (placement only) by item 6 of the current round.
     *
     * The role line used to live in a boxed pill inside the hero card, under a
     * "< Profile" bar. It is now the screen header, and the pill, the bar and
     * the "Developer of PulseT Project" line are gone. The identity itself is
     * unchanged and still asserted.
     */
    /**
     * SUPERSEDED twice over, and worth saying how.
     *
     * Round Q put the role in a boxed pill under a "< Profile" bar. Round W moved
     * it out to be the page title and deleted both. The current round puts it
     * back in the hero card as a capsule and restores the back bar, so the
     * original arrangement is the right one again — with the pill restyled
     * (#1E1E24, 10sp, 0.12em tracking) and the avatar ring at 88dp.
     */
    @Test public void profileShowsTheSpecifiedIdentity() throws Exception {
        String x = read(RES + "layout/activity_profile.xml");
        assertTrue("the role capsule", x.contains("INDIA \\u2022 ANDROID ENTHUSIAST")
                || x.contains("INDIA • ANDROID ENTHUSIAST"));
        assertTrue("the name", x.contains("Tanmay Gupta"));
        assertTrue("the handle", x.contains("@thetanmaygupta"));
        assertTrue("the supporting line", x.contains("Kernel &amp; Android Apps"));
        assertTrue("a back bar", x.contains("@+id/profileBack"));
        assertTrue("a circular back button", x.contains("@drawable/bg_circle_1c"));
        assertTrue("and the hero capsule", x.contains("@drawable/bg_role_pill_soft"));
    }

    @Test public void profileAvatarIsAClippedOvalWithAnAccentRing() throws Exception {
        String s = read(SRC + "ProfilePage.java");
        assertTrue("outline provider missing", s.contains("ViewOutlineProvider"));
        assertTrue("oval outline missing", s.contains("setOval("));
        assertTrue("clip missing", s.contains("setClipToOutline(true)"));
        assertTrue("ring stroke missing", s.contains("setStroke("));
        assertTrue("avatar drawable missing",
                new File(RES + "drawable/developer_avatar.png").exists());
    }

    @Test public void profileLinksGoToTheRightPlaces() throws Exception {
        String s = read(SRC + "ProfilePage.java");
        assertTrue(s.contains("https://thetanmaygupta.netlify.app"));
        assertTrue(s.contains("https://github.com/thetanmaygupta"));
        assertFalse("Email link removed in v1.2", s.contains("thetanmaygupta@proton.me"));
        assertTrue("no browser must not crash", s.contains("ActivityNotFoundException"));
    }

    @Test public void settingsAboutCardOpensTheProfile() throws Exception {
        String s = read(SRC + "SettingsPage.java");
        assertTrue("the card pushes the profile page", s.contains("pushProfile()"));
        assertTrue(s.contains("made by thetanmaygupta"));
        assertTrue("the whole card is one target", s.contains("card.setOnClickListener"));
        assertTrue("press feedback missing", s.contains("attachPressScale(card)"));
        assertTrue("trailing chevron missing", s.contains("\\u203A")
                || s.contains("\u203A"));
    }

    // ------------------------------------------------------------ hygiene

    @Test public void noContextWorkInFieldInitializers() throws Exception {
        // the RoundM contract still holds for the new screen
        String s = read(SRC + "ProfilePage.java");
        int ctor = s.indexOf("public class ProfilePage");
        int oncreate = s.indexOf("void onCreate(Activity host)");
        assertTrue(oncreate > ctor);
        String fields = s.substring(ctor, oncreate);
        assertFalse("no Context work in fields", fields.contains("new Prefs(this"));
        assertFalse(fields.contains("AccentManager.getAccentColor(this)"));
    }

    @Test public void nothingBannedWasIntroduced() throws Exception {
        String[] sources = { "ProfilePage.java", "BrowsePage.java",
                "MainActivity.java", "AccentManager.java", "CoverColorExtractor.java",
                "ArtGestures.java", "AnimHelper.java" };
        for (String f : sources) {
            String s = read(SRC + f);
            assertFalse(f + " uses androidx", s.contains("androidx."));
            assertFalse(f + " uses java.util.function", s.contains("java.util.function"));
            assertFalse(f + " uses RecyclerView", s.contains("RecyclerView"));
        }
    }

    /** End index of the element that starts at {@code open}, counting nested tags. */
    private static int capsuleEnd(String s, int open) {
        int depth = 0, i = s.lastIndexOf('<', open);
        while (i >= 0 && i < s.length()) {
            int next = s.indexOf('<', i);
            if (next < 0) return s.length();
            if (s.startsWith("</", next)) {
                depth--;
                if (depth == 0) return next;
            } else if (s.startsWith("<!--", next)) {
                next = s.indexOf("-->", next);
                i = next < 0 ? s.length() : next + 3;
                continue;
            } else if (!s.startsWith("<?", next) && !s.endsWith("/>") && s.indexOf('>', next) > 0) {
                int close = s.indexOf('>', next);
                if (s.charAt(close - 1) != '/') depth++;
            }
            i = next + 1;
        }
        return s.length();
    }

    private static int count(String haystack, String needle) {
        int n = 0, i = 0;
        while ((i = haystack.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }
}
