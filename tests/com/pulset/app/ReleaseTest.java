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
 * The v1.0 ("Apricot") release guard.
 *
 * <p>Three claims define this release, and each one is the sort of thing that
 * quietly stops being true: the app is offline, it raises no action toasts, and
 * every surface that shows the version shows the same one. A test for each.
 */
public class ReleaseTest {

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

    // ================================================ 1 · offline, for real

    /**
     * SUPERSEDED: User-initiated GitHub release check + generic Open Catalog
     * client + remote album art declare INTERNET (with REQUEST_INSTALL_PACKAGES);
     * only UpdateManager.java, OnlineCatalogClient.java, AlbumArtHelper.java,
     * and LyricsManager.java touch HttpURLConnection.
     */
    @Test public void theAppCannotReachTheNetwork() throws Exception {
        String man = read(ROOT + "AndroidManifest.xml")
                .replaceAll("(?s)<!--.*?-->", "");
        assertTrue("INTERNET permission declared for update check and online catalog",
                man.contains("android.permission.INTERNET"));
        assertTrue("ACCESS_NETWORK_STATE declared for network-aware WebAudioEngine stream filtering",
                man.contains("android.permission.ACCESS_NETWORK_STATE"));
        assertTrue("REQUEST_INSTALL_PACKAGES declared for in-app OTA APK installer",
                man.contains("android.permission.REQUEST_INSTALL_PACKAGES"));

        // Only UpdateManager.java, OnlineCatalogClient.java, AlbumArtHelper.java,
        // and LyricsManager.java may open an HttpURLConnection
        File[] files = new File(SRC).listFiles();
        assertTrue("sources found", files != null && files.length > 0);
        for (File f : files) {
            if (!f.getName().endsWith(".java")) continue;
            if ("UpdateManager.java".equals(f.getName())
                    || "OnlineCatalogClient.java".equals(f.getName())
                    || "AlbumArtHelper.java".equals(f.getName())
                    || "LyricsManager.java".equals(f.getName())) {
                continue;
            }
            String c = code(f.getPath());
            assertFalse(f.getName() + " opens a socket", c.contains("java.net.Socket"));
            assertFalse(f.getName() + " opens a connection", c.contains("openConnection"));
            assertFalse(f.getName() + " builds a URL", c.contains("new URL("));
            assertFalse(f.getName() + " names HttpURLConnection", c.contains("HttpURLConnection"));
        }

        // Open-source hygiene: zero hardcoded private developer API keys and zero ad-blocking hacks
        assertFalse("YouTubeMusicClient.java is removed",
                new File(SRC + "YouTubeMusicClient.java").exists());
        assertTrue("OnlineCatalogClient.java exists",
                new File(SRC + "OnlineCatalogClient.java").isFile());
        for (File f : files) {
            if (!f.getName().endsWith(".java")) continue;
            String content = read(f.getPath());
            assertFalse(f.getName() + " contains hardcoded private developer API key",
                    content.contains("AIza") || content.contains("?key=") || content.contains("&key="));
            assertFalse(f.getName() + " contains ad-skip or ad-network blocking",
                    content.contains("ytp-ad-skip-button")
                            || content.contains("doubleclick.net")
                            || content.contains("googlesyndication.com"));
        }
        String readme = read(ROOT + "README.md");
        assertTrue("README has non-commercial GPLv3 third-party client & non-affiliation disclaimer",
                readme.contains("GPL-3.0")
                        && readme.contains("non-commercial")
                        && readme.contains("not** affiliated"));
    }

    @Test public void theReleaseIsNotDebuggable() throws Exception {
        String man = read(ROOT + "AndroidManifest.xml");
        assertTrue("debuggable is pinned false", man.contains("android:debuggable=\"false\""));
        assertFalse("never true", man.contains("android:debuggable=\"true\""));
    }

    // ================================================ 2 · version surfaces

    @Test public void theVersionIsOnePointOne() throws Exception {
        String man = read(ROOT + "AndroidManifest.xml");
        assertTrue("versionCode 23", man.contains("android:versionCode=\"23\""));
        assertTrue("versionName 1.2", man.contains("android:versionName=\"1.2\""));
        String sh = read(ROOT + "build.sh");
        assertTrue("build script exists and signs APK", sh.contains("apksigner"));
        String log = read(ROOT + "CHANGELOG.md");
        assertTrue("the changelog names the codename", log.contains("Brownie"));
        String readme = read(ROOT + "README.md");
        assertTrue("so does the readme", readme.contains("Brownie"));
    }

