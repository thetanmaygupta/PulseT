package com.pulset.app;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Guards the Round R regression the user reported: the dock and the mini player
 * jumping to the top of the screen after a tab switch.
 *
 * <h3>What actually happened</h3>
 * The root of {@code activity_main.xml} is a vertical {@link android.widget.LinearLayout}
 * holding, in order:
 *
 * <pre>
 *   [0] pageCover       weight=1
 *   [1] pageQueue       weight=1
 *   [2] miniDock        wrap_content
 *   [3] bottomNav       48dp
 * </pre>
 *
 * {@code swapPage()} called {@code incoming.bringToFront()} to put the newly
 * visible page above the outgoing one. In a {@code FrameLayout} that is exactly
 * what you want. In a {@code LinearLayout} {@code bringToFront()} is a
 * <em>child reorder</em>, not a z-order change: the page moved to index 3 and
 * the dock and mini player were pushed to indices 0 and 1, so the weighted page
 * was laid out <em>below</em> them. The dock pinned itself to the top and the
 * page content started underneath it — and because the reorder is never undone,
 * it stayed that way after switching back to Now Playing.
 *
 * <h3>The fix this test protects</h3>
 * Nothing reorders children. The two pages share one {@code FrameLayout} slot
 * and are crossfaded inside it, so z-order is a visibility problem, not a
 * layout one, and the dock and mini player keep their fixed place as the last
 * two children of a vertical column whose height is {@code match_parent}.
 *
 * <p>These tests read the XML and the source rather than running the layout
 * engine, so they run on a plain JVM with no emulator.
 */
public class DockAnchorTest {

    private static final String RES = "res/";
    private static final String SRC = "src/com/pulset/app/";

    private static final String A =
            "http://schemas.android.com/apk/res/android";

    private static String read(String p) throws Exception {
        return new String(Files.readAllBytes(new File(p).toPath()),
                StandardCharsets.UTF_8);
    }

    /** Attribute lookup that tolerates the android: namespace binding. */
    private static String attr(Element e, String name) {
        String v = e.getAttributeNS(A, name);
        if (v == null || v.isEmpty()) v = e.getAttribute("android:" + name);
        return v == null ? "" : v;
    }

