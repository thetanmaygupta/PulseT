package com.pulset.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java unauthenticated web InnerTube catalog &amp; search client
 * ({@code WEB_REMIX} context with runtime-fetched {@code visitorData},
 * {@code hl="en"}, {@code gl="IN"}), plus optional custom catalog provider
 * override from {@link Prefs}. Zero hardcoded private developer API keys and
 * zero external dependencies.
 */
final class OnlineCatalogClient {

    static final String INNERTUBE_ORIGIN = "https://music.youtube.com";
    static final String INNERTUBE_BROWSE_URL =
            "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false";
    static final String INNERTUBE_SEARCH_URL =
            "https://music.youtube.com/youtubei/v1/search?prettyPrint=false";
    static final String INNERTUBE_VISITOR_URL =
            "https://music.youtube.com/youtubei/v1/visitor_id?prettyPrint=false";
    static final String INNERTUBE_CLIENT_NAME = "WEB_REMIX";
    static final String INNERTUBE_CLIENT_VERSION = "1.20260101.01.00";
    static final String DEFAULT_HL = "en";
    static final String DEFAULT_GL = "IN";

    static final String QUICK_PICKS_BROWSE_ID = "FEmusic_home";
    static final String SONGS_SEARCH_PARAMS = "EgWKAQIIAWoKEAMQBBAJEAoQBQ%3D%3D";
    static final String ALBUMS_SEARCH_PARAMS = "EgWKAQIYAWoKEAMQBBAJEAoQBQ%3D%3D";

    static final String MUSIC_VIDEO_TYPE_ATV = "MUSIC_VIDEO_TYPE_ATV";
    static final String MUSIC_VIDEO_TYPE_OMV = "MUSIC_VIDEO_TYPE_OMV";
    static final String MUSIC_VIDEO_TYPE_UGC = "MUSIC_VIDEO_TYPE_UGC";

    static final String ALBUM_BROWSE_PREFIX = "MPREb_";
    static final String PRIVATELY_OWNED_ALBUM_PREFIX = "FEmusic_library_privately_owned_release_detail";

    static final String DEFAULT_OPEN_CATALOG_URL = INNERTUBE_ORIGIN;
    static final String DEFAULT_APP_NAME = "PulseT";
    static final String DEFAULT_MUSIC_FOR_YOU_SEED = "Bollywood & Global Hits";

    static final long SHORT_TEASER_MS = 75_000L;
    static final long FULL_TRACK_MIN_MS = 120_000L;
    static final long DURATION_MATCH_TOLERANCE_MS = 15_000L;
    static final long CATALOG_CACHE_TTL_MS = 10L * 60L * 1000L;
    static final String CATALOG_CACHE_PREFS = "pulset_catalog_cache";
    private static final long VISITOR_TTL_MS = 30L * 60L * 1000L;

    static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/124.0.0.0 Mobile Safari/537.36";

    private static final String[] SPAM_KEYWORDS = {
        "type beat", "slowed + reverb", "slowed and reverb",
        "slowed & reverb", "slowed reverb", "1 hour loop",
        "10 hour loop", "ringtone"
    };

    private static final Pattern VISITOR_HTML_PATTERN =
            Pattern.compile("\"VISITOR_DATA\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ART_WH_PATTERN =
            Pattern.compile("=w(\\d+)-h(\\d+)([^&?#\\s]*)");
    private static final Pattern ART_S_PATTERN =
            Pattern.compile("=s(\\d+)([^&?#\\s]*)");

    private static volatile String configuredCatalogUrl = "";
    private static volatile String configuredApiKey = "";
    private static volatile String configuredHeadersRaw = "";
    private static volatile String cachedVisitorData = "";
    private static volatile long cachedVisitorAtMs = 0L;

    static final class CachedShelf {
        final long storedAtMs;
        final String subtitle;
        final List<Track> tracks;
        final List<AlbumCard> albums;

        CachedShelf(long storedAtMs, String subtitle,
                    List<Track> tracks, List<AlbumCard> albums) {
            this.storedAtMs = storedAtMs;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.tracks = tracks;
            this.albums = albums;
        }
    }

    private static final ConcurrentHashMap<String, CachedShelf> MEM_CACHE =
            new ConcurrentHashMap<>();

    private OnlineCatalogClient() { }

    static final class AlbumCard {
        final String browseId;
        final String title;
        final String artist;
        final String year;
        final String artworkUrl;
        final String params;

        AlbumCard(String browseId, String title, String artist, String year, String artworkUrl) {
            this(browseId, title, artist, year, artworkUrl, "");
        }

        AlbumCard(String browseId, String title, String artist, String year,
                  String artworkUrl, String params) {
            this.browseId = browseId == null ? "" : browseId;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.year = year == null ? "" : year;
            this.artworkUrl = artworkUrl == null ? "" : upgradeArtworkUrl(artworkUrl);
            this.params = params == null ? "" : params;
        }
    }

    static final class AlbumDetails {
        final String browseId;
        final String title;
        final String artist;
        final String year;
        final String artworkUrl;
        final List<Track> tracks;

        AlbumDetails(String browseId, String title, String artist, String year,
                     String artworkUrl, List<Track> tracks) {
            this.browseId = browseId == null ? "" : browseId;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.year = year == null ? "" : year;
            this.artworkUrl = artworkUrl == null ? "" : upgradeArtworkUrl(artworkUrl);
            this.tracks = tracks == null ? new ArrayList<>() : tracks;
        }
    }

    static final class MusicForYouResult {
        final List<Track> tracks;
        final String subtitle;

        MusicForYouResult(List<Track> tracks, String subtitle) {
            this.tracks = tracks == null ? new ArrayList<>() : tracks;
            this.subtitle = subtitle == null ? "" : subtitle;
        }
    }

    // ------------------------------------------------------------------ dynamic provider & language config

    static void configureFromPrefs(Context ctx) {
        if (ctx == null) return;
        try {
            Prefs prefs = new Prefs(ctx);
            setCatalogConfig(prefs.catalogProviderUrl(),
                    prefs.catalogApiKey(),
                    prefs.catalogRequestHeaders());
        } catch (Throwable ignored) { }
    }

    static void setCatalogConfig(String url, String apiKey, String headersRaw) {
        configuredCatalogUrl = url == null ? "" : url.trim();
        configuredApiKey = apiKey == null ? "" : apiKey.trim();
        configuredHeadersRaw = headersRaw == null ? "" : headersRaw.trim();
    }

    static String resolveCatalogBaseUrl() {
        String raw = configuredCatalogUrl;
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_OPEN_CATALOG_URL;
        }
        String base = raw.trim();
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            base = "https://" + base;
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base;
    }

    static boolean isUsingCustomProvider() {
        return configuredCatalogUrl != null && !configuredCatalogUrl.trim().isEmpty();
    }

    static String buildWatchUrl(String videoId, String quality) {
        if (videoId == null) return "";
        String id = videoId.trim();
        if (id.isEmpty()) return "";
        if (id.startsWith("http://") || id.startsWith("https://")) {
            return id;
        }
        if (isUsingCustomProvider()) {
            return buildOpenStreamUrl(id);
        }
        try {
            String url = "https://m.youtube.com/watch?v=" + URLEncoder.encode(id, "UTF-8");
            if (Prefs.QUALITY_DATA_SAVER.equals(quality)) {
                url += "&vq=small";
            }
            return url;
        } catch (Exception e) {
            String url = "https://m.youtube.com/watch?v=" + id;
            if (Prefs.QUALITY_DATA_SAVER.equals(quality)) {
                url += "&vq=small";
            }
            return url;
        }
    }

    static String buildOpenStreamUrl(String trackId) {
        if (trackId == null) return "";
        String id = trackId.trim();
        if (id.isEmpty()) return "";
        if (id.startsWith("http://") || id.startsWith("https://")) {
            return id;
        }
        if (!isUsingCustomProvider()) {
            return buildWatchUrl(id, Prefs.QUALITY_AUTO);
        }
        try {
            return resolveCatalogBaseUrl() + "/tracks/"
                    + URLEncoder.encode(id, "UTF-8")
                    + "/stream?app_name=" + URLEncoder.encode(DEFAULT_APP_NAME, "UTF-8");
        } catch (Exception e) {
            return resolveCatalogBaseUrl() + "/tracks/" + id + "/stream?app_name=" + DEFAULT_APP_NAME;
        }
    }

