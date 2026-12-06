package com.pulset.app;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Round Z: six fixes — Now Playing order, dock visibility, Settings scroll,
 * Settings sheets, capsule scrubbing, flush sheets on Now Playing.
 */
public class RoundZTest {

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

    private static int indexOf(String hay, String needle) {
        int i = hay.indexOf(needle);
        assertTrue(needle + " not found", i >= 0);
        return i;
    }

    private static String block(String src, String open, String nextMarker) {
        int a = indexOf(src, open);
        int b = src.indexOf(nextMarker, a + open.length());
        assertTrue(nextMarker + " not found after " + open, b > a);
        return src.substring(a, b);
    }

    // ==================================== 1 · Now Playing order + volume glow

    @Test public void theTransportSitsBelowTheOutputLine() throws Exception {
        String l = xml(RES + "layout/activity_main.xml");
        // Reading order: art, title block, waveform, timestamps, output line,
        // transport. The transport used to sit between the title and the wave,
        // which left the output line with a dead stretch below it.
        int art = indexOf(l, "@+id/artWrapper");
        int title = indexOf(l, "@+id/txtTitle");
        int wave = indexOf(l, "@+id/wave");
        int output = indexOf(l, "@+id/outputRow");
        int transport = indexOf(l, "@+id/btnRepeat");

        assertTrue("art before the title block", art < title);
        assertTrue("title block before the waveform", title < wave);
        assertTrue("waveform before the output line", wave < output);
        assertTrue("output line BEFORE the transport", output < transport);

        // The transport row carries Queue + compact Sleep Timer on the left,
        // Previous / Play / Next centered, and Repeat on the right.
        int queue = indexOf(l, "@+id/btnQueue");
        int sleep = indexOf(l, "@+id/btnSleep");
        int prev = indexOf(l, "@+id/btnPrev");
        int play = indexOf(l, "@+id/btnPlay");
        int next = indexOf(l, "@+id/btnNext");
        assertTrue("queue is far left", queue < sleep);
        assertTrue("sleep sits beside queue", sleep < prev);
        assertTrue("then previous", prev < play);
        assertTrue("then play", play < next);
        assertTrue("and next before repeat", next < transport);
        assertTrue("nothing else follows it before the page closes",
                l.indexOf("@+id/outputRow", transport) < 0);
    }

    @Test public void theOutputIconFollowsTheRoute() throws Exception {
        String m = code(SRC + "MainActivity.java");
        String g = block(m, "private static int glyphFor(int kind)", "private void applyVolumeGlow(int pct)");
        assertTrue("USB DAC glyph", g.contains("OutputDevices.USB: return R.drawable.ic_usb_dac"));
        assertTrue("Bluetooth glyph", g.contains("OutputDevices.BLUETOOTH: return R.drawable.ic_bluetooth"));
        assertTrue("wired IEM glyph", g.contains("OutputDevices.WIRED: return R.drawable.ic_headphones_out"));
        assertTrue("and the speaker as the fallthrough", g.contains("default: return R.drawable.ic_speaker"));
    }

    @Test public void theOutputGlyphsAreStrokedIems() throws Exception {
        for (String n : new String[]{"ic_usb_dac", "ic_headphones_out"}) {
            String v = xml(RES + "drawable/" + n + ".xml");
            assertNotNull(n, v);
            // SUPERSEDED again. These were 16dp at 1.8dp, then 20dp at 2.2dp, and
            // the family weight is now 2dp. The dongle is the one exception: five
            // shapes share its box, and at 2dp its jack ring closes into a solid
            // disc because the bore beside it inks past the ring's inner edge. It
            // stays at 1.8dp so the socket keeps a visible hole.
            assertTrue(n + " is 20dp", v.contains("android:width=\"20dp\""));
            String stroke = n.equals("ic_usb_dac") ? "1.8" : "2";
            assertTrue(n + " is stroked at " + stroke + "dp",
                    v.contains("android:strokeWidth=\"" + stroke + "\""));
            assertFalse(n + " is not a solid fill", v.contains("fillColor=\"#FFFFFFFF\""));
        }
        // the speaker and the bluetooth mark are 20dp at the same 2dp weight
        for (String n : new String[]{"ic_speaker", "ic_bluetooth"}) {
            String v = xml(RES + "drawable/" + n + ".xml");
            assertTrue(n + " is 20dp", v.contains("android:width=\"20dp\""));
            assertTrue(n + " is stroked at 2dp", v.contains("android:strokeWidth=\"2\""));
        }
        // and the layout's box is 20dp so the halo has room
        String l = xml(RES + "layout/activity_main.xml");
        String img = block(l, "@+id/imgOutput", "/>");
        assertTrue("20dp box", img.contains("android:layout_width=\"20dp\""));
        assertFalse("no static tint fighting the glow", img.contains("android:tint"));
    }

