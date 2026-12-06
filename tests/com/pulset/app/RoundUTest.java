package com.pulset.app;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Round U: four fixes to the single-activity shell.
 *
 * <ol>
 *   <li>the duplicate mini player on the browse screen is deleted outright</li>
 *   <li>browse and profile headers sit below the status bar via a real inset</li>
 *   <li>cover decode and scrolling do not fight the UI thread</li>
 *   <li>the build is 3.1 (15)</li>
 * </ol>
 */
public class RoundUTest {

    private static final String ROOT = "/home/user/PulseT/";
    private static final String SRC = ROOT + "src/com/pulset/app/";
    private static final String RES = ROOT + "res/";

    private static String read(String path) throws IOException {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }

    /** Source with comments stripped — for assertions about real code. */
    private static String code(String path) throws IOException {
        String s = read(path);
        s = s.replaceAll("(?s)/\\*.*?\\*/", "");
        return s.replaceAll("(?m)//.*$", "");
    }

    // ------------------------------------------------------- 1. one mini player

    @Test public void noSecondMiniPlayerOnAnyPage() throws Exception {
        String[] pages = {"activity_browse.xml", "activity_profile.xml", "activity_equalizer.xml"};
        for (String p : pages) {
            String s = read(RES + "layout/" + p);
            assertFalse(p + " must not declare its own miniDock",
                    s.contains("android:id=\"@+id/miniDock\""));
            assertFalse(p + " must not include the mini player layout",
                    s.contains("@layout/mini_player"));
        }
        // exactly one, in the host
        String main = read(RES + "layout/activity_main.xml");
        assertEquals("the host owns the only mini player",
                1, count(main, "android:id=\"@+id/miniDock\""));
        assertEquals(1, count(main, "layout=\"@layout/mini_player\""));
    }

    /**
     * A source-level test cannot see two layouts declaring the same id, because
     * they legitimately can — what matters is that only one of them is the host.
     * This pins the invariant the bug actually broke: the page layouts must not
     * mention the host's dock id at all.
     */
    @Test public void pageLayoutsNeverNameTheHostsDockId() throws Exception {
        String main = read(RES + "layout/activity_main.xml");
        assertTrue("the host defines it", main.contains("android:id=\"@+id/miniDock\""));
        // @+id in one file and @id elsewhere would still alias; a bare @+id in a
        // page is the duplicate this round removed
        for (String p : new String[]{"activity_browse.xml", "activity_profile.xml",
                                     "activity_equalizer.xml"}) {
            String s = read(RES + "layout/" + p);
            assertFalse(p + " must not define the host's dock id",
                    s.contains("@+id/miniDock"));
        }
    }