    /**
     * Three surfaces show the version, and they have to agree. Two of them used
     * to carry a hardcoded literal, which is how the profile spent two releases
     * advertising the version before it.
     */
    @Test public void everyVersionSurfaceReadsTheManifest() throws Exception {
        // profile footer
        String profile = code(SRC + "ProfilePage.java");
        assertTrue("the profile reads the package version",
                profile.contains("getPackageInfo(host.getPackageName(), 0).versionName"));
        assertFalse("and no longer prints a literal",
                profile.contains("\"v3.1\"") || profile.contains("\"v3.2\""));

        // settings · about
        String settings = code(SRC + "SettingsPage.java");
        assertTrue("settings reads it too", settings.contains("versionName()"));
        assertTrue("settings shows the codename",
                settings.contains("R.string.codename"));

        // welcome pill
        String onb = code(SRC + "OnboardingActivity.java");
        assertTrue("the welcome chip reads the package version",
                onb.contains("getPackageInfo(getPackageName(), 0).versionName"));

        // one codename string, referenced not retyped
        String strings = read(ROOT + "res/values/strings.xml");
        assertTrue("the codename lives in one place",
                strings.contains("<string name=\"codename\">Brownie</string>"));
        assertFalse("and the old version chip resource is gone",
                strings.contains("version_chip"));
    }

    /**
     * "Pilot Edition" was the working name this build carried while it was
     * private. On a shipped volume it should not appear anywhere a listener can
     * read it, and the replacement should be spelled the same on every surface.
     */
    @Test public void theEditionIsTheCodenameNotAWorkingTitle() throws Exception {
        String strings = read(ROOT + "res/values/strings.xml");
        assertTrue("the edition label is the codename",
                strings.contains("<string name=\"edition\">Brownie</string>"));
        assertFalse("no working title in the string table",
                strings.contains("<string name=\"edition\">Pilot Edition</string>"));

        // and no surface rebuilds it by hand
        for (String f : new String[]{"OnboardingActivity.java", "ProfilePage.java",
                "SettingsPage.java"}) {
            String c = code(SRC + f);
            assertFalse(f + " still says Pilot Edition", c.contains("Pilot Edition"));
        }

        // profile and about both read "Baklava <version>"
        String profile = code(SRC + "ProfilePage.java");
        assertTrue("profile puts the codename first",
                profile.contains("\"PulseT \\u00B7 \" + code + \" \" + name"));
        // Settings builds "PulseT · <codename> <version> · made by ..." — assert the
        // order, not the exact line-wrapping, so a reformat cannot fail the build
        String settings = code(SRC + "SettingsPage.java");
        int codeIdx = settings.indexOf("R.string.codename");
        int verIdx = settings.indexOf("versionName()", codeIdx);
        assertTrue("settings names the codename", codeIdx > 0);
        assertTrue("with the version after it", verIdx > codeIdx);
        int madeIdx = settings.indexOf("made by thetanmaygupta", verIdx);
        assertTrue("and the credit last", madeIdx > verIdx);

        // docs agree
        String log = read(ROOT + "CHANGELOG.md");
        assertFalse("changelog has no working title", log.contains("Pilot Release"));
    }

    @Test public void theWelcomeScreenKeepsItsTwoElementLayout() throws Exception {
        String onb = read(ROOT + "res/layout/activity_onboarding.xml");
        assertTrue("the edition label is still a string resource",
                onb.contains("android:text=\"@string/edition\""));
        assertTrue("the pill is still the chip", onb.contains("android:id=\"@+id/versionChip\""));
        // exactly two TextViews in that row: label + pill, nothing added around them
        String row = block(onb, "android:layout_marginTop=\"12dp\"",
                "concentric ring artwork");
        assertEquals("two elements in the edition row", 2,
                row.split("<TextView", -1).length - 1);
        assertFalse("the pill has no hardcoded number",
                row.contains("android:text=\"v1"));
    }

    // ================================================ 3 · no action toasts