    @Test public void theOutputIconGlowsWithVolume() throws Exception {
        String m = code(SRC + "MainActivity.java");
        String glow = block(m, "private void applyVolumeGlow(int pct)", "private void loadArtwork(final Track t)");
        assertTrue("dim endpoints", glow.contains("DIM_R = 0x55") && glow.contains("DIM_B = 0x60"));
        assertTrue("interpolates to white", glow.contains("0xFF - DIM_R"));
        assertTrue("45% alpha floor", glow.contains("0.45f + 0.55f * t"));
        assertTrue("a halo is built", glow.contains("GlowIcon.build("));
        assertTrue("and it is tied to t", glow.contains("rgb, t"));

        // the halo compositor is real, not a no-op
        String gi = code(SRC + "GlowIcon.java");
        assertTrue("rasterises the vector", gi.contains("d.draw(c)"));
        assertTrue("blurs a copy", gi.contains("boxBlur("));
        assertTrue("three passes", gi.contains("pass < 3"));
        assertTrue("memoised", gi.contains("CACHE.put("));
        assertTrue("bucketed", gi.contains("STEPS"));
        assertFalse("no recycled bitmap handed to a view",
                gi.contains("return glyph;"));

        // a live receiver feeds it
        assertTrue("volume broadcast registered",
                m.contains("android.media.VOLUME_CHANGED_ACTION"));
        assertTrue("and a ContentObserver", m.contains("Settings.System.CONTENT_URI"));
        assertTrue("both funnel into renderOutput", m.contains("renderOutput();"));
    }

    // ============================================ 2 · miniDock visibility

    @Test public void theMiniDockHasOneCentralRule() throws Exception {
        String m = code(SRC + "MainActivity.java");
        assertTrue("the helper exists", m.contains("void updateMiniDockVisibility()"));

        String rule = block(m, "void updateMiniDockVisibility()",
                "private static final int SCREEN_NOW_PLAYING");
        // the shown screens
        assertTrue("Library", rule.contains("case SCREEN_LIBRARY:"));
        assertTrue("Equalizer", rule.contains("case SCREEN_EQUALIZER:"));
        assertTrue("browse overlays", rule.contains("case SCREEN_BROWSE:"));
        assertTrue("sets it true", rule.contains("wanted = true"));
        // the hidden screens
        assertTrue("Now Playing hidden", rule.contains("case SCREEN_NOW_PLAYING:"));
        assertTrue("Settings hidden", rule.contains("case SCREEN_SETTINGS:"));
        assertTrue("Profile hidden", rule.contains("case SCREEN_PROFILE:"));
        assertTrue("sets it false", rule.contains("wanted = false"));

        // it requires a loaded track, and it touches the dock view itself
        assertTrue("gated on a track", rule.contains("anyTrack"));
        assertTrue("and hides the container, not just the card",
                rule.contains("R.id.miniDock"));
    }

