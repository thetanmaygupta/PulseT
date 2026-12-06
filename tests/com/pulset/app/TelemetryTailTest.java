package com.pulset.app;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The dynamic scroll tail and the Bluetooth readout.
 *
 * <h3>What these tests are for</h3>
 * Both features are mostly about decisions that are easy to undo by accident:
 * putting a number back into XML, printing a field that has no value, asking for
 * a permission at the wrong moment. The assertions below pin the decisions, not
 * the pixel values, so a restyle does not break them but a regression in the
 * reasoning does.
 */
public class TelemetryTailTest {

    private static final String ROOT = "/home/user/PulseT/";
    private static final String SRC = ROOT + "src/com/pulset/app/";
    private static final String RES = ROOT + "res/";

    private static String read(String p) throws IOException {
        return new String(Files.readAllBytes(new File(p).toPath()), StandardCharsets.UTF_8);
    }

    // ============================================================ 1 · the tail

    /**
     * The tail arithmetic, called directly.
     *
     * 16dp is the brief's number when nothing is below the page; a non-zero
     * clearance is added rather than replacing it, so a future floating bar is
     * cleared rather than sat under.
     */
    @Test public void theTailIsTheClearancePlusSixteenDp() {
        assertEquals("nothing below the page: just the 16dp tail",
                16, BrowsePage.Tail.px(0, 16));
        assertEquals("a 40px overlap is cleared as well as the tail",
                56, BrowsePage.Tail.px(40, 16));
        assertEquals("a negative clearance cannot shrink the tail",
                16, BrowsePage.Tail.px(-30, 16));
    }

    /**
     * The page writes the tail into BOTH scroll views.
     *
     * Only one is visible at a time and switching modes does not re-inflate the
     * page, so a stale value on the hidden one would resurface as the gap on the
     * next mode.
     */
    @Test public void thePageWritesTheTailToBothScrollViews() throws IOException {
        String b = read(SRC + "BrowsePage.java");
        String m = block(b, "void applyDockClearance(int clearancePx)", "/** The readable tail");
        assertTrue("writes the list", m.contains("list.setPadding"));
        assertTrue("writes the grid", m.contains("albumGridView.setPadding"));
        assertTrue("computes from the shared helper", m.contains("Tail.px("));
        assertTrue("and takes the brief's 16dp", b.contains("TAIL_DP = 16"));
    }

    /**
     * The host, not the page, owns the number.
     *
     * A page could measure itself, but it would then be the second source of
     * truth for a value the host already knows — it is the thing that just
     * toggled the capsule.
     */
    @Test public void theHostComputesTheClearance() throws IOException {
        String m = read(SRC + "MainActivity.java");
        assertTrue("a named calculation", m.contains("int dockClearancePx()"));
        String calc = block(m, "int dockClearancePx()", "/** Pushes the current clearance");
        assertTrue("measures overlap against the slot bottom", calc.contains("slot.getBottom()"));
        assertTrue("against the nav dock", calc.contains("bottomNav"));
        assertTrue("and against the capsule", calc.contains("miniDock"));

        // the dock rule is the one place that decides visibility, so it is also
        // the one place that must refresh the tails
        String rule = block(m, "void updateMiniDockVisibility()", "// What the user is actually looking at");
        assertTrue("the dock rule refreshes the tails", rule.contains("applyDockClearance();"));

        // and every page is reached, overlays included
        String fanout = block(m, "private void applyDockClearance()", "private void applyLibraryTail");
        assertTrue("tab pages", fanout.contains("for (Page p : pages)"));
        assertTrue("overlays", fanout.contains("for (Page p : overlay)"));
        assertTrue("and the Library list, which is chrome not a Page",
                fanout.contains("applyLibraryTail(px)"));
    }

    /** No hard-coded tail survives anywhere in the three layouts. */
    @Test public void noLayoutBakesAFixedTail() throws IOException {
        for (String f : new String[]{"activity_browse.xml", "activity_main.xml"}) {
            String x = read(RES + "layout/" + f);
            assertFalse(f + " still carries 132dp", x.contains("paddingBottom=\"132dp\""));
            assertFalse(f + " still carries 136dp", x.contains("paddingBottom=\"136dp\""));
        }
        assertTrue("and the runtime dimen exists",
                read(RES + "values/dimens.xml").contains("<dimen name=\"browse_tail\">16dp</dimen>"));
    }

