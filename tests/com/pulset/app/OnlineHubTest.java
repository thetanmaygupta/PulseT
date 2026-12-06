package com.pulset.app;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Verifies the unified Local + OnlineHub and ExternalSource hub, pure catalog
 * discovery in OnlineCatalogClient, ad-blocked WebAudioEngine playback with
 * JavascriptInterface sync, remote artwork, and Trending & Albums carousels.
 */
public class OnlineHubTest {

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

    @Test public void onlineTrackModelAndTelemetryFormatting() {
        Track t = Track.online("vidTest01", "Test Track One", "Test Artist One",
                "Test Album One", 243000L,
                "https://lh3.googleusercontent.com/art=w544-h544-l90-rj");
        assertTrue(t.isOnline);
        assertEquals("vidTest01", t.videoId);
        assertEquals("yt:vidTest01", t.key());
        assertEquals("", t.streamUrl);
        assertEquals("https://lh3.googleusercontent.com/art=w544-h544-l90-rj", t.artworkUrl);

        assertEquals("AAC \u00B7 44.1 KHZ \u00B7 STREAMING",
                AudioInfo.fromOnlineTrack(t).onlineQualityLine());

        t.applyResolvedStream("", "OPUS", 48000, 160, 243000L, WebAudioEngine.USER_AGENT);
        assertEquals(WebAudioEngine.USER_AGENT, t.streamUserAgent);
        AudioInfo opus = AudioInfo.fromOnlineTrack(t);
        assertEquals("OPUS \u00B7 48 KHZ \u00B7 160 KBPS",
                opus.onlineQualityLine());

        t.applyResolvedStream("", "AAC", 44100, 130, 243000L, WebAudioEngine.USER_AGENT);
        AudioInfo aac = AudioInfo.fromOnlineTrack(t);
        assertEquals("AAC \u00B7 44.1 KHZ \u00B7 130 KBPS",
                aac.onlineQualityLine());

        AudioInfo flac = AudioInfo.of("FLAC", 48000, 2, 24, 1609000L, true);
        assertEquals("FLAC \u00B7 24-BIT \u00B7 48 KHZ \u00B7 1609 KBPS", flac.qualityLine());
    }

    @Test public void durationParserHandlesMinuteAndHourStrings() {
        assertEquals(225_000L, OnlineCatalogClient.parseDurationMs("3:45"));
        assertEquals(337_000L, OnlineCatalogClient.parseDurationMs("5:37"));
        assertEquals(3_723_000L, OnlineCatalogClient.parseDurationMs("1:02:03"));
        assertEquals(245_000L, OnlineCatalogClient.parseDurationMs("245"));
        assertEquals(0L, OnlineCatalogClient.parseDurationMs("12M plays"));
        assertEquals(0L, OnlineCatalogClient.parseDurationMs(""));
    }

    @Test public void webAudioEngineDetectsFormatAndBlocksHeavyAssets() {
        WebAudioEngine.FormatInfo aacMime = WebAudioEngine.detectMediaFormat(
                "https://media.example.com/videoplayback?expire=1&mime=audio%2Fmp4&clen=123");
        assertNotNull(aacMime);
        assertEquals("AAC", aacMime.codec);
        assertEquals(44100, aacMime.sampleRateHz);
        assertEquals(130, aacMime.bitrateKbps);

        WebAudioEngine.FormatInfo aacItag = WebAudioEngine.detectMediaFormat(
                "https://media.example.com/videoplayback?itag=140&clen=123");
        assertNotNull(aacItag);
        assertEquals("AAC", aacItag.codec);
        assertEquals(44100, aacItag.sampleRateHz);
        assertEquals(130, aacItag.bitrateKbps);

        WebAudioEngine.FormatInfo opusMime = WebAudioEngine.detectMediaFormat(
                "https://media.example.com/videoplayback?mime=audio%2Fwebm&clen=123");
        assertNotNull(opusMime);
        assertEquals("OPUS", opusMime.codec);
        assertEquals(48000, opusMime.sampleRateHz);
        assertEquals(128, opusMime.bitrateKbps);

        WebAudioEngine.FormatInfo opusItag = WebAudioEngine.detectMediaFormat(
                "https://media.example.com/videoplayback?expire=1&itag=251");
        assertNotNull(opusItag);
        assertEquals("OPUS", opusItag.codec);
        assertEquals(48000, opusItag.sampleRateHz);
        assertEquals(128, opusItag.bitrateKbps);

        assertNull(WebAudioEngine.detectMediaFormat("https://open.example.com/tracks/abc"));

        assertTrue(WebAudioEngine.isBlockedAssetUrl("https://open.example.com/s/desktop/style.css?v=1"));
        assertTrue(WebAudioEngine.isBlockedAssetUrl("https://open.example.com/fonts/roboto.woff2"));
        assertTrue(WebAudioEngine.isBlockedAssetUrl("https://open.example.com/fonts/roboto.woff"));
        assertTrue(WebAudioEngine.isBlockedAssetUrl("https://open.example.com/img/logo.png"));
        assertTrue(WebAudioEngine.isBlockedAssetUrl("https://open.example.com/img/thumb.webp"));

        assertFalse(WebAudioEngine.isBlockedAssetUrl("https://open.example.com/tracks/123"));
        assertFalse(WebAudioEngine.isBlockedAssetUrl("https://open.example.com/s/player/abc123/base.js"));
        assertFalse(WebAudioEngine.isBlockedAssetUrl(
                "https://media.example.com/videoplayback?mime=audio%2Fwebm&itag=251"));

        assertTrue(WebAudioEngine.isVideoChunkUrl(
                "https://media.example.com/videoplayback?expire=1&mime=video%2Fmp4&itag=136"));
        assertTrue(WebAudioEngine.isVideoChunkUrl(
                "https://media.example.com/videoplayback?expire=1&mime%3Dvideo%2Fwebm&itag=244"));
        assertFalse(WebAudioEngine.isVideoChunkUrl(
                "https://media.example.com/videoplayback?expire=1&mime=audio%2Fmp4&itag=140"));
        assertFalse(WebAudioEngine.isVideoChunkUrl(
                "https://media.example.com/videoplayback?expire=1&mime%3Daudio%2Fwebm&itag=251"));
        assertNull(WebAudioEngine.detectMediaFormat(
                "https://media.example.com/videoplayback?expire=1&mime=video%2Fmp4&itag=136"));
    }