    @Test public void theRuleIsCalledFromEveryMutationPath() throws Exception {
        String m = code(SRC + "MainActivity.java");
        // selectTab -> showDockFor -> the helper
        assertTrue("selectTab calls showDockFor", m.contains("showDockFor(which)"));
        String show = block(m, "private void showDockFor(int tab) {", "private void showDockForOverlay(Page p) {");
        assertTrue("which delegates", show.contains("updateMiniDockVisibility()"));

        // page onShow paths
        assertEquals("Now Playing and Library both defer",
                2, count(m, "m.updateMiniDockVisibility()"));

        // and the metadata tick, which is where the stale rule lived
        String q = block(m, "private void renderQuality()", "private void renderOutput()");
        assertTrue("renderQuality defers too", q.contains("updateMiniDockVisibility()"));
        assertFalse("the stale boolean rule is gone",
                q.contains("showMini(currentTab != TAB_NOW_PLAYING)"));

        // showMini(boolean) is now only a delegating alias
        String alias = block(m, "void showMini(boolean wanted) {", "private void renderQuality()");
        assertTrue("it ignores its argument", alias.contains("updateMiniDockVisibility()"));
        assertFalse("and never uses it", alias.contains("wanted &&"));
    }

    private static int count(String hay, String needle) {
        int n = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    // ============================================== 3 · Settings opens at top

    @Test public void settingsAlwaysOpensAtTheTop() throws Exception {
        String s = code(SRC + "SettingsPage.java");
        String show = block(s, "@Override void onShow() {", "private View build() {");
        assertTrue("scrolls immediately", show.contains("scroll.scrollTo(0, 0);"));
        assertTrue("and again after layout", show.contains("scroll.post("));
        assertTrue("guarded against a null scroll", show.contains("if (scroll == null) return;"));
    }

    // ========================================= 4 · Settings dark bottom sheets

    @Test public void everySettingsDialogIsADarkSheet() throws Exception {
        String s = code(SRC + "SettingsPage.java");

        // SUPERSEDED. Settings used to own the one AlertDialog in the file and
        // build its own window. Round AC routed it through SheetKit.show(), so
        // SettingsPage now constructs no dialog at all — a stronger property
        // than "exactly one".
        assertEquals("Settings builds no dialog of its own",
                0, count(s, "new AlertDialog.Builder(host)"));
        String presenter = block(s, "private void presentSheet(LinearLayout panel)",
                "private void dismissSheet()");
        assertTrue("the presenter is the kit", presenter.contains("SheetKit.show(host, panel,"));

        // the panel is the shared dark sheet
        String panel = block(s, "private LinearLayout sheetPanel(String title)", "private TextView sheetCaption");
        // the surface (fill, 24dp top radius, rim) comes from SheetKit.surface()
        assertTrue("the shared surface", panel.contains("SheetKit.surface(host)"));
        // the handle comes from the kit now, so there is no local pill geometry
        // to match — just the kit call that supplies the real 48dp one
        assertTrue("the kit handle", panel.contains("SheetKit.header(host, 0)"));
        assertTrue("and the kit panel that can intercept a drag",
                panel.contains("SheetKit.panel(host)"));

        // the footer is rounded Cancel / Apply pills
        String footer = block(s, "private LinearLayout sheetFooter(String applyLabel, Runnable onApply)",
                "private void presentSheet");
        assertTrue("999dp pills", footer.contains("999f"));
        assertTrue("Cancel", footer.contains("\"Cancel\""));
        assertTrue("accent Apply", footer.contains("accentOf(), 0, 0f"));
        assertTrue("onAccent text", footer.contains("onAccentFor"));

        // all five converted
        for (String fn : new String[]{"showLibraryDialog", "showClipLengthDialog",
                "showAccentDialog", "showCrossfadeDialog", "confirmReset", "showSongInfo"}) {
            int i = indexOf(s, "private void " + fn + "(");
            String body = s.substring(i, Math.min(s.length(), i + 3000));
            assertTrue(fn + " opens a sheet", body.contains("presentSheet("));
            assertFalse(fn + " must not build its own AlertDialog",
                    body.substring(0, body.indexOf("presentSheet(")).contains("new AlertDialog"));
        }
    }

    @Test public void theClipSliderUsesTheAccent() throws Exception {
        String s = code(SRC + "SettingsPage.java");
        String d = block(s, "private void showClipLengthDialog()", "private void showAccentDialog");
        assertTrue("accent progress tint", d.contains("setProgressTintList"));
        assertTrue("accent thumb tint", d.contains("setThumbTintList"));
        assertTrue("and it commits on Apply", d.contains("setMinClipSeconds"));
    }

    // =================================== 5 · capsule scrubbing without a thumb

    /**
     * SUPERSEDED by Round AC item 3.
     *
     * Round Z made the bar a thumbless SeekBar whose track was a LayerDrawable
     * with a ClipDrawable fill. That whole mechanism is gone: MiniProgressView
     * draws the 3.5dp track and fill itself and implements the scrub directly.
     * The behaviour this test was protecting — a live, draggable, thumb-free
     * line whose clocks track the finger and whose seek lands on release — is
     * asserted on the new view.
     */
    @Test public void theCapsuleBarIsThumblessButDraggable() throws Exception {
        String l = xml(RES + "layout/mini_player.xml");
        String bar = block(l, "@+id/miniSeek", "/>");
        assertTrue("24dp touch target", bar.contains("android:layout_height=\"24dp\""));
        assertTrue("the control is ours", l.contains("<com.pulset.app.MiniProgressView"));
        assertFalse("no SeekBar attributes to fix", bar.contains("android:thumb="));
        assertFalse("and no splitTrack hack", bar.contains("splitTrack"));

        String v = code(SRC + "MiniProgressView.java");
        assertTrue("3.5dp line", v.contains("LINE_DP = 3.5f"));
        assertTrue("26FFFFFF remainder", v.contains("TRACK_COLOR = 0x26FFFFFF"));
        assertTrue("2dp-equivalent half-round caps",
                v.contains("float r = Math.min(lineH / 2f, w / 2f)"));
        assertTrue("the fill is clipped from the start edge by drawing",
                v.contains("canvas.drawRoundRect(line, r, r, fillPaint)"));

        String m = code(SRC + "MiniPlayer.java");
        String scrub = block(m, "private void wireScrub(final ServiceLookup lookup) {",
                "MiniPlayer scrubbable(ServiceLookup lookup)");
        assertTrue("live clock update", scrub.contains("elapsed.setText(clock(pos))"));
        assertTrue("live remaining", scrub.contains("remain.setText"));
        assertTrue("seeks on release", scrub.contains("onCommit("));
        assertTrue("commits via the service", scrub.contains("seekToAndSave"));
        assertTrue("stops the parent stealing the drag",
                m.contains("requestDisallowInterceptTouchEvent")
                        || v.contains("requestDisallowInterceptTouchEvent(true)"));
        // and the ticker leaves the bar alone mid-drag
        assertTrue("syncProgress respects a drag", m.contains("if (seek.isDragging()) return;"));
    }

    // ==================================== 6 · flush sheets on Now Playing

    @Test public void sheetsSitFlushWhereTheDockIsGone() throws Exception {
        String m = read(SRC + "MainActivity.java");
        // Round Z introduced miniDockHidden() to decide flush-vs-docked; the
        // polish pass removed the question and moved the clearance inside the
        // panel. Round AC moved it once more: the arithmetic lives in
        // SheetKit.show() and this class no longer keeps a copy of it.
        assertTrue("one presenter", m.contains("SheetKit.show("));
        assertFalse("no local flush helper", m.contains("private void padSheetFlush("));
        assertFalse("and no second inset reader", m.contains("private int navBarInsetOf("));
        assertFalse("the obsolete dock gate is gone", m.contains("miniDockHidden"));

        String kit = code(SRC + "SheetKit.java");
        String show = block(kit, "static AlertDialog show(final Activity a, LinearLayout panel, View header,",
                "static int navInset(");
        assertTrue("the window reaches the edge", show.contains("FLAG_LAYOUT_NO_LIMITS"));
        assertTrue("the inset is read from the dialog", show.contains("navInset(dialog)"));
        assertTrue("and padded inside the panel",
                show.contains("nav + dp(a, 16)"));
        assertTrue("preserving any horizontal padding the panel carries",
                show.contains("panel.getPaddingLeft()"));
        assertFalse("never as a window margin", show.contains("setMargins("));
    }

}