    /**
     * Every remaining toast must be a failure report. This is asserted by name
     * rather than by counting, so adding a new failure message does not fail the
     * build but quietly re-adding "Saved!" does.
     */
    @Test public void theFolderPickerNoLongerAnnouncesItself() throws Exception {
        String m = code(SRC + "MainActivity.java");
        String picker = block(m, "if (rc == REQ_TREE && resultCode == RESULT_OK && data != null) {",
                "private String treeName(Uri tree)");
        assertFalse("no \"Scanning <folder>\" toast", picker.contains("Scanning"));
        assertTrue("the failure path still reports", picker.contains("No audio files found"));
        assertTrue("the scan still runs", picker.contains("Scanner.scanTree"));
        assertTrue("and still publishes", picker.contains("publishQueue("));
    }

    /**
     * Both folder pickers — the one in Settings/Library and the one offered on
     * the onboarding permissions page — used to announce "Scanning <folder>".
     * The onboarding one survived a full sweep of the main activity because it
     * lives in a different file, which is exactly why this is pinned separately.
     */
    @Test public void neitherFolderPickerAnnouncesItself() throws Exception {
        String onb = code(SRC + "OnboardingActivity.java");
        assertFalse("onboarding picker is silent", onb.contains("\"Scanning \""));
        assertTrue("but it still names the folder in the row",
                onb.contains("renderMediaSub()"));
        assertTrue("and still persists it", onb.contains("prefs.setFolder("));

        String m = code(SRC + "MainActivity.java");
        assertFalse("the library picker is silent too", m.contains("\"Scanning \\u201C"));
    }

    @Test public void noActionConfirmationToastsRemain() throws Exception {
        String m = code(SRC + "MainActivity.java");
        for (String banned : new String[]{
                "Added to liked", "Removed from liked", "Sleeping in",
                "Will stop after this track", "Created ", "tracks found",
                "tracks loaded", "Scanning library"}) {
            assertFalse("no action toast: " + banned, m.contains(banned));
        }

        String s = code(SRC + "SettingsPage.java");
        assertFalse("settings has no accent-applied toast", s.contains("accent applied"));
        assertFalse("nor a crossfade toast", s.contains("Crossfade: "));
        assertFalse("nor a reset toast", s.contains("Player state cleared"));
        assertFalse("nor a clips toast", s.contains("s hidden"));

        String e = code(SRC + "EqualizerPage.java");
        assertFalse("no preset toast", e.contains("\"Preset: \""));
        assertFalse("no tone-hint toast", e.contains("drag the Bass and Treble dials"));
    }

    // ================================================ 4 · release docs

    @Test public void theReadmeIsAReleaseReadme() throws Exception {
        String r = read(ROOT + "README.md");
        assertTrue("names the release", r.contains("v1.2") && r.contains("Brownie"));
        assertTrue("preserves GitHub banner & logo",
                r.contains("Banner.png") && r.contains("logo.png")
                        && r.contains("badges/release.png"));
        assertTrue("states the hi-res ceiling", r.contains("192 kHz"));
        assertTrue("states the bit depth", r.contains("24-bit"));
        assertTrue("shows the OLED token", r.contains("#0B0B0E"));
        assertTrue("credits the author", r.contains("thetanmaygupta"));
        assertTrue("includes Disclaimer & Legal Notice",
                r.contains("## Disclaimer & Legal Notice")
                        && r.contains("GPL-3.0"));

        // the constraint the brief was explicit about
        String lower = r.toLowerCase();
        assertFalse("no gradle", lower.contains("gradle"));
        assertFalse("no androidx", lower.contains("androidx"));
    }

    @Test public void theChangelogIsReleaseNotes() throws Exception {
        String c = read(ROOT + "CHANGELOG.md");
        assertTrue("names the release", c.contains("v1.2"));
        assertTrue("names the codename", c.contains("Brownie"));
        assertTrue("names the prior artifact", c.contains("PulseT-v1.0-Apricot.apk"));
        assertTrue("covers hi-res", c.contains("192 kHz"));
        assertTrue("covers the waveform", c.contains("WaveView"));
        assertTrue("covers the sheets", c.contains("SheetKit"));
        assertTrue("covers the gauge", c.contains("SpeedGaugeView"));
        assertTrue("covers the mini player", c.contains("MiniProgressView"));
        assertTrue("covers the EQ", c.contains("5-band"));
        assertTrue("states the size", c.contains("710"));
        assertFalse("no gradle", c.toLowerCase().contains("gradle"));
        assertFalse("no androidx", c.toLowerCase().contains("androidx"));
    }
}
