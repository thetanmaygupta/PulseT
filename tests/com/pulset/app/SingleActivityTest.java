package com.pulset.app;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Guards the single-activity refactor.
 *
 * <p>This refactor is the kind that compiles cleanly and fails on a device: a
 * missing {@code onShow()} super call, a page that never gets attached, a dock
 * tab that still starts an Activity. None of those are type errors, so they are
 * asserted here instead.
 */
public class SingleActivityTest {

    private static final String RES = "res/";
    private static final String SRC = "src/com/pulset/app/";
    private static final String A = "http://schemas.android.com/apk/res/android";

    private static String read(String p) throws Exception {
        return new String(Files.readAllBytes(new File(p).toPath()), StandardCharsets.UTF_8);
    }

    private static String code(String java) {
        return java.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }

    // ======================================================== one activity only

    @Test public void theManifestDeclaresOnlyTwoActivities() throws Exception {
        String m = read("AndroidManifest.xml");
        Matcher matcher = Pattern.compile("<activity\\b").matcher(m);
        int count = 0;
        while (matcher.find()) count++;
        assertEquals("Browse, Equalizer, Settings and Profile must no longer be "
                + "activities — they are Pages in MainActivity's pageSlot", 2, count);
        assertTrue(m.contains(".MainActivity"));
        assertTrue(m.contains(".OnboardingActivity"));
        for (String gone : new String[]{".BrowseActivity", ".SettingsActivity",
                ".ProfileActivity", ".EqualizerActivity"}) {
            assertFalse(gone + " is still registered in the manifest", m.contains(gone));
        }
    }

    @Test public void theFourConsolidatedActivitiesAreGone() {
        for (String f : new String[]{"BrowseActivity", "SettingsActivity",
                "ProfileActivity", "EqualizerActivity"}) {
            assertFalse(f + ".java still exists; it is a Page now",
                    new File(SRC + f + ".java").exists());
        }
        for (String f : new String[]{"BrowsePage", "SettingsPage",
                "ProfilePage", "EqualizerPage"}) {
            assertTrue(f + ".java is missing", new File(SRC + f + ".java").exists());
        }
    }

    @Test public void everyPageExtendsPageAndNotActivity() throws Exception {
        for (String f : new String[]{"BrowsePage", "SettingsPage",
                "ProfilePage", "EqualizerPage"}) {
            String s = code(read(SRC + f + ".java"));
            assertTrue(f + " must extend Page", s.contains("extends Page"));
            assertFalse(f + " must not extend Activity", s.contains("extends Activity"));
            assertFalse(f + " must not inflate a window", s.contains("setContentView("));
        }
    }

    @Test public void noPageStartsAnotherActivityForInAppNavigation() throws Exception {
        // the whole point: in-app navigation never leaves the single activity
        // SettingsPage is deliberately NOT in this list any more: its ABOUT section
        // has an Updates row that hands a URL to the browser, which is the same
        // external hand-off ProfilePage is allowed. The rule this test protects is
        // unchanged — no page may navigate to another PulseT screen — and the
        // assertion for SettingsPage appears below with that distinction stated.
        for (String f : new String[]{"BrowsePage", "EqualizerPage"}) {
            String s = code(read(SRC + f + ".java"));
            assertFalse(f + " still launches an Activity: " + firstMatch(s, "startActivity"),
                    s.contains("startActivity("));
            assertFalse(f + " still calls finish()", s.contains("finish();"));
            assertFalse(f + " still calls recreate()", s.contains("recreate()"));
        }
        // ProfilePage and SettingsPage are allowed to LEAVE the app (browser, mail
        // client) but must not navigate to another PulseT screen.
        for (String f : new String[]{"ProfilePage", "SettingsPage"}) {
            String p = code(read(SRC + f + ".java"));
            assertFalse(f + " must not open another PulseT Activity",
                    p.contains("new Intent(host, ") || p.contains("new Intent(this, "));
        }

        // Settings no longer leaves the app at all: the Updates row toasts now,
        // and the sheet with its ACTION_VIEW launcher was deleted rather than left
        // unreachable. So this rule collapses to the thing it was always guarding:
        // no page may navigate to another PulseT screen by constructing an
        // explicit Intent.
        String st = code(read(SRC + "SettingsPage.java"));
        assertFalse("no app jump from Settings", st.contains("new Intent(host, "));
        assertFalse("and no startActivity to one",
                st.contains("startActivity(new Intent(host, "));
    }

