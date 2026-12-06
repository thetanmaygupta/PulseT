package com.pulset.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Round AE: four polish fixes.
 *
 * <ol>
 *   <li>An interactive drag handle on every sheet — 48dp target, brighten on
 *       DOWN, 1:1 travel, backdrop fade, 72dp / 600px/s commit, 180ms out and
 *       160ms back.</li>
 *   <li>A live playback-speed gauge whose needle tracks the real speed and
 *       tints with the accent off 1.0×.</li>
 *   <li>A silent hold-to-scrub — muted for the whole gesture, restored on
 *       release.</li>
 *   <li>No action toasts anywhere in the app.</li>
 * </ol>
 */
public class RoundAETest {

    private static final String ROOT = "/home/user/PulseT/";
    private static final String SRC = ROOT + "src/com/pulset/app/";

    private static String read(String p) throws IOException {
        return new String(Files.readAllBytes(new File(p).toPath()), StandardCharsets.UTF_8);
    }

    private static String code(String p) throws IOException {
        String s = read(p);
        s = s.replaceAll("(?s)/\\*.*?\\*/", "");
        return s.replaceAll("(?m)//.*$", "");
    }

    private static String block(String hay, String from, String to) {
        int i = hay.indexOf(from);
        assertTrue("anchor not found: " + from, i >= 0);
        int j = hay.indexOf(to, i + from.length());
        assertTrue("end marker not found after " + from + ": " + to, j > i);
        return hay.substring(i, j);
    }

    // ============================================ 1 · the drag handle

    @Test public void theHandleHasARealTouchTarget() throws Exception {
        String k = code(SRC + "SheetKit.java");
        // 48dp tall, full width — the pill itself stays 36×4
        assertTrue("a 48dp touch band", k.contains("HANDLE_TOUCH_H = 48"));
        assertTrue("the pill is still a pill", k.contains("HANDLE_W = 36"));
        assertTrue("and still 4dp", k.contains("HANDLE_H = 4"));

        // the bar is the view that is actually touchable
        assertTrue("the bar is clickable", k.contains("bar.setClickable(true)"));

        // the pill is drawn by the bar, not by a background drawable
        assertTrue("painted in dispatchDraw", k.contains("protected void dispatchDraw(Canvas c)"));
        assertTrue("a rounded rect, not a Drawable", k.contains("c.drawRoundRect("));
    }

    @Test public void theHandleBrightensUnderTheFinger() throws Exception {
        String k = code(SRC + "SheetKit.java");
        assertTrue("the pressed colour is the specified one",
                k.contains("HANDLE_COLOR_ACTIVE = 0x66FFFFFF"));
        assertTrue("and the rest colour is retained",
                k.contains("HANDLE_COLOR = 0xFF484852"));

        String drag = block(k, "static final class DragGesture implements View.OnTouchListener {",
                "private static boolean atTop(View panel)");
        // DOWN, not MOVE — the affordance acknowledges the finger immediately
        String down = block(drag, "case MotionEvent.ACTION_DOWN:", "case MotionEvent.ACTION_MOVE:");
        assertTrue("brightens on touch-down", down.contains("bar.setHandlePressed(true)"));
        assertTrue("and un-brightens on release",
                drag.contains("bar.setHandlePressed(false)"));
    }

    @Test public void theSheetFollowsTheFingerOneToOne() throws Exception {
        String k = code(SRC + "SheetKit.java");
        String drag = block(k, "static final class DragGesture implements View.OnTouchListener {",
                "private static boolean atTop(View panel)");
        // exactly the finger's travel, clamped at zero, with no damping factor
        assertTrue("1:1 translation", drag.contains("panel.setTranslationY(travel)"));
        assertTrue("clamped so it cannot detach upwards",
                drag.contains("float travel = Math.max(0f, dy);"));
        assertFalse("no rubber-banding multiplier", drag.contains("travel * 0.5f"));
    }

    @Test public void theBackdropFadesWithTheSheet() throws Exception {
        String k = code(SRC + "SheetKit.java");
        String drag = block(k, "static final class DragGesture implements View.OnTouchListener {",
                "private static boolean atTop(View panel)");
        assertTrue("the move handler fades", drag.contains("fadeBackdrop(travel)"));
        assertTrue("the fade reads the real window dim first",
                drag.contains("if (lp.dimAmount > 0f) backdropBase = lp.dimAmount;"));
        assertTrue("and softens it proportionally",
                drag.contains("backdropBase * (1f - 0.75f * t)"));

        // the animation frames must drive it too, or it snaps while the panel slides
        String spring = block(k, "private static void springBack(View panel, final DragGesture g) {",
                "private static void dismiss(");
        assertTrue("the return animates the dim", spring.contains("setUpdateListener"));
        assertTrue("and lands exactly on the base", spring.contains("g.setDim(base)"));
    }

