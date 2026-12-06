package com.pulset.app;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Verifies the (P|T) icon & brand mark plus the native GitHub OTA updater.
 */
public class OtaAndPtIconTest {

    private static final String SRC = "src/com/pulset/app/";
    private static final String RES = "res/";

    private String read(String p) throws IOException {
        return new String(Files.readAllBytes(new java.io.File(p).toPath()),
                StandardCharsets.UTF_8);
    }

    private String code(String p) throws IOException {
        return read(p).replaceAll("(?s)/\\*.*?\\*/", "")
                .replaceAll("(?m)//.*$", "");
    }

    @Test public void newPtAdaptiveIconAndSettingsBrandMark() throws IOException {
        String bg = read(RES + "drawable/ic_launcher_background.xml");
        assertTrue("off-white #F4F4F6 background", bg.contains("#FFF4F4F6"));

        String fg = read(RES + "drawable/ic_launcher_foreground.xml");
        assertTrue("dark charcoal #141416", fg.contains("#FF141416"));
        assertTrue("amber #E5A032", fg.contains("#FFE5A032"));
        assertTrue("evenOdd P", fg.contains("android:fillType=\"evenOdd\""));

        String tile = read(RES + "drawable/logo_tile_new.xml");
        assertTrue("tile #F4F4F6", tile.contains("#FFF4F4F6"));
        assertTrue("tile #141416", tile.contains("#FF141416"));
        assertTrue("tile #E5A032", tile.contains("#FFE5A032"));

        String settings = code(SRC + "SettingsPage.java");
        assertTrue("Settings uses logo_tile_new", settings.contains("R.drawable.logo_tile_new"));
        assertTrue("Settings tile uses #F4F4F6", settings.contains("0xFFF4F4F6"));
        assertTrue("Settings Updates subtitle",
                settings.contains("Check GitHub Releases for updates"));
        assertTrue("Settings Updates wired to UpdateManager",
                settings.contains("UpdateManager.checkForUpdates(host)"));
        assertTrue("Settings shows NEW badge", settings.contains("\"NEW\""));
        assertTrue("Settings uses Amber #F5A623 for update subtitle & badge",
                settings.contains("0xFFF5A623"));
        assertTrue("Settings formats cached update subtitle",
                settings.contains("\"Update available: \" + cachedName + \" \\u2014 tap to open\""));
        assertTrue("Settings refreshes Updates row onShow",
                settings.contains("refreshUpdatesRow()"));
        assertTrue("Settings checks cached tag against installed versionName",
                settings.contains("UpdateManager.isNewerVersion(cached.tagName, versionName())"));
        assertTrue("Settings clears stale cache if not newer",
                settings.contains("UpdateManager.clearCache(host)"));
        assertTrue("Settings resets row to secondary text color on up-to-date callback",
                settings.contains("resetUpdatesRowToDefault")
                        && settings.contains("ThemeManager.text2(host)"));
        assertTrue("Settings hides NEW badge via View.GONE",
                settings.contains("updatesNewBadge.setVisibility(View.GONE)"));
    }

    @Test public void manifestAndUpdateManagerUseNativeGitHubOta() throws IOException {
        String man = read("AndroidManifest.xml").replaceAll("(?s)<!--.*?-->", "");
        assertTrue("INTERNET permission", man.contains("android.permission.INTERNET"));
        assertTrue("REQUEST_INSTALL_PACKAGES permission for in-app APK OTA",
                man.contains("android.permission.REQUEST_INSTALL_PACKAGES"));
        assertTrue("pure-Java UpdateFileProvider declared",
                man.contains(".UpdateFileProvider")
                        && man.contains("com.pulset.app.fileprovider"));

        String umRaw = read(SRC + "UpdateManager.java");
        assertTrue("GitHub releases API URL",
                umRaw.contains("https://api.github.com/repos/thetanmaygupta/PulseT/releases/latest"));
        assertTrue("GitHub releases fallback URL",
                umRaw.contains("https://github.com/thetanmaygupta/PulseT/releases/latest"));
        String um = code(SRC + "UpdateManager.java");
        assertTrue("User-Agent header", um.contains("PulseT-Updater"));
        assertTrue("ExecutorService", um.contains("ExecutorService"));
        assertTrue("HttpURLConnection", um.contains("HttpURLConnection"));
        assertTrue("JSONObject", um.contains("JSONObject"));
        assertTrue("parses browser_download_url & size from assets",
                um.contains("\"browser_download_url\"") && um.contains("\"size\""));
        assertTrue("Material 3 update card + WavyProgressView",
                um.contains("WavyProgressView")
                        && um.contains("Update Available")
                        && um.contains("What's New")
                        && um.contains("Download & Install")
                        && um.contains("Don't remind"));
        assertTrue("UpdateFileProvider APK install handoff",
                um.contains("UpdateFileProvider.uriForUpdateApk")
                        && um.contains("application/vnd.android.package-archive"));

        // Silent check + 12h rate limit + SharedPreferences caching
        assertTrue("checkSilently method", um.contains("public static void checkSilently(final Context context)"));
        assertTrue("12h rate limit", um.contains("12L * 60L * 60L * 1000L"));
        assertTrue("SharedPreferences caching", um.contains("SharedPreferences"));
        assertTrue("caches tag_name", um.contains("KEY_CACHED_TAG"));
        assertTrue("caches name", um.contains("KEY_CACHED_NAME"));
        assertTrue("caches html_url", um.contains("KEY_CACHED_URL"));
        assertTrue("clears cached update keys", um.contains("clearCachedUpdate(sp, now)"));
        assertTrue("invokes up-to-date UI callback on mainHandler",
                um.contains("mainHandler().post(cb)"));

        String silentFn = um.substring(um.indexOf("public static void checkSilently("));
        silentFn = silentFn.substring(0, silentFn.indexOf("public static void openUpdateDialog("));
        assertFalse("checkSilently shows zero toasts", silentFn.contains("Toast") || silentFn.contains("toast("));
        assertTrue("checkSilently clears cache when not newer", silentFn.contains("clearCachedUpdate(sp, now)"));

        String main = code(SRC + "MainActivity.java");
        String onCreate = main.substring(main.indexOf("protected void onCreate("));
        onCreate = onCreate.substring(0, onCreate.indexOf("@Override protected void onStart("));
        assertTrue("MainActivity.onCreate calls UpdateManager.checkSilently",
                onCreate.contains("UpdateManager.checkSilently(this)"));

        assertFalse("no androidx", um.contains("androidx."));
        assertTrue("Checking toast", um.contains("Checking for updates..."));
        assertTrue("Latest version toast", um.contains("You're on the latest version (v"));
        assertTrue("Error toast", um.contains("Unable to check updates right now"));

        // Direct semver unit checks
        assertFalse("1.0 is not newer than 1.0", UpdateManager.isNewerVersion("v1.0", "1.0"));
        assertFalse("v1.0-apricot is not newer than 1.0",
                UpdateManager.isNewerVersion("v1.0-apricot", "1.0"));
        assertTrue("v1.1 is newer than 1.0", UpdateManager.isNewerVersion("v1.1", "1.0"));
        assertTrue("v1.0.1 is newer than 1.0", UpdateManager.isNewerVersion("v1.0.1", "1.0"));
        assertTrue("2.0 is newer than 1.0", UpdateManager.isNewerVersion("2.0", "1.0"));
    }
}
