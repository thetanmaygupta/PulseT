package com.pulset.app;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Round AQ: seamless y=0 top edge (no 2dp outer padding or status-bar contrast
 * enforcement), 24% pure-OLED top gradient without ghosted art, 60dp circular
 * dynamic-accent Play/Pause button + deduplicated speaker label, and snappy
 * album-art drag gestures.
 */
public class RoundAQTest {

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

    @Test public void noTopHairlineOrContrastScrimAcrossTabs() throws IOException {
        String x = xml(RES + "layout/activity_main.xml");
        assertFalse("no 2dp top padding leaking root tint above tabs",
                x.contains("android:paddingTop=\"2dp\""));
        assertTrue("flush at y=0", x.contains("android:paddingTop=\"0dp\""));

        String m = code(SRC + "MainActivity.java");
        assertTrue("transparent status bar", m.contains("setStatusBarColor(Color.TRANSPARENT)"));
        assertTrue("disables API 29+ status bar contrast scrim",
                m.contains("setStatusBarContrastEnforced(false)"));

        String tm = code(SRC + "ThemeManager.java");
        assertTrue("ThemeManager disables API 29+ status bar contrast scrim",
                tm.contains("setStatusBarContrastEnforced(false)"));
    }

    @Test public void topWashIs24PercentAccentIntoPureOledWithoutGhostedArt() throws IOException {
        String x = xml(RES + "layout/activity_main.xml");
        assertFalse("no ghosted background art ImageView", x.contains("@+id/bgArt"));

        String m = code(SRC + "MainActivity.java");
        int at = m.indexOf("private void applyBackgroundTint(int colour)");
        String body = m.substring(at, m.indexOf("\n    }", at));
        assertTrue("24% alpha top stop", body.contains("0x3D << 24"));
        assertTrue("transitions into pure OLED black", body.contains("0xFF0B0B0E"));
        assertTrue("compact top gradient stops on API 29+", body.contains("0.12f"));
    }

    @Test public void artGesturesAreSnappyAndDirect() throws IOException {
        String g = code(SRC + "ArtGestures.java");
        assertTrue("24% commit threshold", g.contains("COMMIT_FRACTION = 0.24f"));
        assertTrue("220dp/s fling velocity", g.contains("FLING_DP_S = 220f"));
        assertTrue("1.0x direct tracking", g.contains("FOLLOW = 1.0f"));
        assertTrue("180ms transition", g.contains("TRANSITION_MS = 180L"));
        assertTrue("2x slop floor", g.contains("touchSlop * 2f"));
        assertTrue("direct translationX(dx)", g.contains("card.setTranslationX(dx);"));
    }
}
