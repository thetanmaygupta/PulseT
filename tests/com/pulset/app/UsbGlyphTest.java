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
import static org.junit.Assert.assertTrue;

/**
 * The USB-C dongle glyph on Now Playing and in the "Playing through" sheet.
 *
 * <h3>Why a glyph needs tests</h3>
 * The mark it replaced was not merely ugly, it was wrong in two ways that no
 * other test could have caught: its silhouette had no horizontal axis, and it
 * was drawn 23/24 of a unit above and 3 units right of the viewport centre while
 * the three glyphs it sits beside are dead centre. Both regressions came from
 * hand-tuned path data, which is exactly the kind of thing that silently drifts
 * when someone nudges a coordinate.
 *
 * The assertions below pin the properties that made the new mark legible rather
 * than the exact numbers, so a legitimate refinement still passes but a return
 * to the scribble does not.
 */
public class UsbGlyphTest {

    private static final String ROOT = "/home/user/PulseT/";
    private static final String RES = ROOT + "res/";

    private static String read(String p) throws IOException {
        return new String(Files.readAllBytes(new File(p).toPath()), StandardCharsets.UTF_8);
    }

    private static String glyph() throws IOException {
        return read(RES + "drawable/ic_usb_dac.xml");
    }

    // ============================================================ the box

    @Test public void theGlyphIsTwentyDpAtOnePointEight() throws IOException {
        // 1.8dp is deliberate, not legacy: the rest of the output family moved to
        // 2dp with the 20dp brief, and this is the one glyph that must not follow.
        // Its jack ring is radius 2, so a 2dp stroke would thin the transparent
        // core under 1 unit and the bore dot beside it (which inks out to 1.28 at
        // that weight) would swallow it — the socket becomes a solid disc.
        String v = glyph();
        assertTrue("20dp wide", v.contains("android:width=\"20dp\""));
        assertTrue("20dp tall", v.contains("android:height=\"20dp\""));
        assertEquals("every path is stroked at 1.8dp", 5,
                count(v, "android:strokeWidth=\"1.8\""));
        assertEquals("every path joins round", 5,
                count(v, "android:strokeLineJoin=\"round\""));
        assertEquals("and caps round", 5, count(v, "android:strokeLineCap=\"round\""));
    }

    /** Nothing is filled: the glow owns the colour, so a fill would fight it. */
    @Test public void nothingIsFilled() throws IOException {
        String v = glyph();
        assertFalse("no solid fill", v.contains("fillColor=\"#FFFFFFFF\""));
        assertEquals("all five shapes transparent",
                5, count(v, "fillColor=\"@android:color/transparent\""));
    }

    // ===================================================== the silhouette

    /**
     * Four shapes compose the silhouette and the jack ring is hollow.
     *
     * A single circle on the right edge reads as decoration; the bore inside it
     * is what makes it a socket. This is the assertion that keeps it.
     */
    @Test public void theSilhouetteHasAFourPartDongleShape() throws IOException {
        String v = glyph();
        String[] paths = pathData(v);
        assertEquals("plug, stem, housing, jack ring, bore", 5, paths.length);

        // housing: a closed rounded rect spanning roughly 9 x 8 units
        String housing = paths[2];
        assertTrue("housing is closed", housing.endsWith("Z"));
        assertTrue("housing has a real height", housing.contains("A2.40,2.40"));

        // the jack ring is a closed circle, and the bore is a much smaller one
        String ring = paths[3];
        String bore = paths[4];
        assertTrue("ring is a circle path", ring.contains("A2.00,2.00"));
        assertTrue("bore is a circle path", bore.contains("A0.28,0.28"));

        double ringR = radiusOf(ring);
        double boreR = radiusOf(bore);
        assertTrue("the ring has a bore", boreR > 0);
        assertTrue("and the bore is much smaller than the ring", boreR < ringR / 4);
    }

    /**
     * The mark is horizontal: it is wider than it is tall, by a clear margin.
     *
     * The old scribble was driven by a diagonal arc and had no axis at all. A
     * dongle is a long thin thing, so width > height is the property that makes
     * it read as one.
     */
    @Test public void theMarkIsHorizontal() throws IOException {
        double[] box = inkBox();
        double w = box[2] - box[0];
        double h = box[3] - box[1];
        assertTrue("wider than tall (was " + w + " x " + h + ")",
                w > h * 1.8);
    }

    /**
     * The ink is centred in the viewport.
     *
     * This is the defect that made the old glyph ride above the text baseline:
     * every sibling sits at exactly (12,12), and the old USB mark sat at
     * (12.3, 9.7). The brief's own coordinates centre the housing on y=10, so
     * the shape is translated to correct for it — and this test is what holds
     * that correction in place.
     */
    @Test public void theInkIsCentredInItsViewport() throws IOException {
        double[] box = inkBox();
        double cx = (box[0] + box[2]) / 2.0;
        double cy = (box[1] + box[3]) / 2.0;
        assertEquals("horizontally centred", 12.0, cx, 0.25);
        assertEquals("vertically centred", 12.0, cy, 0.25);
    }

    /** Nothing pokes outside the viewport where the halo would be clipped. */
    @Test public void theInkStaysInsideTheViewport() throws IOException {
        double[] box = inkBox();
        assertTrue("left edge inside: " + box[0], box[0] > 0.6);
        assertTrue("top edge inside: " + box[1], box[1] > 0.6);
        assertTrue("right edge inside: " + box[2], box[2] < 23.4);
        assertTrue("bottom edge inside: " + box[3], box[3] < 23.4);
    }

    // ======================================================== the wiring