    /**
     * The base class offers the hook without requiring it.
     *
     * Pages that do not scroll (Now Playing, Settings) legitimately ignore it,
     * so the default must be a no-op rather than abstract.
     */
    @Test public void theHookIsOptional() throws IOException {
        String p = read(SRC + "Page.java");
        assertTrue("a default no-op", p.contains("void applyDockClearance(int px) { }"));
    }

    // ==================================================== 2 · bluetooth codecs

    /** Every codec the brief names maps to the exact string it asks for. */
    @Test public void everyCodecMapsToItsLabel() {
        assertEquals("SBC", BluetoothTelemetry.codecName(BluetoothTelemetry.CODEC_SBC));
        assertEquals("AAC", BluetoothTelemetry.codecName(BluetoothTelemetry.CODEC_AAC));
        assertEquals("aptX", BluetoothTelemetry.codecName(BluetoothTelemetry.CODEC_APTX));
        assertEquals("aptX HD", BluetoothTelemetry.codecName(BluetoothTelemetry.CODEC_APTX_HD));
        assertEquals("LDAC", BluetoothTelemetry.codecName(BluetoothTelemetry.CODEC_LDAC));
        assertEquals("LC3", BluetoothTelemetry.codecName(BluetoothTelemetry.CODEC_LC3));
        assertEquals("LHDC is the vendor id the brief names",
                "LHDC", BluetoothTelemetry.codecName(BluetoothTelemetry.CODEC_LHDC));
        assertNull("an id with no name reports nothing, never \"Unknown\"",
                BluetoothTelemetry.codecName(999));
    }

    // ========================================================= 3 · the line

    /** The exact shape the brief specifies. */
    @Test public void theOutputLineMatchesTheBrief() {
        assertEquals("POCO Buds X1 \u00B7 AAC \u00B7 88% \u00B7 Vol 100%",
                BluetoothTelemetry.format("POCO Buds X1", "AAC", 88, 100));
    }

    /**
     * Missing fields shorten the line instead of printing a hole.
     *
     * This is the assertion that keeps "-1%" and "Unknown" out of the UI: the
     * sentinel is excluded, and so is any separator that would have preceded it.
     */
    @Test public void missingFieldsAreOmittedCleanly() {
        assertEquals("no battery", "POCO Buds X1 \u00B7 AAC \u00B7 Vol 100%",
                BluetoothTelemetry.format("POCO Buds X1", "AAC", -1, 100));
        assertEquals("no codec", "POCO Buds X1 \u00B7 88% \u00B7 Vol 100%",
                BluetoothTelemetry.format("POCO Buds X1", null, 88, 100));
        assertEquals("no volume", "POCO Buds X1 \u00B7 AAC \u00B7 88%",
                BluetoothTelemetry.format("POCO Buds X1", "AAC", 88, -1));
        assertEquals("codec only", "POCO Buds X1 \u00B7 AAC",
                BluetoothTelemetry.format("POCO Buds X1", "AAC", -1, -1));
        assertEquals("name only", "POCO Buds X1",
                BluetoothTelemetry.format("POCO Buds X1", null, -1, -1));
        assertEquals("nothing at all is an empty line, not a placeholder",
                "", BluetoothTelemetry.format(null, null, -1, -1));

        for (String s : new String[]{
                BluetoothTelemetry.format("X", "AAC", -1, 100),
                BluetoothTelemetry.format("X", null, 88, 100),
                BluetoothTelemetry.format("X", "AAC", 88, -1),
                BluetoothTelemetry.format(null, null, -1, -1)}) {
            assertFalse("never prints a sentinel: " + s, s.contains("-1"));
            assertFalse("never prints Unknown: " + s, s.toLowerCase().contains("unknown"));
            assertFalse("never dangles a separator: " + s, s.endsWith("\u00B7"));
            assertFalse("nor a leading one", s.startsWith("\u00B7"));
            assertFalse("nor a double one", s.contains("\u00B7 \u00B7"));
        }
    }

