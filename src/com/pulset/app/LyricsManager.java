package com.pulset.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves, parses, and caches time-synced (.lrc) and plain lyrics.
 *
 * <p>Resolution order:
 * <ol>
 *   <li>Local sidecar {@code .lrc} next to the audio file</li>
 *   <li>On-disk JSON cache inside {@code getCacheDir()/lyrics/}</li>
 *   <li>3-step LRCLIB chain on a background {@link ExecutorService}:
 *       {@code /api/get} -&gt; {@code /api/search?track_name=...&amp;artist_name=...}
 *       -&gt; {@code /api/search?q=...}</li>
 * </ol>
 */
final class LyricsManager {

    static final String USER_AGENT = "PulseT/1.2";

    static final class Line {
        final long timeMs;
        final String text;

        Line(long timeMs, String text) {
            this.timeMs = Math.max(0L, timeMs);
            this.text = text == null ? "" : text;
        }
    }

    static final class Result {
        final List<Line> lines;
        final String plainText;
        final boolean synced;
        final String source;

        Result(List<Line> lines, String plainText, boolean synced, String source) {
            this.lines = lines == null ? Collections.emptyList() : lines;
            this.plainText = plainText == null ? "" : plainText;
            this.synced = synced;
            this.source = source == null ? "" : source;
        }

        boolean isEmpty() {
            return lines.isEmpty() && plainText.trim().isEmpty();
        }
    }

