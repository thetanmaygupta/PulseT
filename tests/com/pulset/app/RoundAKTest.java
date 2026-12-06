package com.pulset.app;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Round AK: the five reported defects.
 *
 * <p>Source assertions, as everywhere in this suite — no emulator, so what is
 * provable is that the invariant is written down where the defect was, and that
 * the collection or the literal which caused it is gone.
 */
public class RoundAKTest {

    private static final String SRC = "src/com/pulset/app/";
    private static final String RES = "res/";
    private static final String ROOT = "";

    private String read(String p) throws IOException {
        return new String(Files.readAllBytes(new java.io.File(p).toPath()),
                StandardCharsets.UTF_8);
    }

    /** Strips block comments and whole-line // comments, keeping URLs intact. */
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

    // ================================================ 1 · the row plays

    /**
     * A row owns its tap, and nothing inside it can take that tap away.
     *
     * <h3>The actual bug</h3>
     * These rows delegated entirely to {@code ListView.OnItemClickListener}.
     * {@code AbsListView.performItemClick()} is called from the list's own
     * {@code onTouchEvent}, so any <em>clickable or focusable</em> descendant
     * consumes the DOWN first and the list never reaches the click — the row
     * flashes and plays nothing, with no exception anywhere. Fixing the •••
     * button's flags treated one child; the row itself is the thing that has to
     * be self-sufficient.
     */
    @Test public void theRowOwnsItsTap() throws IOException {
        String a = code(SRC + "TrackAdapter.java");

        String bind = fn(a, "@Override public View getView(int pos, View v, ViewGroup parent)");

        assertTrue("the row is clickable", bind.contains("v.setClickable(true)"));
        assertTrue("but not focusable", bind.contains("v.setFocusable(false)"));
        assertTrue("and not focusable in touch mode",
                bind.contains("v.setFocusableInTouchMode(false)"));
        assertTrue("no descendant may take focus",
                bind.contains("FOCUS_BLOCK_DESCENDANTS"));
        assertTrue("the tap reports the bound track", bind.contains("onRowTap.rowTapped(row)"));

        // the callback exists, and reports a TRACK rather than a position
        assertTrue("a row-tap host", a.contains("interface OnRowTap"));
        String iface = fn(a, "interface OnRowTap");
        assertTrue("which names the track", iface.contains("void rowTapped(Track t)"));

        // the overflow is clickable and nothing else
        assertTrue("the ••• is clickable", bind.contains("more.setClickable(true)"));
        assertTrue("the ••• is not focusable", bind.contains("more.setFocusable(false)"));
        assertTrue("the ••• is not focusable in touch mode",
                bind.contains("more.setFocusableInTouchMode(false)"));
    }

    /** The XML says the same thing, so a row is correct before any bind runs. */
    @Test public void theRowLayoutBlocksFocus() throws IOException {
        String l = read(RES + "layout/item_track.xml").replaceAll("(?s)<!--.*?-->", "");
        int rootEnd = l.indexOf("android:orientation");
        String root = l.substring(0, rootEnd < 0 ? Math.min(600, l.length()) : rootEnd + 40);
        assertTrue("the root is not focusable", root.contains("android:focusable=\"false\""));
        assertTrue("nor focusable in touch mode",
                root.contains("android:focusableInTouchMode=\"false\""));
        assertTrue("and blocks its descendants",
                root.contains("android:descendantFocusability=\"blocksDescendants\""));

        int i = l.indexOf("@+id/itemMore");
        String more = l.substring(Math.max(0, i - 300), Math.min(l.length(), i + 600));
        assertTrue("the ••• stays clickable", more.contains("android:clickable=\"true\""));
        assertTrue("and unfocusable", more.contains("android:focusable=\"false\""));
        assertTrue("in touch mode too",
                more.contains("android:focusableInTouchMode=\"false\""));
    }

    /** Every list that shows these rows routes the tap to one play path. */
    @Test public void everyListPlaysItsOwnRow() throws IOException {
        String b = code(SRC + "BrowsePage.java");
        String m = code(SRC + "MainActivity.java");

        // the four detail lists: album, artist, playlist, Liked Songs
        assertTrue("the detail lists bind a row tap", b.contains("setOnRowTap(this::playTrack)"));
        String play = fn(b, "private void playTrack(Track t)");
        assertTrue("the position is resolved from the track",
                play.contains("items.get(i).key().equals(t.key())"));
        assertTrue("and the list becomes the queue",
                play.contains("playFrom(pos)"));
        String from = fn(b, "private void playFrom(int pos)");
        assertTrue("with the row as the start index",
                from.contains("svc.setQueue(queue, pos,"));
        assertTrue("playing immediately", from.contains("title == null ? \"Library\" : title, true, 0"));

        // All songs
        assertTrue("All songs binds it too", m.contains("setOnRowTap(this::playFromAllSongs)"));
        String all = fn(m, "private void playFromAllSongs(Track t)");
        assertTrue("jumps to a track already queued", all.contains("service.playAt(idx, 0)"));
        assertTrue("otherwise reloads the list in context",
                all.contains("service.setQueue(new ArrayList<>(rows), pos,"));
        // the item click is a backstop that lands on the same method
        assertTrue("one definition for both paths",
                m.contains("playFromAllSongs(adapter.getItem(pos))"));
    }