    @Test public void onlineHubCatalogClientHasZeroDeadStreamHacks() throws Exception {
        assertEquals("WEB_REMIX", OnlineCatalogClient.INNERTUBE_CLIENT_NAME);
        assertEquals("en", OnlineCatalogClient.DEFAULT_HL);
        assertEquals("IN", OnlineCatalogClient.DEFAULT_GL);
        assertEquals("FEmusic_home", OnlineCatalogClient.QUICK_PICKS_BROWSE_ID);
        assertEquals("Bollywood & Global Hits", OnlineCatalogClient.DEFAULT_MUSIC_FOR_YOU_SEED);

        org.json.JSONObject ctxObj = OnlineCatalogClient.buildInnerTubeContext("visitor_runtime_1");
        org.json.JSONObject cli = ctxObj.getJSONObject("client");
        assertEquals("WEB_REMIX", cli.getString("clientName"));
        assertEquals("en", cli.getString("hl"));
        assertEquals("IN", cli.getString("gl"));
        assertEquals("visitor_runtime_1", cli.getString("visitorData"));
        assertEquals("visitor_runtime_2",
                OnlineCatalogClient.parseVisitorDataFromHtml("{\"VISITOR_DATA\":\"visitor_runtime_2\"}"));

        OnlineCatalogClient.setCatalogConfig("", "", "");
        assertEquals(OnlineCatalogClient.INNERTUBE_ORIGIN,
                OnlineCatalogClient.resolveCatalogBaseUrl());
        assertFalse(OnlineCatalogClient.isUsingCustomProvider());
        assertEquals("https://m.youtube.com/watch?v=vidTest01",
                OnlineCatalogClient.buildWatchUrl("vidTest01", Prefs.QUALITY_AUTO));
        assertEquals("https://m.youtube.com/watch?v=vidTest01&vq=small",
                OnlineCatalogClient.buildWatchUrl("vidTest01", Prefs.QUALITY_DATA_SAVER));

        OnlineCatalogClient.setCatalogConfig("https://catalog.example.org/api/", "sec-key",
                "X-Tenant: pulset\nAccept-Language: en");
        assertEquals("https://catalog.example.org/api",
                OnlineCatalogClient.resolveCatalogBaseUrl());
        assertTrue(OnlineCatalogClient.isUsingCustomProvider());
        java.util.Map<String, String> hdrs = OnlineCatalogClient.buildRequestHeaders(
                "sec-key", "X-Tenant: pulset\nAccept-Language: en");
        assertEquals("pulset", hdrs.get("X-Tenant"));
        assertEquals("sec-key", hdrs.get("X-API-Key"));
        OnlineCatalogClient.setCatalogConfig("", "", "");

        String clientSrc = code(SRC + "OnlineCatalogClient.java");
        assertFalse("Zero hardcoded developer API keys or ad-blocking / spoofing hacks",
                clientSrc.contains("AIza")
                        || clientSrc.contains("?key=")
                        || clientSrc.contains("ANDROID_VR")
                        || clientSrc.contains("ANDROID_TESTSUITE")
                        || clientSrc.contains("TVHTML5")
                        || clientSrc.contains("WEB_EMBEDDED_PLAYER")
                        || clientSrc.contains("SAPISIDHASH")
                        || clientSrc.contains("ump="));
        assertTrue("reads HTTP error stream on failure", clientSrc.contains("getErrorStream()"));
        assertTrue("provides fetchTopTrendingSongs, searchAlbums, fetchTopAlbums, fetchAlbumTracks, fetchMusicForYou, browse",
                clientSrc.contains("fetchTopTrendingSongs(")
                        && clientSrc.contains("searchAlbums(")
                        && clientSrc.contains("fetchTopAlbums(")
                        && clientSrc.contains("fetchAlbumTracks(")
                        && clientSrc.contains("fetchMusicForYou(")
                        && clientSrc.contains("browse("));

        assertEquals("", OnlineCatalogClient.cleanArtistName("Unknown Artist"));
        assertEquals("", OnlineCatalogClient.cleanArtistName("<unknown>"));
        assertEquals("Test Artist One",
                OnlineCatalogClient.cleanArtistName("Test Artist One, Test Artist Two"));
    }