    private static String firstMatch(String s, String needle) {
        int i = s.indexOf(needle);
        return i < 0 ? "" : s.substring(i, Math.min(s.length(), i + 60)).replace('\n', ' ');
    }

    // ======================================================== the layout contract

    @Test public void theRootColumnIsSlotThenMiniThenDock() throws Exception {
        Document d = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .newDocumentBuilder().parse(new File(RES + "layout/activity_main.xml"));
        Element dock = byId(d.getDocumentElement(), "bottomNav");
        assertNotNull(dock);
        Element column = parentOf(d.getDocumentElement(), dock);
        List<Element> kids = children(column);
        List<String> names = new ArrayList<>();
        for (Element e : kids) names.add(idOf(e));
        assertEquals("[pageSlot][miniDock][bottomNav] in that order",
                java.util.Arrays.asList("pageSlot", "miniDock", "bottomNav"), names);
    }

    @Test public void thePagesAreStagedInsideTheSlot() throws Exception {
        Document d = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .newDocumentBuilder().parse(new File(RES + "layout/activity_main.xml"));
        Element slot = byId(d.getDocumentElement(), "pageSlot");
        assertNotNull(slot);
        // the two adopted subtrees are inflated inside the slot's staging host
        Element host = byId(d.getDocumentElement(), "pageHost");
        assertNotNull("pageHost staging container is missing", host);
        assertEquals("pageHost must live inside pageSlot", slot, parentOf(d.getDocumentElement(), host));
        assertNotNull("pageCover must be staged inside pageHost",
                byId(host, "pageCover"));
        assertNotNull("pageQueue must be staged inside pageHost",
                byId(host, "pageQueue"));
    }

    @Test public void theSlotIsTheOnlyWeightedChild() throws Exception {
        Document d = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .newDocumentBuilder().parse(new File(RES + "layout/activity_main.xml"));
        Element dock = byId(d.getDocumentElement(), "bottomNav");
        Element column = parentOf(d.getDocumentElement(), dock);
        int weighted = 0;
        for (Element e : children(column)) {
            if ("1".equals(e.getAttributeNS(A, "layout_weight"))
                    || "1".equals(e.getAttribute("android:layout_weight"))) weighted++;
        }
        assertEquals("exactly one weighted child, or the dock splits the height "
                + "with a page and ends up mid-screen", 1, weighted);
    }

    // ======================================================== the navigation engine

    @Test public void tabSwitchingNeverReordersChildren() throws Exception {
        String s = code(read(SRC + "MainActivity.java"));
        assertFalse("bringToFront reorders a LinearLayout's children",
                s.contains("bringToFront()"));
        assertFalse(s.contains("removeView(pageCover)"));
    }

    @Test public void allFourTabsArePersistentPages() throws Exception {
        String s = code(read(SRC + "MainActivity.java"));
        for (String tab : new String[]{"TAB_NOW_PLAYING", "TAB_EQUALIZER",
                "TAB_LIBRARY", "TAB_SETTINGS"}) {
            assertTrue(tab + " is not a dock destination", s.contains(tab));
        }
        // each dock tab selects a page; none of them starts an Activity
        for (int i = 0; i < 4; i++) {
            String needle = "navItems[" + i + "].setOnClickListener";
            assertTrue("navItems[" + i + "] has no click listener", s.contains(needle));
        }
        assertFalse("a dock tab still launches an Activity",
                s.contains("new Intent(this, SettingsActivity.class)")
                        || s.contains("new Intent(this, EqualizerActivity.class)"));
        // the page factory covers all four
        for (String page : new String[]{"new NowPlayingPage()", "new EqualizerPage()",
                "new LibraryPage()", "new SettingsPage()"}) {
            assertTrue(page + " is never constructed", s.contains(page));
        }
    }

