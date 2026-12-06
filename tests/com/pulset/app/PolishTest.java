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
 * The alignment and polish pass: capsule fill, sheet row grid, flush sheets,
 * the BrowsePage hairline and title ellipsis, and the output label.
 */
public class PolishTest {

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

    private static String block(String hay, String from, String to) {
        int i = hay.indexOf(from);
        assertTrue("anchor not found: " + from, i >= 0);
        int j = hay.indexOf(to, i + from.length());
        assertTrue("end marker not found after " + from + ": " + to, j > i);
        return hay.substring(i, j);
    }

    private static int count(String hay, String needle) {
        int n = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    // ================================================== 1 · the capsule fill

    /**
     * SUPERSEDED, twice over.
     *
     * This started as the fix for a bar whose accent fill never drew: the track
     * was a LayerDrawable, ProgressBar pushes the level through
     * findDrawableByLayerId(android.R.id.progress), and an untagged layer never
     * received one, so a level-0 ClipDrawable rendered nothing.
     *
     * Round AC deleted the whole mechanism. There is no LayerDrawable, no
     * ClipDrawable and no layer ids to get wrong — MiniProgressView draws the
     * track and the fill as two rounded rectangles and scales the fill's right
     * edge by the fraction. What is worth asserting now is that the drawn fill
     * actually tracks the fraction, because that is the only thing that can
     * break.
     */
    @Test
    public void theCapsuleFillIsDrawnFromTheFraction() throws IOException {
        String v = code(SRC + "MiniProgressView.java");
        String draw = block(v, "protected void onDraw(Canvas canvas) {", "public boolean onTouchEvent(");
        assertTrue("the track is drawn first", draw.contains("canvas.drawRoundRect(line, r, r, trackPaint)"));
        assertTrue("the fill is scaled by the fraction", draw.contains("w * fraction"));
        assertTrue("a zero fraction draws no fill", draw.contains("if (fraction <= 0f) return;"));
        assertTrue("the fill is drawn too", draw.contains("canvas.drawRoundRect(line, r, r, fillPaint)"));
        assertFalse("no ClipDrawable to leave at level 0", v.contains("ClipDrawable"));
        assertFalse("and no layer ids to mistag", v.contains("R.id.progress"));

        String m = code(SRC + "MiniPlayer.java");
        assertFalse("the LayerDrawable builder is gone", m.contains("trackDrawable("));
    }

    /** SUPERSEDED. The clip geometry moved into MiniProgressView's own paints. */
    @Test
    public void theCapsuleLineIsThreePointFiveDpRounded() throws IOException {
        String v = code(SRC + "MiniProgressView.java");
        assertTrue("the line is 3.5dp", v.contains("LINE_DP = 3.5f"));
        assertTrue("26FFFFFF remainder", v.contains("TRACK_COLOR = 0x26FFFFFF"));
        // TRUE half-round ends: the radius is half the thickness, so the caps
        // are semicircles rather than the old 2dp on a 3dp line
        String draw = block(v, "protected void onDraw(Canvas canvas) {", "public boolean onTouchEvent(");
        assertTrue("radius is half the line", draw.contains("float r = Math.min(lineH / 2f, w / 2f)"));
        assertTrue("the line is centred in the touch target",
                draw.contains("Math.round((h - lineH) / 2f)"));
        // a visible minimum so 1% does not dissolve into a sliver
        assertTrue("a floor on the drawn fill", draw.contains("Math.max(w * fraction, lineH)"));
    }

    /** SUPERSEDED. accent() sets a paint colour now instead of rebuilding a drawable. */
    @Test
    public void everyAccentChangeRepaintsTheTrack() throws IOException {
        String m = code(SRC + "MiniPlayer.java");
        String accent = block(m, "MiniPlayer accent(int color) {", "MiniPlayer onClick(");
        assertTrue("accent() reaches the view", accent.contains("seek.setAccent(color)"));

        String v = code(SRC + "MiniProgressView.java");
        String set = block(v, "public void setAccent(int color) {", "public void setFraction(");
        assertTrue("the paint is recoloured", set.contains("fillPaint.setColor(color)"));
        assertTrue("and the view repaints", set.contains("invalidate()"));

        // the constructor paints a visible default, so the bar is never blank
        String ctor = block(v, "public MiniProgressView(Context c, AttributeSet attrs) {", "public void setAccent(");
        assertTrue("starts on the default accent",
                ctor.contains("fillPaint.setColor(AccentManager.DEFAULT)"));
    }

    // ================================================== 2 · the sheet row grid

    @Test
    public void everyGroupedRowIsFiftyTwoDpTall() throws IOException {
        String m = code(SRC + "MainActivity.java");
        assertTrue("one row height constant", m.contains("private static final int SHEET_ROW_H = 52"));
        String row = block(m, "private SheetRow sheetRow(int iconRes", "private View sheetDivider()");
        assertTrue("rows use it",
                row.contains("dp(SHEET_ROW_H)"));
        assertFalse("no stray literal height", row.contains("dp(52)"));
        assertTrue("centred vertically", row.contains("Gravity.CENTER_VERTICAL"));
    }

    @Test
    public void theIconColumnIsFixedAndUniform() throws IOException {
        String m = code(SRC + "MainActivity.java");
        assertTrue("22dp icon box", m.contains("SHEET_ICON_BOX = 22"));
        assertTrue("uniform 15dp glyph", m.contains("SHEET_ICON_GLYPH = 15"));
        assertTrue("14dp gap before the label", m.contains("SHEET_ICON_GAP = 14"));

        String row = block(m, "private SheetRow sheetRow(int iconRes", "private View sheetDivider()");
        // the glyph lives in a fixed box, centred inside it, so four different
        // viewBoxes share one left edge and one optical size
        assertTrue("a container box", row.contains("FrameLayout box = new android.widget.FrameLayout(this)"));
        assertTrue("sized from the constant", row.contains("dp(SHEET_ICON_BOX), dp(SHEET_ICON_BOX)"));
        assertTrue("glyph centred in the box", row.contains("ilp.gravity = android.view.Gravity.CENTER"));
        assertTrue("glyph sized from the constant",
                row.contains("dp(SHEET_ICON_GLYPH), dp(SHEET_ICON_GLYPH)"));
        assertTrue("the gap is on the container", row.contains("blp.rightMargin = dp(SHEET_ICON_GAP)"));
        assertFalse("the label is no longer offset by a bare margin",
                row.contains("ilp.rightMargin"));
    }

    @Test
    public void theDividerStartsAtTheLabelColumn() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String div = block(m, "private View sheetDivider() {", "private void showTrackSheet(");
        // 14 + 22 + 14 = 50dp, written as the sum so it cannot drift from the
        // constants above it
        assertTrue("divider inset is derived, not a literal",
                div.contains("dp(14 + SHEET_ICON_BOX + SHEET_ICON_GAP)"));
        assertFalse("no leftover 44dp literal", div.contains("dp(44)"));
    }

