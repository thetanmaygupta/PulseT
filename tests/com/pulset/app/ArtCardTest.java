package com.pulset.app;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The album-art card on Now Playing must show the cover edge to edge.
 *
 * <h3>What these tests are guarding</h3>
 * The card is a {@link SquareFrameLayout}: a box that is handed a weighted
 * height and gives the cover a square inside it. Because the weight hands it
 * more height than the square needs, the box is TALLER than it is wide on a
 * typical phone. Anything that positions the cover relative to the box's full
 * height — a vertical offset, a centre anchor, an outline tracing
 * {@code getHeight()} — leaves a strip of bare plate on one side of the
 * artwork. On the shipped build that strip was ~58dp of {@code #16161B}
 * directly above every cover.
 *
 * So these tests assert the *arithmetic* of the layout, not just the presence
 * of attributes: the cover is laid out at the box's origin with a square side,
 * no child is ever offset, and every clip traces the square rather than the
 * box.
 */
public class ArtCardTest {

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

    private static String xml(String p) throws IOException {
        return read(p).replaceAll("(?s)<!--.*?-->", "");
    }

    /** The body of {@code protected void onLayout} in SquareFrameLayout. */
    private static String onLayoutBody() throws IOException {
        String c = code(SRC + "SquareFrameLayout.java");
        int i = c.indexOf("protected void onLayout");
        assertTrue("SquareFrameLayout must override onLayout", i >= 0);
        return c.substring(i, c.indexOf("\n    }", i));
    }

    private static String onMeasureBody() throws IOException {
        String c = code(SRC + "SquareFrameLayout.java");
        int i = c.indexOf("protected void onMeasure");
        assertTrue("SquareFrameLayout must override onMeasure", i >= 0);
        return c.substring(i, c.indexOf("\n    }", i));
    }

    // ------------------------------------------------------------------ the box

    @Test
    public void theBoxMeasuresSquareAndNothingElse() throws IOException {
        // The card IS the artwork: width and height are the same `side`. A box
        // that reports the slot height paints its own plate in the difference,
        // which is the reported bug.
        String m = onMeasureBody();
        assertFalse("the box must not report an allocated height taller than the square",
                m.contains("allocatedH"));
        assertTrue("width is measured at the square",
                m.contains("makeMeasureSpec(side, MeasureSpec.EXACTLY)"));
        assertTrue("height is measured at the SAME square",
                m.matches("(?s).*int hSpec = MeasureSpec\\.makeMeasureSpec\\(side, MeasureSpec\\.EXACTLY\\);.*"));
    }

    @Test
    public void theSquareStillShrinksOnAShortScreen() throws IOException {
        // `side` must be reduced to the incoming height when the height spec
        // offers less room than the width, or the art overflows the page.
        String m = onMeasureBody();
        assertTrue("the square must be capped by a shorter height spec",
                m.contains("h < w") && m.contains("side = h"));
    }

    @Test
    public void noChildIsEverOffset() throws IOException {
        // offsetTopAndBottom on a match_parent child does not centre it; it
        // shoves it down by half the slack and lets the clip eat the overflow.
        // That is the shipped bug, in one call.
        String l = onLayoutBody();
        assertFalse("onLayout must not offset children — that is the top-gap bug",
                l.contains("offsetTopAndBottom"));
        assertFalse("onLayout must not translate children either",
                l.contains("setTranslationY"));
    }

    @Test
    public void thereIsNoPaddingBasedCentringLeft() throws IOException {
        String c = code(SRC + "SquareFrameLayout.java");
        assertFalse("the padTop/padBottom fields are the reverted mechanism",
                c.contains("padTop") || c.contains("padBottom"));
        assertFalse("setPadding from onMeasure risks a measure loop", c.contains("setPadding"));
    }

    @Test
    public void theCoverGetsASquareAtTheOrigin() throws IOException {
        // The one assertion that would have failed on the shipped build: the
        // cover is laid out at (0,0) and is `side` wide AND `side` tall.
        String l = onLayoutBody();
        assertTrue("the cover must be laid out at the box origin",
                l.contains("child.layout(0, 0, side, side)"));
        assertTrue("the square side comes from onMeasure", l.contains("side"));
    }

    @Test
    public void onlyTheFullBleedCoverIsResized() throws IOException {
        // The fallback glyph and the "Choose music" pill are wrap_content and
        // app:gravity=center; forcing them to the square would move them.
        String l = onLayoutBody();
        assertTrue("the square applies only to MATCH_PARENT children",
                l.contains("LayoutParams.MATCH_PARENT"));
    }

    // ------------------------------------------------------------- the clipping

    @Test
    public void everyClipTracesTheSquare() throws IOException {
        // An outline that traces getHeight() rounds the corners of empty plate
        // and leaves the cover's own bottom corners square.
        String c = code(SRC + "MainActivity.java");
        int n = 0;
        Matcher m = Pattern.compile("outline\\.setRoundRect\\(([^)]*)\\)").matcher(c);
        while (m.find()) {
            String args = m.group(1);
            assertTrue("outline must trace the square, saw: " + args,
                    args.contains("Math.min(") || args.contains("side"));
            n++;
        }
        assertEquals("both the wrapper and the cover get an outline", 2, n);
    }

    @Test
    public void theCoverAndTheWrapperBothClipToTheirOutline() throws IOException {
        String c = code(SRC + "MainActivity.java");
        int wrapper = c.indexOf("artWrapper.setClipToOutline(true)");
        int cover = c.indexOf("imgArt.setClipToOutline(true)");
        assertTrue("artWrapper must clip", wrapper > 0);
        assertTrue("imgArt must clip", cover > 0);
        assertTrue("the wrapper's clip is set up before the cover's",
                wrapper < cover);
    }

    // -------------------------------------------------------------- the XML bits

    private static String cardTag() throws IOException {
        String x = xml(RES + "layout/activity_main.xml");
        int i = x.indexOf("android:id=\"@+id/artWrapper\"");
        assertTrue("artWrapper must exist", i >= 0);
        int start = x.lastIndexOf("<com.pulset.app.SquareFrameLayout", i);
        return x.substring(start, x.indexOf(">", i));
    }

    private static String coverTag() throws IOException {
        String x = xml(RES + "layout/activity_main.xml");
        int i = x.indexOf("android:id=\"@+id/imgArt\"");
        assertTrue("imgArt must exist", i >= 0);
        int start = x.lastIndexOf("<ImageView", i);
        return x.substring(start, x.indexOf("/>", i));
    }

    @Test
    public void theCoverIsCentreCropped() throws IOException {
        // centerCrop is what makes a 2:3 poster fill a square card instead of
        // letterboxing inside it.
        assertTrue("the cover must be centre-cropped",
                coverTag().contains("android:scaleType=\"centerCrop\""));
    }

    @Test
    public void theCoverIsPinnedToTheTopStartOfItsSquare() throws IOException {
        String t = coverTag();
        assertTrue("the cover must sit at the top of its square, not centred in "
                        + "a taller box",
                t.contains("android:layout_gravity=\"top|start\""));
        assertFalse("a centre gravity inside a taller box is the gap bug",
                t.contains("layout_gravity=\"center\""));
    }

    @Test
    public void theCoverClipsItselfToTheRoundedOutline() throws IOException {
        assertTrue("the ImageView must honour the outline clip",
                coverTag().contains("android:clipToOutline=\"true\""));
    }

    @Test
    public void theCardKeepsItsSixteenDpMargins() throws IOException {
        // The brief's explicit constraint: the fix must not move the layout
        // below the art, so the 16dp margins stay exactly as they are.
        String tag = cardTag();
        assertTrue(tag.contains("android:layout_marginStart=\"16dp\""));
        assertTrue(tag.contains("android:layout_marginEnd=\"16dp\""));
    }

    @Test
    public void theCardIsNotWeighted() throws IOException {
        // Weight is what forced the card taller than its square. It has to be
        // gone from the card and present on the strut above it instead.
        String tag = cardTag();
        assertFalse("a weighted card is handed an EXACTLY height and cannot be square",
                tag.contains("android:layout_weight"));
        assertTrue("the card sizes itself", tag.contains("android:layout_height=\"wrap_content\""));
    }

    /**
     * SUPERSEDED. The column used to pool ALL of its slack in one weighted strut
     * above the card, which is what produced the ~110dp void under the status
     * bar. The gap above the artwork is now a FIXED statusBarInset + 24dp
     * (npTopGap, written at runtime), and the slack is distributed between the
     * blocks below the artwork instead.
     */
    @Test
    public void theTopGapIsFixedAndTheSlackIsDistributed() throws IOException {
        String x = xml(RES + "layout/activity_main.xml");
        int card = x.indexOf("android:id=\"@+id/artWrapper\"");
        int col  = x.indexOf("android:id=\"@+id/pageCoverColumn\"");
        assertTrue("both anchors resolve", col >= 0 && card > col);

        String above = x.substring(col, card);
        assertTrue("the fixed gap exists", above.contains("android:id=\"@+id/npTopGap\""));
        assertFalse("and it is NOT weighted any more",
                above.contains("android:layout_weight=\"1\""));

        // four struts below the card, so the slack is spread through the page
        String below = x.substring(x.indexOf(">", card));
        int struts = 0, i = 0;
        while ((i = below.indexOf("android:layout_weight=\"1\"", i)) >= 0) { struts++; i++; }
        assertTrue("the slack is distributed below the art, not pooled above it",
                struts >= 4);
    }

    @Test
    public void nothingInsideTheCardAddsSpaceAboveTheCover() throws IOException {
        // "remove any extra top padding/offset inside the card". Nothing may
        // pad, margin or offset the cover within its own card.
        String tag = cardTag();
        assertFalse("no padding on the card", tag.contains("android:padding"));
        String cover = coverTag();
        assertFalse("no top margin on the cover", cover.contains("layout_marginTop"));
        assertFalse("no top padding on the cover", cover.contains("android:paddingTop"));
    }
}