    @Test public void autoLearnedLanguagesAndAtvSpamScriptFilteringContracts() throws Exception {
        // 1. Fresh install defaults (neutral IN / en -> hi, en)
        java.util.List<String> fresh = Prefs.computeActivePreferredLanguages(
                Prefs.LANG_MODE_AUTO, new java.util.ArrayList<>(), new java.util.HashMap<>());
        assertEquals(java.util.Arrays.asList("hi", "en"), fresh);

        // 2. Language cue detection (Unicode scripts + metadata)
        assertTrue(Prefs.detectLanguages("\u0928\u092F\u093E \u0917\u0940\u0924 Hindi").contains("hi"));
        assertTrue(Prefs.detectLanguages("\u0A2A\u0A70\u0A1C\u0A3E\u0A2C\u0A40 Track").contains("pa"));
        assertTrue(Prefs.detectLanguages("\u0BA4\u0BAE\u0BBF\u0BB4\u0BCD Track").contains("ta"));
        assertTrue(Prefs.detectLanguages("Test Track One").contains("en"));

        // 3. Learned top languages drive active preferences once threshold (>=10) is met
        java.util.Map<String, Integer> scores = Prefs.parseAffinityMap("ta=35,hi=20,en=10");
        assertEquals(java.util.Arrays.asList("ta", "hi", "en"),
                Prefs.computeActivePreferredLanguages(Prefs.LANG_MODE_AUTO, null, scores));
        assertEquals(java.util.Arrays.asList("pa"),
                Prefs.computeActivePreferredLanguages(
                        Prefs.LANG_MODE_PINNED, java.util.Arrays.asList("pa"), scores));
        assertEquals(java.util.Arrays.asList("Top Tamil Hits", "Top Hindi Hits", "Global Top 50 Songs"),
                OnlineCatalogClient.trendingShelfQueriesForLanguages(
                        java.util.Arrays.asList("ta", "hi", "en"), true));
        assertEquals(java.util.Arrays.asList("Top Trending Songs India", "Top Bollywood Hits", "Global Top 50 Songs"),
                OnlineCatalogClient.trendingShelfQueriesForLanguages(fresh, false));

        // 4. Listen duration threshold (15,000 ms)
        assertFalse(PlayerService.shouldRecordOnlineListenAffinity(false, 14_999L));
        assertTrue(PlayerService.shouldRecordOnlineListenAffinity(false, 15_000L));
        assertFalse(PlayerService.shouldRecordOnlineListenAffinity(true, 30_000L));

        // 5. Script filtering excludes unrelated off-language scripts
        assertTrue(Prefs.isScriptCompatibleWithLanguages("Test Track One", fresh));
        assertTrue(Prefs.isScriptCompatibleWithLanguages("\u0928\u092F\u093E \u0917\u0940\u0924", fresh));
        assertFalse(Prefs.isScriptCompatibleWithLanguages("\u0422\u0435\u0441\u0442", fresh)); // Cyrillic
        assertFalse(Prefs.isScriptCompatibleWithLanguages("\u0BA4\u0BAE\u0BBF\u0BB4\u0BCD", fresh)); // Tamil outside [hi, en]

        // 6. InnerTube ATV parsing + prioritization + spam/teaser filtering
        String sampleInnerTube = "{\"contents\":{\"items\":[{\"musicResponsiveListItemRenderer\":{"
                + "\"playlistItemData\":{\"videoId\":\"vidOmv1\"},"
                + "\"overlay\":{\"musicItemThumbnailOverlayRenderer\":{\"content\":{\"musicPlayButtonRenderer\":{"
                + "\"playNavigationEndpoint\":{\"watchEndpoint\":{\"videoId\":\"vidOmv1\","
                + "\"watchEndpointMusicConfigs\":{\"watchEndpointMusicSupportedConfigs\":{"
                + "\"watchEndpointMusicVideoConfig\":{\"musicVideoType\":\"MUSIC_VIDEO_TYPE_OMV\"}}}}}}}}},"
                + "\"flexColumns\":["
                + "{\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"Test Track One\"}]}}},"
                + "{\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"Test Artist One\"},{\"text\":\"3:30\"}]}}}"
                + "]}},"
                + "{\"musicResponsiveListItemRenderer\":{"
                + "\"playlistItemData\":{\"videoId\":\"vidAtv1\"},"
                + "\"overlay\":{\"musicItemThumbnailOverlayRenderer\":{\"content\":{\"musicPlayButtonRenderer\":{"
                + "\"playNavigationEndpoint\":{\"watchEndpoint\":{\"videoId\":\"vidAtv1\","
                + "\"watchEndpointMusicConfigs\":{\"watchEndpointMusicSupportedConfigs\":{"
                + "\"watchEndpointMusicVideoConfig\":{\"musicVideoType\":\"MUSIC_VIDEO_TYPE_ATV\"}}}}}}}}},"
                + "\"flexColumns\":["
                + "{\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"Test Track One\"}]}}},"
                + "{\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"Test Artist One\"},{\"text\":\"3:32\"}]}}}"
                + "]}}]}}";
        java.util.List<Track> parsed = OnlineCatalogClient.parseInnerTubeTracks(sampleInnerTube, "");
        assertEquals(2, parsed.size());
        assertEquals(OnlineCatalogClient.MUSIC_VIDEO_TYPE_OMV, parsed.get(0).musicVideoType);
        assertEquals(OnlineCatalogClient.MUSIC_VIDEO_TYPE_ATV, parsed.get(1).musicVideoType);

        Track spamBeat = Track.online("s1", "Test Track One Type Beat", "Test Artist One", "", 210_000L, "");
        Track spamSlowed = Track.online("s2", "Test Track One (Slowed + Reverb)", "Test Artist One", "", 210_000L, "");
        Track spamLoop = Track.online("s3", "Test Track One 1 Hour Loop", "Test Artist One", "", 210_000L, "");
        Track spamRingtone = Track.online("s4", "Test Track One Ringtone", "Test Artist One", "", 30_000L, "");
        Track offScript = Track.online("s5", "\u0422\u0435\u0441\u0442 Track", "Test Artist One", "", 210_000L, "");
        Track ugc = Track.online("u1", "Test Track One Cover", "Test Artist Two", "", 210_000L, "");
        ugc.musicVideoType = OnlineCatalogClient.MUSIC_VIDEO_TYPE_UGC;

        java.util.List<Track> mixed = new java.util.ArrayList<>(parsed);
        mixed.add(spamBeat);
        mixed.add(spamSlowed);
        mixed.add(spamLoop);
        mixed.add(spamRingtone);
        mixed.add(offScript);
        mixed.add(ugc);

        java.util.List<Track> ranked = OnlineCatalogClient.rankCandidates(mixed, 210_000L, fresh);
        assertEquals(3, ranked.size());
        assertEquals("vidAtv1", ranked.get(0).videoId);
        assertEquals("vidOmv1", ranked.get(1).videoId);
        assertEquals("u1", ranked.get(2).videoId);
    }

    @Test public void highResArtworkSelectionUrlUpgradeAndCacheEvictionContracts() throws Exception {
        // 1. Largest width * height entry wins over index 0
        org.json.JSONArray thumbs = new org.json.JSONArray("["
                + "{\"url\":\"https://lh3.googleusercontent.com/abc=w60-h60-l90-rj\",\"width\":60,\"height\":60},"
                + "{\"url\":\"https://lh3.googleusercontent.com/abc=w120-h120-l90-rj\",\"width\":120,\"height\":120},"
                + "{\"url\":\"https://lh3.googleusercontent.com/abc=w226-h226-l90-rj\",\"width\":226,\"height\":226}"
                + "]");
        assertEquals("https://lh3.googleusercontent.com/abc=w544-h544-l90-rj",
                OnlineCatalogClient.pickBestThumbnailUrl(thumbs));

        // 2. Dimension & video-thumb URL normalization
        assertEquals("https://lh3.googleusercontent.com/xyz=w544-h544-l90-rj",
                OnlineCatalogClient.upgradeArtworkUrl("https://lh3.googleusercontent.com/xyz=w60-h60"));
        assertEquals("https://lh3.googleusercontent.com/xyz=w544-h544-l90-rj",
                OnlineCatalogClient.upgradeArtworkUrl("https://lh3.googleusercontent.com/xyz=w120-h120-l90-rj"));
        assertEquals("https://lh3.googleusercontent.com/xyz=w544-h544-l90-rj",
                OnlineCatalogClient.upgradeArtworkUrl("https://lh3.googleusercontent.com/xyz=w226-h226"));
        assertEquals("https://i.example.com/vi/vidTest01/hqdefault.jpg",
                OnlineCatalogClient.upgradeArtworkUrl("https://i.example.com/vi/vidTest01/mqdefault.jpg"));
        assertEquals("https://i.example.com/vi/vidTest01/hqdefault.jpg",
                OnlineCatalogClient.upgradeArtworkUrl("https://i.example.com/vi/vidTest01/default.jpg"));

        // 3. Resolution comparison & cache eviction contracts
        assertTrue(OnlineCatalogClient.estimateArtworkResolution("https://lh3.googleusercontent.com/xyz=w544-h544-l90-rj")
                > OnlineCatalogClient.estimateArtworkResolution("https://lh3.googleusercontent.com/xyz=w60-h60"));
        assertTrue(OnlineCatalogClient.estimateArtworkResolution("https://i.example.com/vi/a/hqdefault.jpg")
                > OnlineCatalogClient.estimateArtworkResolution("https://i.example.com/vi/a/mqdefault.jpg"));

        String artHelper = code(SRC + "AlbumArtHelper.java");
        assertTrue("AlbumArtHelper center-crops video thumbs and evicts low-res cached entries",
                artHelper.contains("centerCropSquareIfNeeded(")
                        && artHelper.contains("evictIfHigherResolutionAvailable(")
                        && artHelper.contains("evictCachesForItem(")
                        && artHelper.contains("isLowResCachedBitmap(")
                        && artHelper.contains("ONLINE_THUMB_PX = 544"));

        String hub = code(SRC + "OnlineHubView.java");
        assertTrue("OnlineHubView uses ONLINE_THUMB_PX and passes itemId for artwork eviction",
                hub.contains("AlbumArtHelper.ONLINE_THUMB_PX")
                        && hub.contains("AlbumArtHelper.remoteThumb(itemId, url, AlbumArtHelper.ONLINE_THUMB_PX)"));
    }