    @Test
    public void theChevronHasAFixedBoxSoItAlignsAcrossRows() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String row = block(m, "private SheetRow sheetRow(int iconRes", "private View sheetDivider()");
        assertTrue("chevron gets an explicit 12dp box", row.contains("dp(12), ViewGroup.LayoutParams.MATCH_PARENT"));
        assertTrue("and is centred in it", row.contains("chevron.setGravity(android.view.Gravity.CENTER_VERTICAL)"));
    }

    // ================================================== 3 · flush sheets

    /**
     * SUPERSEDED. This used to count three calls to padSheetFlush() in
     * MainActivity. Round AC moved the flush arithmetic into SheetKit.show(),
     * which is the only presenter left — so what matters now is that every
     * entry point goes through it and that no local copy of the arithmetic
     * survives.
     */
    @Test
    public void everySheetPresenterGoesThroughTheKit() throws IOException {
        // read raw: the anchors below are signatures, but the "no local copy"
        // assertions would pass vacuously against a comment-stripped file
        String m = read(SRC + "MainActivity.java");
        // four: the ••• sheet's builder, showSheet, the pinned-header presenter,
        // and the track sheet that the builder hands to it
        // SIX: the original four plus Playing Next and Add songs, both of which
        // hand their panel to the same presenter.
        // SIX real call sites. The Updates sheet presents from SettingsPage, which
        // goes through the same kit from its own file. Counted on code with javadoc
        // stripped, because a /* */ block mentioning SheetKit.show() would
        // otherwise inflate this the moment anyone documents it.
        String noJavadoc = m.replaceAll("(?s)/\\*.*?\\*/", "");
        assertEquals("six presenters", 6, count(noJavadoc, "SheetKit.show("));
        assertTrue("showTrackSheet", m.contains("private void showTrackSheet(LinearLayout panel)"));
        assertTrue("showSheet", m.contains("private void showSheet(LinearLayout col, float heightPct)"));
        assertTrue("the pinned one", m.contains("private void showSheetWithPinnedHeader("));

        assertFalse("no local flush arithmetic left", m.contains("padSheetFlush("));
        assertFalse("and no second nav-inset reader", m.contains("navBarInsetOf("));

        String s2 = read(SRC + "SettingsPage.java");
        assertTrue("Settings presents through the kit", s2.contains("SheetKit.show("));
        assertFalse("with no dead flush flag to pass",
                s2.contains("presentSheet(LinearLayout panel, boolean flush)"));
        assertFalse("and no call site still passes one",
                s2.contains("presentSheet(panel, true)") || s2.contains("presentSheet(col, true)"));
    }

    /** SUPERSEDED. The arithmetic moved; this now asserts it where it lives. */
    @Test
    public void theFlushPaddingGoesInsideThePanel() throws IOException {
        String k = code(SRC + "SheetKit.java");
        String show = block(k, "static AlertDialog show(final Activity a, LinearLayout panel, View header,",
                "static int navInset(");
        assertTrue("reads the live nav inset", show.contains("navInset(dialog)"));
        assertTrue("adds 16dp under the last row", show.contains("nav + dp(a, 16)"));
        assertTrue("as padding on the panel itself", show.contains("panel.setPadding("));
        assertTrue("the window margin is zeroed",
                show.contains("setPadding(0, 0, 0, 0)"));
        assertFalse("never as a window margin", show.contains("setMargins"));
        // FLAG_LAYOUT_NO_LIMITS is what lets the window reach past the navbar
        assertTrue("full-bleed window", show.contains("FLAG_LAYOUT_NO_LIMITS"));

        String inset = block(k, "static int navInset(AlertDialog dialog) {", "static void attachDragToDismiss(");
        assertTrue("read from the dialog's own decor",
                inset.contains("getRootWindowInsets()"));
        assertTrue("and clamped at zero", inset.contains("Math.max(0,"));
    }

    @Test
    public void theDockNoLongerDecidesHowFarASheetReaches() throws IOException {
        // The old rule let the capsule shorten a sheet. Every sheet is flush now,
        // so that test has no callers and must not linger as a second answer.
        String m = code(SRC + "MainActivity.java");
        assertFalse("the obsolete helper is gone", m.contains("miniDockHidden"));
        assertFalse("and nothing still branches on it", m.contains("boolean flush ="));
    }

    /** SUPERSEDED. Settings has no inset code of its own any more. */
    @Test
    public void theSettingsSheetsAreFlushToo() throws IOException {
        String s = code(SRC + "SettingsPage.java");
        String present = block(s, "private void presentSheet(LinearLayout panel)", "private void dismissSheet()");
        assertTrue("presents through the kit", present.contains("SheetKit.show("));
        assertFalse("and does not read the inset itself",
                present.contains("getSystemWindowInsetBottom()"));
        assertTrue("the surface still comes from the kit",
                s.contains("SheetKit.surface(host)"));
    }

    // ================================================== 3b · pinned headers

    @Test
    public void theListSheetsPinTheirHeader() throws IOException {
        String m = code(SRC + "MainActivity.java");
        assertTrue("a pinned-header presenter exists",
                m.contains("private void showSheetWithPinnedHeader(LinearLayout panel, View header,"));

        String pinned = block(m, "private void showSheetWithPinnedHeader(LinearLayout panel, View header,",
                "private void dismissSheet()");
        // The header/rows split moved into the kit: the presenter hands it both
        // and the kit puts the header outside the ScrollView.
        assertTrue("it delegates the split", pinned.contains("SheetKit.show(this, panel, header, rows,"));

        String k = code(SRC + "SheetKit.java");
        String show = block(k, "static AlertDialog show(final Activity a, LinearLayout panel, View header,",
                "static int navInset(");
        assertTrue("header goes on the panel, not in the scroller",
                show.contains("panel.addView(header,"));
        assertTrue("only rows enter the scroller", show.contains("sc.addView(rows,"));
        assertTrue("the list takes the remaining height", show.contains("0, 1f)"));

        // the two sheets that can overflow a sheet now use it
        assertTrue("Show artist uses it",
                m.contains("showSheetWithPinnedHeader(panel, head, rows, 0.5f)"));
        assertTrue("Add to Playlist uses it",
                m.contains("showSheetWithPinnedHeader(panel, head, rows, 0.6f)"));
    }

    // ================================================== 4 · hairline + ellipsis

    @Test
    public void theBrowseTitleUsesASingleEllipsis() throws IOException {
        String x = xml(RES + "layout/activity_browse.xml");
        String title = block(x, "android:id=\"@+id/browseTitle\"", "/>");
        assertTrue("single line", title.contains("android:singleLine=\"true\""));
        assertTrue("ellipsized at the end", title.contains("android:ellipsize=\"end\""));
        // a marquee on a title that fits never starts, and the TextView then
        // clips mid-word onto the dots it already drew
        assertFalse("no marquee", title.contains("ellipsize=\"marquee\""));
        assertFalse("no marquee repeat", title.contains("marqueeRepeatLimit"));
    }

    @Test
    public void noWindowOverlayOrRootStrokeOnTheBrowsePage() throws IOException {
        // the framework's content-overlay slot is the only thing that can paint
        // a 1dp band at y = 0 that is not a child of the layout
        String theme = xml(RES + "values/themes.xml");
        assertTrue("windowContentOverlay is null",
                theme.contains("<item name=\"android:windowContentOverlay\">@null</item>"));

        String x = xml(RES + "layout/activity_browse.xml");
        assertTrue("root has no foreground", x.contains("android:foreground=\"@null\""));
        assertFalse("no stroke on the root", x.contains("android:layout_marginTop=\"-1dp\""));
    }

    // ================================================== 5 · the output label

    @Test
    public void theUsbRouteDoesNotRepeatItself() throws IOException {
        String o = code(SRC + "OutputDevices.java");
        // TYPE_USB_HEADSET appears twice: once in the route-priority switch and
        // once in describe(). Anchor on the surrounding describe() context so
        // the slice is the detail-string builder, not the priority table.
        String desc = block(o, "private static OutputDevices describe(", "private static OutputDevices speaker(");
        String usb = block(desc, "case AudioDeviceInfo.TYPE_USB_HEADSET:", "case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:");
        assertFalse("no redundant \"USB audio\" prefix", usb.contains("USB audio"));
        // SUPERSEDED. The detail used to carry the sample rate, so a USB line
        // read "JadeAudio JA11 · 48 kHz · USB DAC · 48%". The rate is a property
        // of the stream, not the device, and it pushed the product name into
        // ellipsis. The detail is now the route alone.
        assertFalse("the sample rate is gone from the line", usb.contains("khz(sr)"));
        assertTrue("route still named", usb.contains("\"USB DAC\""));
        assertTrue("the product name is stripped of the framework prefix",
                usb.contains("usbProduct(product)"));

        String strip = block(o, "static String usbProduct(String product) {", "static String khz(int hz)");
        assertTrue("handles \"USB-Audio - \"", strip.contains("\"USB-Audio - \""));
        assertTrue("handles \"USB-Audio \"", strip.contains("\"USB-Audio \""));
        assertTrue("falls back to the bare route", strip.contains("return \"USB DAC\""));

        // The rendered line is now exactly three fields, so the worst case is
        // "JadeAudio JA11 · USB DAC · 100%" — the label the brief specifies.
        String worst = "JadeAudio JA11" + " \u00B7 " + "USB DAC" + " \u00B7 " + "100%";
        assertEquals("one mention of the route", 1, count(worst, "USB"));
        assertEquals("and it ends in the percentage the eye is tracking",
                "100%", worst.substring(worst.lastIndexOf(' ') + 1));
    }

    @Test
    public void everyRouteReportsItsVolume() throws IOException {
        String o = code(SRC + "OutputDevices.java");
        String live = block(o, "String liveDetail(Context ctx)", "static int volumePercent(");
        // the speaker-only guard is what hid the volume on the DAC
        assertFalse("no speaker-only branch", live.contains("if (kind != SPEAKER)"));
        assertTrue("volume folded in for every route", live.contains("pct + \"%\""));
        assertTrue("and the percentage comes last", live.contains("detail + \" \\u00B7 \" + pct"));
    }

    @Test
    public void theOutputLineEllipsizesInTheMiddle() throws IOException {
        // "JadeAudio JA11 · 48 kHz · USB DAC · 48%" with ellipsize="end" loses
        // the trailing percentage — the one figure that moves while you watch.
        String x = xml(RES + "layout/activity_main.xml");
        String out = block(x, "android:id=\"@+id/txtOutput\"", "/>");
        assertTrue("middle ellipsis", out.contains("android:ellipsize=\"middle\""));
        assertTrue("single line", out.contains("android:singleLine=\"true\""));
    }

    // ================================================== 5b · the cover art

    @Test
    public void theCoverIsCentreCroppedAndClipped() throws IOException {
        String x = xml(RES + "layout/activity_main.xml");
        String cover = block(x, "android:id=\"@+id/imgArt\"", "/>");
        assertTrue("CENTER_CROP", cover.contains("android:scaleType=\"centerCrop\""));
        assertTrue("matches the card", cover.contains("android:layout_width=\"match_parent\"")
                && cover.contains("android:layout_height=\"match_parent\""));
        assertTrue("clipped to its outline", cover.contains("android:clipToOutline=\"true\""));

        String m = code(SRC + "MainActivity.java");
        assertTrue("16dp radius", m.contains("final float radius = dp(16)"));
    }
}
