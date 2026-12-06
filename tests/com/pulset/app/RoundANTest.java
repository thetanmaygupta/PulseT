package com.pulset.app;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Round AN: the top hairline, the two lingering sheets, the accent subtitle, and
 * the cold-start play state.
 *
 * <p>Source and resource assertions, as everywhere in this suite. Several of
 * these bugs are only observable on a device — a 1px window strip, a window
 * removed mid-animation, an audio-focus grant that lands late — so the guards
 * pin the code that makes the failure impossible rather than the symptom.
 */
public class RoundANTest {

    private static final String SRC = "src/com/pulset/app/";
    private static final String RES = "res/";

    private String read(String p) throws IOException {
        return new String(Files.readAllBytes(new java.io.File(p).toPath()),
                StandardCharsets.UTF_8);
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

    private String fn(String src, String header) {
        int i = src.indexOf(header);
        assertTrue(header + " exists", i >= 0);
        int j = src.indexOf("\n    }", i);
        return src.substring(i, j < 0 ? src.length() : j);
    }

    // ============================================ 1 · no hairline at y = 0

    /**
     * The window chrome is cleared in one place.
     *
     * <p>Four separate things can paint a 1dp line at the top of a device
     * window, and {@code setBackgroundDrawable(null)} addresses exactly one of
     * them: the decor's background, the content host's background, a decor
     * elevation shadow, and the platform's colorPrimaryDark strip that appears
     * when system-bar backgrounds are drawn behind a transparent status bar.
     * All four are now handled together, in the method that already owns window
     * setup.
     */
    @Test public void nothingPaintsTheTopEdge() throws IOException {
        String tm = code(SRC + "ThemeManager.java");
        String win = fn(tm, "static void applyToWindow(Activity a)");

        assertTrue("the decor background is cleared", win.contains("w.setBackgroundDrawable(null)"));
        assertTrue("and so is the decor view's own",
                win.contains("decor.setBackground(null)"));
        assertTrue("and the framework content host",
                win.contains("w.findViewById(android.R.id.content)"));
        assertTrue("and there is no elevation on the decor path",
                win.contains("decor.setElevation(0f)"));
        assertTrue("the status bar stays transparent there too",
                win.contains("w.setStatusBarColor(0x00000000)"));

        // the theme removes the SOURCE colours as well
        String themes = read(RES + "values/themes.xml").replaceAll("(?s)<!--.*?-->", "");
        assertTrue("colorPrimaryDark is the canvas",
                themes.contains("<item name=\"android:colorPrimaryDark\">@color/bg</item>"));
        assertTrue("no content overlay slot",
                themes.contains("<item name=\"android:windowContentOverlay\">@null</item>"));
        assertTrue("the overscroll edge glow is the canvas too",
                themes.contains("<item name=\"android:colorEdgeEffect\">@color/bg</item>"));
        assertTrue("a transparent status bar",
                themes.contains("<item name=\"android:statusBarColor\">@android:color/transparent</item>"));

        // and no layout draws a 1dp rule across the top of the root
        String main = read(RES + "layout/activity_main.xml").replaceAll("(?s)<!--.*?-->", "");
        assertFalse("no full-width 1dp view with a fill in the root layout",
                main.contains("android:layout_height=\"1dp\"\n")
                        && main.contains("android:background=\"#14FFFFFF\""));
    }

    // ================================= 2 · delete confirmation slides away

    /**
     * Deleting a playlist closes the sheet by sliding, THEN rebuilds the grid.
     *
     * <p>The order is the bug. It used to delete, dismiss outright and post a
     * rebuild — so on a large playlist the grid finished repainting behind a
     * panel that had not left yet, and the panel sat over the result.
     */
    @Test public void deletingAPlaylistClosesFirst() throws IOException {
        String b = code(SRC + "BrowsePage.java");

        String del = fn(b, "private void promptDeletePlaylist(");
        assertTrue("it deletes", del.contains("Playlists.delete(host, name)"));
        assertTrue("it closes by sliding", del.contains("closeSheetThen("));
        assertTrue("and rebuilds inside the close callback",
                del.contains("build();"));
        // the order: delete, close, rebuild
        assertTrue("delete before close",
                del.indexOf("Playlists.delete(") < del.indexOf("closeSheetThen("));
        assertTrue("close before rebuild",
                del.indexOf("closeSheetThen(") < del.indexOf("build();"));
        assertFalse("no bare dismiss in the delete path", del.contains("dismissSheet();"));
        assertFalse("and no posted rebuild racing the animation",
                del.contains("ui.post(this::build)"));

        // the page has the helper pair, and takeSheet() is the only place that
        // reads the field out
        String take = fn(b, "private android.app.AlertDialog takeSheet()");
        assertTrue("it clears the field", take.contains("playlistSheet = null"));
        assertTrue("the close path uses it", fn(b, "private void closeSheetThen(Runnable after)")
                .contains("SheetKit.close(takeSheet(), after)"));
    }

    /** The kit can find the panel it is asked to animate. */
    @Test public void theKitFindsItsPanel() throws IOException {
        String kit = code(SRC + "SheetKit.java");
        String panelOf = fn(kit, "private static View panelOf(AlertDialog dialog)");
        // SUPERSEDED (round 13): one level was enough only by assumption; the
        // walk is now explicit and depth-capped.
        assertTrue("it walks the chain", panelOf.contains("deepestSingleChild"));
        String walk = fn(kit, "private static View deepestSingleChild(ViewGroup g, int depth)");
        assertTrue("one child means keep going", walk.contains("getChildCount() != 1"));
        assertTrue("with a cap", walk.contains("depth > 6"));
    }

    // ================================== 3 · Show artist cannot linger

    /**
     * The artist tap closes the sheet, and the navigation cannot be dropped.
     *
     * <p>The sequencing was already right. What was NOT fixed is the second half:
     * {@code pushPage} returned outright while a page crossfade was running, and
     * a sheet's 180ms exit animation lands exactly in that ~140ms window. So the
     * panel closed and the artist page sometimes never opened — a dead tap that
     * looked like the sheet "staying".
     */
    @Test public void theArtistTapAlwaysLands() throws IOException {
        String m = code(SRC + "MainActivity.java");

        String open = fn(m, "private void openArtistOf(Track t)");
        assertTrue("the pill closes first",
                open.contains("closeSheetThen(() -> goToArtist(name))"));

        String push = fn(m, "private void pushPage(Page p)");
        assertTrue("a colliding push is deferred, not dropped",
                push.contains("pendingPush = p"));
        assertFalse("no silent return on a live transition",
                push.contains("if (p == null || transitioning) return;"));
        assertTrue("and the queue drains when the fade ends",
                m.contains("Page next = pendingPush;"));

        // the deferred push goes through the same main loop as everything else
        assertTrue("drained on the ui thread", m.contains("ui.post(() -> pushPage(next))"));
    }

    // ================================== 4 · the Updates subtitle

    /** The Updates subtitle carries the live accent, like the credit line below. */
    @Test public void theUpdatesSubtitleIsAccent() throws IOException {
        String s = code(SRC + "SettingsPage.java");

        String updates = fn(s, "private LinearLayout updatesRow()");
        assertTrue("the row asks for an accent subtitle", updates.contains(", true);"));

        // the flag reaches the subtitle's colour, and the colour is read live
        assertTrue("the overload takes the flag",
                s.contains("String title, String sub, boolean accentSub)"));
        assertTrue("the subtitle honours it",
                s.contains("s2.setTextColor(accentSub ? accentOf() : ThemeManager.text2(host))"));
        assertTrue("accentOf reads the manager",
                s.contains("private int accentOf() { return AccentManager.getAccentColor(host); }"));

        // the two-argument form still exists for the other badges
        assertTrue("four-arg form preserved", s.contains("return badgeRow(tileColor, iconColor, iconRes, title, sub, false);"));

        // and the whole tree is rebuilt on an accent change, so the colour cannot
        // go stale
        String hook = fn(s, "void onThemeChanged()");
        assertTrue("rows are rebuilt", hook.contains("content.removeAllViews()"));
        assertTrue("then re-added", hook.contains("buildAllRows()"));
    }

    // ====================== 5a · the queue header always shows real art

    /**
     * A decode that comes back null at the header's size still shows the cover.
     *
     * <p>THUMBS is keyed by (size, track), so a library scanned through
     * MediaStore can have covers decoded for the rows at 96px and nothing at
     * 144px, and {@code thumb()} can return null on a track whose artwork the
     * rows display perfectly. The header now falls back to whichever size the
     * cache already holds.
     */
    @Test public void theQueueHeaderFallsBackToAnyDecodedSize() throws IOException {
        String a = code(SRC + "AlbumArtHelper.java");
        String any = fn(a, "static Bitmap cachedAnySize(Track t)");
        assertTrue("it walks the cache", any.contains("THUMBS.snapshot()"));
        assertTrue("matching the track", any.contains("endsWith(suffix)"));
        assertTrue("skipping recycled bitmaps", any.contains("isRecycled()"));
        assertTrue("and preferring the widest", any.contains("b.getWidth() > best.getWidth()"));
        assertFalse("it decodes nothing", any.contains("decodeBytes"));

        String m = code(SRC + "MainActivity.java");
        String head = fn(m, "private void renderQueueHeader()");
        assertTrue("the header asks for the real size first",
                head.contains("AlbumArtHelper.thumb(this, t, HEADER_ART_PX)"));
        assertTrue("then falls back", head.contains("cachedAnySize(t)"));
        assertTrue("a hit is still tag-guarded", head.contains("key.equals(art.getTag())"));
        assertTrue("and the glyph only hides when art arrives",
                head.contains("fallback.setVisibility(View.GONE)"));
    }

    // ====================== 5b · the play state on a cold start

    /**
     * The service never claims to be playing before the player is.
     *
     * <p>{@code requestFocusAnd} is a synchronous decision with an asynchronous
     * effect: it runs its lambda only when focus is GRANTED. The old code set
     * {@code playing = true} outside that lambda, so a denial left the flag true
     * with silence behind it — and the transport showing pause for a track that
     * was not playing.
     */
    @Test public void theServiceNeverLiesAboutPlaying() throws IOException {
        String p = code(SRC + "PlayerService.java");

        // the setter is the one place the flag goes true
        String setter = fn(p, "private void setPlayingState(boolean isPlaying)");
        assertTrue("it sets the flag", setter.contains("playing = isPlaying"));
        assertTrue("starts the ticker", setter.contains("handler.post(ticker)"));
        assertTrue("refreshes the notification", setter.contains("updateNotification()"));
        assertTrue("and tells the UI", setter.contains("onPlayStateChanged(isPlaying)"));

        // There is no onPrepared() method: the listener is an inline lambda
        // inside playAt(). Anchor on the real code.
        int prep0 = p.indexOf("player.setOnPreparedListener(");
        assertTrue("the prepared listener exists", prep0 > 0);
        String prep = p.substring(prep0, p.indexOf("setOnCompletionListener", prep0));

        assertFalse("no premature playing = true", prep.contains("playing = true"));
        assertTrue("startWhenReady is cleared once it is consumed",
                prep.contains("startWhenReady = false"));
        assertTrue("the state is announced from inside the grant",
                prep.contains("setPlayingState(true)"));
        // and the start is inside the focus lambda, not beside it
        assertTrue("state follows the actual start",
                prep.indexOf("requestFocusAnd(") < prep.indexOf("setPlayingState(true)"));

        // no assignment to true survives anywhere in the service: every path
        // goes through setPlayingState()
        int total = 0;
        for (String line : p.split("\n")) {
            String t = line.trim();
            if (t.startsWith("//") || t.startsWith("*")) continue;
            if (t.contains("playing = true")) total++;
        }
        assertEquals("no direct assignment remains", 0, total);
    }

    /** The ticker reconciles the glyph with the player, every tick. */
    @Test public void theTickerReconcilesTheTransport() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String prog = fn(m, "private void updateProgress()");

        assertTrue("it reads the real state", prog.contains("service.isPlaying()"));
        assertTrue("and compares with what is drawn",
                prog.contains("glyphShowingPause != actuallyPlaying"));
        assertTrue("transport", prog.contains("setPlayGlyph(actuallyPlaying)"));
        assertTrue("mini player", prog.contains("renderMiniPlayGlyph(actuallyPlaying)"));

        // guarded, not unconditional: no per-tick image churn
        int at = prog.indexOf("glyphShowingPause != actuallyPlaying");
        int open = prog.indexOf('{', at);
        int close = prog.indexOf('}', open);
        String body = prog.substring(open, close);
        assertFalse("the guard actually guards", body.contains("} else"));
        assertTrue("the ticker is the caller",
                m.contains("private final Runnable ticker")
                        && m.contains("updateProgress();"));
    }
}