    // ======================================== 2 · the accent, everywhere

    /** The format badge in Track Options wears the track's colour. */
    @Test public void theFormatBadgeFollowsTheArtwork() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String head = fn(m, "private View trackSheetHeader(Track t)");
        assertTrue("accent ink", head.contains("pill.setTextColor(accent)"));
        assertTrue("accent wash", head.contains("ThemeManager.alpha(accent, 0x1F)"));
        assertFalse("no amber ink survives", head.contains("0xFFFFC978"));
        assertFalse("no amber wash survives", head.contains("0x1FF5A623"));
    }

    /** The equalizer's three pills and its mode bar all read the live accent. */
    @Test public void theEqualizerHasNoBakedAccent() throws IOException {
        String e = code(SRC + "EqualizerPage.java");

        // Tone was the odd one out: it swapped a drawable with #33F5A623 baked in
        assertTrue("Tone paints like the others", e.contains("paintPill(pillTone, tone)"));
        assertFalse("and not by swapping a baked drawable",
                e.contains("bg_eq_pill_on"));
        assertTrue("Equ and Limit unchanged", e.contains("paintPill(pillEqu, prefs.eqEnabled())"));
        assertTrue("Limit too", e.contains("paintPill(pillLimit, prefs.eqLimit())"));

        // the mode segment highlight is built from the accent
        String mode = fn(e, "private void paintMode(View box, ImageView icon, boolean on)");
        assertTrue("accent fill", mode.contains("ThemeManager.alpha(accent, 0x33)"));
        assertTrue("accent glyph", mode.contains("icon.setColorFilter(accent)"));
        assertFalse("not the baked drawable", mode.contains("bg_eq_mode_on"));

        // and inflation no longer paints amber for the first frame
        String l = read(RES + "layout/activity_equalizer.xml").replaceAll("(?s)<!--.*?-->", "");
        assertFalse("no baked 'on' shape at inflation", l.contains("bg_eq_mode_on"));
        assertFalse("no @color/accent tint in this layout", l.contains("@color/accent"));
    }

    /** The playing row's title and bars both follow the live accent. */
    @Test public void thePlayingRowIsTintedLive() throws IOException {
        String a = code(SRC + "TrackAdapter.java");
        // SUPERSEDED, and in the stronger direction: this used to assert a bound
        // FIELD. A field seeded with AccentManager.DEFAULT is Amber, so any
        // adapter that bound before the host's accent pass painted the playing
        // row amber, and any adapter on a BrowsePage never got the pass at all.
        // The accent is read from the manager on every bind now.
        assertTrue("the title", a.contains("title.setTextColor(isCurrent ? liveAccent() :"));
        assertTrue("the bars are filtered per bind", a.contains("playingIcon.setColorFilter("));
        assertTrue("with the live accent",
                a.contains("isCurrent ? liveAccent() : ThemeManager.text3(ctx)"));
        assertTrue("read from the manager", a.contains("AccentManager.getAccentColor(ctx)"));
        assertFalse("no amber-seeded field survives", a.contains("int accent = AccentManager.DEFAULT"));

        String l = read(RES + "layout/item_track.xml").replaceAll("(?s)<!--.*?-->", "");
        assertFalse("and no amber tint at inflation", l.contains("@color/accent"));

        // BrowsePage's own adapters must follow a Dynamic change: applyAccent()
        // only reaches the LIBRARY adapter, so a page opened over it needs a hook.
        String b = code(SRC + "BrowsePage.java");
        String hook = fn(b, "@Override void onThemeChanged()");
        assertTrue("it hands the new accent to its adapter",
                hook.contains("tracks.setAccent(AccentManager.getAccentColor(host))"));
        assertTrue("without rebuilding the rows", !hook.contains("build()"));
    }

    // ================================== 3 · the legacy dialogs are sheets

    /** No legacy AlertDialog box survives in the playlist flow. */
    @Test public void thePlaylistDialogsAreSheets() throws IOException {
        String b = code(SRC + "BrowsePage.java");

        // SUPERSEDED (round 13): this counted mentions of the type name, which
        // is a proxy for "no legacy builder" that breaks the moment the class
        // gains a second legitimate local holding the dialog — as it did when
        // closeSheetThen()/takeSheet() were added. Assert the property directly:
        // the type is only ever a FIELD and a local read from it, never a Builder
        // and never constructed here.
        assertFalse("no AlertDialog is constructed in this page",
                b.contains("new android.app.AlertDialog"));
        assertFalse("no Builder", b.contains("Builder("));
        // and every mention is a field declaration, a local, or a return type
        for (String line : b.split("\n")) {
            if (!line.contains("android.app.AlertDialog")) continue;
            assertTrue("mention is a declaration: " + line.trim(),
                    line.contains("private android.app.AlertDialog")
                            || line.contains("android.app.AlertDialog d ="));
        }
        for (String gone : new String[]{
                "new android.app.AlertDialog.Builder",
                "setPositiveButton",
                "setNegativeButton",
                "setItems(actions"}) {
            assertFalse("no legacy builder: " + gone, b.contains(gone));
        }

        // every one of the three flows goes through the kit
        String create = fn(b, "private void promptCreatePlaylist()");
        assertTrue("create is a sheet", create.contains("sheetPanel(\"New playlist\")"));
        assertTrue("with a dark field", create.contains("sheetInput("));
        assertTrue("and an accent pill", create.contains("sheetPill(\"Create\""));
        assertTrue("auto-focused", create.contains("input.requestFocus()"));

        String actions = fn(b, "private void showPlaylistActions(");
        assertTrue("the long-press sheet names the playlist",
                actions.contains("sheetPanel(name)"));
        assertTrue("and counts it", actions.contains("Playlists.tracks(host, pl)"));
        assertTrue("Rename row", actions.contains("sheetAction(\"Rename\""));
        assertTrue("Delete row", actions.contains("sheetAction(\"Delete playlist\""));

        String rename = fn(b, "private void promptRenamePlaylist(");
        assertTrue("rename is a sheet", rename.contains("sheetPanel(\"Rename playlist\")"));
        assertTrue("with a Save pill", rename.contains("sheetPill(\"Save\""));

        String del = fn(b, "private void promptDeletePlaylist(");
        assertTrue("delete confirms in a sheet",
                del.contains("sheetPanel(\"Delete \\u201C\" + name"));
        assertTrue("and says the files are safe", del.contains("not affected"));

        // the soft crimson, stated once as a literal and not invented twice
        assertTrue("the Delete colour", b.contains("0xFFE5484D"));

        // the surface, corners and grabber are the kit's
        String panel = fn(b, "private LinearLayout sheetPanel(String title)");
        assertTrue("the kit's panel", panel.contains("SheetKit.panel(host)"));
        assertTrue("the kit's surface", panel.contains("SheetKit.surface(host)"));
        assertTrue("the kit's grabber", panel.contains("SheetKit.header(host)"));
        assertTrue("presented by the kit", b.contains("SheetKit.show("));
    }

    // ============================================ 4 · the Updates row

    /** Tapping Updates checks GitHub releases via UpdateManager. */
    @Test public void updatesTapsOutLoud() throws IOException {
        String s = read(SRC + "SettingsPage.java");
        String row = fn(code(SRC + "SettingsPage.java"), "private LinearLayout updatesRow()");

        assertTrue("delegates to UpdateManager", row.contains("UpdateManager.checkForUpdates(host)"));
        assertFalse("no sheet", row.contains("showUpdatesSheet"));
        assertFalse("no browser", row.contains("ACTION_VIEW"));
        assertFalse("no intent at all in updatesRow", row.contains("Intent"));

        String um = code(SRC + "UpdateManager.java");
        assertTrue("checking toast", um.contains("Checking for updates..."));

        String manifest = read(ROOT + "AndroidManifest.xml").replaceAll("(?s)<!--.*?-->", "");
        assertTrue("internet for OTA", manifest.contains("android.permission.INTERNET"));
    }

    /** SUPERSEDED (Round AR): uniform 38dp, 11dp, #1C1C23 ground + 1dp #282832 border, #E4E4EC 1.8dp mark. */
    @Test public void theUpdatesBadgeIsPastel() throws IOException {
        String s = read(SRC + "SettingsPage.java");
        String row = fn(code(SRC + "SettingsPage.java"), "private LinearLayout updatesRow()");

        assertTrue("dark tile ground", row.contains("0xFF1C1C23"));
        assertTrue("off-white ink", row.contains("0xFFE4E4EC"));
        assertTrue("the 1.8dp refresh vector", row.contains("R.drawable.ic_refresh"));

        // the geometry is shared with every other row in Settings
        assertTrue("38dp", s.contains("BADGE_SIZE_DP = 38"));
        assertTrue("11dp", s.contains("BADGE_RADIUS_DP = 11"));
        String base = fn(code(SRC + "SettingsPage.java"), "private View baseRow(");
        assertTrue("baseRow uses it", base.contains("dp(BADGE_SIZE_DP), dp(BADGE_SIZE_DP)"));
        assertTrue("and so does the radius", base.contains("dp(BADGE_RADIUS_DP)"));
        assertFalse("nothing still asks for 36dp", base.contains("dp(36)"));

        // the vector itself
        String v = read(RES + "drawable/ic_refresh.xml")
                .replaceAll("(?s)<!--.*?-->", "");
        assertTrue("a vector", v.contains("<vector"));
        assertTrue("1.8dp stroke", v.contains("android:strokeWidth=\"1.8\""));
        assertTrue("round caps", v.contains("android:strokeLineCap=\"round\""));
        assertTrue("unfilled, so the badge decides the hue",
                v.contains("android:fillColor=\"#00000000\""));
        assertFalse("the lavender is not baked into the drawable",
                v.contains("#B4B8FF"));
        assertTrue("ic_refresh survives", new java.io.File(RES + "drawable/ic_refresh.xml").exists());
    }

    private static int count(String haystack, String needle) {
        int n = 0, i = 0;
        while ((i = haystack.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }
}