    @Test public void theDragCommitsAtSeventyTwoDpOrSixHundred() throws Exception {
        String k = code(SRC + "SheetKit.java");
        assertTrue("72dp", k.contains("DISMISS_SLOP = 72"));
        assertTrue("600px/s", k.contains("FLING_VELOCITY = 600"));
        assertFalse("the old thresholds are gone",
                k.contains("DISMISS_SLOP = 80") || k.contains("FLING_VELOCITY = 900"));

        String drag = block(k, "static final class DragGesture implements View.OnTouchListener {",
                "private static boolean atTop(View panel)");
        assertTrue("either commits", drag.contains("dy > dismissPx || velocity > FLING_VELOCITY"));
    }

    @Test public void theDismissAndReturnUseTheStatedTimings() throws Exception {
        String k = code(SRC + "SheetKit.java");
        assertTrue("out is 180ms", k.contains("DISMISS_MS = 180"));
        assertTrue("back is 160ms", k.contains("RETURN_MS = 160"));

        String spring = block(k, "private static void springBack(View panel, final DragGesture g) {",
                "private static void dismiss(");
        assertTrue("back decelerates", spring.contains("new DecelerateInterpolator()"));
        assertTrue("at the return duration", spring.contains("setDuration(RETURN_MS)"));

        String dism = block(k, "private static void dismiss(final AlertDialog dialog, View panel,",
                "static int dp(Activity a, float v) {");
        assertTrue("out accelerates", dism.contains("new AccelerateInterpolator()"));
        assertTrue("at the dismiss duration", dism.contains("setDuration(DISMISS_MS)"));
    }

    @Test public void everySheetRoutesTheGestureThroughTheKit() throws Exception {
        String k = code(SRC + "SheetKit.java");
        String show = block(k, "static AlertDialog show(final Activity a, LinearLayout panel, View header,",
                "static int navInset(");
        assertTrue("the presenter attaches it", show.contains("attachDragToDismiss(a, dialog, panel, onClose)"));

        String attach = block(k, "static void attachDragToDismiss(final Activity a,",
                "private static HandleBar findHandleBar(");
        assertTrue("the handle is a drag target", attach.contains("bar.setOnTouchListener(onBar)"));
        assertTrue("the header is one too", attach.contains("setDrag(onHeader)"));
        assertTrue("and the panel is the fallback", attach.contains("setDrag(onPanel)"));
    }

    /**
     * The old panel listener was effectively dead code: a ViewGroup that does
     * not consume DOWN never receives the MOVE events, so the "fallback" drag
     * only ever worked where a list happened to forward the stream. This pins
     * the interception route in place so it cannot regress to a listener.
     */
    @Test public void thePanelInterceptsRatherThanListening() throws Exception {
        String k = code(SRC + "SheetKit.java");
        assertTrue("a panel that can intercept", k.contains("static final class SheetPanel extends LinearLayout"));
        assertTrue("hooked on intercept",
                k.contains("public boolean onInterceptTouchEvent(MotionEvent e)"));
        assertTrue("the drag runs from there", k.contains("return drag.onTouch(this, e);"));
        assertTrue("the panel factory builds one", k.contains("SheetPanel col = new SheetPanel(a);"));
        assertFalse("no dead listener on the panel",
                k.contains("panel.setOnTouchListener(onPanel)"));
    }

    @Test public void theDragIsGatedByTheScrollPosition() throws Exception {
        String k = code(SRC + "SheetKit.java");
        String drag = block(k, "static final class DragGesture implements View.OnTouchListener {",
                "private static boolean atTop(View panel)");
        // a list that is scrolled down owns the gesture; the handle never does
        assertTrue("the gate exists", drag.contains("eligible = fromBar || atTop(panel)"));
        // ...and the gate must recognise BOTH kinds of scroller. Playing Next and
        // Add songs put a ListView in the body, and a ListView the ScrollView
        // lookup did not know about would report "at the top" forever — so a
        // downward drag on a scrolled queue would move the sheet, not the list.
        String gate = block(k, "private static boolean atTop(View panel) {",
                "private static View findScroller(View v) {");
        assertTrue("the gate reads a scroller", gate.contains("findScroller(panel)"));
        assertTrue("and knows a ListView can be scrolled",
                gate.contains("canScrollVertically(-1)"));
        String finder = block(k, "private static View findScroller(View v) {",
                "private static void springBack");
        assertTrue("the lookup covers ListViews",
                finder.contains("android.widget.AbsListView"));
    }