    private static Element byId(Element root, String id) {
        NodeList all = root.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Element e = (Element) all.item(i);
            String v = attr(e, "id");
            if (v.endsWith("/" + id) || v.equals("@id/" + id) || v.equals("@+id/" + id)) {
                return e;
            }
        }
        return null;
    }

    private static Element parentOf(Element root, Element target) {
        NodeList all = root.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Element e = (Element) all.item(i);
            NodeList kids = e.getChildNodes();
            for (int j = 0; j < kids.getLength(); j++) {
                if (kids.item(j) == target) return e;
            }
        }
        return null;
    }

    /** Direct child elements of a parent, in document order. */
    private static List<Element> children(Element parent) {
        List<Element> out = new ArrayList<>();
        NodeList kids = parent.getChildNodes();
        for (int j = 0; j < kids.getLength(); j++) {
            Node n = kids.item(j);
            if (n.getNodeType() == Node.ELEMENT_NODE) out.add((Element) n);
        }
        return out;
    }

    private static Document mainLayout() throws Exception {
        return javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .newDocumentBuilder().parse(new File(RES + "layout/activity_main.xml"));
    }

    // ==================================================== the actual regression

    /**
     * The dock and the mini player must be the last two children of a
     * {@code match_parent}-tall vertical column, with nothing after them. That
     * is what makes their bottom position structural: a vertical LinearLayout
     * fills its height, the weighted page takes the slack, and the fixed-height
     * bars land on the bottom edge because they are the last thing laid out.
     */
    @Test public void dockIsTheLastChildAndCannotBePushedByAPage() throws Exception {
        Document doc = mainLayout();
        Element dock = byId(doc.getDocumentElement(), "bottomNav");
        assertNotNull("bottomNav is missing from activity_main.xml", dock);

        Element column = parentOf(doc.getDocumentElement(), dock);
        assertNotNull("bottomNav has no parent element", column);
        assertEquals("the dock's parent must be a vertical LinearLayout",
                "LinearLayout", column.getTagName());

        List<Element> kids = children(column);
        int dockIndex = kids.indexOf(dock);
        assertEquals("the dock must be the LAST child of the column; anything after "
                        + "it renders below the dock and shoves it up the screen",
                kids.size() - 1, dockIndex);

        // and the mini player immediately before it
        Element mini = byId(doc.getDocumentElement(), "miniDock");
        assertNotNull("miniDock is missing", mini);
        assertEquals("the mini player must sit immediately above the dock",
                kids.indexOf(mini), dockIndex - 1);
    }

    /**
     * SUPERSEDED (padding only) by this round's item 2.
     *
     * The shell column used to carry 12dp of horizontal padding. That padding
     * plus the dock's own 16dp margin put the capsule 28dp from the edge while
     * the album art sat at 16dp — the two edges the brief asks to align. The
     * column no longer pads horizontally; every child that needs breathing room
     * carries it itself, in 16dp.
     *
     * What this still protects: the column is match_parent tall, and the dock
     * and mini player are its last children, so they reach the bottom.
     */
    @Test public void theBarColumnFillsTheHeightSoItsChildrenReachTheBottom() throws Exception {
        String x = read(RES + "layout/activity_main.xml");
        assertTrue("the shell column is full height", x.contains("android:layout_height=\"match_parent\""));
        // SUPERSEDED (Round AQ): shell column uses 0dp paddingTop so no 1px hairline appears
        int shell = x.indexOf("android:paddingTop=\"0dp\"");
        assertTrue("shell column found", shell > 0);
        assertFalse("and no longer double-pads horizontally",
                x.substring(shell - 400, shell).contains("android:paddingLeft=\"12dp\""));
        // the dock still owns the bottom of the column, after the pages
        int pages = x.indexOf("@+id/pageSlot");
        int dash = x.indexOf("@+id/bottomNav");
        assertTrue(pages > 0 && dash > pages);
    }

    @Test public void theTwoPagesShareOneFrameSlot() throws Exception {
        Document doc = mainLayout();
        Element docRoot = doc.getDocumentElement();
        Element cover = byId(docRoot, "pageCover");
        Element queue = byId(docRoot, "pageQueue");
        assertNotNull(cover);
        assertNotNull(queue);

        Element coverParent = parentOf(docRoot, cover);
        Element queueParent = parentOf(docRoot, queue);
        assertEquals("the two pages must be siblings inside one container",
                coverParent, queueParent);
        assertEquals("the page container must be a FrameLayout so the pages can "
                        + "overlap and crossfade in place",
                "FrameLayout", coverParent.getTagName());
        assertEquals("the two pages must be the only page children of that slot",
                2, children(coverParent).size());
    }

    /**
     * {@code bringToFront()} on a LinearLayout is a child reorder. There is no
     * safe use of it in this layout, so it must not appear in MainActivity at
     * all — a future crossfade must not "fix" z-order by reordering again.
     */
    @Test public void nothingReordersTheChildrenAtRuntime() throws Exception {
        // comments are stripped: this guards the code, and the fix is explained
        // in a comment that necessarily names the call it removed
        String s = read(SRC + "MainActivity.java")
                .replaceAll("(?s)/\\*.*?\\*/", "")
                .replaceAll("(?m)//.*$", "");
        assertFalse("bringToFront() reorders children in a LinearLayout and is what "
                        + "shoved the dock to the top. Crossfade with visibility and "
                        + "alpha instead; FrameLayout draws them in a stable order.",
                s.contains("bringToFront()"));
        // no addView/removeView on the page container either
        assertFalse("the page container must not be mutated at runtime",
                s.contains("removeView(pageCover)")
                        || s.contains("removeView(pageQueue)"));
    }

    /**
     * The inset handler must keep touching only the bottom MARGIN. Round R
     * already learned this; the report shows the rule needs to stay pinned.
     */
    @Test public void tabSwitchingNeverTouchesDockLayoutParamsGravity() throws Exception {
        String s = read(SRC + "MainActivity.java");
        // isolate the tab-switch path. The method was called swapPage when the
        // pages were two children of a LinearLayout; it is crossFade now that
        // they share one FrameLayout slot, and the rule is unchanged.
        int from = s.indexOf("private void crossFade(");
        assertTrue("the tab transition method is missing", from > 0);
        int to = s.indexOf("private Page page(int which)", from);
        String body = s.substring(from, to);

        assertFalse("the transition must not touch the dock's LayoutParams at all",
                body.contains("LayoutParams"));
        assertFalse("the transition must not call setGravity", body.contains("setGravity"));
        assertFalse("the transition must not move the dock", body.contains("bottomNav"));
        assertFalse("the transition must not move the mini player", body.contains("miniDock"));
    }

    /**
     * The only LayoutParams mutation of the dock in the whole activity is the
     * bottom margin the inset handler applies, and it must not also set a
     * height or a gravity — those are the two changes that previously caused
     * the "jumped to y=0" symptom.
     */
    @Test public void theOnlyDockMutationIsTheInsetMargin() throws Exception {
        String s = read(SRC + "MainActivity.java");
        int idx = s.indexOf("bottomMargin = navInset + dp(8)");
        assertTrue("the dock's inset lift is missing", idx > 0);
        // the three lines around it
        String near = s.substring(Math.max(0, idx - 400), Math.min(s.length(), idx + 400));
        assertFalse("the inset handler must not set the dock's height",
                near.contains("mlp.height"));
        assertFalse("the inset handler must not set the dock's gravity",
                near.contains("mlp.gravity"));
        assertTrue("the inset is a margin, not padding",
                near.contains("MarginLayoutParams"));
    }

    /**
     * The arithmetic of the bug, kept as a model rather than as prose.
     *
     * A vertical LinearLayout divides its slack among weighted children. With
     * the pages as direct children there were TWO weighted children in the
     * column, so they split the height and everything after them — the mini
     * player and the dock — was laid out at the midpoint. With the pages inside
     * one weighted FrameLayout slot there is exactly one weighted child, so the
     * fixed bars land on the bottom edge.
     */
    @Test public void weightingModelPutsTheDockAtTheBottomOnlyWithOneWeightedChild() {
        // the whole distinction: one weighted child vs two
        assertEquals(1, weightedChildren(new int[]{ 1, 0, 0 }));    // new: [pages][mini][dock]
        assertEquals(2, weightedChildren(new int[]{ 1, 0, 0, 1 })); // old: [page][mini][dock][page]
        // the numbers from the simulated 2400px pass
        assertEquals("one weighted child -> dock at the bottom", 2352,
                dockTop(new String[]{"pages", "mini", "dock"}, new int[]{0, 68, 48},
                        new int[]{1, 0, 0}, 2400));
        assertEquals("two weighted children -> dock at the midpoint", 1210,
                dockTop(new String[]{"page", "mini", "dock", "page"}, new int[]{0, 68, 48, 0},
                        new int[]{1, 0, 0, 1}, 2400));
    }

    private static int weightedChildren(int[] weights) {
        int n = 0;
        for (int w : weights) if (w > 0) n++;
        return n;
    }

    /** The y of the dock's top edge in a simulated vertical LinearLayout pass. */
    private static int dockTop(String[] names, int[] heights, int[] weights, int total) {
        int fixed = 0, wsum = 0;
        for (int i = 0; i < heights.length; i++) { fixed += heights[i]; wsum += weights[i]; }
        int slack = Math.max(0, total - fixed);
        int y = 0;
        for (int i = 0; i < heights.length; i++) {
            if (names[i].equals("dock")) return y;
            y += weights[i] > 0 ? (int) ((long) slack * weights[i] / wsum) : heights[i];
        }
        return -1;
    }

    // ==================================================== glass opacity

    /**
     * Glass at ~20%: the fills are a light wash so the blurred cover reads
     * through, and the rim is a stronger, crisper hairline than the dark theme's
     * 0x18FFFFFF. The reported problem was that the cards were opaque enough to
     * hide the artwork entirely.
     */
    @Test public void glassSurfaceIsRoughlyTwentyPercent() throws Exception {
        java.util.Map<String, String> c = colors();
        assertNear("card_glass", c.get("card_glass"), 0x33, "#33181A20");
        assertNear("card2_glass", c.get("card2_glass"), 0x33, "#33181A20");
        assertNear("dock_glass", c.get("dock_glass"), 0x33, "#33181A20");
        assertNear("sheet_glass", c.get("sheet_glass"), 0x33, "#33181A20");
        // the rim is the medium the user specified
        assertEquals("#38FFFFFF", c.get("stroke_glass"));
    }

    /** Alpha of an #AARRGGBB literal, with a tolerance and a readable message. */
    private static void assertNear(String name, String value, int expected, String want) {
        assertNotNull(name + " is not defined", value);
        assertTrue(name + " must be #AARRGGBB, was " + value,
                value.matches("#[0-9A-Fa-f]{8}"));
        int alpha = Integer.parseInt(value.substring(1, 3), 16);
        assertTrue(name + " = " + value + " has alpha 0x" + Integer.toHexString(alpha)
                        + " (" + Math.round(alpha * 100.0 / 255) + "%), want ~20% ("
                        + want + "). An opaque card hides the artwork the theme exists to show.",
                Math.abs(alpha - expected) <= 6);
    }

    private static java.util.Map<String, String> colors() throws Exception {
        org.w3c.dom.Document d = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .newDocumentBuilder().parse(new File(RES + "values/colors.xml"));
        NodeList list = d.getElementsByTagName("color");
        java.util.Map<String, String> out = new java.util.HashMap<>();
        for (int i = 0; i < list.getLength(); i++) {
            Element e = (Element) list.item(i);
            out.put(e.getAttribute("name"), e.getTextContent().trim());
        }
        return out;
    }

    /**
     * Every theme-aware surface builder must leave Glass drawables translucent.
     * The builders are the thing the screens actually use, so checking only the
     * colours would miss a builder that hardcodes an opaque fill.
     */
    @Test public void glassBuildersUseTheTranslucentFillNotTheOpaqueOne() throws Exception {
        String s = read(SRC + "ThemeManager.java");
        // dock and panel must route through dock()/card(), which resolve the
        // glass override, rather than a literal dark value
        assertFalse("dockBg must not hardcode a dark fill",
                s.contains("rounded(ctx, 999f, 0xFF18181C"));
        assertFalse("panel must not hardcode a dark fill",
                s.contains("rounded(ctx, radiusDp, 0xFF18181C"));
        assertTrue("the mini bands must take their fill from card()",
                s.contains("miniTop") && s.contains("miniBottom"));
    }

    // ==================================================== title clipping

    /**
     * A marquee that has scrolled to the end holds a positive scrollX; if the
     * text then changes and the marquee restarts from where it was, the start of
     * the new string is already off the left edge. That is the
     * {@code "Kher, A. R. Rahman…"} report: the artist string changed and the
     * view resumed from a non-zero scroll offset.
     *
     * <p>The fix is a reset to offset 0 whenever the text is set, which forces
     * the marquee to begin at the first character.
     */
    @Test public void marqueeRestartsFromTheFirstCharacter() throws Exception {
        String s = read(SRC + "MainActivity.java");
        assertTrue("nothing resets the marquee, so a long artist string resumes "
                        + "mid-scroll and its start is cut off",
                s.contains("resetMarquee("));
        assertTrue("the reset must clear the scroll offset",
                s.contains("scrollTo(0, 0)"));
        // and it must be applied to both lines that can overflow
        int title = s.indexOf("txtTitle.setText(t.title)");
        int artist = s.indexOf("txtArtist.setText(");
        assertTrue(title > 0 && artist > 0);
        assertTrue("the title must reset its marquee after the text changes",
                s.indexOf("resetMarquee(txtTitle)") > 0);
        assertTrue("the artist must reset its marquee after the text changes",
                s.indexOf("resetMarquee(txtArtist)") > 0);

        // the docked mini player has the same marquee and the same bug
        String mini = read(SRC + "MiniPlayer.java");
        assertTrue("the mini player's title marquee must reset too",
                mini.contains("resetTitleMarquee()"));
        assertTrue("and it must call it after setting new text",
                mini.indexOf("resetTitleMarquee();", mini.indexOf("title.setText(t.title)")) > 0);
    }

    @Test public void nowPlayingTextIsStartAlignedAndEndEllipsized() throws Exception {
        Document doc = mainLayout();
        for (String id : new String[]{ "txtTitle", "txtArtist" }) {
            Element e = byId(doc.getDocumentElement(), id);
            assertNotNull(id + " missing", e);
            assertEquals(id + " must be single-line", "true", attr(e, "singleLine"));
            assertTrue(id + " must be start-aligned",
                    attr(e, "gravity").contains("start"));
            // marquee is allowed, but the drawable must still ellipsize when it
            // is not scrolling; and there must be no left padding/inset
            String pl = attr(e, "paddingLeft");
            assertTrue(id + " has a left padding of " + pl + ", which insets the text",
                    pl.isEmpty() || pl.equals("0dp") || pl.equals("0dip"));
            assertFalse(id + " must not indent the text",
                    attr(e, "layout_marginLeft").matches(".*[1-9].*"));
        }
    }
}