    /** An out-of-range charge is treated as missing, not clamped or printed. */
    @Test public void anImpossibleBatteryIsDropped() {
        assertEquals("over 100 is not a charge", "Buds",
                BluetoothTelemetry.format("Buds", null, 140, -1));
        assertEquals("and neither is a negative", "Buds",
                BluetoothTelemetry.format("Buds", null, -5, -1));
    }

    /** A long model name is clipped so it cannot eat the whole line. */
    @Test public void aLongNameIsEllipsized() {
        String n = BluetoothTelemetry.ellipsize("Sony WH-1000XM4 Wireless Noise Cancelling", 12);
        assertTrue("clipped", n.length() <= 12);
        assertTrue("with one ellipsis", n.endsWith("\u2026"));
        assertEquals("short names are untouched", "Buds", BluetoothTelemetry.ellipsize("Buds", 12));
        assertNull("null stays null", BluetoothTelemetry.ellipsize(null, 12));
    }

    // ==================================================== 4 · the permission

    /**
     * The permission is a runtime one on 12+ and is asked exactly once,
     * lazily — never at launch.
     */
    @Test public void thePermissionIsOptionalAndAskedOnce() throws IOException {
        String man = read(ROOT + "AndroidManifest.xml");
        assertTrue("BLUETOOTH_CONNECT is declared",
                man.contains("android.permission.BLUETOOTH_CONNECT"));
        assertTrue("the legacy grant is capped at 30",
                man.contains("android.permission.BLUETOOTH\" android:maxSdkVersion=\"30\""));
        assertTrue("INTERNET declared for GitHub OTA",
                stripComments(man).contains("android.permission.INTERNET"));

        String t = read(SRC + "BluetoothTelemetry.java");
        assertTrue("gated on the runtime grant", t.contains("permitted(Context ctx)"));
        assertTrue("12+ only", t.contains("Build.VERSION_CODES.S"));

        String m = read(SRC + "MainActivity.java");
        String seen = block(m, "private void onBluetoothAudioSeen()", "private void startBluetoothTelemetry()");
        assertTrue("asked on a real A2DP route", seen.contains("BLUETOOTH_CONNECT"));
        assertTrue("guarded by the asked-once flag", seen.contains("bluetoothAsked"));
        assertTrue("and returns quietly when it is not granted",
                seen.contains("return;"));
        assertFalse("no toast for a refusal — a refusal is not an error",
                seen.contains("toast("));

        // nothing may request it at startup
        String resume = block(m, "protected void onResume()", "protected void onPause()");
        assertFalse("onResume does not ask", resume.contains("requestPermissions"));
    }