    @Test public void twoTouchesCannotShareOneGestureState() throws Exception {
        String k = code(SRC + "SheetKit.java");
        String attach = block(k, "static void attachDragToDismiss(final Activity a,",
                "private static HandleBar findHandleBar(");
        // one instance per target — a shared listener re-bases downY mid-drag
        assertTrue("a gesture for the bar", attach.contains("new DragGesture(a, dialog, panel, bar,"));
        assertTrue("one for the header", attach.contains("new DragGesture(a, dialog, panel, bar,"));
        assertTrue("one for the panel",
                attach.contains("new DragGesture(a, dialog, panel, null,"));
    }

    // ============================================ 2 · the speed gauge

    @Test public void theSpeedGlyphIsADynamicGauge() throws Exception {
        String g = code(SRC + "SpeedGaugeView.java");
        assertTrue("it is a view", g.contains("final class SpeedGaugeView extends View"));
        assertTrue("with a known floor", g.contains("MIN_SPEED = 0.5f"));
        assertTrue("and ceiling", g.contains("MAX_SPEED = 2.0f"));
        // 270 degrees of dial
        assertTrue("a 270° sweep", g.contains("SWEEP = 270f"));

        // the needle angle is derived, not a set of baked sprites
        assertTrue("the angle is a function of speed",
                g.contains("(s - MIN_SPEED) / (MAX_SPEED - MIN_SPEED)"));
        assertTrue("and is drawn", g.contains("c.drawPath(needle, needlePaint)"));
    }

    @Test public void theNeedleTintsWithTheAccentOffNormalSpeed() throws Exception {
        String g = code(SRC + "SpeedGaugeView.java");
        assertTrue("1.0× reads as a plain icon",
                g.contains("Math.abs(speed - 1f) > 0.01f"));
        assertTrue("and the needle takes the accent", g.contains("needlePaint.setColor(isActive() ? accent : NEEDLE_REST)"));
        assertTrue("the accent is supplied by the caller", g.contains("void setAccent(int color)"));
        // the dial must NOT tint, or the glyph changes identity at 15dp
        assertTrue("the dial keeps its own colour", g.contains("dialPaint.setColor(DIAL)"));
    }

    @Test public void theTrackOptionsRowUpdatesLive() throws Exception {
        String m = code(SRC + "MainActivity.java");
        assertTrue("the row type can be repainted in place",
                m.contains("static final class SheetRow extends LinearLayout"));
        assertTrue("it keeps its value pill", m.contains("row.pill = pill;"));
        assertTrue("and its gauge", m.contains("row.gauge = g;"));

        // the static ic_speed glyph is hidden when the gauge takes the box
        assertTrue("the static vector steps aside",
                m.contains("iconRes == R.drawable.ic_speed ? View.GONE : View.VISIBLE"));

        // the gauge occupies the SAME 22dp box as every other glyph
        assertTrue("same icon box", m.contains("dp(SHEET_ICON_GLYPH), dp(SHEET_ICON_GLYPH)"));
    }

    @Test public void theSpeedSheetStaysOpenAndRefreshesTheRow() throws Exception {
        String m = code(SRC + "MainActivity.java");
        String sheet = block(m, "private void showSpeedSheet(final SheetRow liveRow) {",
                "private void showSleepSheet() {");
        // no more dismiss-and-reopen: that destroyed the row before it could repaint
        assertFalse("does not dismiss on tap", sheet.contains("dismissSheet();"));
        assertTrue("it repaints the row", sheet.contains("liveRow.setValue(formatSpeed(s))"));
        assertTrue("and moves the needle", sheet.contains("liveRow.setGaugeSpeed(s)"));
        assertTrue("all chips repaint, not just the tapped one",
                sheet.contains("paintChip(chips.get(k), speeds[k], s)"));

        // the row hands itself in
        assertTrue("Track Options passes its own row",
                m.contains("speedRow.setOnClickListener(v -> showSpeedSheet(speedRow))"));
    }

    @Test public void theChipsCanRepaintWithoutRebuilding() throws Exception {
        String m = code(SRC + "MainActivity.java");
        assertTrue("a dedicated repaint", m.contains("private void paintChip(TextView t, float chipSpeed,"));
        String chip = block(m, "private TextView sheetChip(String label, boolean active, Runnable onClick) {",
                "private void paintChip(");
        assertTrue("a chip without a listener is legal", chip.contains("if (onClick != null)"));
    }

    // ============================================ 3 · the silent scrub

    @Test public void scrubbingSilencesThePlayer() throws Exception {
        String p = code(SRC + "PlayerService.java");
        assertTrue("a mute for the gesture", p.contains("void setScrubMuted(boolean muted)"));
        assertTrue("which zeroes the player", p.contains("player.setVolume(0f, 0f)"));
        assertTrue("and restores it with replayGainScale", p.contains("player.setVolume(rg, rg)"));
    }