    @Test public void uiAndSourceContractsArePresent() throws Exception {
        String main = code(SRC + "MainActivity.java");
        assertFalse("Song info omits YouTube Music for online tracks",
                main.contains("YouTube Music"));
        assertFalse("Now Playing pill never displays YOUTUBE MUSIC",
                main.contains("YOUTUBE MUSIC"));
        assertTrue("MainActivity renders onlineQualityLine",
                main.contains("onlineQualityLine()"));
        assertTrue("MainActivity forwards live online drag seek for optimistic UI",
                main.contains("service.seekTo(pos)"));
        assertTrue("Tab 3 Library mounts OnlineHubView",
                main.contains("libraryOnlineHub"));
        assertTrue("MainActivity implements playTrack, playQueue, pushAlbum, pushLocalAlbum, STREAM UNAVAILABLE pill, and stream error toast",
                main.contains("void playTrack(")
                        && main.contains("void playQueue(")
                        && main.contains("void pushAlbum(")
                        && main.contains("void pushLocalAlbum(")
                        && main.contains("\"STREAM UNAVAILABLE\"")
                        && main.contains("onStreamError("));

        String mainXml = read(ROOT + "res/layout/activity_main.xml");
        assertTrue("Tab 3 Library layout has switcher and online slot",
                mainXml.contains("libraryModeSwitcherSlot")
                        && mainXml.contains("libraryOnlineSlot"));
        assertTrue("Root layout has 2dp x 2dp corner webAudioHost for unthrottled WebView",
                mainXml.contains("@+id/webAudioHost")
                        && mainXml.contains("android:layout_width=\"2dp\"")
                        && mainXml.contains("android:layout_height=\"2dp\"")
                        && mainXml.contains("android:alpha=\"0.01\""));

        String browse = code(SRC + "BrowsePage.java");
        assertTrue("BrowsePage hosts Local | Online switcher, opens AlbumPage for local albums, and routes online clicks via playQueue",
                browse.contains("OnlineHubView.buildModeSwitcher")
                        && browse.contains("pushLocalAlbum(")
                        && browse.contains("void playQueue(")
                        && browse.contains("onlineHub.setOnTrackTap"));

        String hub = code(SRC + "OnlineHubView.java");
        assertTrue("400ms debounced search", hub.contains("SEARCH_DEBOUNCE_MS = 400L"));
        assertTrue("Search prompt", hub.contains("Search songs, albums, artists..."));
        assertTrue("Top Trending carousel heading", hub.contains("\"TOP TRENDING\""));
        assertTrue("Top Albums carousel heading", hub.contains("\"TOP ALBUMS\""));
        assertTrue("Music For You heading", hub.contains("\"MUSIC FOR YOU\""));
        assertTrue("Results heading", hub.contains("\"RESULTS\""));
        assertTrue("Album cards open full-screen AlbumPage",
                hub.contains("pushAlbum(")
                        && !hub.contains("openAlbumSheet("));
        assertTrue("Local pill", hub.contains("\"Local\""));
        assertTrue("Online pill", hub.contains("\"Online\""));
        assertTrue("Calls fetchTopTrendingSongs, fetchTopAlbums, fetchMusicForYou",
                hub.contains("fetchTopTrendingSongs(")
                        && hub.contains("fetchTopAlbums(")
                        && hub.contains("fetchMusicForYou("));

        String album = code(SRC + "AlbumPage.java");
        assertTrue("AlbumPage extends Page with 140dp cover, Play All, Shuffle, and exact fetchAlbumDetails resolution",
                album.contains("extends Page")
                        && album.contains("dp(140)")
                        && album.contains("\"Play All\"")
                        && album.contains("\"Shuffle\"")
                        && album.contains("onlineAlbum.artworkUrl")
                        && album.contains("fetchAlbumDetails(")
                        && album.contains("popPage()"));

        String settings = code(SRC + "SettingsPage.java");
        assertFalse("Unused YouTube Music Premium (256 kbps) sign-in removed",
                settings.contains("YouTube Music Premium")
                        || settings.contains("showYtmPremiumDialog"));

        String prefs = code(SRC + "Prefs.java");
        assertFalse("Prefs has no YouTube cookie persistence",
                prefs.contains("ytmCookie") || prefs.contains("ytm_cookie"));

        String adapter = code(SRC + "TrackAdapter.java");
        assertFalse("No YT badge in TrackAdapter",
                adapter.contains("\"YT\""));

        String mini = code(SRC + "MiniPlayer.java");
        assertTrue("MiniPlayer loading state", mini.contains("Loading stream\\u2026"));

        String art = code(SRC + "AlbumArtHelper.java");
        assertTrue("AlbumArtHelper downloads remote artwork via HttpURLConnection and exposes remoteThumb",
                art.contains("downloadBitmap")
                        && art.contains("remoteThumb(")
                        && art.contains("HttpURLConnection"));

        String man = read(ROOT + "AndroidManifest.xml");
        assertTrue("MainActivity handles uiMode and screenLayout configChanges to block WebView recreation",
                man.contains("android:configChanges=\"orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden|uiMode\""));
        assertTrue("Manifest declares WAKE_LOCK for smooth background streaming",
                man.contains("android.permission.WAKE_LOCK"));
        assertTrue("PlayerService owns WebAudioEngine warmUp in application context for uninterrupted background/screen-off playback",
                code(SRC + "PlayerService.java").contains("WebAudioEngine.warmUp(getApplicationContext())"));
        assertFalse("MainActivity never pauses or detaches WebView in background",
                main.contains("webView.onPause")
                        || main.contains("webView.pauseTimers")
                        || main.contains("WebAudioEngine.detachHost(")
                        || main.contains("WebAudioEngine.warmUp("));

        assertFalse("Legacy WebViewStreamResolver.java is purged",
                new File(SRC + "WebViewStreamResolver.java").exists());

        String eng = read(SRC + "WebAudioEngine.java");
        String engCode = code(SRC + "WebAudioEngine.java");
        assertTrue("WebAudioEngine uses View.VISIBLE alpha=0.01f inside 2dp host, holds wake/wifi locks, blocks video chunks, and runs native events with 150ms debounced seek",
                engCode.contains("new BackgroundWebView(appCtx.getApplicationContext())")
                        && engCode.contains("warmUp(Context")
                        && engCode.contains("View.VISIBLE")
                        && engCode.contains("setAlpha(0.01f)")
                        && engCode.contains("View.LAYER_TYPE_HARDWARE")
                        && engCode.contains("PowerManager.PARTIAL_WAKE_LOCK")
                        && engCode.contains("WifiManager.WIFI_MODE_FULL_HIGH_PERF")
                        && engCode.contains("isVideoChunkUrl(")
                        && engCode.contains("mime=video")
                        && engCode.contains("mime%3dvideo")
                        && engCode.contains("@JavascriptInterface")
                        && engCode.contains("\"PulseTAudio\"")
                        && engCode.contains("SEEK_DEBOUNCE_MS = 150L")
                        && engCode.contains("'loadedmetadata'")
                        && engCode.contains("'play'")
                        && engCode.contains("'pause'")
                        && engCode.contains("'timeupdate'")
                        && engCode.contains("'ended'")
                        && engCode.contains("v.muted=false")
                        && engCode.contains("shouldInterceptRequest(")
                        && !engCode.contains("doubleclick.net")
                        && !engCode.contains("googlesyndication.com")
                        && engCode.contains("stopLoading()")
                        && engCode.contains("\"about:blank\"")
                        && eng.contains("cleanUrl.startsWith(\"https://\")"));
        assertFalse("WebAudioEngine never hides with INVISIBLE/GONE, never polls on 500ms loop, and has zero YouTube URLs",
                engCode.contains("setVisibility(View.INVISIBLE)")
                        || engCode.contains("setVisibility(View.GONE)")
                        || engCode.contains("SYNC_INTERVAL_MS")
                        || engCode.contains("syncRunnable")
                        || engCode.contains("ump=")
                        || engCode.contains("setDataSource(")
                        || eng.toLowerCase().contains("youtube")
                        || eng.toLowerCase().contains("googlevideo")
                        || eng.toLowerCase().contains("ytimg"));

        String svc = code(SRC + "PlayerService.java");
        assertTrue("PlayerService delegates online playback and format detection to WebAudioEngine and stops it on local tracks",
                svc.contains("WebAudioEngine.loadAndPlay(")
                        && svc.contains("WebAudioEngine.stop()")
                        && svc.contains("WebAudioEngine.play()")
                        && svc.contains("WebAudioEngine.pause()")
                        && svc.contains("WebAudioEngine.seekTo(")
                        && svc.contains("onAudioFormatDetected(")
                        && svc.contains("onResolvingChanged")
                        && svc.contains("onOnlineStreamError(")
                        && svc.contains("onStreamError("));
        assertFalse("PlayerService no longer calls MediaPlayer.setDataSource with HTTP headers",
                svc.contains("Uri.parse(t.streamUrl)"));
    }

