package com.pulset.app;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Round AL: the seven gesture, layout and lifecycle defects.
 *
 * <p>Source assertions, as everywhere in this suite — there is no emulator, so
 * what is provable is that the arithmetic and the ordering are written down
 * where the defect was.
 */
public class RoundALTest {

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

    private static int count(String hay, String needle) {
        int n = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    // ============================================ 1 · the weighted swipe

    /**
     * The art swipe commits at 42% of the card and moves at 0.78.
     *
     * <p>The distance is a fraction because the target of the gesture IS the
     * card: a flat dp threshold is a different fraction of a small phone's art
     * than of a tablet's, and on the phone it sat close enough to the touch slop
     * that tracks changed by accident.
     */
    @Test public void theArtSwipeIsWeighted() throws IOException {
        String g = code(SRC + "ArtGestures.java");

        // SUPERSEDED (Round AQ): snappier 24% card width, 1.0x follow, 220dp/s, 180ms
        assertTrue("24% of the card", g.contains("COMMIT_FRACTION = 0.24f"));
        assertTrue("measured on the finger", g.contains("Math.abs(dx) > commitPx()"));
        String commit = fn(g, "private float commitPx()");
        assertTrue("reads the live width", commit.contains("card.getWidth()"));
        assertTrue("falls back to the image", commit.contains("art.getWidth()"));
        assertTrue("and cannot drop under the slop", commit.contains("touchSlop * 2f"));

        // direct 1:1 tracking
        assertTrue("1.0 follow", g.contains("FOLLOW = 1.0f"));
        assertTrue("applied directly to the delta", g.contains("card.setTranslationX(dx);"));

        // the flick gate at 220dp/s with real travel
        assertTrue("220dp/s", g.contains("FLING_DP_S = 220f"));
        assertTrue("with travel behind it", g.contains("Math.abs(dx) > touchSlop * 2f"));

        // one 180ms decelerating transition, used for out, in and spring-back
        assertTrue("180ms", g.contains("TRANSITION_MS = 180L"));
        assertEquals("out + in + spring", 3, count(g, "setDuration(TRANSITION_MS)"));
        assertTrue("decelerating out", g.contains("new DecelerateInterpolator()"));
        assertFalse("no accelerate anywhere", g.contains("AccelerateInterpolator"));
        assertFalse("no animator-scale fiddling", g.contains("setAnimatorDurationScale"));
    }

    // ================================================= 2 · the knobs + layout

    /** The dials are one-thumb controls that claim the gesture at DOWN. */
    @Test public void theKnobsRotate() throws IOException {
        String k = code(SRC + "Knob.java");

        String touch = fn(k, "public boolean onTouchEvent(MotionEvent e)");
        // DISALLOW AT DOWN — the ScrollView claims vertical drags otherwise
        int down = touch.indexOf("MotionEvent.ACTION_DOWN");
        int move = touch.indexOf("MotionEvent.ACTION_MOVE");
        assertTrue("both actions handled", down > 0 && move > down);
        String downBlock = touch.substring(down, move);
        assertTrue("the parent is disallowed at DOWN",
                downBlock.contains("requestDisallowInterceptTouchEvent(true)"));

        assertTrue("vertical travel raises", touch.contains("downY - e.getY()"));
        assertTrue("full range in 1.6 dial heights", touch.contains("getHeight() * 1.6f"));
        assertTrue("circular tracking exists", touch.contains("MODE_CIRCULAR"));
        assertTrue("from the bearing", k.contains("Math.toDegrees(Math.atan2("));
        assertTrue("the seam is handled", touch.contains("delta > 180f"));
        assertTrue("the value is clamped", touch.contains("Math.min(100, next)"));

        // the accent dot on the arc's head
        assertTrue("a dot paint", k.contains("dotPaint"));
        assertTrue("drawn at the ring", k.contains("cv.drawCircle(cx + px * ringR"));
        assertTrue("and re-tinted live", k.contains("dotPaint.setColor(color)"));
    }

    /** Rotating either dial selects Tone and enables the engine. */
    @Test public void rotatingADialTurnsToneOn() throws IOException {
        String e = code(SRC + "EqualizerPage.java");
        String tone = fn(e, "private void enableToneFor(int value)");
        assertTrue("guarded above zero", tone.contains("if (value <= 0) return;"));
        assertTrue("the engine comes on", tone.contains("prefs.setEqEnabled(true)"));
        assertTrue("and the mode becomes Tone", tone.contains("prefs.setEqMode(\"tone\")"));
        assertTrue("the pills repaint", tone.contains("renderMode()"));
        // both dials call it, on move and on contact
        assertEquals("both knobs, both callbacks", 4, count(e, "enableToneFor(value)"));
        assertTrue("onStart too", e.contains("@Override public void onStart(int value)"));
    }

    /**
     * The fader row has an explicit height.
     *
     * <p>It was {@code 0dp} + {@code layout_weight="1"} inside a ScrollView. A
     * weighted zero-height child measures to zero under UNSPECIFIED measure
     * specs, so the whole band area collapsed — that is the black void, not a
     * spacing preference.
     */
    @Test public void theBandAreaHasAHeight() throws IOException {
        String l = read(RES + "layout/activity_equalizer.xml").replaceAll("(?s)<!--.*?-->", "");

        // the row that owns preampSlider must not be 0dp+weight
        // The row that owns the faders is the element opening just before
        // bandBox. Take a window that spans it, rather than guessing tag depth.
        int band = l.indexOf("@+id/bandBox");
        assertTrue("bandBox exists", band > 0);
        int probe = l.indexOf("android:layout_height=\"212dp\"");
        assertTrue("the fader row declares a real height", probe > 0);
        assertTrue("and that height belongs to the row above bandBox",
                probe < band && band - probe < 2600);
        // the collapsed shape is gone from the whole layout
        assertFalse("no weighted-zero row remains",
                l.contains("android:layout_height=\"0dp\"\n        android:layout_marginTop=\"10dp\"\n        android:layout_weight=\"1\""));

        // the foot of the page
        assertTrue("a Reset pill", l.contains("@+id/btnResetEq"));
        assertTrue("labelled Reset EQ", l.contains("android:text=\"Reset EQ\""));
        assertTrue("and an output summary", l.contains("@+id/txtEqSummary"));
        // both live AFTER the knob rack
        assertTrue("below the controls",
                l.indexOf("@+id/btnResetEq") > l.indexOf("@+id/knobTreble"));
    }

    /** Reset flattens the curve and the dials without changing the mode. */
    @Test public void resetEqFlattensWithoutChangingMode() throws IOException {
        String e = code(SRC + "EqualizerPage.java");
        String reset = fn(e, "private void resetEq()");
        assertTrue("bands", reset.contains("setEqLevels(\"0,0,0,0,0\")"));
        assertTrue("preamp", reset.contains("setEqPreamp(0f)"));
        assertTrue("bass", reset.contains("setEqBass(0)"));
        assertTrue("treble", reset.contains("setEqTreble(0)"));
        assertTrue("the preset name", reset.contains("setEqPreset(\"Flat\")"));
        assertTrue("the DSP is re-applied", reset.contains("applyEngine()"));
        // the mode is deliberately NOT touched
        assertFalse("Reset does not switch mode", reset.contains("setEqMode"));

        // the method body, taken to its own closing line: it contains nested
        // `if` blocks, so the generic fn() slice would stop at the first of them.
        int rs0 = e.indexOf("private void renderSummary()");
        String summary = e.substring(rs0, e.indexOf("txtSummary.setTextColor", rs0));
        assertTrue("it names Equ", summary.contains("Equ on"));
        assertTrue("it names the mode", summary.contains("Tone "));
        assertTrue("and the limiter", summary.contains("Limiter "));
        // refreshed from the one funnel every mode change already goes through
        String mode = fn(e, "private void renderMode()");
        assertTrue("renderMode refreshes it", mode.contains("renderSummary()"));
    }

    // ============================================ 3 · no amber fallback

    /**
     * The playing row reads the accent LIVE.
     *
     * <p>The field was seeded {@code AccentManager.DEFAULT}, which is Amber, and
     * only ever written by the host — so an adapter that bound before the host's
     * accent pass, or one on a BrowsePage the pass never reaches, painted the row
     * amber. Reading the manager per bind makes that unrepresentable.
     */
    @Test public void thePlayingRowReadsTheLiveAccent() throws IOException {
        String a = code(SRC + "TrackAdapter.java");
        assertTrue("a live read", a.contains("private int liveAccent()"));
        assertTrue("through the manager", a.contains("AccentManager.getAccentColor(ctx)"));
        assertTrue("the title uses it",
                a.contains("title.setTextColor(isCurrent ? liveAccent()"));
        assertTrue("the bars use it",
                a.contains("playingIcon.setColorFilter(isCurrent ? liveAccent()"));
        assertFalse("no amber-seeded field", a.contains("int accent = AccentManager.DEFAULT"));
        assertTrue("and no literal amber anywhere in the file",
                !a.contains("0xFFF5A623") && !a.contains("0xFFF5A623)".replace(")", "")));

        // the page repaints its own adapter on a theme change
        String b = code(SRC + "BrowsePage.java");
        String hook = fn(b, "@Override void onThemeChanged()");
        assertTrue("it pushes the new accent", hook.contains("tracks.setAccent("));
    }

    // ====================================== 4 · one card for ABOUT

    /** Updates and the credit row share one rounded card. */
    @Test public void aboutIsOneCard() throws IOException {
        String s = code(SRC + "SettingsPage.java");

        // the card's own geometry, stated in the helper
        String card = fn(s, "private LinearLayout cardGroup()");
        assertTrue("#141418", card.contains("0xFF141418"));
        assertTrue("18dp radius", card.contains("setCornerRadius(dp(18))"));
        assertTrue("a 1dp rim", card.contains("Math.max(1, dp(1))"));
        assertTrue("#23232B", card.contains("0xFF23232B"));

        // both rows go INSIDE it, in order, with a hairline between
        int row = s.indexOf("about.addView(updatesRow())");
        int div = s.indexOf("about.addView(groupDivider())", Math.max(0, row));
        int credit = s.indexOf("about.addView(aboutRow())", Math.max(0, div));
        assertTrue("updates, divider, credit", row > 0 && div > row && credit > div);
        assertTrue("the card is added to the page", s.contains("content.addView(about"));

        // neither row draws its own panel any more
        String creditRow = fn(s, "private LinearLayout aboutRow()");
        assertFalse("the credit row has no fill of its own",
                creditRow.contains("ThemeManager.panel(host"));

        // SUPERSEDED (Round AR): uniform 38dp #1C1C23 / #E4E4EC tile
        String updates = fn(s, "private LinearLayout updatesRow()");
        assertTrue("dark tile", updates.contains("0xFF1C1C23"));
        assertTrue("off-white icon", updates.contains("0xFFE4E4EC"));
        assertTrue("38dp", s.contains("BADGE_SIZE_DP = 38"));
        assertTrue("11dp", s.contains("BADGE_RADIUS_DP = 11"));
    }

    // =================================== 5 · the queue sheet's three bugs

    /** The header cover never blanks while it re-decodes. */
    @Test public void theQueueHeaderKeepsItsCover() throws IOException {
        String m = code(SRC + "MainActivity.java");
        String head = fn(m, "private void renderQueueHeader()");

        // the cache is consulted before anything is hidden
        assertTrue("a cache peek", head.contains("AlbumArtHelper.cachedThumb("));
        int peek = head.indexOf("cachedThumb");
        int hide = head.indexOf("View.INVISIBLE");
        assertTrue("the peek happens first", peek > 0 && (hide < 0 || peek < hide));
        assertTrue("a hit paints and returns", head.contains("return;"));
        // SUPERSEDED (round 12): the guard is on the BITMAP already in the view,
        // not on "has any drawable", because the bug is a header that holds the
        // right cover and re-decodes anyway when the 144px cache entry is cold.
        assertTrue("guarded on a bitmap identity",
                head.contains("onScreen == null"));
        assertTrue("and the bitmap is read from the drawable",
                head.contains("BitmapDrawable) art.getDrawable()"));
        assertTrue("a matching bitmap is left alone", head.contains("onScreen == cached"));
        assertTrue("the peek and the decode share one size",
                head.contains("cachedThumb(this, t, HEADER_ART_PX)")
                        && head.contains("thumb(this, t, HEADER_ART_PX)"));
        // the decode is still identity-guarded
        assertTrue("a stale decode is dropped", head.contains("art.getTag()"));

        // and cachedThumb is a real cache hit, not a second loader
        String helper = code(SRC + "AlbumArtHelper.java");
        String fn = fn(helper, "static Bitmap cachedThumb(");
        assertTrue("it reads the same store", fn.contains("THUMBS.get("));
        assertTrue("with the same key shape", fn.contains("\"t:\" + targetPx + \":\" + t.key()"));
        assertFalse("and decodes nothing", fn.contains("decodeBytes"));
        assertFalse("and touches no file", fn.contains("MediaMetadataRetriever"));
    }

    /** Clear is GONE, not dimmed, when there is nothing hand-queued. */
    @Test public void clearIsGoneWhenNothingIsQueued() throws IOException {
        String m = code(SRC + "MainActivity.java");
        int i = m.indexOf("queueClearBtn.setVisibility(");
        assertTrue("visibility is driven", i > 0);
        String around = m.substring(Math.max(0, i - 700), Math.min(m.length(), i + 300));
        assertTrue("the condition is the queued section", around.contains("!queued.isEmpty()"));
        assertTrue("VISIBLE when there is", around.contains("View.VISIBLE"));
        assertTrue("GONE when there is not", around.contains("View.GONE"));
        // the old half-lit state is gone
        assertFalse("no dimmed placeholder", around.contains("0.35f"));
    }

    /** Tapping an artist dismisses the panel before the page is pushed. */
    @Test public void theArtistSheetCannotLinger() throws IOException {
        String m = code(SRC + "MainActivity.java");

        // SUPERSEDED (round 12): deferred by one main-loop hop. That still let
        // the panel be visible over the incoming page, so the dismissal is now
        // sequenced on the slide's own end-action.
        String open = fn(m, "private void openArtistOf(Track t)");
        assertTrue("the artist rows close the sheet AND navigate",
                open.contains("closeSheetThen(() -> goToArtist(name))"));
        assertFalse("no bare dismiss that races the page push",
                open.contains("dismissSheet();"));
        // and the sequencing lives in the kit, not here
        String kit = code(SRC + "SheetKit.java");
        String close = fn(kit, "static void close(final AlertDialog dialog, final Runnable after)");
        assertTrue("it animates the panel off", close.contains("translationY(target)"));
        assertTrue("on the dismiss duration", close.contains("DISMISS_MS"));
        assertTrue("and runs the caller's work in the end action",
                close.contains("done.run()"));

        // the field is cleared before dismiss(), so the teardown cannot re-enter
        String ds = fn(m, "private void dismissSheet()");
        int clear = ds.indexOf("sheetDialog = null;");
        int call = ds.indexOf("dismiss()");
        assertTrue("clear then dismiss", clear > 0 && call > clear);
        assertTrue("and only a showing dialog is dismissed",
                ds.contains("d.isShowing()"));
    }
}