    @Test public void theMuteSurvivesTheOtherVolumeWriters() throws Exception {
        String p = code(SRC + "PlayerService.java");
        // the sleep fade, the speed reapply and the crossfade all write volume;
        // each has to respect the gesture or the mute lasts one frame
        assertTrue("the sleep fade checks it", p.contains("playing && !scrubMuted"));
        assertTrue("the speed reapply checks it", p.contains("if (scrubMuted) volume = 0f;"));
        assertTrue("the crossfade fade-in checks it", p.contains("scrubMuted ? 0f : replayGainScale()"));

        // and the flag is a field, not a local, or it could not be shared
        assertTrue("it is state", p.contains("private boolean scrubMuted;"));
    }

    @Test public void theHoldMutesAndTheReleaseUnmutes() throws Exception {
        String m = code(SRC + "MainActivity.java");
        String scrub = block(m, "private void wireHoldToSeek(", "private void showOutputSheet()");
        assertTrue("mutes when the scrub begins", scrub.contains("svc.setScrubMuted(true)"));
        assertTrue("unmutes when it ends", scrub.contains("service.setScrubMuted(false)"));

        // the seek must be committed before the volume returns, or the tail of
        // the old position is audible as a burst
        int seek = scrub.indexOf("seekToAndSave(scrubStartMs + scrubDeltaMs)");
        int unmute = scrub.indexOf("service.setScrubMuted(false)");
        assertTrue("the seek lands first, then the sound", seek >= 0 && unmute > seek);
    }

    // ============================================ 4 · no action toasts

    @Test public void noUserActionRaisesAToast() throws Exception {
        // The four action confirmations the brief names, plus every other place
        // a toast was used to confirm something the UI already shows.
        String m = code(SRC + "MainActivity.java");
        assertFalse("favourite no longer pops", m.contains("Added to liked"));
        assertFalse("nor does un-favouriting", m.contains("Removed from liked"));
        assertFalse("sleep timer is visible on the chip",
                m.contains("Sleeping in "));
        assertFalse("stop-after is visible in the row", m.contains("Will stop after this track"));
        assertFalse("adding to a playlist is visible in the list", m.contains("Added to \" + name"));
        assertFalse("creating one likewise", m.contains("Created \" + name"));
        assertFalse("scanning announces itself elsewhere", m.contains("Scanning library\\u2026"));

        String s = code(SRC + "SettingsPage.java");
        // Round AE turned refreshWithToast() into a silent repaint. v1.0 went
        // further and deleted it: five call sites were still passing a message
        // string to a method that ignored it, which reads exactly like a toast
        // that still exists. The call sites use refreshRowsQuietly() directly.
        assertFalse("the wrapper is gone", s.contains("refreshWithToast"));
        assertTrue("the repaint is not", s.contains("refreshRowsQuietly();"));

        String e = code(SRC + "EqualizerPage.java");
        assertFalse("the EQ pill confirms itself", e.contains("\"Equalizer on\" : \"Equalizer off\""));
        assertFalse("and the limiter too", e.contains("\"Limiter on\" : \"Limiter off\""));
    }

    /**
     * The helper must survive. Callers still reference it, and the failure paths
     * (no file manager installed, a folder with no audio) legitimately still use
     * it — those are not confirmations of an action the screen already shows,
     * they report that an attempt failed. Removing the method would mean
     * silently swallowing those.
     */
    @Test public void theToastHelperSurvivesForFailures() throws Exception {
        String m = code(SRC + "MainActivity.java");
        assertTrue("the helper is still there", m.contains("private void toast(String msg)"));
        assertTrue("and failure paths still report",
                m.contains("No music found") || m.contains("No file manager found"));
    }

    /**
     * The brief's floor: no ACTION path may toast. These are the specific
     * controls it names, checked at their call sites rather than by grepping for
     * the word "toast", so a legitimate failure message does not fail the build.
     */
    @Test public void theNamedControlsAreSilent() throws Exception {
        String m = code(SRC + "MainActivity.java");

        // Repeat: the glyph carries the state change, so no toast may fire here.
        // The block used to end at the sleep-timer listener; sleep is no longer on
        // the transport row, so it ends at the queue button's listener instead.
        String rep = block(m, "findViewById(R.id.btnRepeat).setOnClickListener(v -> {",
                "findViewById(R.id.btnQueue)");
        assertFalse("repeat is silent", rep.contains("toast("));

        // Refresh inside Playing through.
        String out = block(m, "private void showOutputSheet()", "private AlertDialog sheetDialog;");
        assertFalse("refresh is silent", out.contains("toast("));

        // The speed chips.
        String speed = block(m, "private void showSpeedSheet(final SheetRow liveRow) {",
                "private void showSleepSheet() {");
        assertFalse("speed selection is silent", speed.contains("toast("));
    }
}