    @Test
    public void v7OnlineAlbumBrowseIdAndPlaylistSerialization() throws IOException {
        Track t = Track.online("vid999", "Test Track One", "Test Artist One", "Test Single One",
                286000L, "https://lh3.googleusercontent.com/art=w544", "MPREb_test_one");
        assertEquals("MPREb_test_one", t.albumBrowseId);
        assertEquals("stereo", t.streamChannels);
        assertEquals(t, Track.cachedByKey("yt:vid999"));

        String pl = read(SRC + "Playlists.java");
        assertTrue(pl.contains("onlineTracks"));
        assertTrue(pl.contains("\"isOnline\""));
        assertTrue(pl.contains("\"videoId\""));
        assertTrue(pl.contains("\"albumBrowseId\""));
        assertTrue(pl.contains("\"artworkUrl\""));
        assertTrue(pl.contains("\"durationMs\""));
        assertTrue(pl.contains("static void addTrack(Context ctx, String playlistName, Track track)"));
    }

    @Test
    public void v7WebAudioEngineHardwareLayerDebounceAndBlocking() throws IOException {
        assertEquals(150L, WebAudioEngine.SEEK_DEBOUNCE_MS);
        assertTrue(WebAudioEngine.isBlockedAssetUrl(
                "https://example.com/styles/main.css?v=1"));
        String eng = read(SRC + "WebAudioEngine.java");
        assertTrue(eng.contains("View.LAYER_TYPE_HARDWARE"));
        assertTrue(eng.contains("userWantsPlay"));
        assertTrue(eng.contains("lastSyncPositionMs"));
        assertTrue(eng.contains("lastSyncSystemClockMs"));
    }

    @Test
    public void v7NavigationPlaybackSyncAndPages() throws IOException {
        String main = read(SRC + "MainActivity.java");
        assertTrue(main.contains("new AlbumPage(t)"));
        assertTrue(main.contains("new ArtistPage(artist)"));
        assertTrue(main.contains("syncLibrarySwitcherVisibility()"));
        assertTrue(main.contains("waveAnimRunnable"));
        assertTrue(main.contains("postOnAnimation("));
        assertTrue(main.contains("Playlists.addTrack(this, name, t)"));

        String svc = read(SRC + "PlayerService.java");
        assertTrue(svc.contains("boolean isCurrentlyPlaying()"));

        String albumPage = read(SRC + "AlbumPage.java");
        assertTrue(albumPage.contains("AlbumPage(Track onlineTrack)"));
        assertTrue(albumPage.contains("fetchAlbumDetails("));
        assertFalse(albumPage.contains("seedTrack.title + \" \" + seedTrack.artist"));

        String artistPage = read(SRC + "ArtistPage.java");
        assertTrue(artistPage.contains("class ArtistPage extends Page"));
        assertTrue(artistPage.contains("TOP SONGS"));
        assertTrue(artistPage.contains("ALBUMS"));
        assertTrue(artistPage.contains("searchSongs(host, artistName)"));
        assertTrue(artistPage.contains("searchAlbums(host, artistName)"));
    }

    @Test
    public void backgroundAndScreenOffOnlinePlaybackContracts() throws IOException {
        String svc = code(SRC + "PlayerService.java");
        assertTrue(svc.contains("WebAudioEngine.warmUp(getApplicationContext())"));
        assertTrue(svc.contains("ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK"));
        assertTrue(svc.contains("announceTrack(t)"));
        assertTrue(svc.contains("METADATA_KEY_ALBUM_ART"));
        assertTrue(svc.contains("case ACTION_TOGGLE:"));
        assertTrue(svc.contains("WebAudioEngine.play()"));
        assertTrue(svc.contains("WebAudioEngine.pause()"));
        assertTrue(svc.contains("WebAudioEngine.seekTo(webPositionMs)"));

        String eng = code(SRC + "WebAudioEngine.java");
        assertTrue(eng.contains("window.__ptUserWantsPlay"));
        assertTrue(eng.contains("visibilityState"));
        assertTrue(eng.contains("sharedWebView.onResume()"));
        assertTrue(eng.contains("sharedWebView.resumeTimers()"));
        assertTrue(eng.contains("setWebChromeClient(new WebChromeClient())"));
        assertTrue(eng.contains("PARTIAL_WAKE_LOCK"));
        assertTrue(eng.contains("WIFI_MODE_FULL_HIGH_PERF"));
        assertTrue(eng.contains("MIXED_CONTENT_ALWAYS_ALLOW"));
        assertFalse(eng.contains("requestAudioFocus("));
        assertFalse(eng.contains("OnAudioFocusChangeListener"));
        assertTrue(svc.contains("abandonLocalAudioFocus()"));
        assertTrue(svc.contains("if (isCurrentOnline() || audioManager == null)"));
        assertTrue(svc.contains("if (isCurrentOnline()) return;"));
        assertTrue(eng.contains("\"PulseTWebBridge\""));
        assertTrue(eng.contains("onPlaybackConfirmed("));
        assertTrue(eng.contains("button[aria-label*=\\\"Play\\\"]"));
    }