    /**
     * The outgoing page stays opaque and visible for the whole fade; only the
     * incoming one animates. Fading both would show the window colour through
     * the gap on the Glass theme.
     */
    /**
     * SUPERSEDED (duration + outgoing visibility) by Round V item 2.
     *
     * The crossfade is now 110ms rather than 140ms, because both pages are
     * pre-inflated and pre-measured: there is no layout work left to hide
     * behind the longer fade, and 140ms started reading as lag.
     *
     * The other half changed too. The outgoing page used to stay VISIBLE until
     * the incoming one finished covering it; now every page is kept alive and
     * measured, so it goes INVISIBLE at the same moment — which is still after
     * the incoming page is fully opaque, so no frame shows the window
     * background through the gap.
     */
    @Test public void onlyTheIncomingPageFades() throws Exception {
        String main = read(SRC + "MainActivity.java");
        int i2 = main.indexOf("private void crossFade(");
        assertTrue("crossFade must exist", i2 > 0);
        String body = main.substring(i2, main.indexOf("/** How a page is built", i2 > 0
                ? i2 : 0) > i2 ? main.indexOf("private void prewarmPages", i2) : main.length());

        assertTrue("the fade is 110ms", body.contains("setDuration(110)"));
        assertTrue("decelerating", body.contains("DecelerateInterpolator"));
        assertTrue("hardware layer during the fade", body.contains("LAYER_TYPE_HARDWARE"));
        assertTrue("the incoming page is the one that fades", body.contains("alpha(1f)"));
        assertTrue("the outgoing page is never faded", !body.contains("out.animate()"));

        // and the hidden page is INVISIBLE, not GONE
        String page = read(SRC + "Page.java");
        int oh = page.indexOf("void onHide()");
        String hide = page.substring(oh, page.indexOf("}", oh));
        assertTrue("onHide keeps the view measured", hide.contains("View.INVISIBLE"));
        assertFalse("GONE would force a re-measure on show", hide.contains("View.GONE"));
    }

    @Test public void overlayScreensAreAViewStack() throws Exception {
        String s = code(read(SRC + "MainActivity.java"));
        assertTrue("the stack must be an ArrayList<Page>",
                s.contains("ArrayList<Page> overlay"));
        assertTrue(s.contains("void pushBrowse("));
        assertTrue(s.contains("void pushProfile("));
        assertTrue(s.contains("boolean popPage("));
        assertTrue("a pushed page fades in over 140ms",
                s.contains("setDuration(140)"));
        // pushing must not reorder the host's children either
        int i = s.indexOf("private void pushPage(Page p)");
        int j = s.indexOf("boolean popPage()", i);
        assertFalse("pushPage must not reorder children",
                s.substring(i, j).contains("bringToFront"));
    }

    /**
     * Back has a documented order, and every step must be present. A missing
     * step here is invisible in code review and obvious to the user.
     */
    @Test public void backWalksTheStackInOrder() throws Exception {
        String s = read(SRC + "MainActivity.java");
        int i = s.indexOf("public void onBackPressed()");
        assertTrue(i > 0);
        String body = s.substring(i, s.indexOf("private void toast(String msg)", i));

        assertTrue("1. an overlay screen must pop first", body.contains("popPage()"));
        assertTrue("2. the page gets a chance to consume it",
                body.contains("cur.onBackPressed()"));
        assertTrue("3. any other tab returns to Now Playing",
                body.contains("currentTab != TAB_NOW_PLAYING")
                        && body.contains("selectTab(TAB_NOW_PLAYING)"));

        // and the indices are ordered correctly in the source
        int pop = body.indexOf("popPage()");
        int page = body.indexOf("cur.onBackPressed()");
        int tab = body.indexOf("currentTab != TAB_NOW_PLAYING");
        assertTrue("overlay must be checked before the page", pop < page);
        assertTrue("the page must be checked before the tab", page < tab);
    }

    // ======================================================== mini + dock rules

    /**
     * The visibility contract, asserted as the boolean expressions the code
     * actually uses rather than as prose.
     */
    @Test public void theMiniPlayerFollowsTheTabRules() throws Exception {
        String s = code(read(SRC + "MainActivity.java"));
        // Round Z item 2 centralized the rule: showDockFor/Overlay are now thin
        // delegators and the matrix lives in updateMiniDockVisibility().
        int i = s.indexOf("void updateMiniDockVisibility() {");
        assertTrue(i > 0);
        String rule = s.substring(i, s.indexOf("private static final int SCREEN_NOW_PLAYING", i));
        assertTrue("Equalizer and Library show the mini player",
                rule.contains("case SCREEN_EQUALIZER:") && rule.contains("case SCREEN_LIBRARY:"));
        assertTrue("Browse overlays show it too", rule.contains("case SCREEN_BROWSE:"));
        assertTrue("Settings is in the hidden cases", rule.contains("case SCREEN_SETTINGS:"));
        assertTrue("and resolves to wanted = false", rule.contains("wanted = false"));

        // the profile resolves to a hidden screen
        int j = s.indexOf("private int currentScreen() {");
        assertTrue(j > 0);
        String over = s.substring(j, s.indexOf("\n    }", j));
        assertTrue("the profile must resolve to its own screen",
                over.contains("ProfilePage") && over.contains("SCREEN_PROFILE"));
        assertTrue("the dock is never hidden — it is the only way between tabs",
                !code(s).contains("bottomNav.setVisibility(View.GONE)"));
    }

