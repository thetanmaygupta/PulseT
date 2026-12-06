package com.pulset.app;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertTrue;

/**
 * Round AP: bold 62dp circular dynamic-accent Play/Pause button, balanced
 * Now Playing vertical spacing with bottom capsule breathing room, full-width
 * album subtitle below the heart/overflow cluster, and deduplicated speaker
 * output label.
 */
public class RoundAPTest {

    private static final String SRC = "src/com/pulset/app/";
    private static final String RES = "res/";

    private String read(String p) throws IOException {
        return new String(Files.readAllBytes(new java.io.File(p).toPath()),
                StandardCharsets.UTF_8);
    }

    private String xml(String p) throws IOException {
        return read(p).replaceAll("(?s)<!--.*?-->", "");
    }

    private String code(String p) throws IOException {
        String s = read(p).replaceAll("(?s)/\\*.*?\\*/", "");
        StringBuilder b = new StringBuilder();
        for (String line : s.split("\n", -1)) {
            String t = line.trim();
            b.append(t.startsWith("//") ? "" : line).append('\n');
        }
        return b.toString();
    }

    @Test public void centerPlayButtonIsDynamicAccentCircleWithDarkGlyph() throws IOException {
        String x = xml(RES + "layout/activity_main.xml");
        int at = x.indexOf("@+id/playCircle");
        assertTrue("playCircle exists", at > 0);
        String block = x.substring(at, x.indexOf("</FrameLayout>", at));
        assertTrue("60dp wide", block.contains("android:layout_width=\"60dp\""));
        assertTrue("60dp tall", block.contains("android:layout_height=\"60dp\""));
        assertTrue("centered inside btnPlay", block.contains("android:layout_gravity=\"center\""));
        assertTrue("dark #0B0B0E vector glyph", block.contains("#FF0B0B0E"));

        String m = code(SRC + "MainActivity.java");
        int apply = m.indexOf("private void applyAccent()");
        String applyBody = m.substring(apply, m.indexOf("\n    }", apply));
        assertTrue("paints oval GradientDrawable with live accent",
                applyBody.contains("GradientDrawable.OVAL")
                        && applyBody.contains("disc.setColor(accent)")
                        && applyBody.contains("playCircle.setBackground(disc)"));
        assertTrue("tints play/pause glyph #0B0B0E",
                applyBody.contains("imgPlayPause.setColorFilter(0xFF0B0B0E)"));

        int glyph = m.indexOf("private void setPlayGlyph(");
        String glyphBody = m.substring(glyph, m.indexOf("\n    }", glyph));
        assertTrue("keeps #0B0B0E filter across play/pause swaps",
                glyphBody.contains("imgPlayPause.setColorFilter(0xFF0B0B0E)"));
    }

    @Test public void albumSubtitleSpansFullWidthBelowActionButtons() throws IOException {
        String x = xml(RES + "layout/activity_main.xml");
        int like = x.indexOf("@+id/btnLike");
        int more = x.indexOf("@+id/btnArtMore");
        int album = x.indexOf("@+id/txtAlbum");
        int wave = x.indexOf("@+id/wave");
        assertTrue("album sits below heart and overflow cluster",
                like > 0 && more > like && album > more && wave > album);
        String albumTag = x.substring(album, x.indexOf("/>", album));
        assertTrue("full width", albumTag.contains("android:layout_width=\"match_parent\""));
    }

    @Test public void transportHasBreathingRoomAboveBottomNav() throws IOException {
        String x = xml(RES + "layout/activity_main.xml");
        int repeat = x.indexOf("@+id/btnRepeat");
        int pageEnd = x.indexOf("@+id/pageQueue");
        String tail = x.substring(repeat, pageEnd);
        assertTrue("15dp fixed breathing space below transport",
                tail.contains("android:layout_height=\"15dp\""));
    }

    @Test public void speakerOutputLabelIsNotDuplicated() throws IOException {
        String o = code(SRC + "OutputDevices.java");
        int fmt = o.indexOf("String formatOutputLine(Context ctx)");
        String body = o.substring(fmt, o.indexOf("\n    }", fmt));
        assertTrue("speaker branch formats name + pct without repeating Speaker",
                body.contains("if (kind == SPEAKER)")
                        && body.contains("name + \" \\u00B7 \" + pct + \"%\""));
    }
}