    @Test
    public void onlinePlaylistsSeparatedAndSongInfoClean() throws IOException {
        String pl = code(SRC + "Playlists.java");
        assertTrue(pl.contains("KEY_LOCAL = \"local_playlists\""));
        assertTrue(pl.contains("KEY_ONLINE = \"online_playlists\""));
        assertTrue(pl.contains("ONLINE_LIKED_NAME = \"Online Liked Songs\""));
        assertTrue(pl.contains("loadOnline(Context ctx)"));
        assertTrue(pl.contains("createOnline(Context ctx, String name)"));
        assertTrue(pl.contains("toggleOnlineLike(Context ctx, Track t)"));

        String hub = code(SRC + "OnlineHubView.java");
        assertTrue(hub.contains("YOUR ONLINE PLAYLISTS"));
        assertTrue(hub.contains("+ New Playlist"));
        assertTrue(hub.contains("pushOnlinePlaylist("));
        assertFalse(hub.contains("\"YT\""));

        String artist = code(SRC + "ArtistPage.java");
        assertFalse(artist.contains("\"YT\""));

        String album = code(SRC + "AlbumPage.java");
        assertTrue(album.contains("forOnlinePlaylist(String playlistName)"));
        assertTrue(album.contains("ONLINE PLAYLIST"));

        String main = code(SRC + "MainActivity.java");
        assertTrue(main.contains("Playlists.toggleOnlineLike("));
        assertTrue(main.contains("Playlists.loadOnline("));
        assertTrue(main.contains("if (!t.isOnline)"));
        assertFalse(main.contains("YouTube Music (InnerTube)"));
        assertTrue(main.contains("boolean hideSwitcher = !overlay.isEmpty();"));

        String browse = code(SRC + "BrowsePage.java");
        assertTrue(browse.contains("switcherSlot.setVisibility(View.GONE);"));
    }

    @Test
    public void hq256KbpsItagDetectionAndExternalStreamSource() throws IOException {
        WebAudioEngine.FormatInfo opus256 = WebAudioEngine.detectMediaFormat(
                "https://media.example.com/videoplayback?itag=774&mime=audio%2Fwebm");
        assertNotNull(opus256);
        assertEquals("OPUS", opus256.codec);
        assertEquals(48000, opus256.sampleRateHz);
        assertEquals(256, opus256.bitrateKbps);

        WebAudioEngine.FormatInfo aac256 = WebAudioEngine.detectMediaFormat(
                "https://media.example.com/videoplayback?itag=141&mime=audio%2Fmp4");
        assertNotNull(aac256);
        assertEquals("AAC", aac256.codec);
        assertEquals(44100, aac256.sampleRateHz);
        assertEquals(256, aac256.bitrateKbps);

        WebAudioEngine.FormatInfo opus128 = WebAudioEngine.detectMediaFormat(
                "https://media.example.com/videoplayback?itag=251&mime=audio%2Fwebm");
        assertNotNull(opus128);
        assertEquals("OPUS", opus128.codec);
        assertEquals(48000, opus128.sampleRateHz);
        assertEquals(128, opus128.bitrateKbps);

        WebAudioEngine.FormatInfo aac130 = WebAudioEngine.detectMediaFormat(
                "https://media.example.com/videoplayback?itag=140&mime=audio%2Fmp4");
        assertNotNull(aac130);
        assertEquals(130, aac130.bitrateKbps);

        Track t = Track.online("vid774", "Hi-Res Song", "Artist", "Album",
                210000L, "https://lh3.googleusercontent.com/cover", "MPREb_1");
        t.streamCodec = opus256.codec;
        t.streamSampleRateHz = opus256.sampleRateHz;
        t.streamBitrateKbps = opus256.bitrateKbps;
        assertEquals("OPUS \u00B7 48 KHZ \u00B7 256 KBPS",
                AudioInfo.fromOnlineTrack(t).onlineQualityLine());

        t.streamCodec = aac256.codec;
        t.streamSampleRateHz = aac256.sampleRateHz;
        t.streamBitrateKbps = aac256.bitrateKbps;
        assertEquals("AAC \u00B7 44.1 KHZ \u00B7 256 KBPS",
                AudioInfo.fromOnlineTrack(t).onlineQualityLine());

        assertEquals(3000, OnlineCatalogClient.EXTERNAL_STREAM_TIMEOUT_MS);
        assertEquals("https://resolver.example.com/stream?title=Hello+World&artist=A+%26+B",
                OnlineCatalogClient.buildExternalStreamUrl(
                        "https://resolver.example.com/stream", "Hello World", "A & B"));
        assertEquals("https://resolver.example.com/api?key=1&title=Song&artist=Art",
                OnlineCatalogClient.buildExternalStreamUrl(
                        "https://resolver.example.com/api?key=1", "Song", "Art"));

        String prefs = code(SRC + "Prefs.java");
        assertTrue(prefs.contains("externalStreamSource()"));
        assertTrue(prefs.contains("Off (Default)"));

        String settings = code(SRC + "SettingsPage.java");
        assertTrue(settings.contains("External Stream Source"));
        assertTrue(settings.contains("showExternalStreamDialog()"));

        String svc = code(SRC + "PlayerService.java");
        assertTrue(svc.contains("OnlineCatalogClient.resolveExternalStream("));
        assertTrue(svc.contains("startWebEngineForTrack("));
    }