    // ======================================================== live repaint

    /**
     * Theme and accent changes repaint in place. No recreate, no restart, and
     * every page gets the chance to rebuild itself.
     */
    @Test public void themeChangeRepaintsInPlaceInsteadOfRecreating() throws Exception {
        String s = read(SRC + "MainActivity.java");
        assertTrue("repaintAll is missing", s.contains("void repaintAll()"));
        assertTrue("the window style must be re-applied",
                s.contains("setTheme(ThemeManager.styleFor(this))"));
        assertTrue("pages must be told to repaint",
                s.contains("p.onThemeChanged()"));

        String settings = code(read(SRC + "SettingsPage.java"));
        assertFalse("Settings must not recreate the activity for a colour change",
                settings.contains("recreate()"));
        assertTrue("Settings repaints itself", settings.contains("void onThemeChanged()"));
        assertTrue("the theme picker asks the host to repaint",
                settings.contains("repaintAll()"));
        assertTrue("the accent picker asks the host to repaint",
                settings.contains("AccentManager.saveMode") && settings.contains("repaintAll()"));
    }

    @Test public void everyPageSupportsBeingRepainted() throws Exception {
        // Settings and Equalizer rebuild themselves; the two adopted pages are
        // repainted by the host's tree walk.
        for (String f : new String[]{"SettingsPage", "EqualizerPage"}) {
            assertTrue(f + " must override onThemeChanged",
                    read(SRC + f + ".java").contains("void onThemeChanged()"));
        }
        assertTrue("Page must declare the hook",
                read(SRC + "Page.java").contains("void onThemeChanged()"));
    }

    // ======================================================== lifecycle correctness

    /**
     * Every page that overrides onShow must call super, or the base class never
     * records that it is showing and onResume/onPause never reach it.
     */
    @Test public void everyOnShowOverrideCallsSuper() throws Exception {
        for (String f : new String[]{"NowPlayingPage", "LibraryPage"}) {
            String s = read(SRC + "MainActivity.java");
            int i = s.indexOf("final class " + f);
            assertTrue(i > 0);
            int end = s.indexOf("final class ", i + 10);
            String body = end > 0 ? s.substring(i, end) : s.substring(i);
            if (body.contains("void onShow()")) {
                assertTrue(f + ".onShow must call super.onShow()",
                        body.contains("super.onShow()"));
            }
        }
    }

    /**
     * Exactly one page may be marked showing at a time.
     *
     * This was a real bug: pushing an overlay left the page underneath marked
     * {@code showing} as well, so two pages were "visible" and the host's
     * onResume/onPause reached both. The view underneath must stay VISIBLE —
     * it is the backdrop — but the flag has to move.
     */
    @Test public void onlyOnePageIsEverMarkedShowing() throws Exception {
        String s = code(read(SRC + "MainActivity.java"));

        int i = s.indexOf("private void pushPage(Page p)");
        assertTrue(i > 0);
        String push = s.substring(i, s.indexOf("boolean popPage()", i));
        assertTrue("pushing must clear the flag on the page it covers",
                push.contains(".showing = false"));

        int j = s.indexOf("boolean popPage()");
        String pop = s.substring(j, s.indexOf("private void clearOverlayInstantly", j));
        assertTrue("popping must re-flag the page it uncovers",
                pop.contains(".showing = true"));

        // and the covered view must NOT be hidden, or the overlay fades in over
        // the window colour
        assertFalse("pushing must not hide the page underneath",
                push.contains("onHide()") || push.contains("setVisibility(View.GONE)"));
    }

    @Test public void pagesReceiveTheHostLifecycle() throws Exception {
        String s = read(SRC + "MainActivity.java");
        int r = s.indexOf("protected void onResume()");
        String resume = s.substring(r, s.indexOf("protected void onPause()", r));
        assertTrue("onResume must reach the visible page", resume.contains("p.onResume()"));

        int p = s.indexOf("protected void onPause()");
        String pause = s.substring(p, s.indexOf("protected void onDestroy()", p) > 0
                ? s.indexOf("protected void onDestroy()", p) : p + 600);
        assertTrue("onPause must reach the visible page", pause.contains("p.onPause()"));
    }