    /**
     * A declined permission still leaves a working output line.
     *
     * The telemetry object returns sentinels rather than throwing, and the
     * formatter drops them, so the only difference is a shorter string.
     */
    @Test public void aDeniedPermissionDegradesToAShorterLine() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        String open = block(t, "private void openProxy()", "private void closeProxy()");
        assertTrue("the proxy is not opened without the grant",
                open.contains("if (!permitted(ctx)) return;"));
        assertTrue("and the read is gated too", t.contains("device == null || !permitted(ctx)"));
        // Nothing read: no codec, no charge. The line keeps the device name
        // (which AudioManager supplies without any permission at all) and the
        // volume, and simply has two fewer fields.
        assertEquals("a denied read is not an error, just less detail",
                "Vol 100%", BluetoothTelemetry.format(BluetoothTelemetry.Reading.NONE, 100));
        assertEquals("with a name it still identifies the device",
                "POCO Buds X1 \u00B7 Vol 100%",
                BluetoothTelemetry.format("POCO Buds X1", null, -1, 100));
    }

    // ============================================== 5 · the readers themselves

    /**
     * The codec is read off the A2DP proxy, reflectively.
     *
     * {@code getCodecStatus} is @SystemApi and absent from android.jar, so a
     * direct call would not compile. The reflective call must still ask for the
     * exact members by name, and every failure must be swallowed.
     */
    @Test public void theCodecComesFromTheA2dpProxy() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        assertTrue("binds the A2DP profile", t.contains("BluetoothProfile.A2DP"));
        assertTrue("via getProfileProxy", t.contains("getProfileProxy"));
        assertTrue("asks for the status", t.contains("\"getCodecStatus\""));
        assertTrue("then the config", t.contains("\"getCodecConfig\""));
        assertTrue("then the codec type", t.contains("\"getCodecType\""));
        String read = block(t, "private void readCodecFromProxy()", "String codec()");
        assertTrue("a missing method is not fatal", read.contains("catch (Throwable ignored)"));
    }

    /** The battery is read from the device, and -1 is discarded. */
    @Test public void theBatteryComesFromTheDevice() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        assertTrue("reads getBatteryLevel", t.contains("\"getBatteryLevel\""));
        assertTrue("and listens for the level broadcast",
                t.contains("ACTION_BATTERY_LEVEL_CHANGED"));
        String read = block(t, "private void readBatteryFromDevice()", "// ------------------------------------------------------------------ reading");
        assertTrue("only a real percentage is kept", read.contains("pct >= 0 && pct <= 100"));
        assertTrue("anything else leaves the sentinel alone",
                t.contains("private int batteryPct = -1;"));
    }

    /**
     * The two @hide broadcast actions are spelled out locally.
     *
     * Referencing BluetoothDevice.ACTION_BATTERY_LEVEL_CHANGED does not compile:
     * verified against the API 36 platform jar, which has neither constant.
     */
    @Test public void theHiddenActionsAreDeclaredLocally() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        assertTrue(t.contains("\"android.bluetooth.device.action.BATTERY_LEVEL_CHANGED\""));
        assertTrue(t.contains("\"android.bluetooth.device.extra.BATTERY_LEVEL\""));
        assertTrue(t.contains("\"android.bluetooth.action.CODEC_CONFIG_CHANGED\""));
    }

    /** The proxy is released on pause, not left bound in the background. */
    @Test public void theProxyIsReleasedOnPause() throws IOException {
        String m = read(SRC + "MainActivity.java");
        String pause = block(m, "protected void onPause()", "// ------------------------------------------------------------------ live volume");
        assertTrue("stopped on pause", pause.contains("stopBluetoothTelemetry()"));
        assertTrue("and the reading is cleared with it",
                read(SRC + "MainActivity.java").contains("OutputDevices.setBluetoothReading(null)"));
    }

    // ================================================= 6 · one source of truths

    /**
     * Now Playing and the "Playing through" sheet print the same facts.
     *
     * They read from one formatter, so the sheet cannot show a codec the screen
     * behind it disagrees with.
     */
    @Test public void bothSurfacesReadOneFormatter() throws IOException {
        String o = read(SRC + "OutputDevices.java");
        assertTrue("one field-by-field builder", o.contains("String formatOutputLine(Context ctx)"));
        String m = read(SRC + "MainActivity.java");
        assertTrue("Now Playing uses it", m.contains("output.formatOutputLine(this)"));
        String sheet = block(m, "private String liveOutputDetail()", "// ------------------------------------------------------------ bluetooth");
        assertTrue("the sheet uses the same builder as the screen",
                sheet.contains("output.outputFacts(this)"));
        assertFalse("and never the device name, which is the sheet's heading",
                sheet.contains("output.name"));
    }

    /** The Bluetooth glyph and its volume-reactive glow are untouched. */
    @Test public void theBluetoothGlyphKeepsItsGlow() throws IOException {
        String m = read(SRC + "MainActivity.java");
        assertTrue("the glyph is chosen by route",
                m.contains("OutputDevices.BLUETOOTH: return R.drawable.ic_bluetooth"));
        assertTrue("and the glow is still driven by volume",
                m.contains("applyVolumeGlow(OutputDevices.volumePercent(this))"));
        String x = read(RES + "layout/activity_main.xml");
        String icon = block(x, "android:id=\"@+id/imgOutput\"", "/>");
        assertTrue("at 20dp", icon.contains("android:layout_width=\"20dp\""));
        assertTrue("and 20dp tall", icon.contains("android:layout_height=\"20dp\""));
    }

    // ---------------------------------------------------------------- helpers

    /** Strips XML comments so prose about a permission is not read as one. */
    private static String stripComments(String xml) {
        return xml.replaceAll("(?s)<!--.*?-->", "");
    }

    /** The method body between two anchors. */
    private static String block(String src, String from, String to) {
        int a = src.indexOf(from);
        assertTrue("anchor not found: " + from, a >= 0);
        int b = src.indexOf(to, a + from.length());
        assertTrue("end anchor not found: " + to, b > a);
        return src.substring(a, b);
    }
}