    @Test
    public void studioAlbumBrowseIdExtractionCompilationExclusionAndExactTracklist() throws IOException {
        // 1. Extract MPREb_ album browseId + params from menuNavigationItemRenderer when flexColumns lack browseEndpoint
        String trackWithMenuAlbumJson = "{"
                + "\"contents\":{"
                + "\"musicResponsiveListItemRenderer\":{"
                + "\"playlistItemData\":{\"videoId\":\"vid_studio_1\"},"
                + "\"flexColumns\":["
                + "{\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"Test Track One\"}]}}},"
                + "{\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"Test Artist One\"}]}}}"
                + "],"
                + "\"menu\":{\"menuRenderer\":{\"items\":[{"
                + "\"menuNavigationItemRenderer\":{"
                + "\"text\":{\"runs\":[{\"text\":\"Go to album\"}]},"
                + "\"navigationEndpoint\":{\"browseEndpoint\":{"
                + "\"browseId\":\"MPREb_StudioAlpha\","
                + "\"params\":\"ggMFEAEYAQ%3D%3D\","
                + "\"browseEndpointContextSupportedConfigs\":{\"browseEndpointContextMusicConfig\":{\"pageType\":\"MUSIC_PAGE_TYPE_ALBUM\"}}"
                + "}}"
                + "}"
                + "}]}}"
                + "}}}";
        List<Track> parsedTracks = OnlineCatalogClient.parseInnerTubeTracks(trackWithMenuAlbumJson, "");
        assertEquals(1, parsedTracks.size());
        assertEquals("MPREb_StudioAlpha", parsedTracks.get(0).albumBrowseId);
        assertEquals("ggMFEAEYAQ%3D%3D", parsedTracks.get(0).albumBrowseParams);

        // 2. Parse album shelf + filter out compilation playlists (VLPL..., VLRDCLAK...) when MPREb_ studio albums exist
        String albumSearchJson = "{"
                + "\"contents\":["
                + "{\"musicTwoRowItemRenderer\":{"
                + "\"title\":{\"runs\":[{\"text\":\"Compilation Mix\"}]},"
                + "\"subtitle\":{\"runs\":[{\"text\":\"Editorial\"}]},"
                + "\"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"VLRDCLAK5uy_mix\"}}"
                + "}},"
                + "{\"musicTwoRowItemRenderer\":{"
                + "\"title\":{\"runs\":[{\"text\":\"User Playlist\"}]},"
                + "\"subtitle\":{\"runs\":[{\"text\":\"Listener\"}]},"
                + "\"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"VLPLxyz123\"}}"
                + "}},"
                + "{\"musicTwoRowItemRenderer\":{"
                + "\"title\":{\"runs\":[{\"text\":\"Test Album One\"}]},"
                + "\"subtitle\":{\"runs\":[{\"text\":\"Album\"},{\"text\":\"Test Artist One\"},{\"text\":\"2024\"}]},"
                + "\"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"MPREb_StudioAlpha\",\"params\":\"p_alpha\"}}"
                + "}},"
                + "{\"musicTwoRowItemRenderer\":{"
                + "\"title\":{\"runs\":[{\"text\":\"Private Release\"}]},"
                + "\"subtitle\":{\"runs\":[{\"text\":\"Album\"},{\"text\":\"Test Artist Two\"},{\"text\":\"2023\"}]},"
                + "\"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"FEmusic_library_privately_owned_release_detail_99\"}}"
                + "}}"
                + "]}";
        List<OnlineCatalogClient.AlbumCard> rawAlbums = OnlineCatalogClient.parseInnerTubeAlbums(albumSearchJson);
        assertEquals(4, rawAlbums.size());
        List<OnlineCatalogClient.AlbumCard> studioOnly = OnlineCatalogClient.filterStudioAlbums(rawAlbums);
        assertEquals(2, studioOnly.size());
        assertEquals("MPREb_StudioAlpha", studioOnly.get(0).browseId);
        assertEquals("p_alpha", studioOnly.get(0).params);
        assertEquals("FEmusic_library_privately_owned_release_detail_99", studioOnly.get(1).browseId);

        // Fallback preserves playlists only when no MPREb_ match exists
        List<OnlineCatalogClient.AlbumCard> onlyCompilations = new ArrayList<>();
        onlyCompilations.add(new OnlineCatalogClient.AlbumCard("VLPLonly", "Fallback Mix", "Listener", "", ""));
        assertEquals(1, OnlineCatalogClient.filterStudioAlbums(onlyCompilations).size());

        // 3. Exact studio album browse response parsing: header metadata, =w544 artwork upgrade, and ordered musicShelfRenderer tracklist
        String albumBrowseJson = "{"
                + "\"header\":{\"musicResponsiveHeaderRenderer\":{"
                + "\"title\":{\"runs\":[{\"text\":\"Test Album One\"}]},"
                + "\"straplineTextOne\":{\"runs\":[{\"text\":\"Test Artist One\"}]},"
                + "\"subtitle\":{\"runs\":[{\"text\":\"Album\"},{\"text\":\"2024\"}]},"
                + "\"thumbnail\":{\"musicThumbnailRenderer\":{\"thumbnail\":{\"thumbnails\":["
                + "{\"url\":\"https://lh3.googleusercontent.com/cover=w120-h120-l90-rj\",\"width\":120,\"height\":120}"
                + "]}}}"
                + "}},"
                + "\"contents\":{\"musicShelfRenderer\":{\"contents\":["
                + "{\"musicResponsiveListItemRenderer\":{"
                + "\"playlistItemData\":{\"videoId\":\"trk1\"},"
                + "\"flexColumns\":["
                + "{\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"Test Track One\"}]}}},"
                + "{\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"3:15\"}]}}}"
                + "]"
                + "}},"
                + "{\"musicResponsiveListItemRenderer\":{"
                + "\"playlistItemData\":{\"videoId\":\"trk2\"},"
                + "\"flexColumns\":["
                + "{\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"Test Track Two\"}]}}},"
                + "{\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"4:05\"}]}}}"
                + "]"
                + "}}"
                + "]}}"
                + "}";
        OnlineCatalogClient.AlbumDetails details = OnlineCatalogClient.parseInnerTubeAlbumDetails(
                albumBrowseJson, "MPREb_StudioAlpha", "", "", "", "");
        assertEquals("MPREb_StudioAlpha", details.browseId);
        assertEquals("Test Album One", details.title);
        assertEquals("Test Artist One", details.artist);
        assertEquals("2024", details.year);
        assertEquals("https://lh3.googleusercontent.com/cover=w544-h544-l90-rj", details.artworkUrl);
        assertEquals(2, details.tracks.size());
        assertEquals("Test Track One", details.tracks.get(0).title);
        assertEquals("Test Track Two", details.tracks.get(1).title);
        assertEquals("Test Artist One", details.tracks.get(0).artist);
        assertEquals("Test Album One", details.tracks.get(0).album);
        assertEquals("MPREb_StudioAlpha", details.tracks.get(0).albumBrowseId);
    }