    static Map<String, String> buildRequestHeaders(String apiKey, String headersRaw) {
        Map<String, String> headers = new LinkedHashMap<>();
        String raw = headersRaw == null ? "" : headersRaw.trim();
        if (!raw.isEmpty()) {
            if (raw.startsWith("{")) {
                try {
                    JSONObject obj = new JSONObject(raw);
                    Iterator<String> keys = obj.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        String v = obj.optString(k, "").trim();
                        if (k != null && !k.trim().isEmpty() && !v.isEmpty()) {
                            headers.put(k.trim(), v);
                        }
                    }
                } catch (Exception ignored) { }
            } else {
                for (String line : raw.split("\\r?\\n")) {
                    int colon = line.indexOf(':');
                    if (colon > 0) {
                        String k = line.substring(0, colon).trim();
                        String v = line.substring(colon + 1).trim();
                        if (!k.isEmpty() && !v.isEmpty()) {
                            headers.put(k, v);
                        }
                    }
                }
            }
        }
        String key = apiKey == null ? "" : apiKey.trim();
        if (!key.isEmpty()) {
            if (!headers.containsKey("X-API-Key") && !headers.containsKey("Authorization")) {
                headers.put("X-API-Key", key);
            }
        }
        return headers;
    }

    static List<String> resolveActiveLanguages(Context ctx) {
        if (ctx != null) {
            try {
                return new Prefs(ctx).activePreferredLanguages();
            } catch (Throwable ignored) { }
        }
        return new ArrayList<>(Prefs.DEFAULT_REGIONAL_LANGUAGES);
    }

    private static boolean hasActiveLearnedOrPinnedLanguages(Context ctx) {
        if (ctx == null) return false;
        try {
            Prefs p = new Prefs(ctx);
            if (Prefs.LANG_MODE_PINNED.equals(p.languageMode()) && !p.pinnedLanguages().isEmpty()) {
                return true;
            }
            return p.hasLearnedLanguages();
        } catch (Throwable ignored) {
            return false;
        }
    }

    static List<String> trendingShelfQueriesForLanguages(List<String> langs, boolean hasUserHistory) {
        List<String> out = new ArrayList<>();
        if (!hasUserHistory || langs == null || langs.isEmpty()) {
            out.add("Top Trending Songs India");
            out.add("Top Bollywood Hits");
            out.add("Global Top 50 Songs");
            return out;
        }
        for (String code : langs) {
            String q = shelfQueryForLanguage(code);
            if (!q.isEmpty() && !out.contains(q)) out.add(q);
            if (out.size() >= 3) break;
        }
        if (out.size() < 2) {
            out.add("Top Trending Songs India");
        }
        if (out.size() < 3) {
            out.add("Global Top 50 Songs");
        }
        return out;
    }

    static String shelfQueryForLanguage(String code) {
        if (code == null) return "";
        switch (code.trim().toLowerCase(Locale.US)) {
            case "hi": return "Top Hindi Hits";
            case "en": return "Global Top 50 Songs";
            case "pa": return "Top Punjabi Hits";
            case "ta": return "Top Tamil Hits";
            case "te": return "Top Telugu Hits";
            case "bn": return "Top Bengali Hits";
            case "mr": return "Top Marathi Hits";
            case "kn": return "Top Kannada Hits";
            case "ml": return "Top Malayalam Hits";
            case "gu": return "Top Gujarati Hits";
            case "es": return "Top Latin Hits";
            case "ko": return "Top K-Pop Hits";
            case "ja": return "Top J-Pop Hits";
            default: return "Top Trending Songs";
        }
    }

    // ------------------------------------------------------------------ InnerTube WEB_REMIX context & visitorData

    static JSONObject buildInnerTubeContext(String visitorData) {
        JSONObject client = new JSONObject();
        try {
            client.put("clientName", INNERTUBE_CLIENT_NAME);
            client.put("clientVersion", INNERTUBE_CLIENT_VERSION);
            client.put("hl", DEFAULT_HL);
            client.put("gl", DEFAULT_GL);
            if (visitorData != null && !visitorData.trim().isEmpty()) {
                client.put("visitorData", visitorData.trim());
            }
            JSONObject root = new JSONObject();
            root.put("client", client);
            return root;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static String parseVisitorDataFromHtml(String html) {
        if (html == null || html.isEmpty()) return "";
        Matcher m = VISITOR_HTML_PATTERN.matcher(html);
        if (m.find()) {
            String val = m.group(1);
            return val == null ? "" : val.trim();
        }
        return "";
    }

    static String fetchVisitorDataIfNeeded() {
        long now = System.currentTimeMillis();
        String cached = cachedVisitorData;
        if (!cached.isEmpty() && (now - cachedVisitorAtMs) < VISITOR_TTL_MS) {
            return cached;
        }
        // 1. Try unauthenticated visitor_id endpoint
        try {
            JSONObject body = new JSONObject();
            body.put("context", buildInnerTubeContext(""));
            String resp = postInnerTubeJson(INNERTUBE_VISITOR_URL, body.toString(), "");
            JSONObject root = new JSONObject(resp);
            JSONObject respCtx = root.optJSONObject("responseContext");
            String vd = respCtx != null ? respCtx.optString("visitorData", "").trim() : "";
            if (vd.isEmpty()) {
                vd = root.optString("visitorData", "").trim();
            }
            if (!vd.isEmpty()) {
                cachedVisitorData = vd;
                cachedVisitorAtMs = now;
                return vd;
            }
        } catch (Throwable ignored) { }

        // 2. Fallback: parse runtime VISITOR_DATA from web landing page
        try {
            String html = getText(INNERTUBE_ORIGIN + "/");
            String vd = parseVisitorDataFromHtml(html);
            if (!vd.isEmpty()) {
                cachedVisitorData = vd;
                cachedVisitorAtMs = now;
                return vd;
            }
        } catch (Throwable ignored) { }

        return cachedVisitorData;
    }

    // ------------------------------------------------------------------ in-memory & disk catalog cache

    static String catalogCacheKey(String shelf, List<String> activeLangs) {
        StringBuilder sb = new StringBuilder(shelf == null ? "" : shelf);
        sb.append('|');
        if (activeLangs != null) {
            for (int i = 0; i < activeLangs.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(activeLangs.get(i));
            }
        }
        sb.append('|').append(isUsingCustomProvider() ? configuredCatalogUrl : "it");
        return sb.toString();
    }

    static void clearCatalogCache(Context ctx) {
        MEM_CACHE.clear();
        if (ctx != null) {
            try {
                ctx.getApplicationContext()
                        .getSharedPreferences(CATALOG_CACHE_PREFS, Context.MODE_PRIVATE)
                        .edit().clear().apply();
            } catch (Throwable ignored) { }
        }
    }

    static void putCachedTracks(Context ctx, String key, String subtitle, List<Track> tracks) {
        if (key == null || tracks == null || tracks.isEmpty()) return;
        long now = System.currentTimeMillis();
        List<Track> copy = new ArrayList<>(tracks.size());
        for (Track t : tracks) {
            if (t == null) continue;
            String upgraded = upgradeArtworkUrl(t.artworkUrl);
            if (upgraded.equals(t.artworkUrl)) {
                copy.add(t);
            } else {
                Track nt = Track.online(t.videoId, t.title, t.artist, t.album,
                        t.durationMs, upgraded, t.albumBrowseId);
                nt.albumBrowseParams = t.albumBrowseParams;
                nt.musicVideoType = t.musicVideoType;
                copy.add(nt);
            }
        }
        MEM_CACHE.put(key, new CachedShelf(now, subtitle, copy, null));
        if (ctx != null) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("ts", now);
                obj.put("subtitle", subtitle == null ? "" : subtitle);
                JSONArray arr = new JSONArray();
                for (Track t : copy) {
                    if (t == null) continue;
                    JSONObject to = new JSONObject();
                    to.put("videoId", t.videoId == null ? "" : t.videoId);
                    to.put("title", t.title == null ? "" : t.title);
                    to.put("artist", t.artist == null ? "" : t.artist);
                    to.put("album", t.album == null ? "" : t.album);
                    to.put("durationMs", t.durationMs);
                    to.put("artworkUrl", t.artworkUrl == null ? "" : upgradeArtworkUrl(t.artworkUrl));
                    to.put("albumBrowseId", t.albumBrowseId == null ? "" : t.albumBrowseId);
                    to.put("albumBrowseParams", t.albumBrowseParams == null ? "" : t.albumBrowseParams);
                    to.put("musicVideoType", t.musicVideoType == null ? "" : t.musicVideoType);
                    arr.put(to);
                }
                obj.put("tracks", arr);
                ctx.getApplicationContext()
                        .getSharedPreferences(CATALOG_CACHE_PREFS, Context.MODE_PRIVATE)
                        .edit().putString(key, obj.toString()).apply();
            } catch (Throwable ignored) { }
        }
    }

    static CachedShelf readCachedTracks(Context ctx, String key) {
        if (key == null) return null;
        long now = System.currentTimeMillis();
        CachedShelf mem = MEM_CACHE.get(key);
        if (mem != null && mem.tracks != null && !mem.tracks.isEmpty()
                && (now - mem.storedAtMs) < CATALOG_CACHE_TTL_MS) {
            return mem;
        }
        if (ctx != null) {
            try {
                SharedPreferences sp = ctx.getApplicationContext()
                        .getSharedPreferences(CATALOG_CACHE_PREFS, Context.MODE_PRIVATE);
                String raw = sp.getString(key, "");
                if (raw != null && !raw.isEmpty()) {
                    JSONObject obj = new JSONObject(raw);
                    long ts = obj.optLong("ts", 0L);
                    if ((now - ts) < CATALOG_CACHE_TTL_MS) {
                        JSONArray arr = obj.optJSONArray("tracks");
                        List<Track> list = new ArrayList<>();
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject to = arr.optJSONObject(i);
                                if (to == null) continue;
                                String vid = to.optString("videoId", "").trim();
                                if (vid.isEmpty()) continue;
                                Track t = Track.online(
                                        vid,
                                        to.optString("title", ""),
                                        to.optString("artist", ""),
                                        to.optString("album", ""),
                                        to.optLong("durationMs", 0L),
                                        to.optString("artworkUrl", ""),
                                        to.optString("albumBrowseId", ""));
                                t.albumBrowseParams = to.optString("albumBrowseParams", "");
                                t.musicVideoType = to.optString("musicVideoType", "");
                                list.add(t);
                            }
                        }
                        if (!list.isEmpty()) {
                            CachedShelf restored = new CachedShelf(
                                    ts, obj.optString("subtitle", ""), list, null);
                            MEM_CACHE.put(key, restored);
                            return restored;
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }
        return null;
    }

    static void putCachedAlbums(Context ctx, String key, List<AlbumCard> albums) {
        if (key == null || albums == null || albums.isEmpty()) return;
        long now = System.currentTimeMillis();
        List<AlbumCard> copy = new ArrayList<>(albums);
        MEM_CACHE.put(key, new CachedShelf(now, "", null, copy));
        if (ctx != null) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("ts", now);
                JSONArray arr = new JSONArray();
                for (AlbumCard c : copy) {
                    if (c == null) continue;
                    JSONObject ao = new JSONObject();
                    ao.put("browseId", c.browseId);
                    ao.put("title", c.title);
                    ao.put("artist", c.artist);
                    ao.put("year", c.year);
                    ao.put("artworkUrl", upgradeArtworkUrl(c.artworkUrl));
                    ao.put("params", c.params);
                    arr.put(ao);
                }
                obj.put("albums", arr);
                ctx.getApplicationContext()
                        .getSharedPreferences(CATALOG_CACHE_PREFS, Context.MODE_PRIVATE)
                        .edit().putString(key, obj.toString()).apply();
            } catch (Throwable ignored) { }
        }
    }

    static List<AlbumCard> readCachedAlbums(Context ctx, String key) {
        if (key == null) return null;
        long now = System.currentTimeMillis();
        CachedShelf mem = MEM_CACHE.get(key);
        if (mem != null && mem.albums != null && !mem.albums.isEmpty()
                && (now - mem.storedAtMs) < CATALOG_CACHE_TTL_MS) {
            return new ArrayList<>(mem.albums);
        }
        if (ctx != null) {
            try {
                SharedPreferences sp = ctx.getApplicationContext()
                        .getSharedPreferences(CATALOG_CACHE_PREFS, Context.MODE_PRIVATE);
                String raw = sp.getString(key, "");
                if (raw != null && !raw.isEmpty()) {
                    JSONObject obj = new JSONObject(raw);
                    long ts = obj.optLong("ts", 0L);
                    if ((now - ts) < CATALOG_CACHE_TTL_MS) {
                        JSONArray arr = obj.optJSONArray("albums");
                        List<AlbumCard> list = new ArrayList<>();
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject ao = arr.optJSONObject(i);
                                if (ao == null) continue;
                                String id = ao.optString("browseId", "").trim();
                                if (id.isEmpty()) continue;
                                list.add(new AlbumCard(
                                        id,
                                        ao.optString("title", ""),
                                        ao.optString("artist", ""),
                                        ao.optString("year", ""),
                                        ao.optString("artworkUrl", ""),
                                        ao.optString("params", "")));
                            }
                        }
                        if (!list.isEmpty()) {
                            MEM_CACHE.put(key, new CachedShelf(ts, "", null, list));
                            return list;
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }
        return null;
    }

    static List<String> newReleaseQueriesForLanguages(List<String> langs, boolean hasUserHistory) {
        List<String> out = new ArrayList<>();
        if (!hasUserHistory || langs == null || langs.isEmpty()) {
            out.add("New Hindi Releases");
            out.add("New Bollywood Songs");
            out.add("New Global Music Releases");
            return out;
        }
        for (String code : langs) {
            String name = Prefs.languageDisplayName(code);
            if (!name.isEmpty()) {
                String q = "New " + name + " Releases";
                if (!out.contains(q)) out.add(q);
            }
            if (out.size() >= 3) break;
        }
        if (out.size() < 2) out.add("New Bollywood Songs");
        if (out.size() < 3) out.add("New Global Music Releases");
        return out;
    }

    // ------------------------------------------------------------------ public catalog API

    static List<Track> browse(String browseId) throws IOException {
        return browse(null, browseId);
    }

    static List<Track> browse(Context ctx, String browseId) throws IOException {
        if (browseId == null || browseId.trim().isEmpty()) return new ArrayList<>();
        configureFromPrefs(ctx);
        List<String> activeLangs = resolveActiveLanguages(ctx);
        if (isUsingCustomProvider()) {
            String enc = URLEncoder.encode(browseId.trim(), "UTF-8");
            String json = getJson(buildEndpoint("/playlists/" + enc + "/tracks", ""));
            return rankCandidates(parseAlbumTracksFromJson(json, browseId.trim()), 0L, activeLangs);
        }
        try {
            String visitorData = fetchVisitorDataIfNeeded();
            JSONObject body = new JSONObject();
            body.put("context", buildInnerTubeContext(visitorData));
            body.put("browseId", browseId.trim());
            String json = postInnerTubeJson(INNERTUBE_BROWSE_URL, body.toString(), visitorData);
            List<Track> parsed = parseInnerTubeTracks(json, "");
            return rankCandidates(parsed, 0L, activeLangs);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Browse failed: " + e.getMessage(), e);
        }
    }

    static List<Track> fetchNewReleases(Context ctx) throws IOException {
        return fetchNewReleases(ctx, false);
    }

    static List<Track> fetchNewReleases(Context ctx, boolean forceRefresh) throws IOException {
        configureFromPrefs(ctx);
        List<String> activeLangs = resolveActiveLanguages(ctx);
        String cacheKey = catalogCacheKey("new_releases", activeLangs);
        if (!forceRefresh) {
            CachedShelf cached = readCachedTracks(ctx, cacheKey);
            if (cached != null && cached.tracks != null && !cached.tracks.isEmpty()) {
                return new ArrayList<>(cached.tracks);
            }
        }
        boolean hasHistory = hasActiveLearnedOrPinnedLanguages(ctx);
        List<String> queries = newReleaseQueriesForLanguages(activeLangs, hasHistory);
        List<List<Track>> buckets = new ArrayList<>();
        for (String q : queries) {
            try {
                buckets.add(searchSongs(ctx, q));
            } catch (Exception ignored) { }
        }
        List<Track> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int maxLen = 0;
        for (List<Track> b : buckets) {
            if (b.size() > maxLen) maxLen = b.size();
        }
        for (int i = 0; i < maxLen && out.size() < 24; i++) {
            for (List<Track> b : buckets) {
                if (i < b.size()) {
                    Track t = b.get(i);
                    if (seen.add(t.key())) {
                        out.add(t);
                        if (out.size() >= 24) break;
                    }
                }
            }
        }
        if (out.isEmpty()) {
            out = fetchQuickPicks(ctx, forceRefresh);
        }
        if (!out.isEmpty()) {
            putCachedTracks(ctx, cacheKey, "", out);
        }
        return out;
    }

    static List<Track> fetchQuickPicks() throws IOException {
        return fetchQuickPicks(null, false);
    }

    static List<Track> fetchQuickPicks(Context ctx) throws IOException {
        return fetchQuickPicks(ctx, false);
    }

    static List<Track> fetchQuickPicks(Context ctx, boolean forceRefresh) throws IOException {
        configureFromPrefs(ctx);
        List<String> activeLangs = resolveActiveLanguages(ctx);
        String cacheKey = catalogCacheKey("quick_picks", activeLangs);
        if (!forceRefresh) {
            CachedShelf cached = readCachedTracks(ctx, cacheKey);
            if (cached != null && cached.tracks != null && !cached.tracks.isEmpty()) {
                return new ArrayList<>(cached.tracks);
            }
        }
        if (isUsingCustomProvider()) {
            String json = getJson(buildEndpoint("/tracks/trending", ""));
            List<Track> res = rankCandidates(parseTracksFromJson(json), 0L, activeLangs);
            if (!res.isEmpty()) putCachedTracks(ctx, cacheKey, "", res);
            return res;
        }
        List<Track> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try {
            for (Track t : browse(ctx, QUICK_PICKS_BROWSE_ID)) {
                if (seen.add(t.key())) out.add(t);
            }
        } catch (IOException firstErr) {
            if (!hasActiveLearnedOrPinnedLanguages(ctx)) throw firstErr;
        }
        if (hasActiveLearnedOrPinnedLanguages(ctx) && !activeLangs.isEmpty()) {
            try {
                List<Track> langHits = searchSongs(ctx, shelfQueryForLanguage(activeLangs.get(0)));
                List<Track> blended = new ArrayList<>();
                int max = Math.max(langHits.size(), out.size());
                Set<String> mergedKeys = new HashSet<>();
                for (int i = 0; i < max && blended.size() < 24; i++) {
                    if (i < langHits.size()) {
                        Track t = langHits.get(i);
                        if (mergedKeys.add(t.key())) blended.add(t);
                    }
                    if (blended.size() < 24 && i < out.size()) {
                        Track t = out.get(i);
                        if (mergedKeys.add(t.key())) blended.add(t);
                    }
                }
                if (!blended.isEmpty()) {
                    putCachedTracks(ctx, cacheKey, "", blended);
                    return blended;
                }
            } catch (Exception ignored) { }
        }
        if (!out.isEmpty()) putCachedTracks(ctx, cacheKey, "", out);
        return out;
    }

    /** Returns up to 50 deduplicated trending tracks guided by regional defaults or learned languages. */
    static List<Track> fetchTopTrendingSongs() throws IOException {
        return fetchTopTrendingSongs(null, false);
    }

    static List<Track> fetchTopTrendingSongs(Context ctx) throws IOException {
        return fetchTopTrendingSongs(ctx, false);
    }

    static List<Track> fetchTopTrendingSongs(Context ctx, boolean forceRefresh) throws IOException {
        configureFromPrefs(ctx);
        List<String> activeLangs = resolveActiveLanguages(ctx);
        String cacheKey = catalogCacheKey("top_trending", activeLangs);
        if (!forceRefresh) {
            CachedShelf cached = readCachedTracks(ctx, cacheKey);
            if (cached != null && cached.tracks != null && !cached.tracks.isEmpty()) {
                return new ArrayList<>(cached.tracks);
            }
        }
        boolean hasHistory = hasActiveLearnedOrPinnedLanguages(ctx);
        List<String> queries = trendingShelfQueriesForLanguages(activeLangs, hasHistory);

        List<List<Track>> buckets = new ArrayList<>();
        if (isUsingCustomProvider()) {
            try {
                buckets.add(fetchQuickPicks(ctx, forceRefresh));
            } catch (Exception ignored) { }
        }
        for (String q : queries) {
            try {
                buckets.add(searchSongs(ctx, q));
            } catch (Exception ignored) { }
        }

        List<Track> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int maxLen = 0;
        for (List<Track> b : buckets) {
            if (b.size() > maxLen) maxLen = b.size();
        }
        for (int i = 0; i < maxLen && out.size() < 50; i++) {
            for (List<Track> b : buckets) {
                if (i < b.size()) {
                    Track t = b.get(i);
                    if (seen.add(t.key())) {
                        out.add(t);
                        if (out.size() >= 50) break;
                    }
                }
            }
        }
        if (out.isEmpty()) {
            out = fetchQuickPicks(ctx, forceRefresh);
        }
        if (!out.isEmpty()) putCachedTracks(ctx, cacheKey, "", out);
        return out;
    }

    /**
     * Personalized "MUSIC FOR YOU" recommendations (up to 40 tracks) seeded from
     * up to 3 distinct Liked Songs artists, local library artists, recent searches,
     * or learned language shelves (falling back to {@link #DEFAULT_MUSIC_FOR_YOU_SEED}).
     */
    static MusicForYouResult fetchMusicForYou(Context ctx) throws IOException {
        return fetchMusicForYou(ctx, false);
    }

    static MusicForYouResult fetchMusicForYou(Context ctx, boolean forceRefresh) throws IOException {
        configureFromPrefs(ctx);
        List<String> seeds = collectSeedArtists(ctx);
        List<String> activeLangs = resolveActiveLanguages(ctx);
        String cacheKey = catalogCacheKey("music_for_you", activeLangs);
        if (!forceRefresh) {
            CachedShelf cached = readCachedTracks(ctx, cacheKey);
            if (cached != null && cached.tracks != null && !cached.tracks.isEmpty()) {
                return new MusicForYouResult(new ArrayList<>(cached.tracks), cached.subtitle);
            }
        }
        boolean hasHistory = hasActiveLearnedOrPinnedLanguages(ctx);
        if (seeds.isEmpty() && hasHistory && !activeLangs.isEmpty()) {
            List<Track> merged = new ArrayList<>();
            Set<String> seenIds = new HashSet<>();
            StringBuilder sub = new StringBuilder("Based on ");
            List<String> names = new ArrayList<>();
            for (int i = 0; i < activeLangs.size() && i < 2; i++) {
                String code = activeLangs.get(i);
                names.add(Prefs.languageDisplayName(code));
                try {
                    for (Track t : searchSongs(ctx, shelfQueryForLanguage(code))) {
                        if (seenIds.add(t.key())) {
                            merged.add(t);
                            if (merged.size() >= 40) break;
                        }
                    }
                } catch (Exception ignored) { }
            }
            sub.append(String.join(" & ", names)).append(" listening");
            if (!merged.isEmpty()) {
                putCachedTracks(ctx, cacheKey, sub.toString(), merged);
                return new MusicForYouResult(merged, sub.toString());
            }
        }
        MusicForYouResult res = fetchMusicForYou(seeds, activeLangs);
        if (!res.tracks.isEmpty()) {
            putCachedTracks(ctx, cacheKey, res.subtitle, res.tracks);
        }
        return res;
    }

    static List<Track> fetchMusicForYou() throws IOException {
        return fetchMusicForYou((Context) null).tracks;
    }

    static MusicForYouResult fetchMusicForYou(List<String> seeds) throws IOException {
        return fetchMusicForYou(seeds, Prefs.DEFAULT_REGIONAL_LANGUAGES);
    }

    static MusicForYouResult fetchMusicForYou(List<String> seeds,
                                             List<String> activeLangs) throws IOException {
        List<String> clean = new ArrayList<>();
        Set<String> seenSeeds = new HashSet<>();
        if (seeds != null) {
            for (String s : seeds) {
                String n = cleanArtistName(s);
                if (!n.isEmpty() && seenSeeds.add(n.toLowerCase(Locale.US))) {
                    clean.add(n);
                    if (clean.size() >= 3) break;
                }
            }
        }

        List<Track> merged = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        String subtitle;

        if (clean.size() >= 3) {
            String a1 = clean.get(0);
            String a2 = clean.get(1);
            String a3 = clean.get(2);
            subtitle = "Inspired by " + a1 + ", " + a2 + " & " + a3;
            List<Track> l1 = rankCandidates(searchSongsRaw(a1), 0L, activeLangs);
            List<Track> l2 = rankCandidates(searchSongsRaw(a2), 0L, activeLangs);
            List<Track> l3 = rankCandidates(searchSongsRaw(a3), 0L, activeLangs);
            int max = Math.max(l1.size(), Math.max(l2.size(), l3.size()));
            for (int i = 0; i < max && merged.size() < 40; i++) {
                if (i < l1.size()) {
                    Track t = l1.get(i);
                    if (seenIds.add(t.key())) merged.add(t);
                }
                if (merged.size() < 40 && i < l2.size()) {
                    Track t = l2.get(i);
                    if (seenIds.add(t.key())) merged.add(t);
                }
                if (merged.size() < 40 && i < l3.size()) {
                    Track t = l3.get(i);
                    if (seenIds.add(t.key())) merged.add(t);
                }
            }
            if (merged.size() < 40) {
                for (Track t : rankCandidates(searchSongsRaw(a1 + " hits"), 0L, activeLangs)) {
                    if (seenIds.add(t.key())) {
                        merged.add(t);
                        if (merged.size() >= 40) break;
                    }
                }
            }
        } else if (clean.size() == 2) {
            String a1 = clean.get(0);
            String a2 = clean.get(1);
            subtitle = "Inspired by " + a1 + " & " + a2;
            List<Track> l1 = rankCandidates(searchSongsRaw(a1), 0L, activeLangs);
            List<Track> l2 = rankCandidates(searchSongsRaw(a2), 0L, activeLangs);
            int max = Math.max(l1.size(), l2.size());
            for (int i = 0; i < max && merged.size() < 40; i++) {
                if (i < l1.size()) {
                    Track t = l1.get(i);
                    if (seenIds.add(t.key())) merged.add(t);
                }
                if (merged.size() < 40 && i < l2.size()) {
                    Track t = l2.get(i);
                    if (seenIds.add(t.key())) merged.add(t);
                }
            }
            if (merged.size() < 40) {
                for (Track t : rankCandidates(searchSongsRaw(a1 + " hits"), 0L, activeLangs)) {
                    if (seenIds.add(t.key())) {
                        merged.add(t);
                        if (merged.size() >= 40) break;
                    }
                }
            }
        } else if (clean.size() == 1) {
            String a1 = clean.get(0);
            subtitle = "Inspired by " + a1;
            for (Track t : rankCandidates(searchSongsRaw(a1), 0L, activeLangs)) {
                if (seenIds.add(t.key())) {
                    merged.add(t);
                    if (merged.size() >= 40) break;
                }
            }
            if (merged.size() < 40) {
                for (Track t : rankCandidates(searchSongsRaw(a1 + " top songs"), 0L, activeLangs)) {
                    if (seenIds.add(t.key())) {
                        merged.add(t);
                        if (merged.size() >= 40) break;
                    }
                }
            }
        } else {
            subtitle = "Inspired by " + DEFAULT_MUSIC_FOR_YOU_SEED;
            for (Track t : fetchQuickPicks()) {
                if (seenIds.add(t.key())) {
                    merged.add(t);
                    if (merged.size() >= 40) break;
                }
            }
            if (merged.size() < 40) {
                for (Track t : rankCandidates(searchSongsRaw("Top Bollywood Hits"), 0L, activeLangs)) {
                    if (seenIds.add(t.key())) {
                        merged.add(t);
                        if (merged.size() >= 40) break;
                    }
                }
            }
        }

        if (merged.isEmpty()) {
            for (Track t : fetchQuickPicks()) {
                if (seenIds.add(t.key())) {
                    merged.add(t);
                    if (merged.size() >= 40) break;
                }
            }
        }
        return new MusicForYouResult(merged, subtitle);
    }

    /** Collects up to 3 distinct seed artists from Liked Songs, Library, or recent searches. */
    static List<String> collectSeedArtists(Context ctx) {
        List<String> seeds = new ArrayList<>();
        if (ctx == null) return seeds;
        Set<String> seen = new HashSet<>();

        try {
            Set<String> liked = MainActivity.likedSet(ctx);
            if (liked != null && !liked.isEmpty()) {
                addRankedArtists(Playlists.tracksForKeySet(ctx, liked), seeds, seen);
            }
            if (seeds.size() < 3) {
                addRankedArtists(Database.all(ctx), seeds, seen);
            }
            if (seeds.size() < 3) {
                for (String q : new Prefs(ctx).recentOnlineSearches()) {
                    String n = cleanArtistName(q);
                    if (!n.isEmpty() && seen.add(n.toLowerCase(Locale.US))) {
                        seeds.add(n);
                        if (seeds.size() >= 3) break;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return seeds;
    }

    private static void addRankedArtists(List<Track> tracks, List<String> seeds, Set<String> seen) {
        if (tracks == null || tracks.isEmpty() || seeds.size() >= 3) return;
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, String> display = new HashMap<>();
        for (Track t : tracks) {
            if (t == null) continue;
            String n = cleanArtistName(t.artist);
            if (n.isEmpty()) continue;
            String low = n.toLowerCase(Locale.US);
            display.putIfAbsent(low, n);
            counts.put(low, counts.getOrDefault(low, 0) + 1);
        }
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts.entrySet());
        Collections.sort(sorted, (a, b) -> Integer.compare(b.getValue(), a.getValue()));
        for (Map.Entry<String, Integer> e : sorted) {
            String low = e.getKey();
            if (seen.add(low)) {
                seeds.add(display.get(low));
                if (seeds.size() >= 3) break;
            }
        }
    }

    static String cleanArtistName(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        String[] parts = s.split("\\s*(?:,|&|feat\\.?|ft\\.?|x)\\s*", 2);
        if (parts.length > 0 && !parts[0].trim().isEmpty()) {
            s = parts[0].trim();
        }
        String low = s.toLowerCase(Locale.US);
        if (low.equals("unknown") || low.equals("<unknown>")
                || low.equals("unknown artist") || low.equals("various artists")) {
            return "";
        }
        return s;
    }

    /** Searches catalog tracks, filters spam/off-language scripts/teasers, and prioritizes ATV. */
    static List<Track> searchSongs(String query) throws IOException {
        return searchSongs((Context) null, query);
    }

    static List<Track> searchSongs(Context ctx, String query) throws IOException {
        if (query == null || query.trim().isEmpty()) return new ArrayList<>();
        configureFromPrefs(ctx);
        List<String> activeLangs = resolveActiveLanguages(ctx);
        List<Track> raw = searchSongsRaw(query);
        return rankCandidates(raw, 0L, activeLangs);
    }

    /** Searches catalog songs and ranks results by ATV priority + closeness to {@code expectedDurationMs}. */
    static List<Track> searchSongs(String query, long expectedDurationMs) throws IOException {
        return rankCandidates(searchSongsRaw(query), expectedDurationMs,
                Prefs.DEFAULT_REGIONAL_LANGUAGES);
    }

    private static List<Track> searchSongsRaw(String query) throws IOException {
        if (query == null || query.trim().isEmpty()) return new ArrayList<>();
        if (isUsingCustomProvider()) {
            try {
                String enc = URLEncoder.encode(query.trim(), "UTF-8");
                String json = getJson(buildEndpoint("/tracks/search", "query=" + enc));
                return parseTracksFromJson(json);
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException("Song search failed: " + e.getMessage(), e);
            }
        }
        try {
            String visitorData = fetchVisitorDataIfNeeded();
            JSONObject body = new JSONObject();
            body.put("context", buildInnerTubeContext(visitorData));
            body.put("query", query.trim());
            body.put("params", SONGS_SEARCH_PARAMS);
            String json = postInnerTubeJson(INNERTUBE_SEARCH_URL, body.toString(), visitorData);
            return parseInnerTubeTracks(json, "");
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Song search failed: " + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ Spam, script, ATV & duration filtering

    static boolean isSpamTitleOrMetadata(Track t) {
        if (t == null) return true;
        String combined = ((t.title == null ? "" : t.title) + " "
                + (t.artist == null ? "" : t.artist) + " "
                + (t.album == null ? "" : t.album)).toLowerCase(Locale.US);
        for (String kw : SPAM_KEYWORDS) {
            if (combined.contains(kw)) return true;
        }
        return false;
    }

    static List<Track> filterSpamAndScripts(List<Track> candidates, List<String> activeLangs) {
        List<Track> out = new ArrayList<>();
        if (candidates == null || candidates.isEmpty()) return out;
        for (Track t : candidates) {
            if (t == null) continue;
            if (isSpamTitleOrMetadata(t)) continue;
            String text = (t.title == null ? "" : t.title) + " "
                    + (t.artist == null ? "" : t.artist);
            if (!Prefs.isScriptCompatibleWithLanguages(text, activeLangs)) continue;
            out.add(t);
        }
        return out;
    }

    static int atvPriorityRank(Track t) {
        if (t == null || t.musicVideoType == null) return 1;
        String type = t.musicVideoType.trim().toUpperCase(Locale.US);
        if (MUSIC_VIDEO_TYPE_ATV.equals(type)) return 0;
        if (MUSIC_VIDEO_TYPE_OMV.equals(type)) return 1;
        if (MUSIC_VIDEO_TYPE_UGC.equals(type)) return 2;
        return 1;
    }

    /**
     * Excludes short clips under 75s ({@link #SHORT_TEASER_MS}) when full-length
     * versions (&gt; 120s, {@link #FULL_TRACK_MIN_MS}) exist in the candidate list.
     */
    static List<Track> filterTeasers(List<Track> candidates) {
        List<Track> out = new ArrayList<>();
        if (candidates == null || candidates.isEmpty()) return out;
        boolean hasFullLength = false;
        for (Track t : candidates) {
            if (t != null && t.durationMs > FULL_TRACK_MIN_MS) {
                hasFullLength = true;
                break;
            }
        }
        for (Track t : candidates) {
            if (t == null) continue;
            if (hasFullLength && t.durationMs > 0L && t.durationMs < SHORT_TEASER_MS) {
                continue;
            }
            out.add(t);
        }
        return out;
    }

    /**
     * Ranks candidate tracks against {@code expectedDurationMs}, prioritizing
     * official {@link #MUSIC_VIDEO_TYPE_ATV} tracks over OMV/UGC uploads:
     * <ol>
     *   <li>Excludes short teasers (&lt; 75s) when full-length versions (&gt; 120s) exist.</li>
     *   <li>Prefers results whose duration is within &plusmn;15s ({@link #DURATION_MATCH_TOLERANCE_MS})
     *       of {@code expectedDurationMs}, ordered ATV-first then closest duration.</li>
     *   <li>Falls back to remaining non-teaser results (ATV-first) before any short clips.</li>
     * </ol>
     */
    static List<Track> rankByExpectedDuration(List<Track> candidates, long expectedDurationMs) {
        List<Track> filtered = filterTeasers(candidates);
        if (filtered.isEmpty()) return filtered;

        boolean hasNonTeaser = false;
        for (Track t : filtered) {
            if (t.durationMs == 0L || t.durationMs >= SHORT_TEASER_MS) {
                hasNonTeaser = true;
                break;
            }
        }

        List<Track> withinTolerance = new ArrayList<>();
        List<Track> otherNonTeasers = new ArrayList<>();
        List<Track> shortClips = new ArrayList<>();

        for (Track t : filtered) {
            boolean isShort = t.durationMs > 0L && t.durationMs < SHORT_TEASER_MS;
            if (isShort && (hasNonTeaser || expectedDurationMs > FULL_TRACK_MIN_MS)) {
                shortClips.add(t);
                continue;
            }
            if (expectedDurationMs > 0L && t.durationMs > 0L
                    && Math.abs(t.durationMs - expectedDurationMs) <= DURATION_MATCH_TOLERANCE_MS) {
                withinTolerance.add(t);
            } else if (isShort) {
                shortClips.add(t);
            } else {
                otherNonTeasers.add(t);
            }
        }

        Collections.sort(withinTolerance, (a, b) -> {
            int atvCmp = Integer.compare(atvPriorityRank(a), atvPriorityRank(b));
            if (atvCmp != 0) return atvCmp;
            if (expectedDurationMs > 0L) {
                return Long.compare(
                        Math.abs(a.durationMs - expectedDurationMs),
                        Math.abs(b.durationMs - expectedDurationMs));
            }
            return 0;
        });

        Collections.sort(otherNonTeasers, (a, b) -> {
            int atvCmp = Integer.compare(atvPriorityRank(a), atvPriorityRank(b));
            if (atvCmp != 0) return atvCmp;
            if (expectedDurationMs > 0L) {
                if (a.durationMs > 0L && b.durationMs > 0L) {
                    return Long.compare(
                            Math.abs(a.durationMs - expectedDurationMs),
                            Math.abs(b.durationMs - expectedDurationMs));
                }
                if (a.durationMs > 0L) return -1;
                if (b.durationMs > 0L) return 1;
            }
            return 0;
        });

        List<Track> ranked = new ArrayList<>(filtered.size());
        ranked.addAll(withinTolerance);
        ranked.addAll(otherNonTeasers);
        if (ranked.isEmpty()) {
            ranked.addAll(shortClips);
        }
        return ranked;
    }

    static List<Track> rankCandidates(List<Track> candidates, long expectedDurationMs,
                                      List<String> activeLangs) {
        List<Track> clean = filterSpamAndScripts(candidates, activeLangs);
        return rankByExpectedDuration(clean, expectedDurationMs);
    }

    static Track selectBestTrackMatch(List<Track> candidates, long expectedDurationMs) {
        List<Track> ranked = rankByExpectedDuration(candidates, expectedDurationMs);
        return ranked.isEmpty() ? null : ranked.get(0);
    }

    // ------------------------------------------------------------------ Albums

    static boolean isStudioAlbumBrowseId(String browseId) {
        if (browseId == null) return false;
        String id = browseId.trim();
        return id.startsWith(ALBUM_BROWSE_PREFIX) || id.startsWith(PRIVATELY_OWNED_ALBUM_PREFIX);
    }

    static boolean isCompilationPlaylistId(String browseId) {
        if (browseId == null) return false;
        String id = browseId.trim();
        return id.startsWith("VLPL") || id.startsWith("VLRDCLAK") || id.startsWith("VL");
    }

    static List<AlbumCard> filterStudioAlbums(List<AlbumCard> cards) {
        List<AlbumCard> studio = new ArrayList<>();
        List<AlbumCard> otherNonComp = new ArrayList<>();
        List<AlbumCard> fallback = new ArrayList<>();
        if (cards == null || cards.isEmpty()) return studio;
        Set<String> seen = new HashSet<>();
        for (AlbumCard c : cards) {
            if (c == null || c.browseId.isEmpty() || !seen.add(c.browseId)) continue;
            if (isStudioAlbumBrowseId(c.browseId)) {
                studio.add(c);
            } else if (!isCompilationPlaylistId(c.browseId)) {
                otherNonComp.add(c);
            } else {
                fallback.add(c);
            }
        }
        if (!studio.isEmpty()) {
            List<AlbumCard> out = new ArrayList<>(studio.size() + otherNonComp.size());
            out.addAll(studio);
            out.addAll(otherNonComp);
            return out;
        }
        if (!otherNonComp.isEmpty()) return otherNonComp;
        return fallback;
    }

    /** Searches catalog playlists / albums, prioritizing studio albums (MPREb_). */
    static List<AlbumCard> searchAlbums(String query) throws IOException {
        return searchAlbums(null, query);
    }

    static List<AlbumCard> searchAlbums(Context ctx, String query) throws IOException {
        if (query == null || query.trim().isEmpty()) return new ArrayList<>();
        configureFromPrefs(ctx);
        List<String> activeLangs = resolveActiveLanguages(ctx);
        if (isUsingCustomProvider()) {
            try {
                String enc = URLEncoder.encode(query.trim(), "UTF-8");
                String json = getJson(buildEndpoint("/playlists/search", "query=" + enc));
                return filterStudioAlbums(filterAlbumsByLanguage(parseAlbumsFromJson(json), activeLangs));
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException("Album search failed: " + e.getMessage(), e);
            }
        }
        try {
            String visitorData = fetchVisitorDataIfNeeded();
            JSONObject body = new JSONObject();
            body.put("context", buildInnerTubeContext(visitorData));
            body.put("query", query.trim());
            body.put("params", ALBUMS_SEARCH_PARAMS);
            String json = postInnerTubeJson(INNERTUBE_SEARCH_URL, body.toString(), visitorData);
            return filterStudioAlbums(filterAlbumsByLanguage(parseInnerTubeAlbums(json), activeLangs));
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Album search failed: " + e.getMessage(), e);
        }
    }

    private static List<AlbumCard> filterAlbumsByLanguage(List<AlbumCard> cards,
                                                          List<String> activeLangs) {
        List<AlbumCard> out = new ArrayList<>();
        if (cards == null) return out;
        for (AlbumCard c : cards) {
            if (c == null) continue;
            if (Prefs.isScriptCompatibleWithLanguages(c.title + " " + c.artist, activeLangs)) {
                out.add(c);
            }
        }
        return out;
    }

    /** Returns 20–24 studio album cards from regional/learned hits + user's top artist. */
    static List<AlbumCard> fetchTopAlbums(Context ctx) throws IOException {
        return fetchTopAlbums(ctx, false);
    }

    static List<AlbumCard> fetchTopAlbums(Context ctx, boolean forceRefresh) throws IOException {
        configureFromPrefs(ctx);
        List<String> activeLangs = resolveActiveLanguages(ctx);
        String cacheKey = catalogCacheKey("top_albums", activeLangs);
        if (!forceRefresh) {
            List<AlbumCard> cached = readCachedAlbums(ctx, cacheKey);
            if (cached != null && !cached.isEmpty()) return cached;
        }
        List<AlbumCard> merged = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        boolean hasHistory = hasActiveLearnedOrPinnedLanguages(ctx);

        List<AlbumCard> primary;
        if (isUsingCustomProvider()) {
            primary = filterAlbumsByLanguage(
                    parseAlbumsFromJson(getJson(buildEndpoint("/playlists/trending", ""))),
                    activeLangs);
        } else {
            String primaryQuery = hasHistory && !activeLangs.isEmpty()
                    ? shelfQueryForLanguage(activeLangs.get(0)) + " albums"
                    : "Top Bollywood Albums India";
            primary = searchAlbums(ctx, primaryQuery);
        }

        List<String> seeds = collectSeedArtists(ctx);
        List<AlbumCard> seeded = new ArrayList<>();
        if (!seeds.isEmpty()) {
            try { seeded = searchAlbums(ctx, seeds.get(0)); } catch (Exception ignored) { }
        }

        int max = Math.max(primary.size(), seeded.size());
        for (int i = 0; i < max && merged.size() < 24; i++) {
            if (i < primary.size()) {
                AlbumCard c = primary.get(i);
                if (seen.add(c.browseId)) merged.add(c);
            }
            if (merged.size() < 24 && i < seeded.size()) {
                AlbumCard c = seeded.get(i);
                if (seen.add(c.browseId)) merged.add(c);
            }
        }
        if (merged.size() < 20) {
            try {
                for (AlbumCard c : searchAlbums(ctx, "Top Global Albums")) {
                    if (seen.add(c.browseId)) {
                        merged.add(c);
                        if (merged.size() >= 24) break;
                    }
                }
            } catch (Exception ignored) { }
        }
        List<AlbumCard> studioFiltered = filterStudioAlbums(merged);
        List<AlbumCard> result = studioFiltered.size() > 24
                ? new ArrayList<>(studioFiltered.subList(0, 24)) : studioFiltered;
        if (!result.isEmpty()) putCachedAlbums(ctx, cacheKey, result);
        return result;
    }

    static AlbumDetails fetchAlbumDetails(String browseId, String albumTitle,
                                            String artistName) throws IOException {
        return fetchAlbumDetails(null, browseId, "", albumTitle, artistName);
    }

    static AlbumDetails fetchAlbumDetails(Context ctx, String browseId, String params,
                                            String albumTitle, String artistName) throws IOException {
        configureFromPrefs(ctx);
        String resolvedId = browseId == null ? "" : browseId.trim();
        String resolvedParams = params == null ? "" : params.trim();
        String resolvedTitle = albumTitle == null ? "" : albumTitle.trim();
        String resolvedArtist = artistName == null ? "" : artistName.trim();
        String resolvedYear = "";
        String resolvedArt = "";

        if (resolvedId.isEmpty() || (!isUsingCustomProvider() && !isStudioAlbumBrowseId(resolvedId))) {
            List<AlbumCard> matches = Collections.emptyList();
            String q = (resolvedTitle + " " + resolvedArtist).trim();
            if (!q.isEmpty()) {
                matches = searchAlbums(ctx, q);
            }
            if (matches.isEmpty() && !resolvedTitle.isEmpty() && !resolvedTitle.equals(q)) {
                matches = searchAlbums(ctx, resolvedTitle);
            }
            AlbumCard best = pickBestStudioAlbumMatch(matches, resolvedTitle, resolvedArtist);
            if (best != null) {
                resolvedId = best.browseId;
                resolvedParams = best.params;
                if (!best.title.isEmpty()) resolvedTitle = best.title;
                if (!best.artist.isEmpty()) resolvedArtist = best.artist;
                if (!best.year.isEmpty()) resolvedYear = best.year;
                if (!best.artworkUrl.isEmpty()) resolvedArt = best.artworkUrl;
            }
        }

        if (resolvedId.isEmpty()) {
            return new AlbumDetails("", resolvedTitle, resolvedArtist, resolvedYear,
                    resolvedArt, new ArrayList<>());
        }

        if (isUsingCustomProvider()) {
            List<Track> tracks = fetchAlbumTracks(ctx, resolvedId);
            return new AlbumDetails(resolvedId, resolvedTitle, resolvedArtist,
                    resolvedYear, resolvedArt, tracks);
        }

        try {
            String visitorData = fetchVisitorDataIfNeeded();
            JSONObject body = new JSONObject();
            body.put("context", buildInnerTubeContext(visitorData));
            body.put("browseId", resolvedId);
            if (!resolvedParams.isEmpty()) {
                body.put("params", resolvedParams);
            }
            String json = postInnerTubeJson(INNERTUBE_BROWSE_URL, body.toString(), visitorData);
            return parseInnerTubeAlbumDetails(json, resolvedId, resolvedTitle,
                    resolvedArtist, resolvedYear, resolvedArt);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Album fetch failed: " + e.getMessage(), e);
        }
    }

    static AlbumCard pickBestStudioAlbumMatch(List<AlbumCard> matches,
                                              String wantedTitle, String wantedArtist) {
        if (matches == null || matches.isEmpty()) return null;
        String wTitle = wantedTitle == null ? "" : wantedTitle.trim().toLowerCase(Locale.US);
        String wArtist = wantedArtist == null ? "" : wantedArtist.trim().toLowerCase(Locale.US);
        AlbumCard best = null;
        int bestScore = Integer.MIN_VALUE;
        for (AlbumCard c : matches) {
            if (c == null || c.browseId.isEmpty()) continue;
            int score = 0;
            if (isStudioAlbumBrowseId(c.browseId)) score += 1000;
            else if (isCompilationPlaylistId(c.browseId)) score -= 1000;
            String t = c.title.toLowerCase(Locale.US);
            String a = c.artist.toLowerCase(Locale.US);
            if (!wTitle.isEmpty()) {
                if (t.equals(wTitle)) score += 200;
                else if (t.contains(wTitle) || wTitle.contains(t)) score += 80;
            }
            if (!wArtist.isEmpty() && (a.contains(wArtist) || wArtist.contains(a))) {
                score += 100;
            }
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        return best != null ? best : matches.get(0);
    }

    /** Fetches all tracks inside a playlist / album id. */
    static List<Track> fetchAlbumTracks(String browseId) throws IOException {
        return fetchAlbumTracks(null, browseId);
    }

    static List<Track> fetchAlbumTracks(Context ctx, String browseId) throws IOException {
        if (browseId == null || browseId.trim().isEmpty()) return new ArrayList<>();
        configureFromPrefs(ctx);
        if (isUsingCustomProvider()) {
            try {
                String enc = URLEncoder.encode(browseId.trim(), "UTF-8");
                String endpoint = buildEndpoint("/playlists/" + enc + "/tracks", "");
                String json = getJson(endpoint);
                return parseAlbumTracksFromJson(json, browseId.trim());
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException("Album fetch failed: " + e.getMessage(), e);
            }
        }
        try {
            String visitorData = fetchVisitorDataIfNeeded();
            JSONObject body = new JSONObject();
            body.put("context", buildInnerTubeContext(visitorData));
            body.put("browseId", browseId.trim());
            String json = postInnerTubeJson(INNERTUBE_BROWSE_URL, body.toString(), visitorData);
            return parseInnerTubeAlbumDetails(json, browseId.trim(), "", "", "", "").tracks;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Album fetch failed: " + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ InnerTube JSON parsing

    static AlbumDetails parseInnerTubeAlbumDetails(String json, String browseId,
                                                   String fallbackTitle, String fallbackArtist,
                                                   String fallbackYear, String fallbackArt) {
        String title = fallbackTitle == null ? "" : fallbackTitle;
        String artist = fallbackArtist == null ? "" : fallbackArtist;
        String year = fallbackYear == null ? "" : fallbackYear;
        String artUrl = fallbackArt == null ? "" : upgradeArtworkUrl(fallbackArt);
        List<Track> tracks = new ArrayList<>();
        if (json == null || json.isEmpty()) {
            return new AlbumDetails(browseId, title, artist, year, artUrl, tracks);
        }
        try {
            JSONObject root = new JSONObject(json);
            List<JSONObject> headers = new ArrayList<>();
            collectRenderers(root, "musicResponsiveHeaderRenderer", headers);
            collectRenderers(root, "musicDetailHeaderRenderer", headers);
            if (!headers.isEmpty()) {
                JSONObject hdr = headers.get(0);
                String hTitle = joinRunsText(optRuns(hdr, "title"));
                if (!hTitle.isEmpty()) title = hTitle;

                String hArt = extractHeaderThumb(hdr);
                if (!hArt.isEmpty()) artUrl = hArt;

                StringBuilder artistBuf = new StringBuilder();
                JSONArray strapRuns = optRuns(hdr, "straplineTextOne");
                if (strapRuns != null) {
                    for (int i = 0; i < strapRuns.length(); i++) {
                        String txt = strapRuns.optJSONObject(i) == null
                                ? "" : strapRuns.optJSONObject(i).optString("text", "").trim();
                        if (!txt.isEmpty() && !"\u2022".equals(txt) && !"\u00B7".equals(txt)) {
                            if (artistBuf.length() > 0) artistBuf.append(' ');
                            artistBuf.append(txt);
                        }
                    }
                }
                JSONArray subRuns = optRuns(hdr, "subtitle");
                if (subRuns != null) {
                    for (int i = 0; i < subRuns.length(); i++) {
                        String txt = subRuns.optJSONObject(i) == null
                                ? "" : subRuns.optJSONObject(i).optString("text", "").trim();
                        if (txt.matches("\\d{4}")) {
                            year = txt;
                        } else if (artistBuf.length() == 0 && !txt.isEmpty()
                                && !"\u2022".equals(txt) && !"\u00B7".equals(txt)
                                && !"Album".equalsIgnoreCase(txt)
                                && !"EP".equalsIgnoreCase(txt)
                                && !"Single".equalsIgnoreCase(txt)) {
                            artistBuf.append(txt);
                        }
                    }
                }
                if (artistBuf.length() > 0) artist = artistBuf.toString().trim();
            }

            // Extract ordered studio tracklist from musicShelfRenderer first
            List<JSONObject> shelves = new ArrayList<>();
            collectRenderers(root, "musicShelfRenderer", shelves);
            if (shelves.isEmpty()) {
                collectRenderers(root, "musicPlaylistShelfRenderer", shelves);
            }
            List<Track> rawTracks = new ArrayList<>();
            if (!shelves.isEmpty()) {
                Set<String> seen = new HashSet<>();
                for (JSONObject shelf : shelves) {
                    List<JSONObject> rows = new ArrayList<>();
                    collectRenderers(shelf, "musicResponsiveListItemRenderer", rows);
                    for (JSONObject r : rows) {
                        Track t = parseInnerTubeRenderer(r, browseId);
                        if (t != null && seen.add(t.key())) {
                            rawTracks.add(t);
                        }
                    }
                }
            }
            if (rawTracks.isEmpty()) {
                rawTracks = parseInnerTubeTracks(json, browseId);
            }

            for (Track t : rawTracks) {
                if (t == null) continue;
                String tArt = !artUrl.isEmpty() ? artUrl : t.artworkUrl;
                String tArtist = t.artist.isEmpty() ? artist : t.artist;
                String tAlbum = t.album.isEmpty() ? title : t.album;
                Track enriched = Track.online(t.videoId, t.title, tArtist, tAlbum,
                        t.durationMs, tArt, browseId);
                enriched.musicVideoType = t.musicVideoType;
                enriched.albumBrowseParams = t.albumBrowseParams;
                tracks.add(enriched);
            }
        } catch (Exception ignored) { }
        return new AlbumDetails(browseId, title, artist, year, artUrl, tracks);
    }

    private static String extractHeaderThumb(JSONObject hdr) {
        if (hdr == null) return "";
        JSONObject th = hdr.optJSONObject("thumbnail");
        if (th != null) {
            JSONObject mtr = th.optJSONObject("musicThumbnailRenderer");
            JSONObject inner = mtr != null ? mtr.optJSONObject("thumbnail") : th;
            JSONArray thumbs = inner == null ? null : inner.optJSONArray("thumbnails");
            String url = pickBestThumbnailUrl(thumbs);
            if (!url.isEmpty()) return url;
        }
        return extractInnerTubeThumb(hdr);
    }

    // ------------------------------------------------------------------ InnerTube JSON parsing

    static List<Track> parseInnerTubeTracks(String json, String defAlbumBrowseId) {
        List<Track> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONObject root = new JSONObject(json);
            List<JSONObject> renderers = new ArrayList<>();
            collectRenderers(root, "musicResponsiveListItemRenderer", renderers);
            collectRenderers(root, "musicTwoRowItemRenderer", renderers);
            Set<String> seen = new HashSet<>();
            for (JSONObject r : renderers) {
                Track t = parseInnerTubeRenderer(r, defAlbumBrowseId);
                if (t != null && seen.add(t.key())) {
                    out.add(t);
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static Track parseInnerTubeRenderer(JSONObject r, String defAlbumBrowseId) {
        if (r == null) return null;
        String videoId = extractVideoId(r);
        if (videoId.isEmpty()) return null;

        String musicVideoType = extractMusicVideoType(r);
        String title = "";
        String artist = "";
        String album = "";
        long durationMs = 0L;
        String albumBrowseId = defAlbumBrowseId == null ? "" : defAlbumBrowseId;
        String albumBrowseParams = "";

        JSONArray flexCols = r.optJSONArray("flexColumns");
        if (flexCols != null && flexCols.length() > 0) {
            title = joinRunsText(flexColRuns(flexCols.optJSONObject(0)));
            for (int c = 1; c < flexCols.length(); c++) {
                JSONArray runs = flexColRuns(flexCols.optJSONObject(c));
                if (runs == null) continue;
                for (int i = 0; i < runs.length(); i++) {
                    JSONObject run = runs.optJSONObject(i);
                    if (run == null) continue;
                    String text = run.optString("text", "").trim();
                    if (text.isEmpty() || "\u2022".equals(text) || "\u00B7".equals(text)
                            || ",".equals(text) || "&".equals(text)) {
                        continue;
                    }
                    long parsedDur = parseDurationMs(text);
                    if (parsedDur > 0L) {
                        durationMs = parsedDur;
                        continue;
                    }
                    String pageType = extractBrowsePageType(run);
                    String browseId = extractBrowseId(run);
                    if ("MUSIC_PAGE_TYPE_ALBUM".equals(pageType)
                            || isStudioAlbumBrowseId(browseId)) {
                        if (album.isEmpty()) album = text;
                        if (!browseId.isEmpty()
                                && (albumBrowseId.isEmpty() || !isStudioAlbumBrowseId(albumBrowseId))) {
                            albumBrowseId = browseId;
                            albumBrowseParams = extractBrowseParams(run);
                        }
                    } else if ("MUSIC_PAGE_TYPE_ARTIST".equals(pageType)
                            || browseId.startsWith("UC")) {
                        artist = artist.isEmpty() ? text : artist + ", " + text;
                    } else if (artist.isEmpty()
                            && !"Song".equalsIgnoreCase(text)
                            && !"Video".equalsIgnoreCase(text)
                            && !text.endsWith("plays")
                            && !text.endsWith("views")) {
                        artist = text;
                    }
                }
            }
        } else {
            title = joinRunsText(optRuns(r, "title"));
            JSONArray subRuns = optRuns(r, "subtitle");
            if (subRuns != null) {
                for (int i = 0; i < subRuns.length(); i++) {
                    JSONObject run = subRuns.optJSONObject(i);
                    if (run == null) continue;
                    String text = run.optString("text", "").trim();
                    if (text.isEmpty() || "\u2022".equals(text) || "\u00B7".equals(text)) continue;
                    long parsedDur = parseDurationMs(text);
                    if (parsedDur > 0L) {
                        durationMs = parsedDur;
                    } else {
                        String pageType = extractBrowsePageType(run);
                        String browseId = extractBrowseId(run);
                        if ("MUSIC_PAGE_TYPE_ALBUM".equals(pageType)
                                || isStudioAlbumBrowseId(browseId)) {
                            if (album.isEmpty()) album = text;
                            if (!browseId.isEmpty()
                                    && (albumBrowseId.isEmpty() || !isStudioAlbumBrowseId(albumBrowseId))) {
                                albumBrowseId = browseId;
                                albumBrowseParams = extractBrowseParams(run);
                            }
                        } else if (artist.isEmpty()
                                && !"Song".equalsIgnoreCase(text)
                                && !"Video".equalsIgnoreCase(text)) {
                            artist = text;
                        }
                    }
                }
            }
        }

        if (albumBrowseId.isEmpty() || !isStudioAlbumBrowseId(albumBrowseId)) {
            String[] menuAlbum = extractAlbumBrowseFromMenu(r);
            if (!menuAlbum[0].isEmpty()) {
                albumBrowseId = menuAlbum[0];
                if (albumBrowseParams.isEmpty()) albumBrowseParams = menuAlbum[1];
            }
        }

        if (durationMs <= 0L) {
            JSONArray fixedCols = r.optJSONArray("fixedColumns");
            if (fixedCols != null) {
                for (int c = 0; c < fixedCols.length(); c++) {
                    JSONObject col = fixedCols.optJSONObject(c);
                    if (col == null) continue;
                    JSONObject cr = col.optJSONObject("musicResponsiveListItemFixedColumnRenderer");
                    if (cr != null) {
                        long d = parseDurationMs(joinRunsText(optRuns(cr, "text")));
                        if (d > 0L) {
                            durationMs = d;
                            break;
                        }
                    }
                }
            }
        }

        if (title.isEmpty()) return null;
        String artworkUrl = extractInnerTubeThumb(r);
        Track t = Track.online(videoId, title, artist, album, durationMs, artworkUrl, albumBrowseId);
        t.musicVideoType = musicVideoType;
        t.albumBrowseParams = albumBrowseParams;
        return t;
    }

    static List<AlbumCard> parseInnerTubeAlbums(String json) {
        List<AlbumCard> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONObject root = new JSONObject(json);
            List<JSONObject> renderers = new ArrayList<>();
            collectRenderers(root, "musicTwoRowItemRenderer", renderers);
            collectRenderers(root, "musicResponsiveListItemRenderer", renderers);
            Set<String> seen = new HashSet<>();
            for (JSONObject r : renderers) {
                String[] nav = extractAlbumNavBrowseIdAndParams(r);
                String browseId = nav[0];
                String params = nav[1];
                if (browseId.isEmpty() || (!isStudioAlbumBrowseId(browseId)
                        && !browseId.startsWith("OLAK")
                        && !browseId.startsWith("VL"))) {
                    continue;
                }
                String title = joinRunsText(optRuns(r, "title"));
                String artist = "";
                String year = "";
                if (title.isEmpty()) {
                    JSONArray flexCols = r.optJSONArray("flexColumns");
                    if (flexCols != null && flexCols.length() > 0) {
                        title = joinRunsText(flexColRuns(flexCols.optJSONObject(0)));
                        if (flexCols.length() > 1) {
                            JSONArray runs = flexColRuns(flexCols.optJSONObject(1));
                            if (runs != null) {
                                for (int i = 0; i < runs.length(); i++) {
                                    String txt = runs.optJSONObject(i) == null
                                            ? "" : runs.optJSONObject(i).optString("text", "").trim();
                                    if (txt.matches("\\d{4}")) year = txt;
                                    else if (artist.isEmpty() && !txt.isEmpty()
                                            && !"\u2022".equals(txt) && !"\u00B7".equals(txt)
                                            && !"Album".equalsIgnoreCase(txt)
                                            && !"EP".equalsIgnoreCase(txt)
                                            && !"Single".equalsIgnoreCase(txt)) {
                                        artist = txt;
                                    }
                                }
                            }
                        }
                    }
                } else {
                    JSONArray subRuns = optRuns(r, "subtitle");
                    if (subRuns != null) {
                        for (int i = 0; i < subRuns.length(); i++) {
                            String txt = subRuns.optJSONObject(i) == null
                                    ? "" : subRuns.optJSONObject(i).optString("text", "").trim();
                            if (txt.matches("\\d{4}")) year = txt;
                            else if (artist.isEmpty() && !txt.isEmpty()
                                    && !"\u2022".equals(txt) && !"\u00B7".equals(txt)
                                    && !"Album".equalsIgnoreCase(txt)
                                    && !"EP".equalsIgnoreCase(txt)
                                    && !"Single".equalsIgnoreCase(txt)) {
                                artist = txt;
                            }
                        }
                    }
                }
                if (title.isEmpty()) continue;
                String artUrl = extractInnerTubeThumb(r);
                if (seen.add(browseId)) {
                    out.add(new AlbumCard(browseId, title, artist, year, artUrl, params));
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static void collectRenderers(Object node, String key, List<JSONObject> out) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            if (obj.has(key)) {
                JSONObject hit = obj.optJSONObject(key);
                if (hit != null) out.add(hit);
            }
            Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (!key.equals(k)) {
                    collectRenderers(obj.opt(k), key, out);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectRenderers(arr.opt(i), key, out);
            }
        }
    }

    private static JSONArray flexColRuns(JSONObject flexCol) {
        if (flexCol == null) return null;
        JSONObject cr = flexCol.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        return cr == null ? null : optRuns(cr, "text");
    }

    private static JSONArray optRuns(JSONObject obj, String key) {
        if (obj == null) return null;
        JSONObject sub = obj.optJSONObject(key);
        return sub == null ? null : sub.optJSONArray("runs");
    }

    private static String joinRunsText(JSONArray runs) {
        if (runs == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject r = runs.optJSONObject(i);
            if (r != null) sb.append(r.optString("text", ""));
        }
        return sb.toString().trim();
    }

    private static String extractVideoId(JSONObject r) {
        JSONObject playlistData = r.optJSONObject("playlistItemData");
        if (playlistData != null) {
            String vid = playlistData.optString("videoId", "").trim();
            if (!vid.isEmpty()) return vid;
        }
        JSONObject nav = r.optJSONObject("navigationEndpoint");
        if (nav != null) {
            JSONObject we = nav.optJSONObject("watchEndpoint");
            if (we != null) {
                String vid = we.optString("videoId", "").trim();
                if (!vid.isEmpty()) return vid;
            }
        }
        JSONObject overlay = r.optJSONObject("overlay");
        if (overlay != null) {
            JSONObject ovr = overlay.optJSONObject("musicItemThumbnailOverlayRenderer");
            JSONObject content = ovr == null ? null : ovr.optJSONObject("content");
            JSONObject btn = content == null ? null : content.optJSONObject("musicPlayButtonRenderer");
            JSONObject pne = btn == null ? null : btn.optJSONObject("playNavigationEndpoint");
            JSONObject we = pne == null ? null : pne.optJSONObject("watchEndpoint");
            if (we != null) {
                String vid = we.optString("videoId", "").trim();
                if (!vid.isEmpty()) return vid;
            }
        }
        return "";
    }

    private static String extractMusicVideoType(JSONObject r) {
        JSONObject we = null;
        JSONObject overlay = r.optJSONObject("overlay");
        if (overlay != null) {
            JSONObject ovr = overlay.optJSONObject("musicItemThumbnailOverlayRenderer");
            JSONObject content = ovr == null ? null : ovr.optJSONObject("content");
            JSONObject btn = content == null ? null : content.optJSONObject("musicPlayButtonRenderer");
            JSONObject pne = btn == null ? null : btn.optJSONObject("playNavigationEndpoint");
            if (pne != null) we = pne.optJSONObject("watchEndpoint");
        }
        if (we == null) {
            JSONObject nav = r.optJSONObject("navigationEndpoint");
            if (nav != null) we = nav.optJSONObject("watchEndpoint");
        }
        if (we == null) {
            JSONArray flexCols = r.optJSONArray("flexColumns");
            if (flexCols != null && flexCols.length() > 0) {
                JSONArray runs = flexColRuns(flexCols.optJSONObject(0));
                if (runs != null && runs.length() > 0) {
                    JSONObject run = runs.optJSONObject(0);
                    JSONObject nav = run == null ? null : run.optJSONObject("navigationEndpoint");
                    if (nav != null) we = nav.optJSONObject("watchEndpoint");
                }
            }
        }
        if (we == null) return "";
        JSONObject cfg = we.optJSONObject("watchEndpointMusicConfigs");
        JSONObject sup = cfg == null ? null : cfg.optJSONObject("watchEndpointMusicSupportedConfigs");
        JSONObject mvc = sup == null ? null : sup.optJSONObject("watchEndpointMusicVideoConfig");
        return mvc == null ? "" : mvc.optString("musicVideoType", "").trim();
    }

    private static String extractNavBrowseId(JSONObject r) {
        return extractAlbumNavBrowseIdAndParams(r)[0];
    }

    private static String[] extractAlbumNavBrowseIdAndParams(JSONObject r) {
        if (r == null) return new String[] { "", "" };
        JSONObject nav = r.optJSONObject("navigationEndpoint");
        if (nav != null) {
            JSONObject be = nav.optJSONObject("browseEndpoint");
            if (be != null) {
                String id = be.optString("browseId", "").trim();
                String params = be.optString("params", "").trim();
                if (!id.isEmpty()) return new String[] { id, params };
            }
        }
        JSONArray titleRuns = optRuns(r, "title");
        if (titleRuns != null) {
            for (int i = 0; i < titleRuns.length(); i++) {
                JSONObject run = titleRuns.optJSONObject(i);
                String id = extractBrowseId(run);
                if (!id.isEmpty()) {
                    return new String[] { id, extractBrowseParams(run) };
                }
            }
        }
        JSONArray flexCols = r.optJSONArray("flexColumns");
        if (flexCols != null && flexCols.length() > 0) {
            JSONArray runs = flexColRuns(flexCols.optJSONObject(0));
            if (runs != null) {
                for (int i = 0; i < runs.length(); i++) {
                    JSONObject run = runs.optJSONObject(i);
                    String id = extractBrowseId(run);
                    if (!id.isEmpty()) {
                        return new String[] { id, extractBrowseParams(run) };
                    }
                }
            }
        }
        return new String[] { "", "" };
    }

    private static String extractBrowseId(JSONObject run) {
        if (run == null) return "";
        JSONObject nav = run.optJSONObject("navigationEndpoint");
        JSONObject be = nav == null ? null : nav.optJSONObject("browseEndpoint");
        return be == null ? "" : be.optString("browseId", "").trim();
    }

    private static String extractBrowseParams(JSONObject run) {
        if (run == null) return "";
        JSONObject nav = run.optJSONObject("navigationEndpoint");
        JSONObject be = nav == null ? null : nav.optJSONObject("browseEndpoint");
        return be == null ? "" : be.optString("params", "").trim();
    }

    private static String[] extractAlbumBrowseFromMenu(JSONObject r) {
        if (r == null) return new String[] { "", "" };
        JSONObject menu = r.optJSONObject("menu");
        JSONObject mr = menu == null ? null : menu.optJSONObject("menuRenderer");
        JSONArray items = mr == null ? null : mr.optJSONArray("items");
        if (items == null) return new String[] { "", "" };
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            JSONObject mni = item.optJSONObject("menuNavigationItemRenderer");
            if (mni == null) continue;
            JSONObject nav = mni.optJSONObject("navigationEndpoint");
            JSONObject be = nav == null ? null : nav.optJSONObject("browseEndpoint");
            if (be == null) continue;
            String id = be.optString("browseId", "").trim();
            if (id.isEmpty()) continue;
            JSONObject cfg = be.optJSONObject("browseEndpointContextSupportedConfigs");
            JSONObject mcfg = cfg == null ? null : cfg.optJSONObject("browseEndpointContextMusicConfig");
            String pageType = mcfg == null ? "" : mcfg.optString("pageType", "").trim();
            if ("MUSIC_PAGE_TYPE_ALBUM".equals(pageType) || isStudioAlbumBrowseId(id)) {
                return new String[] { id, be.optString("params", "").trim() };
            }
        }
        return new String[] { "", "" };
    }

    private static String extractBrowsePageType(JSONObject run) {
        if (run == null) return "";
        JSONObject nav = run.optJSONObject("navigationEndpoint");
        JSONObject be = nav == null ? null : nav.optJSONObject("browseEndpoint");
        JSONObject cfg = be == null ? null : be.optJSONObject("browseEndpointContextSupportedConfigs");
        JSONObject mcfg = cfg == null ? null : cfg.optJSONObject("browseEndpointContextMusicConfig");
        return mcfg == null ? "" : mcfg.optString("pageType", "").trim();
    }

    private static String extractInnerTubeThumb(JSONObject r) {
        if (r == null) return "";
        JSONObject tr = r.optJSONObject("thumbnailRenderer");
        JSONObject mtr = tr == null ? null : tr.optJSONObject("musicThumbnailRenderer");
        if (mtr == null) {
            JSONObject th = r.optJSONObject("thumbnail");
            mtr = th == null ? null : th.optJSONObject("musicThumbnailRenderer");
        }
        JSONObject thumb = mtr == null ? null : mtr.optJSONObject("thumbnail");
        JSONArray thumbs = thumb == null ? null : thumb.optJSONArray("thumbnails");
        return pickBestThumbnailUrl(thumbs);
    }

    static String pickBestThumbnailUrl(JSONArray thumbs) {
        if (thumbs == null || thumbs.length() == 0) return "";
        String best = "";
        long bestArea = -1L;
        for (int i = 0; i < thumbs.length(); i++) {
            JSONObject t = thumbs.optJSONObject(i);
            if (t == null) continue;
            String u = t.optString("url", "").trim();
            if (u.isEmpty()) continue;
            int w = Math.max(0, t.optInt("width", 0));
            int h = Math.max(0, t.optInt("height", 0));
            long area;
            if (w > 0 && h > 0) {
                area = (long) w * (long) h;
            } else if (w > 0) {
                area = (long) w * (long) w;
            } else if (h > 0) {
                area = (long) h * (long) h;
            } else {
                area = 0L;
            }
            if (area >= bestArea) {
                bestArea = area;
                best = u;
            }
        }
        return upgradeArtworkUrl(best);
    }

    static String upgradeArtworkUrl(String url) {
        if (url == null) return "";
        String s = url.trim();
        if (s.isEmpty()) return "";
        if (s.startsWith("//")) s = "https:" + s;

        Matcher wh = ART_WH_PATTERN.matcher(s);
        if (wh.find()) {
            try {
                int w = Integer.parseInt(wh.group(1));
                int h = Integer.parseInt(wh.group(2));
                if (w < 544 || h < 544) {
                    s = wh.replaceFirst("=w544-h544-l90-rj");
                }
            } catch (Exception ignored) { }
        } else {
            Matcher sm = ART_S_PATTERN.matcher(s);
            if (sm.find()) {
                try {
                    int sz = Integer.parseInt(sm.group(1));
                    if (sz < 544) {
                        s = sm.replaceFirst("=w544-h544-l90-rj");
                    }
                } catch (Exception ignored) { }
            }
        }

        if (s.contains("/mqdefault.jpg")) {
            s = s.replace("/mqdefault.jpg", "/hqdefault.jpg");
        } else if (s.contains("/default.jpg")) {
            s = s.replace("/default.jpg", "/hqdefault.jpg");
        }
        return s;
    }

    static int estimateArtworkResolution(String url) {
        if (url == null || url.trim().isEmpty()) return 0;
        String s = url.trim();
        Matcher wh = ART_WH_PATTERN.matcher(s);
        if (wh.find()) {
            try {
                int w = Integer.parseInt(wh.group(1));
                int h = Integer.parseInt(wh.group(2));
                return Math.max(0, w * h);
            } catch (Exception ignored) { }
        }
        Matcher sm = ART_S_PATTERN.matcher(s);
        if (sm.find()) {
            try {
                int sz = Integer.parseInt(sm.group(1));
                return Math.max(0, sz * sz);
            } catch (Exception ignored) { }
        }
        String lower = s.toLowerCase(Locale.US);
        if (lower.contains("/maxresdefault.jpg")) return 1280 * 720;
        if (lower.contains("/sddefault.jpg")) return 640 * 480;
        if (lower.contains("/hqdefault.jpg")) return 480 * 360;
        if (lower.contains("/mqdefault.jpg")) return 320 * 180;
        if (lower.contains("/default.jpg")) return 120 * 90;
        if (lower.contains("1000x1000")) return 1000 * 1000;
        if (lower.contains("544x544")) return 544 * 544;
        if (lower.contains("480x480")) return 480 * 480;
        if (lower.contains("150x150")) return 150 * 150;
        return 0;
    }

    // ------------------------------------------------------------------ Generic REST JSON parsing (custom provider fallback)

    static List<Track> parseTracksFromJson(String json) {
        return parseAlbumTracksFromJson(json, "");
    }

    static List<Track> parseAlbumTracksFromJson(String json) {
        return parseAlbumTracksFromJson(json, "");
    }

    static List<Track> parseAlbumTracksFromJson(String json, String defAlbumBrowseId) {
        List<Track> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONObject root = new JSONObject(json);
            if (root.has("contents") || root.has("responseContext")) {
                List<Track> it = parseInnerTubeTracks(json, defAlbumBrowseId);
                if (!it.isEmpty()) return it;
            }
            JSONArray arr = firstArray(root, "data", "tracks", "results", "items");
            if (arr == null) return out;
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                Track t = parseTrackObject(item, defAlbumBrowseId);
                if (t != null && seen.add(t.key())) {
                    out.add(t);
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static Track parseTrackObject(JSONObject item, String defAlbumBrowseId) {
        String id = optNonEmpty(item, "id", "trackId", "track_id", "videoId");
        String title = optNonEmpty(item, "title", "name");
        if (title.isEmpty()) return null;

        String artist = optNonEmpty(item, "artist", "artistName", "artist_name");
        if (artist.isEmpty()) {
            JSONObject user = item.optJSONObject("user");
            if (user != null) {
                artist = optNonEmpty(user, "name", "handle");
            }
        }
        String album = optNonEmpty(item, "album", "albumTitle", "genre");

        long durMs = item.optLong("durationMs", 0L);
        if (durMs <= 0L) durMs = item.optLong("duration_ms", 0L);
        if (durMs <= 0L) {
            long sec = item.optLong("duration", 0L);
            if (sec > 0L) durMs = sec * 1000L;
        }
        if (durMs <= 0L) {
            durMs = parseDurationMs(item.optString("durationText", ""));
        }

        String artUrl = extractArtworkUrl(item);
        String streamUrl = optNonEmpty(item, "streamUrl", "stream_url", "url", "audioUrl");
        if (id.isEmpty() && !streamUrl.isEmpty()) {
            id = Integer.toHexString(streamUrl.hashCode());
        }
        if (id.isEmpty()) return null;

        Track t = Track.online(id, title, artist, album, durMs, artUrl,
                defAlbumBrowseId == null ? "" : defAlbumBrowseId);
        t.musicVideoType = optNonEmpty(item, "musicVideoType", "videoType");
        if (!streamUrl.isEmpty()) {
            t.streamUrl = streamUrl;
        } else if (isUsingCustomProvider()) {
            t.streamUrl = buildOpenStreamUrl(id);
        }
        return t;
    }

    static List<AlbumCard> parseAlbumsFromJson(String json) {
        List<AlbumCard> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONObject root = new JSONObject(json);
            if (root.has("contents") || root.has("responseContext")) {
                List<AlbumCard> it = parseInnerTubeAlbums(json);
                if (!it.isEmpty()) return it;
            }
            JSONArray arr = firstArray(root, "data", "albums", "playlists", "results", "items");
            if (arr == null) return out;
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String id = optNonEmpty(item, "id", "browseId", "playlistId");
                String title = optNonEmpty(item, "playlist_name", "title", "name");
                if (id.isEmpty() || title.isEmpty()) continue;
                String artist = optNonEmpty(item, "artist", "artistName");
                if (artist.isEmpty()) {
                    JSONObject user = item.optJSONObject("user");
                    if (user != null) artist = optNonEmpty(user, "name", "handle");
                }
                String year = optNonEmpty(item, "year", "releaseYear");
                if (year.isEmpty()) {
                    String date = item.optString("release_date", "");
                    if (date.length() >= 4) year = date.substring(0, 4);
                }
                String artUrl = extractArtworkUrl(item);
                if (seen.add(id)) {
                    out.add(new AlbumCard(id, title, artist, year, artUrl));
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static JSONArray firstArray(JSONObject root, String... keys) {
        if (root == null) return null;
        for (String k : keys) {
            JSONArray arr = root.optJSONArray(k);
            if (arr != null) return arr;
        }
        return null;
    }

    private static String optNonEmpty(JSONObject obj, String... keys) {
        if (obj == null) return "";
        for (String k : keys) {
            String v = obj.optString(k, "").trim();
            if (!v.isEmpty() && !"null".equalsIgnoreCase(v)) return v;
        }
        return "";
    }

    private static String extractArtworkUrl(JSONObject item) {
        if (item == null) return "";
        String direct = optNonEmpty(item, "artworkUrl", "artwork_url", "coverUrl", "image");
        if (!direct.isEmpty()) return upgradeArtworkUrl(direct);
        JSONObject art = item.optJSONObject("artwork");
        if (art != null) {
            String u = optNonEmpty(art, "1000x1000", "480x480", "url", "150x150");
            if (!u.isEmpty()) return upgradeArtworkUrl(u);
        }
        return "";
    }

    static long parseDurationMs(String text) {
        if (text == null) return 0L;
        String s = text.trim();
        if (s.matches("\\d+")) {
            try { return Long.parseLong(s) * 1000L; } catch (Exception ignored) { return 0L; }
        }
        if (!s.matches("\\d{1,2}(:\\d{2}){1,2}")) return 0L;
        String[] parts = s.split(":");
        long totalSec = 0L;
        for (String part : parts) {
            totalSec = totalSec * 60L + Long.parseLong(part);
        }
        return totalSec * 1000L;
    }

    // ------------------------------------------------------------------ HTTP transport

    private static String buildEndpoint(String path, String queryParams) {
        String base = resolveCatalogBaseUrl();
        String p = path == null ? "" : path;
        StringBuilder sb = new StringBuilder(base).append(p);
        boolean hasQ = base.contains("?") || p.contains("?");
        if (queryParams != null && !queryParams.isEmpty()) {
            sb.append(hasQ ? '&' : '?').append(queryParams);
            hasQ = true;
        }
        sb.append(hasQ ? '&' : '?').append("app_name=").append(DEFAULT_APP_NAME);
        return sb.toString();
    }

    private static String postInnerTubeJson(String endpoint, String jsonBody,
                                            String visitorData) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(endpoint).openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(15_000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Origin", INNERTUBE_ORIGIN);
            conn.setRequestProperty("Referer", INNERTUBE_ORIGIN + "/");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            if (visitorData != null && !visitorData.isEmpty()) {
                conn.setRequestProperty("X-Goog-Visitor-Id", visitorData);
            }
            for (Map.Entry<String, String> e
                    : buildRequestHeaders(configuredApiKey, configuredHeadersRaw).entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }

            byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }

            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK && (code < 200 || code >= 300)) {
                String errBody = readAll(conn.getErrorStream());
                String snippet = errBody.replaceAll("\\s+", " ").trim();
                if (snippet.length() > 160) snippet = snippet.substring(0, 160);
                throw new IOException("HTTP " + code
                        + (snippet.isEmpty() ? "" : ": " + snippet));
            }
            return readAll(conn.getInputStream());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String getText(String endpoint) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(endpoint).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(15_000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            return readAll(conn.getInputStream());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String getJson(String endpoint) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(endpoint).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(15_000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            for (Map.Entry<String, String> e
                    : buildRequestHeaders(configuredApiKey, configuredHeadersRaw).entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }

            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK && (code < 200 || code >= 300)) {
                String errBody = readAll(conn.getErrorStream());
                String snippet = errBody.replaceAll("\\s+", " ").trim();
                if (snippet.length() > 160) snippet = snippet.substring(0, 160);
                throw new IOException("HTTP " + code
                        + (snippet.isEmpty() ? "" : ": " + snippet));
            }
            return readAll(conn.getInputStream());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream is) throws IOException {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            char[] buf = new char[4096];
            int n;
            while ((n = br.read(buf)) > 0) sb.append(buf, 0, n);
        }
        return sb.toString();
    }

    static final int EXTERNAL_STREAM_TIMEOUT_MS = 3000;

    static final class ExternalStreamResult {
        final String url;
        final String codec;
        final int sampleRateHz;
        final int bitrateKbps;

        ExternalStreamResult(String url, String codec, int sampleRateHz, int bitrateKbps) {
            this.url = url;
            this.codec = codec;
            this.sampleRateHz = sampleRateHz;
            this.bitrateKbps = bitrateKbps;
        }
    }

    static String buildExternalStreamUrl(String baseUrl, String title, String artist) {
        return buildExternalStreamUrl(baseUrl, title, artist, "");
    }

    static String buildExternalStreamUrl(String baseUrl, String title, String artist,
                                         String quality) {
        if (baseUrl == null) return null;
        String base = baseUrl.trim();
        if (base.isEmpty()) return null;
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            base = "https://" + base;
        }
        try {
            String encTitle = URLEncoder.encode(title == null ? "" : title, "UTF-8");
            String encArtist = URLEncoder.encode(artist == null ? "" : artist, "UTF-8");
            String sep;
            if (base.endsWith("?") || base.endsWith("&")) sep = "";
            else sep = base.contains("?") ? "&" : "?";
            String url = base + sep + "title=" + encTitle + "&artist=" + encArtist;
            if (quality != null && !quality.trim().isEmpty()) {
                url += "&quality=" + URLEncoder.encode(quality.trim(), "UTF-8");
            }
            return url;
        } catch (Exception e) {
            return null;
        }
    }

    static ExternalStreamResult resolveExternalStream(String baseUrl, String title, String artist) {
        return resolveExternalStream(baseUrl, title, artist, "");
    }

    static ExternalStreamResult resolveExternalStream(String baseUrl, String title, String artist,
                                                      String quality) {
        String reqUrl = buildExternalStreamUrl(baseUrl, title, artist, quality);
        if (reqUrl == null) return null;
        HttpURLConnection conn = null;
        try {
            URL url = new URL(reqUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(EXTERNAL_STREAM_TIMEOUT_MS);
            conn.setReadTimeout(EXTERNAL_STREAM_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", USER_AGENT);

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;

            String body = readAll(conn.getInputStream());
            JSONObject obj = new JSONObject(body);
            String streamUrl = obj.optString("url", "").trim();
            if (!streamUrl.startsWith("http://") && !streamUrl.startsWith("https://")) {
                return null;
            }
            String codec = obj.optString("codec", "").trim().toUpperCase(Locale.US);
            int sampleRate = obj.optInt("sampleRate", 0);
            int bitrate = obj.optInt("bitrate", 0);
            if (bitrate > 10000) bitrate = Math.round(bitrate / 1000f);
            return new ExternalStreamResult(streamUrl, codec,
                    Math.max(0, sampleRate), Math.max(0, bitrate));
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