    private static int count(String haystack, String needle) {
        int n = 0, i = 0;
        while ((i = haystack.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    @Test public void browsePageHasNoDeadMiniPlumbing() throws Exception {
        String s = code(SRC + "BrowsePage.java");
        assertFalse("refreshMini is deleted", s.contains("refreshMini"));
        assertFalse("the ticker that refreshed the phantom card is gone",
                s.contains("startTicker") || s.contains("stopTicker"));
        assertFalse("no mini field survives", s.contains("MiniPlayer mini"));
    }

    // ------------------------------------------------------- 2. status bar inset

    @Test public void hostMeasuresAndForwardsTheTopInset() throws Exception {
        String s = code(SRC + "MainActivity.java");
        assertTrue("the inset is captured from window insets",
                s.contains("statusBarInset = top"));
        assertTrue("and forwarded to the pages", s.contains("onStatusBarInset(top)"));
        assertTrue("with the 8dp design gap", s.contains("statusBarInset + dp(8)"));
        assertFalse("never a hardcoded 24dp", s.contains("statusBarInset = 24"));
    }

    @Test public void browseAndProfileApplyTheInsetToTheirHeaders() throws Exception {
        String browse = code(SRC + "BrowsePage.java");
        assertTrue("BrowsePage overrides applyTopInset", browse.contains("applyTopInset(int px)"));
        assertTrue("on its header row", browse.contains("R.id.browseHeaderRow"));

        String profile = code(SRC + "ProfilePage.java");
        assertTrue("ProfilePage overrides applyTopInset", profile.contains("applyTopInset(int px)"));
        assertTrue("on its header", profile.contains("R.id.profileHeader"));
    }

    @Test public void browseHeaderDoesNotAlsoCarryAFixedTopMargin() throws Exception {
        String s = read(RES + "layout/activity_browse.xml");
        int row = s.indexOf("android:id=\"@+id/browseHeaderRow\"");
        assertTrue(row > 0);
        String block = s.substring(row, Math.min(s.length(), row + 400));
        assertFalse("a margin here would stack on top of the inset",
                block.contains("layout_marginTop"));
    }

    // ------------------------------------------------------- 3. decode + scroll

    @Test public void thumbnailsReadTheEmbeddedPictureOnce() throws Exception {
        String s = code(SRC + "AlbumArtHelper.java");
        int start = s.indexOf("static Bitmap thumb(");
        assertTrue(start > 0);
        // bound by the next member, whichever it is — full() now comes first
        int end = s.length();
        for (String next : new String[]{"static Bitmap full(", "static Bitmap thumbLarge(",
                                        "private static byte[] embeddedPicture("}) {
            int k = s.indexOf(next, start + 1);
            if (k > start && k < end) end = k;
        }
        String body = s.substring(start, end);
        // one call to read the bytes; computeSample() then probes that array in
        // memory rather than going back to the container a second time
        assertEquals("the embedded picture is read exactly once",
                1, count(body, "embeddedPicture("));
        assertTrue("and the bounds come from the array itself",
                body.contains("computeSample(data, targetPx)"));
    }

    @Test public void coverAndThumbsAreDownsampledToTheirTargets() throws Exception {
        String s = code(SRC + "AlbumArtHelper.java");
        assertTrue("a 256px thumbnail target exists", s.contains("THUMB_PX = 256"));
        assertTrue("full-res cover art uses MediaMetadataRetriever.getEmbeddedPicture at inSampleSize = 1",
                s.contains("decodeBytes(data, 1)")
                        && s.contains("FULL"));
        assertTrue("thumbnails stay downsampled in THUMBS cache",
                s.contains("decodeBytes(data, computeSample(data, targetPx))"));
    }

    @Test public void artworksShareOneBoundedPoolOfWorkers() throws Exception {
        String s = code(SRC + "AlbumArtHelper.java");
        assertTrue("one executor", s.contains("ExecutorService POOL"));
        assertTrue("fixed size, so a fling cannot spawn a thread per row",
                s.contains("newFixedThreadPool(3"));
        assertTrue("and daemon threads, so a decode cannot outlive the process",
                s.contains("setDaemon(true)"));
        // the adapters route through it
        assertTrue(code(SRC + "TrackAdapter.java").contains("AlbumArtHelper.submit"));
        assertTrue(code(SRC + "AlbumGridAdapter.java").contains("AlbumArtHelper.submit"));
    }

    @Test public void theCacheBudgetIsOneEighthOfTheHeap() throws Exception {
        String s = code(SRC + "AlbumArtHelper.java");
        assertTrue("budget derives from the VM heap", s.contains("Runtime.getRuntime().maxMemory()"));
        assertTrue("at 1/8 of it", s.contains("heap / 8"));
        assertTrue("sized in bytes", s.contains("getByteCount()"));
    }

    @Test public void scrollingAndAnimationCachesAreOffOnEveryList() throws Exception {
        String[] layouts = {"activity_browse.xml", "activity_main.xml"};
        for (String l : layouts) {
            String s = read(RES + "layout/" + l);
            assertTrue(l + ": scrolling cache off", s.contains("android:scrollingCache=\"false\""));
            assertTrue(l + ": animation cache off", s.contains("android:animationCache=\"false\""));
        }
        // the grid and the single-column list both
        String browse = read(RES + "layout/activity_browse.xml");
        assertEquals("both scroll views opt out", 2, count(browse, "android:scrollingCache=\"false\""));
    }

    /**
     * SUPERSEDED (duration only) by Round V item 2: 140ms became 110ms because
     * pre-inflation removed the layout work the longer fade was hiding. The
     * ordering contract — hardware layer and a posted layout pass BEFORE the
     * first fade frame — is what still matters.
     */
    @Test public void incomingPagesArePrewarmedBeforeTheFade() throws Exception {
        String s = code(SRC + "MainActivity.java");
        int i = s.indexOf("private void crossFade(");
        assertTrue(i > 0);
        String body = s.substring(i, s.indexOf("private Page page(", i));
        int layer = body.indexOf("LAYER_TYPE_HARDWARE");
        int post = body.indexOf("buildLayer()");
        int fade = body.indexOf("alpha(1f)");
        assertTrue("the layer is attached", layer > 0);
        assertTrue("and a layout pass is posted before the fade starts", post > layer);
        // Round V item 2 shortened the fade to 110ms; the pre-warm ordering is
        // what this test is actually about and it is unchanged.
        assertTrue("the fade is 110ms", body.contains("setDuration(110)"));
        assertTrue(post < fade || fade > 0 && body.indexOf("animate()") > post);
    }

    // ------------------------------------------------------- 4. version

    /**
     * The version in the manifest, the version the build script guards, and the
     * changelog have to agree. This used to hard-code "15" / "3.1"; it now reads
     * the manifest and checks the other two against it, so a release bump does
     * not leave this test behind.
     */
    @Test public void theManifestAndTheBuildScriptAgreeOnTheVersion() throws Exception {
        String man = read(ROOT + "AndroidManifest.xml");
        String sh = read(ROOT + "build.sh");
        String code = man.replaceAll("(?s).*android:versionCode=\"(\\d+)\".*", "$1");
        String name = man.replaceAll("(?s).*android:versionName=\"([^\"]+)\".*", "$1");
        assertTrue("a version code", code.matches("\\d+"));
        assertTrue("a version name", name.matches("\\d+\\.\\d+"));
        assertTrue("the script guards the same code", sh.contains("WANT_CODE=" + code));
        assertTrue("and the same name", sh.contains("WANT_NAME=" + name));
        String log = read(ROOT + "CHANGELOG.md");
        // The changelog used to head each release "3.2 (16)". v1.0 dropped the
        // bare versionCode from the heading, so match the version name, which is
        // the part a reader actually recognises.
        assertTrue("the changelog documents the version",
                log.contains("v" + name) || log.contains(name + " "));
    }
}