    interface Callback {
        void onResult(String trackKey, Result result);
    }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "pulset-lyrics");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        return t;
    });

    private static Handler uiHandler() {
        return new Handler(Looper.getMainLooper());
    }

    private static final Pattern TIME_TAG =
            Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]");

    private LyricsManager() { }

    static void fetchAsync(final Context ctx, final Track track, final Callback cb) {
        if (ctx == null || track == null || cb == null) return;
        final Context appCtx = ctx.getApplicationContext();
        final String key = track.key();
        final Handler ui = uiHandler();
        POOL.execute(() -> {
            Result r = resolveBlocking(appCtx, track);
            ui.post(() -> cb.onResult(key, r));
        });
    }

    static Result resolveBlocking(Context ctx, Track track) {
        if (ctx == null || track == null) {
            return new Result(Collections.emptyList(), "", false, "");
        }

        // 1. Local sidecar .lrc file
        if (!track.isOnline) {
            String lrc = readSidecarLrc(ctx, track);
            if (lrc != null && !lrc.trim().isEmpty()) {
                List<Line> parsed = parseLrc(lrc);
                if (!parsed.isEmpty()) {
                    return new Result(parsed, "", true, "sidecar");
                }
                return new Result(Collections.emptyList(), lrc.trim(), false, "sidecar");
            }
        }

        // 2. Cache in getCacheDir()/lyrics/
        File cacheFile = cacheFileFor(ctx, track);
        if (cacheFile != null && cacheFile.isFile()) {
            String cached = readUtf8(cacheFile);
            if (cached != null && !cached.trim().isEmpty()) {
                Result fromCache = fromJsonString(cached, "cache");
                if (!fromCache.isEmpty()) return fromCache;
            }
        }

        // 3. 3-step LRCLIB fallback chain
        String title = cleanTitle(track.title);
        String artist = primaryArtist(track.artist);
        if (title.isEmpty()) {
            return new Result(Collections.emptyList(), "", false, "");
        }

        // Step 1: /api/get?track_name=<cleanTitle>&artist_name=<primaryArtist>[&duration=<sec>]
        String getJson = httpGet(buildLrclibUrl(title, artist, track.durationMs));
        if (getJson != null && !getJson.trim().isEmpty()) {
            Result res = fromJsonString(getJson, "lrclib");
            if (!res.isEmpty()) {
                if (cacheFile != null) writeUtf8(cacheFile, getJson);
                return res;
            }
        }

        // Step 2: /api/search?track_name=<cleanTitle>&artist_name=<primaryArtist>
        if (!artist.isEmpty()) {
            String searchJson = httpGet(buildLrclibSearchTrackUrl(title, artist));
            JSONObject best = pickBestSearchMatch(searchJson, track.durationMs);
            if (best != null) {
                String rawBest = best.toString();
                Result res = fromJsonString(rawBest, "lrclib");
                if (!res.isEmpty()) {
                    if (cacheFile != null) writeUtf8(cacheFile, rawBest);
                    return res;
                }
            }
        }

        // Step 3: /api/search?q=<cleanTitle> <primaryArtist>
        String q = artist.isEmpty() ? title : (title + " " + artist);
        String broadJson = httpGet(buildLrclibSearchQueryUrl(q));
        JSONObject bestBroad = pickBestSearchMatch(broadJson, track.durationMs);
        if (bestBroad != null) {
            String rawBest = bestBroad.toString();
            Result res = fromJsonString(rawBest, "lrclib");
            if (!res.isEmpty()) {
                if (cacheFile != null) writeUtf8(cacheFile, rawBest);
                return res;
            }
        }

        return new Result(Collections.emptyList(), "", false, "");
    }

    static String buildLrclibUrl(String title, String artist, long durationMs) {
        try {
            StringBuilder sb = new StringBuilder("https://lrclib.net/api/get?track_name=");
            sb.append(URLEncoder.encode(title == null ? "" : title.trim(), "UTF-8"));
            sb.append("&artist_name=");
            sb.append(URLEncoder.encode(artist == null ? "" : artist.trim(), "UTF-8"));
            if (durationMs > 0L) {
                long sec = Math.max(1L, Math.round(durationMs / 1000.0));
                sb.append("&duration=").append(sec);
            }
            return sb.toString();
        } catch (Exception e) {
            return "https://lrclib.net/api/get";
        }
    }

    static String buildLrclibSearchTrackUrl(String title, String artist) {
        try {
            return "https://lrclib.net/api/search?track_name="
                    + URLEncoder.encode(title == null ? "" : title.trim(), "UTF-8")
                    + "&artist_name="
                    + URLEncoder.encode(artist == null ? "" : artist.trim(), "UTF-8");
        } catch (Exception e) {
            return "https://lrclib.net/api/search";
        }
    }

    static String buildLrclibSearchQueryUrl(String query) {
        try {
            return "https://lrclib.net/api/search?q="
                    + URLEncoder.encode(query == null ? "" : query.trim(), "UTF-8");
        } catch (Exception e) {
            return "https://lrclib.net/api/search";
        }
    }

    static JSONObject pickBestSearchMatch(String jsonArrayStr, long targetDurationMs) {
        if (jsonArrayStr == null || jsonArrayStr.trim().isEmpty()) return null;
        try {
            JSONArray arr = new JSONArray(jsonArrayStr);
            if (arr.length() == 0) return null;
            double targetSec = targetDurationMs > 0L ? targetDurationMs / 1000.0 : -1.0;

            JSONObject bestSynced = null;
            double bestSyncedDiff = Double.MAX_VALUE;
            JSONObject bestPlain = null;
            double bestPlainDiff = Double.MAX_VALUE;

            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String synced = item.optString("syncedLyrics", "");
                String plain = item.optString("plainLyrics", "");
                boolean hasSynced = synced != null && !synced.trim().isEmpty()
                        && !"null".equalsIgnoreCase(synced.trim());
                boolean hasPlain = plain != null && !plain.trim().isEmpty()
                        && !"null".equalsIgnoreCase(plain.trim());
                if (!hasSynced && !hasPlain) continue;

                double dur = item.optDouble("duration", -1.0);
                double diff = (targetSec > 0.0 && dur > 0.0)
                        ? Math.abs(dur - targetSec) : (i * 0.01);

                if (hasSynced) {
                    if (bestSynced == null || diff < bestSyncedDiff) {
                        bestSynced = item;
                        bestSyncedDiff = diff;
                    }
                } else if (hasPlain) {
                    if (bestPlain == null || diff < bestPlainDiff) {
                        bestPlain = item;
                        bestPlainDiff = diff;
                    }
                }
            }
            return bestSynced != null ? bestSynced : bestPlain;
        } catch (Exception ignored) {
            return null;
        }
    }

    static List<Line> parseLrc(String lrc) {
        ArrayList<Line> out = new ArrayList<>();
        if (lrc == null || lrc.trim().isEmpty()) return out;
        String[] rawLines = lrc.split("\\r?\\n");
        for (String raw : rawLines) {
            if (raw == null) continue;
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) continue;
            Matcher m = TIME_TAG.matcher(trimmed);
            ArrayList<Long> times = new ArrayList<>();
            int lastEnd = 0;
            while (m.find()) {
                long min = parseLongSafe(m.group(1));
                long sec = parseLongSafe(m.group(2));
                String fracStr = m.group(3);
                long ms = 0L;
                if (fracStr != null && !fracStr.isEmpty()) {
                    if (fracStr.length() == 1) ms = parseLongSafe(fracStr) * 100L;
                    else if (fracStr.length() == 2) ms = parseLongSafe(fracStr) * 10L;
                    else ms = parseLongSafe(fracStr.substring(0, 3));
                }
                times.add(min * 60_000L + sec * 1000L + ms);
                lastEnd = m.end();
            }
            if (times.isEmpty()) continue;
            String lyric = trimmed.substring(lastEnd).trim();
            if (lyric.isEmpty()) continue;
            for (long t : times) {
                out.add(new Line(t, lyric));
            }
        }
        Collections.sort(out, Comparator.comparingLong(a -> a.timeMs));
        return out;
    }

    static int findActiveIndex(List<Line> lines, long posMs) {
        if (lines == null || lines.isEmpty()) return -1;
        long target = Math.max(0L, posMs) + 150L;
        int lo = 0;
        int hi = lines.size() - 1;
        int ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).timeMs <= target) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    private static Result fromJsonString(String json, String source) {
        try {
            JSONObject obj = new JSONObject(json);
            String syncedLrc = obj.optString("syncedLyrics", "");
            String plain = obj.optString("plainLyrics", "");
            if (syncedLrc != null && !syncedLrc.trim().isEmpty()
                    && !"null".equalsIgnoreCase(syncedLrc.trim())) {
                List<Line> parsed = parseLrc(syncedLrc);
                if (!parsed.isEmpty()) {
                    return new Result(parsed, plain == null ? "" : plain, true, source);
                }
            }
            if (plain != null && !plain.trim().isEmpty()
                    && !"null".equalsIgnoreCase(plain.trim())) {
                return new Result(Collections.emptyList(), plain.trim(), false, source);
            }
        } catch (Exception ignored) { }
        return new Result(Collections.emptyList(), "", false, "");
    }

    private static String readSidecarLrc(Context ctx, Track t) {
        try {
            String path = AlbumArtHelper.filePath(ctx, t.uri);
            if (path == null && t.uri != null && "file".equals(t.uri.getScheme())) {
                path = t.uri.getPath();
            }
            if (path == null || path.isEmpty()) return null;
            int dot = path.lastIndexOf('.');
            String base = dot > 0 ? path.substring(0, dot) : path;
            File lrcFile = new File(base + ".lrc");
            if (lrcFile.isFile() && lrcFile.length() > 0 && lrcFile.length() < 512_000L) {
                return readUtf8(lrcFile);
            }
        } catch (Throwable ignored) { }
        return null;
    }

    static File cacheFileFor(Context ctx, Track t) {
        if (ctx == null || t == null) return null;
        File dir = new File(ctx.getCacheDir(), "lyrics");
        if (!dir.exists()) dir.mkdirs();
        String raw = (t.artist == null ? "" : t.artist) + "_"
                + (t.title == null ? "" : t.title) + "_" + t.key();
        String safe = raw.replaceAll("[^a-zA-Z0-9._-]+", "_");
        if (safe.length() > 96) {
            safe = safe.substring(0, 64) + "_" + Integer.toHexString(raw.hashCode());
        }
        return new File(dir, safe + ".json");
    }

    private static String httpGet(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readUtf8(File f) {
        try (FileInputStream in = new FileInputStream(f);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeUtf8(File f, String content) {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
    }

    /**
     * Strips video / promo suffixes such as {@code (Official Video)},
     * {@code (Lyrical)}, {@code (Remix)}, {@code [...]}, and {@code From "..."}
     * clauses so LRCLIB gets a clean canonical song title.
     */
    static String cleanTitle(String s) {
        if (s == null) return "";
        String cleaned = s
                .replaceAll("\\s*\\([^)]*\\)", " ")
                .replaceAll("\\s*\\[[^]]*\\]", " ")
                .replaceAll("(?i)\\s*[-|\u2013\u2014]?\\s*\\bfrom\\s+[\"'\u201C\u2018][^\"'\u201D\u2019]*[\"'\u201D\u2019].*$", "")
                .replaceAll("(?i)\\s*[-|\u2013\u2014]\\s*from\\s+.*$", "")
                .replaceAll("(?i)\\s*\\b(official\\s+(music\\s+)?video|lyrical(\\s+video)?|full\\s+video|audio\\s+song|remix)\\b\\s*$", "")
                .replaceAll("\\s*[-|\u2013\u2014]\\s*$", "")
                .replaceAll("\\s{2,}", " ")
                .trim();
        return cleaned;
    }

    /**
     * Extracts the primary artist before {@code ,}, {@code &}, {@code feat.},
     * {@code ft.}, {@code x}, {@code ;}, or {@code /} so multi-artist credits
     * match LRCLIB cleanly.
     */
    static String primaryArtist(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.isEmpty() || "Unknown artist".equalsIgnoreCase(t)
                || "Online Stream".equalsIgnoreCase(t)) {
            return "";
        }
        String[] parts = t.split("(?i)\\s*(?:,|&|;|/|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bx\\b)\\s*");
        String first = parts.length > 0 ? parts[0].trim() : t;
        String lower = first.toLowerCase(Locale.US);
        if ("unknown artist".equals(lower) || "online stream".equals(lower)) {
            return "";
        }
        return first;
    }

    private static long parseLongSafe(String s) {
        try { return Long.parseLong(s); } catch (Exception e) { return 0L; }
    }
}
