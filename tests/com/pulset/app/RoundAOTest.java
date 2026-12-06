package com.pulset.app;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertTrue;

/**
 * Round AO: sheet-token isolation for chained sheets, cold-launch transport
 * and mini-player sync, dynamic Updates subtitle refresh, and Playing Next
 * header cover binding inside the dialog window.
 */
public class RoundAOTest {

    private static final String SRC = "src/com/pulset/app/";

    private String code(String p) throws IOException {
        String s = new String(Files.readAllBytes(new java.io.File(p).toPath()),
                StandardCharsets.UTF_8).replaceAll("(?s)/\\*.*?\\*/", "");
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

    @Test public void chainedSheetsCannotClearNewerDialogs() throws IOException {
        String m = code(SRC + "MainActivity.java");
        assertTrue("MainActivity tracks sheetToken", m.contains("private int sheetToken;"));
        String pinned = fn(m, "private void showSheetWithPinnedHeader(");
        assertTrue("MainActivity pinned sheet guards onClose with token",
                pinned.contains("if (sheetToken == token) sheetDialog = null;"));

        String b = code(SRC + "BrowsePage.java");
        assertTrue("BrowsePage tracks sheetToken", b.contains("private int sheetToken;"));
        String pres = fn(b, "private void presentSheet(LinearLayout panel)");
        assertTrue("BrowsePage guards onClose with token",
                pres.contains("if (sheetToken == token) playlistSheet = null;"));

        String s = code(SRC + "SettingsPage.java");
        assertTrue("SettingsPage tracks sheetToken", s.contains("private int sheetToken;"));
        String spres = fn(s, "private void presentSheet(LinearLayout panel)");
        assertTrue("SettingsPage guards onClose with token",
                spres.contains("if (sheetToken == token) dismissSheet();"));
    }

    @Test public void coldStartSyncsBothTransportAndMiniPlayer() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String restore = fn(m, "private void restoreUiFromService()");
        assertTrue("restoreUiFromService syncs dock", restore.contains("updateMiniDockVisibility();"));
        assertTrue("restoreUiFromService syncs progress", restore.contains("updateProgress();"));
        assertTrue("restoreUiFromService starts ticker", restore.contains("kickTicker();"));

        String up = fn(m, "private void updateProgress()");
        assertTrue("updateProgress reconciles mini glyph",
                up.contains("miniGlyphShowingPause != actuallyPlaying"));

        String p = code(SRC + "PlayerService.java");
        String isPlaying = fn(p, "boolean isPlaying()");
        assertTrue("isPlaying checks live MediaPlayer fallback",
                isPlaying.contains("player != null && prepared && player.isPlaying()"));
    }

    @Test public void updatesSubtitleTracksDynamicAccent() throws IOException {
        String s = code(SRC + "SettingsPage.java");
        String show = fn(s, "@Override void onShow()");
        assertTrue("onShow rebuilds if accent changed offscreen",
                show.contains("builtAccent != accentOf()"));
        assertTrue("onShow refreshes updatesSubView",
                show.contains("updatesSubView.setTextColor(accentOf())"));
    }

    @Test public void playingNextHeaderBindsArtFromDialogViews() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String build = fn(m, "private View buildQueueNowPlaying()");
        assertTrue("buildQueueNowPlaying captures queueHeaderArt",
                build.contains("queueHeaderArt = art;"));
        assertTrue("buildQueueNowPlaying captures queueHeaderFallback",
                build.contains("queueHeaderFallback = note;"));

        String head = fn(m, "private void renderQueueHeader()");
        assertTrue("renderQueueHeader uses queueHeaderArt directly",
                head.contains("queueHeaderArt != null ? queueHeaderArt"));
        assertTrue("renderQueueHeader checks cachedAnySize immediately",
                head.contains("cached == null) cached = AlbumArtHelper.cachedAnySize(t)"));
        assertTrue("renderQueueHeader checks live artBitmap",
                head.contains("key.equals(artBitmapKey)"));

        String a = code(SRC + "AlbumArtHelper.java");
        String thumb = fn(a, "static Bitmap thumb(Context ctx, Track t, int targetPx)");
        assertTrue("thumb falls back to MediaStore artwork",
                thumb.contains("decodeMediaStore(ctx, t, targetPx)"));
    }
}