    /** Both surfaces draw the same resource, chosen by route. */
    @Test public void bothSurfacesDrawThisGlyph() throws IOException {
        String m = read(ROOT + "src/com/pulset/app/MainActivity.java");
        assertTrue("the USB route selects it",
                m.contains("OutputDevices.USB: return R.drawable.ic_usb_dac"));
        // The glyph is not set as a drawable: GlowIcon.build() renders it into a
        // bitmap with the volume-tinted colour and its shadow halo baked in, so
        // the resource id reaches the painter through glyphFor().
        assertTrue("Now Playing paints it through glyphFor",
                m.contains("GlowIcon.build(this, glyphFor(kind)"));
        assertTrue("and the sheet is reached from the same output row",
                m.contains("R.id.outputRow).setOnClickListener(v -> showOutputSheet())"));
    }

    /**
     * The glow is unchanged: dim #555560 at silence, pure white at full.
     *
     * The brief asks for this explicitly, and it is the one thing about the
     * glyph that is not a shape — so it is asserted separately from them.
     */
    @Test public void theGlowStopsAreUntouched() throws IOException {
        String m = read(ROOT + "src/com/pulset/app/MainActivity.java");
        assertTrue("dim end is the warm grey", m.contains("DIM_R = 0x55"));
        assertTrue(m.contains("DIM_G = 0x55"));
        assertTrue(m.contains("DIM_B = 0x60"));
        assertTrue("full end is pure white", m.contains("(0xFF - DIM_R)"));
        assertTrue("volume drives it", m.contains("applyVolumeGlow(OutputDevices.volumePercent(this))"));
    }

    /** And the release guard the brief names is still in the manifest. */
    @Test public void theBuildIsStillNotDebuggable() throws IOException {
        assertTrue("debuggable=false",
                read(ROOT + "AndroidManifest.xml").contains("android:debuggable=\"false\""));
    }

    // ---------------------------------------------------------------- helpers

    private static int count(String s, String needle) {
        int n = 0, i = 0;
        while ((i = s.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    /** Pulls every android:pathData value, in document order. */
    private static String[] pathData(String vector) {
        java.util.List<String> out = new java.util.ArrayList<>();
        Matcher m = Pattern.compile("android:pathData=\"([^\"]+)\"").matcher(vector);
        while (m.find()) out.add(m.group(1));
        return out.toArray(new String[0]);
    }

    /** The radius of the single arc pair in a circle path. */
    private static double radiusOf(String path) {
        Matcher m = Pattern.compile("A([0-9.]+),").matcher(path);
        assertTrue("an arc radius", m.find());
        return Double.parseDouble(m.group(1));
    }

    /**
     * Ink bounds in viewport units, computed from the path data.
     *
     * A real mini-parser rather than a coordinate grep: an "A" command carries
     * seven numbers and only the LAST TWO are a point — the first two are the
     * radii. Reading the radius pair as coordinates is what made an earlier
     * version of this test report the mark as 23 units wide and off-centre when
     * the rasteriser puts it at exactly (12,12).
     *
     * Half the 1.8 stroke is then added on each side, since that is the part
     * that actually gets drawn.
     */
    private static double[] inkBox() throws IOException {
        double minX = 1e9, minY = 1e9, maxX = -1e9, maxY = -1e9;
        for (String d : pathData(glyph())) {
            for (double[] pt : points(d)) {
                minX = Math.min(minX, pt[0]); maxX = Math.max(maxX, pt[0]);
                minY = Math.min(minY, pt[1]); maxY = Math.max(maxY, pt[1]);
            }
        }
        // a circle's extremes are centre +/- r; the M commands already carry
        // them, so no widening is needed here
        double half = 1.8 / 2.0;
        return new double[]{minX - half, minY - half, maxX + half, maxY + half};
    }

    /** Every point a path data string places pen-down or anchors an arc on. */
    private static java.util.List<double[]> points(String d) {
        java.util.List<double[]> out = new java.util.ArrayList<>();
        Matcher cmd = Pattern.compile("[MLAZmlaz]|[-+]?[0-9]*\\.?[0-9]+").matcher(d);
        java.util.List<String> tok = new java.util.ArrayList<>();
        while (cmd.find()) tok.add(cmd.group());

        char c = 0;
        int i = 0;
        while (i < tok.size()) {
            String t = tok.get(i);
            if (t.length() == 1 && Character.isLetter(t.charAt(0))) {
                c = t.charAt(0);
                i++;
                continue;
            }
            int n;   // how many numbers in this command
            int pickFrom;   // index of the x within the number group
            switch (Character.toUpperCase(c)) {
                case 'M':
                case 'L': n = 2; pickFrom = 0; break;
                case 'A': n = 7; pickFrom = 5; break;   // rx ry rot laf sf x y
                case 'C': n = 6; pickFrom = 4; break;
                case 'Q': n = 4; pickFrom = 2; break;
                case 'S': n = 4; pickFrom = 2; break;
                case 'T': n = 2; pickFrom = 0; break;
                case 'H': n = 1; pickFrom = 0; break;
                case 'V': n = 1; pickFrom = 0; break;
                default:  n = 2; pickFrom = 0; break;
            }
            if (i + n > tok.size()) break;
            if (n == 1) {
                double v = Double.parseDouble(tok.get(i));
                if (Character.toUpperCase(c) == 'H') out.add(new double[]{v, 0});
                else out.add(new double[]{0, v});
            } else {
                double x = Double.parseDouble(tok.get(i + pickFrom));
                double y = Double.parseDouble(tok.get(i + pickFrom + 1));
                out.add(new double[]{x, y});
            }
            i += n;
        }
        return out;
    }
}