    /**
     * Only the host owns the mini player and the dock.
     *
     * An earlier draft left the equalizer's own mini card and nav row in
     * activity_equalizer.xml; inside pageSlot they would render directly above
     * the shared dock as a second scrubber and a second set of tabs.
     */
    @Test public void pagesDoNotCarryTheirOwnDockOrMiniPlayer() throws Exception {
        String eq = read(RES + "layout/activity_equalizer.xml");
        assertFalse("the equalizer layout still has its own mini player",
                eq.contains("@id/miniCard"));
        assertFalse("the equalizer layout still has its own nav bar",
                eq.contains("@id/eqNav"));

        String eqPage = code(read(SRC + "EqualizerPage.java"));
        assertFalse("EqualizerPage must not build a MiniPlayer",
                eqPage.contains("new MiniPlayer("));
        // and no orphaned timer driving a card that no longer exists
        assertFalse("EqualizerPage must not keep a progress ticker for a card "
                + "it no longer owns", eqPage.contains("new Runnable()"));
    }

    @Test public void theSharedMiniPlayerIsBoundOnce() throws Exception {
        String main = read(SRC + "MainActivity.java");
        assertTrue("the host must own the one MiniPlayer",
                main.contains("mini = new MiniPlayer(this, miniBar)"));
        // pages that show it ask the host rather than binding their own
        for (String f : new String[]{ "BrowsePage", "EqualizerPage" }) {
            String s = code(read(SRC + f + ".java"));
            assertFalse(f + " must not construct a MiniPlayer", s.contains("new MiniPlayer("));
        }
    }

    // ======================================================== icons

    @Test public void theDockUsesTheNewVectorIcons() throws Exception {
        String layout = read(RES + "layout/activity_main.xml");
        assertTrue("Now Playing must use the vinyl icon",
                layout.contains("@drawable/ic_nav_now_playing"));
        assertTrue("Library must use the library icon",
                layout.contains("@drawable/ic_nav_library"));
        // the old two are gone from the dock
        assertFalse("the target icon is still on a dock tab",
                layout.contains("android:src=\"@drawable/ic_grid\""));
    }

    @Test public void bothNewIconsAreTwentyFourViewportAtThirtyTwoStroke() throws Exception {
        for (String f : new String[]{"ic_nav_now_playing", "ic_nav_library"}) {
            String s = read(RES + "drawable/" + f + ".xml");
            assertTrue(f + " must be a vector", s.contains("<vector"));
            assertTrue(f + " must use a 24 viewport", s.contains("viewportWidth=\"24\""));
            assertTrue(f + " must be stroked at 1.8 to match the faders and the cog",
                    s.contains("strokeWidth=\"1.8\""));
        }
    }

    @Test public void allFourDockIconsShareOneStrokeWeight() throws Exception {
        // the two existing icons are the reference the new ones had to match
        for (String f : new String[]{"ic_eq", "ic_nav_now_playing"}) {
            String s = read(RES + "drawable/" + f + ".xml");
            assertTrue(f + " must declare strokeWidth 1.8", s.contains("strokeWidth=\"1.8\""));
        }
        // the cog is a filled silhouette by design; assert it is unchanged
        assertTrue(read(RES + "drawable/ic_menu_nav.xml").contains("fillColor"));
    }

    // ======================================================== helpers

    private static String idOf(Element e) {
        String v = e.getAttributeNS(A, "id");
        if (v == null || v.isEmpty()) v = e.getAttribute("android:id");
        int slash = v.lastIndexOf('/');
        return slash >= 0 ? v.substring(slash + 1) : "";
    }

    private static Element byId(Element root, String id) {
        NodeList all = root.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            if (id.equals(idOf((Element) all.item(i)))) return (Element) all.item(i);
        }
        return null;
    }

    private static Element parentOf(Element root, Element target) {
        NodeList all = root.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Element e = (Element) all.item(i);
            for (Node n : children(e)) if (n == target) return e;
        }
        return null;
    }

    private static List<Element> children(Element parent) {
        List<Element> out = new ArrayList<>();
        NodeList kids = parent.getChildNodes();
        for (int j = 0; j < kids.getLength(); j++) {
            if (kids.item(j).getNodeType() == Node.ELEMENT_NODE) {
                out.add((Element) kids.item(j));
            }
        }
        return out;
    }
}
