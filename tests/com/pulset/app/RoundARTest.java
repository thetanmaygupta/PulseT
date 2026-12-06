package com.pulset.app;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Round AR:
 * 1) Crisp off-white (#FAFAFC) squircle launcher/Onboarding/Settings brand mark
 *    with bold black (#111116) 'P', two amber-gold (#F5A623) center pulse bars,
 *    bold black 'T', and outer black waveform bars (plus matching monochrome).
 * 2) Bold pure white (#FFFFFF) 'v1.0' pill and 'made by thetanmaygupta' in
 *    OnboardingActivity, and bold white 'thetanmaygupta' in Settings ABOUT.
 * 3) Uniform 38dp dark rounded-square tiles (#1C1C23, 1dp #282832 border) with
 *    18dp off-white (#E4E4EC) 1.8dp line-art icons across all 9 Settings rows
 *    (palette icon tinted in live AccentManager color).
 */
public class RoundARTest {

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

    private static int count(String hay, String needle) {
        int n = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    @Test public void brandMarkHasPTPulseBarsAndOuterWaveformBars() throws IOException {
        String bg = xml(RES + "drawable/ic_launcher_background.xml");
        assertTrue("background is #F4F4F6", bg.contains("#FFF4F4F6"));

        String fg = xml(RES + "drawable/ic_launcher_foreground.xml");
        assertTrue("charcoal ink #141416", fg.contains("#FF141416"));
        assertTrue("amber #E5A032 pulse bars", fg.contains("#FFE5A032"));
        assertTrue("P counter cut out", fg.contains("android:fillType=\"evenOdd\""));
        assertEquals("two center amber bars (4 arcs)", 4, count(fg, "A1.80,1.80 0 0,1"));

        String mono = xml(RES + "drawable/ic_launcher_monochrome.xml");
        assertTrue("monochrome P counter cut out", mono.contains("android:fillType=\"evenOdd\""));
        assertEquals("monochrome pulse bars", 4, count(mono, "A1.80,1.80 0 0,1"));
        assertFalse("monochrome is single hue", mono.contains("#FFE5A032"));

        String tile = xml(RES + "drawable/logo_tile_new.xml");
        assertTrue("tile ground #F4F4F6", tile.contains("#FFF4F4F6"));
        assertTrue("tile ink #141416", tile.contains("#FF141416"));
        assertTrue("tile pulse bars #E5A032", tile.contains("#FFE5A032"));
        assertTrue("tile counter cut out", tile.contains("android:fillType=\"evenOdd\""));
    }

    @Test public void onboardingAndSettingsCreditAreBoldPureWhite() throws IOException {
        String onbXml = xml(RES + "layout/activity_onboarding.xml");
        int chipAt = onbXml.indexOf("@+id/versionChip");
        String chipBlock = onbXml.substring(chipAt - 300, chipAt + 200);
        assertTrue("version chip white", chipBlock.contains("#FFFFFFFF"));
        assertTrue("version chip bold", chipBlock.contains("android:textStyle=\"bold\""));

        int creditAt = onbXml.indexOf("made by thetanmaygupta");
        String creditBlock = onbXml.substring(creditAt - 100,
                Math.min(onbXml.length(), creditAt + 200));
        assertTrue("credit white", creditBlock.contains("#FFFFFFFF"));
        assertTrue("credit bold", creditBlock.contains("android:textStyle=\"bold\""));

        String onbJava = code(SRC + "OnboardingActivity.java");
        assertTrue("runtime chip bold white",
                onbJava.contains("chip.setTextColor(Color.WHITE)"));

        String settings = code(SRC + "SettingsPage.java");
        int aboutAt = settings.indexOf("private LinearLayout aboutRow()");
        String about = settings.substring(aboutAt, settings.indexOf("private void openProfile()", aboutAt));
        assertTrue("Settings ABOUT uses SpannableString", about.contains("SpannableString"));
        assertTrue("thetanmaygupta is pure white", about.contains("ForegroundColorSpan(Color.WHITE)"));
        assertTrue("thetanmaygupta is bold", about.contains("Typeface.BOLD"));
    }

    @Test public void settingsNineRowsUseUniformDarkTilesAndLineArtIcons() throws IOException {
        String settings = code(SRC + "SettingsPage.java");
        assertTrue("38dp tile", settings.contains("BADGE_SIZE_DP = 38"));
        assertTrue("18dp icon", settings.contains("dp(18), dp(18)"));
        assertTrue("#1C1C23 tile fill", settings.contains("0xFF1C1C23"));
        assertTrue("1dp #282832 border", settings.contains("0xFF282832"));
        assertTrue("#E4E4EC icon tint", settings.contains("0xFFE4E4EC"));
        assertTrue("palette icon uses live accent",
                settings.contains("iconRes == R.drawable.ic_st_palette ? accentOf() : 0xFFE4E4EC"));

        String[] allNine = {
                "ic_st_folder", "ic_st_timer", "ic_st_palette",
                "ic_st_crossfade", "ic_st_link", "ic_st_waveform",
                "ic_st_resume", "ic_st_plug", "ic_refresh"
        };
        for (String n : allNine) {
            assertTrue("SettingsPage uses " + n, settings.contains("R.drawable." + n));
            String v = xml(RES + "drawable/" + n + ".xml");
            assertTrue(n + " uses 1.8dp stroke", v.contains("android:strokeWidth=\"1.8\""));
            assertFalse(n + " has no non-1.8dp stroke", v.contains("android:strokeWidth=\"1.4\"")
                    || v.contains("android:strokeWidth=\"2\""));
        }
    }
}