    @Test
    public void pullToRefreshCacheBypassAndNewReleasesContracts() throws IOException {
        // 1. In-memory catalog cache populate + clearCatalogCache bypass
        OnlineCatalogClient.clearCatalogCache(null);
        List<String> langs = Arrays.asList("ta", "en");
        String cacheKey = OnlineCatalogClient.catalogCacheKey("new_releases", langs);
        List<Track> seeded = Arrays.asList(
                Track.online("nr1", "Test Release One", "Test Artist One", "Test Album One",
                        200000L, "https://lh3.googleusercontent.com/nr1=w120-h120-l90-rj",
                        "MPREb_test_album")
        );
        OnlineCatalogClient.putCachedTracks(null, cacheKey, "", seeded);
        assertNotNull(OnlineCatalogClient.readCachedTracks(null, cacheKey));
        assertEquals("https://lh3.googleusercontent.com/nr1=w544-h544-l90-rj",
                OnlineCatalogClient.readCachedTracks(null, cacheKey).tracks.get(0).artworkUrl);

        OnlineCatalogClient.clearCatalogCache(null);
        assertNull(OnlineCatalogClient.readCachedTracks(null, cacheKey));

        // 2. New Releases language-tailored queries
        List<String> nrQueries = OnlineCatalogClient.newReleaseQueriesForLanguages(langs, true);
        assertFalse(nrQueries.isEmpty());
        assertTrue(nrQueries.get(0).contains("Tamil"));

        // 3. OnlineCatalogClient exposes forceRefresh overloads for all 5 shelves
        String client = code(SRC + "OnlineCatalogClient.java");
        assertTrue(client.contains("fetchNewReleases(Context ctx, boolean forceRefresh)")
                && client.contains("fetchTopTrendingSongs(Context ctx, boolean forceRefresh)")
                && client.contains("fetchTopAlbums(Context ctx, boolean forceRefresh)")
                && client.contains("fetchQuickPicks(Context ctx, boolean forceRefresh)")
                && client.contains("fetchMusicForYou(Context ctx, boolean forceRefresh)")
                && client.contains("clearCatalogCache(Context ctx)"));

        // 4. OnlineHubView pure-Java PullRefreshScrollView (140dp threshold), Online pill reselect, & all 5 shelves
        String hub = code(SRC + "OnlineHubView.java");
        assertTrue(hub.contains("PULL_REFRESH_THRESHOLD_DP = 140")
                && hub.contains("class PullRefreshScrollView extends ScrollView")
                && hub.contains("\"Release to refresh\"")
                && hub.contains("\"Refreshing catalog\\u2026\"")
                && hub.contains("scrollToTopAndRefresh()")
                && hub.contains("setOnOnlineReselect(")
                && hub.contains("clearCatalogCache(host)")
                && hub.contains("\"NEW RELEASES\"")
                && hub.contains("\"QUICK PICKS\""));
        assertTrue(code(SRC + "MainActivity.java").contains("librarySwitcher.setOnOnlineReselect("));
        assertTrue(code(SRC + "BrowsePage.java").contains("modeSwitcher.setOnOnlineReselect("));
    }

    @Test
    public void onlineLikedAndSavedAlbumHighResArtworkContracts() throws IOException {
        // 1. Empty liked list -> empty artwork list (heart placeholder only)
        assertTrue(Playlists.resolvePlaylistCoverArtUrls(new ArrayList<>()).isEmpty());

        // 2. 1-3 liked tracks -> single high-res cover from most recently liked track
        List<Track> twoTracks = Arrays.asList(
                Track.online("v1", "Test Track One", "Test Artist One", "Test Album One",
                        180000L, "https://lh3.googleusercontent.com/older=w120-h120-l90-rj", "MPREb_1"),
                Track.online("v2", "Test Track Two", "Test Artist Two", "Test Album Two",
                        190000L, "https://lh3.googleusercontent.com/newest=w120-h120-l90-rj", "MPREb_2")
        );
        ArrayList<String> singleArt = Playlists.resolvePlaylistCoverArtUrls(twoTracks);
        assertEquals(1, singleArt.size());
        assertEquals("https://lh3.googleusercontent.com/newest=w544-h544-l90-rj", singleArt.get(0));

        // 3. 4+ liked tracks with distinct artwork -> 4 URLs for 2x2 collage (most recent first)
        List<Track> fourTracks = Arrays.asList(
                Track.online("v1", "T1", "A1", "AL1", 180000L,
                        "https://lh3.googleusercontent.com/art1=w120-h120-l90-rj", "MPREb_1"),
                Track.online("v2", "T2", "A2", "AL2", 180000L,
                        "https://lh3.googleusercontent.com/art2=w120-h120-l90-rj", "MPREb_2"),
                Track.online("v3", "T3", "A3", "AL3", 180000L,
                        "https://lh3.googleusercontent.com/art3=w120-h120-l90-rj", "MPREb_3"),
                Track.online("v4", "T4", "A4", "AL4", 180000L,
                        "https://lh3.googleusercontent.com/art4=w120-h120-l90-rj", "MPREb_4")
        );
        ArrayList<String> collage = Playlists.resolvePlaylistCoverArtUrls(fourTracks);
        assertEquals(4, collage.size());
        assertEquals("https://lh3.googleusercontent.com/art4=w544-h544-l90-rj", collage.get(0));
        assertEquals("https://lh3.googleusercontent.com/art1=w544-h544-l90-rj", collage.get(3));

        // 4. Saved online albums persist high-res artwork alongside MPREb_ browseId, title, artist
        List<Playlists.SavedAlbum> savedList = Arrays.asList(
                new Playlists.SavedAlbum("MPREb_test_album", "p1", "Test Album One",
                        "Test Artist One", "2025",
                        "https://lh3.googleusercontent.com/alb=w120-h120-l90-rj")
        );
        String json = Playlists.savedAlbumsToJson(savedList);
        ArrayList<Playlists.SavedAlbum> restored = Playlists.savedAlbumsFromJson(json);
        assertEquals(1, restored.size());
        assertEquals("MPREb_test_album", restored.get(0).browseId);
        assertEquals("Test Album One", restored.get(0).title);
        assertEquals("Test Artist One", restored.get(0).artist);
        assertEquals("https://lh3.googleusercontent.com/alb=w544-h544-l90-rj",
                restored.get(0).artworkUrl);

        // 5. UI integration checks across OnlineHubView, AlbumPage, AlbumGridAdapter, BrowsePage
        String hub = code(SRC + "OnlineHubView.java");
        assertTrue(hub.contains("Playlists.resolvePlaylistCoverArtUrls(")
                && hub.contains("Playlists.loadSavedOnlineAlbums(")
                && hub.contains("buildSavedOnlineAlbumCard("));

        String albumPage = code(SRC + "AlbumPage.java");
        assertTrue(albumPage.contains("Playlists.toggleSavedOnlineAlbum(")
                && albumPage.contains("Playlists.resolvePlaylistCoverArtUrls("));

        String gridAdapter = code(SRC + "AlbumGridAdapter.java");
        assertTrue(gridAdapter.contains("remoteArtUrl")
                && gridAdapter.contains("AlbumArtHelper.remoteThumb("));

        String browse = code(SRC + "BrowsePage.java");
        assertTrue(browse.contains("Playlists.loadSavedOnlineAlbums(")
                && browse.contains("c.onlineAlbum != null"));
    }

    @Test
    public void searchModeHidesHomeContainerWithGoneForZeroBlankGap() throws IOException {
        String hub = code(SRC + "OnlineHubView.java");
        assertTrue("homeContainer and homeScroll both collapse with View.GONE during active search",
                hub.contains("showSearchPendingMode(")
                        && hub.contains("homeContainer.setVisibility(View.GONE)")
                        && hub.contains("homeScroll.setVisibility(View.GONE)")
                        && hub.contains("searchPanel.setVisibility(View.VISIBLE)"));
        assertTrue("homeContainer and homeScroll restore with View.VISIBLE when search is cleared",
                hub.contains("searchPanel.setVisibility(View.GONE)")
                        && hub.contains("homeContainer.setVisibility(View.VISIBLE)")
                        && hub.contains("homeScroll.setVisibility(View.VISIBLE)"));
        assertFalse("OnlineHubView never uses View.INVISIBLE to hide browse sections",
                hub.contains("View.INVISIBLE"));
    }
}
