package com.pulset.app;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Album art, straight from the source.
 *
 * The album-art provider ({@code content://media/external/audio/albumart/…})
 * serves a cached, already-shrunk bitmap — on most devices 320–640 px — so the
 * Now Playing cover always looked soft on a 1080p panel no matter how it was
 * decoded. This helper ignores that endpoint entirely and reads the cover bytes
 * that are actually inside the audio file, at native resolution.
 *
 * Resolution order: the embedded picture bytes from the file itself, then a
 * cover.jpg / folder.jpg / albumart.jpg sitting next to the file.
 *
 * Every result is held in an {@link LruCache} measured in bytes
 * ({@code getByteCount}), so a full-resolution cover cannot push the process
 * into an OOM.
 */
final class AlbumArtHelper {

    /** Cache budget: an eighth of the heap, capped so it stays sane on big devices. */
    private static final int CACHE_BYTES;

    static {
        int heap = (int) (Runtime.getRuntime().maxMemory() / 1024L);
        CACHE_BYTES = Math.min(heap / 8, 64 * 1024);   // value is in KB
    }

    /**
     * The largest edge a list or grid thumbnail is decoded to.
     *
     * Rows ask for 112dp, cards for a 2-column phone grid at roughly 170dp, the
     * mini card for 44dp. 256px covers all of them at 2x–3x density without ever
     * allocating a 3000px bitmap to paint a 112dp row.
     */
    static final int THUMB_PX = 256;
    static final int ONLINE_THUMB_PX = 544;

    private static final java.util.concurrent.ConcurrentHashMap<String, String> ITEM_BEST_URL =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, Integer> ITEM_BEST_RES =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Covers for Now Playing. */
    private static final LruCache<String, Bitmap> FULL =
            new LruCache<String, Bitmap>(CACHE_BYTES) {
                @Override protected int sizeOf(String key, Bitmap value) {
                    return value == null ? 0 : value.getByteCount() / 1024;
                }
            };

    /** Sampled covers for list rows and grid cards; half the budget is plenty. */
    private static final LruCache<String, Bitmap> THUMBS =
            new LruCache<String, Bitmap>(Math.max(CACHE_BYTES / 2, 4096)) {
                @Override protected int sizeOf(String key, Bitmap value) {
                    return value == null ? 0 : value.getByteCount() / 1024;
                }
            };

    private static final String[] SIDECAR_NAMES = {
            "cover.jpg", "folder.jpg", "albumart.jpg", "front.jpg",
            "cover.jpeg", "folder.jpeg", "albumartsmall.jpg",
            "cover.png", "folder.png",
    };

    /**
     * The one thread pool every artwork load runs on.
     *
     * Each adapter used to spawn a raw {@code new Thread} per row. On a fast
     * fling that is dozens of threads competing for the same file handles and
     * the same MediaMetadataRetriever, which is the other half of the scroll
     * jitter. Three workers is enough to keep a grid fed and few enough that the
     * decode work cannot starve the UI.
     *
     * Daemon threads: an artwork decode that is mid-flight when the process is
     * killed must not keep it alive.
     */
    private static final java.util.concurrent.ExecutorService POOL =
            java.util.concurrent.Executors.newFixedThreadPool(3, new java.util.concurrent.ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "album-art");
                    t.setPriority(Thread.MIN_PRIORITY);
                    t.setDaemon(true);
                    return t;
                }
            });

    static void submit(Runnable r) {
        try {
            POOL.execute(r);
        } catch (Throwable ignored) {
            // a rejected task must never take a scroll down
        }
    }

    static void clearMemoryCaches() {
        FULL.evictAll();
        THUMBS.evictAll();
        ITEM_BEST_URL.clear();
        ITEM_BEST_RES.clear();
    }

    private AlbumArtHelper() { }

    // ------------------------------------------------------------------ now playing

    /** The largest edge remote online artwork is decoded to for Now Playing. */
    static final int COVER_PX = 600;

    /**
     * Full-resolution cover for Now Playing and AlbumPage.
     *
     * <p>For local tracks, embedded album art is decoded at full native
     * resolution ({@code inSampleSize = 1}) directly via
     * {@link MediaMetadataRetriever#getEmbeddedPicture()}, falling back to sidecar
     * art at native resolution or {@code ContentResolver.loadThumbnail(uri, 1024x1024)}
     * on API 29+ when no embedded picture exists. Never downsamples the display
     * bitmap for local tracks.
     */
    static Bitmap full(Context ctx, Track t) {
        if (ctx == null || t == null) return null;
        String key = "f:" + t.key();
        if (t.isOnline) {
            evictIfHigherResolutionAvailable(t.key(), t.artworkUrl);
        }
        Bitmap hit = FULL.get(key);
        if (hit != null && !hit.isRecycled()) return hit;

        if (t.isOnline) {
            String upgraded = OnlineCatalogClient.upgradeArtworkUrl(t.artworkUrl);
            Bitmap remote = downloadBitmap(upgraded, COVER_PX);
            if (remote != null) {
                FULL.put(key, remote);
                recordBestArtUrl(t.key(), upgraded);
            }
            return remote;
        }

        byte[] data = embeddedPicture(ctx, t);
        Bitmap bmp = null;
        if (data != null) {
            bmp = decodeBytes(data, 1);
        }
        if (bmp == null) bmp = decodeSidecarFull(t);
        if (bmp == null) bmp = decodeMediaStoreFull(ctx, t);
        if (bmp != null) FULL.put(key, bmp);
        return bmp;
    }

    // ---------------------------------------------------------------------- thumbnails

    /** Sampled cover that fits a square of {@code targetPx}. */
    static Bitmap thumb(Context ctx, Track t, int targetPx) {
        if (ctx == null || t == null) return null;
        if (t.isOnline) {
            evictIfHigherResolutionAvailable(t.key(), t.artworkUrl);
            targetPx = Math.max(1, Math.min(targetPx, ONLINE_THUMB_PX));
        } else {
            targetPx = Math.max(1, Math.min(targetPx, THUMB_PX));
        }
        String key = "t:" + targetPx + ":" + t.key();
        Bitmap hit = THUMBS.get(key);
        if (hit != null && !hit.isRecycled()) {
            if (!t.isOnline || !isLowResCachedBitmap(hit, t.artworkUrl, targetPx)) {
                return hit;
            }
            THUMBS.remove(key);
        }

        if (t.isOnline) {
            String upgraded = OnlineCatalogClient.upgradeArtworkUrl(t.artworkUrl);
            Bitmap remote = downloadBitmap(upgraded, targetPx);
            if (remote != null) {
                THUMBS.put(key, remote);
                recordBestArtUrl(t.key(), upgraded);
            }
            return remote;
        }
        // ONE read of the embedded bytes. This used to call embeddedPicture()
        // twice — once for bounds, once to decode — and each call constructs a
        // MediaMetadataRetriever and parses the container. On a scrolling grid
        // that was the jitter: two file opens per visible cell, on top of the
        // bitmap work.
        byte[] data = embeddedPicture(ctx, t);
        Bitmap bmp = null;
        if (data != null) {
            bmp = decodeBytes(data, computeSample(data, targetPx));
        }
        if (bmp == null) bmp = decodeSidecar(t, targetPx);
        if (bmp == null) bmp = decodeMediaStore(ctx, t, targetPx);
        if (bmp != null) THUMBS.put(key, bmp);
        return bmp;
    }

    /**
     * The thumbnail for a track, but ONLY if it is already decoded.
     *
     * <p>{@link #thumb} falls through to a file read on a miss, which is correct
     * on a worker thread and is not something a render path may do. This is the
     * same cache, the same key and the same size, so it answers exactly the
     * question the Playing Next header asks: "can I paint the real cover in THIS
     * frame, or do I have to wait for a decode?"
     *
     * <p>It is also what makes the header and the rows below it agree. Both go
     * through {@code THUMBS} with the same key shape, so a row that has already
     * decoded a cover has, by definition, warmed the header's copy at that size —
     * and a header that has one never re-decodes it.
     */
    static Bitmap cachedThumb(Context ctx, Track t, int targetPx) {
        if (ctx == null || t == null) return null;
        if (t.isOnline && evictIfHigherResolutionAvailable(t.key(), t.artworkUrl)) {
            return null;
        }
        int cap = t.isOnline ? ONLINE_THUMB_PX : THUMB_PX;
        targetPx = Math.max(1, Math.min(targetPx, cap));
        String key = "t:" + targetPx + ":" + t.key();
        Bitmap hit = THUMBS.get(key);
        if (hit == null || hit.isRecycled()) return null;
        if (t.isOnline && isLowResCachedBitmap(hit, t.artworkUrl, targetPx)) {
            THUMBS.remove(key);
            return null;
        }
        return hit;
    }

    /**
     * The largest ALREADY-DECODED bitmap for a track, at any size, or null.
     *
     * <h3>Why a track needs this</h3>
     * {@link #thumb} is keyed by (size, track), so one song can hold several
     * independent entries — 96 for a queue row, 112 for a library row, 144 for
     * the Playing Next header. Each can be evicted on its own, and a lookup at
     * the WRONG size behaves as a miss even when another size is sitting in
     * memory. A caller that only knows one size therefore shows a placeholder
     * above a list of rows that are all displaying the same cover.
     *
     * <p>This walks the cache instead of decoding, so it costs a map scan rather
     * than a file read. It returns the WIDEST match, because every caller is
     * drawing into a box smaller than the smallest cached size and downscaling
     * looks better than upscaling.
     */
    static Bitmap cachedAnySize(Track t) {
        if (t == null) return null;
        if (t.isOnline && evictIfHigherResolutionAvailable(t.key(), t.artworkUrl)) {
            return null;
        }
        final String suffix = ":" + t.key();
        Bitmap best = null;
        java.util.Map<String, Bitmap> snapshot = THUMBS.snapshot();
        for (java.util.Map.Entry<String, Bitmap> e : snapshot.entrySet()) {
            if (!e.getKey().endsWith(suffix)) continue;
            Bitmap b = e.getValue();
            if (b == null || b.isRecycled()) continue;
            if (t.isOnline && isLowResCachedBitmap(b, t.artworkUrl, 256)) {
                THUMBS.remove(e.getKey());
                continue;
            }
            if (best == null || b.getWidth() > best.getWidth()) best = b;
        }
        return best;
    }

    /** Convenience for the album grid: one cover per album, keyed by album name. */
    static LruCache<String, Bitmap> thumbs() { return THUMBS; }

    static void clear() {
        clearMemoryCaches();
    }

    // ------------------------------------------------------------------------ sources

    /** Raw bytes of the cover embedded in the file, or null. */
    private static byte[] embeddedPicture(Context ctx, Track t) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            String path = filePath(ctx, t.uri);
            if (path != null) mmr.setDataSource(path);
            else mmr.setDataSource(ctx, t.uri);
            return mmr.getEmbeddedPicture();
        } catch (Throwable ignored) {
            return null;
        } finally {
            try { mmr.release(); } catch (Throwable ignored) { }
        }
    }

    /** cover.jpg / folder.jpg / albumart.jpg in the track's own directory, full-res. */
    private static Bitmap decodeSidecarFull(Track t) {
        String dir = sidecarDir(t);
        if (dir == null) return null;
        for (String name : SIDECAR_NAMES) {
            File f = new File(dir, name);
            if (!f.isFile() || f.length() == 0) continue;
            Bitmap b = decodeFile(f.getAbsolutePath(), 1);
            if (b != null) return b;
        }
        return null;
    }

    /** cover.jpg / folder.jpg / albumart.jpg in the track's own directory. */
    private static Bitmap decodeSidecar(Track t, int targetPx) {
        String dir = sidecarDir(t);
        if (dir == null) return null;
        for (String name : SIDECAR_NAMES) {
            File f = new File(dir, name);
            if (!f.isFile() || f.length() == 0) continue;
            String path = f.getAbsolutePath();
            Bitmap b = decodeFile(path, sampleForFile(path, targetPx));
            if (b != null) return b;
        }
        return null;
    }

    private static String sidecarDir(Track t) {
        if (t.folder != null && !t.folder.isEmpty()) {
            return t.folder;
        } else if (t.uri != null && "file".equals(t.uri.getScheme())) {
            String p = t.uri.getPath();
            if (p != null) {
                int slash = p.lastIndexOf('/');
                if (slash > 0) return p.substring(0, slash);
            }
        }
        return null;
    }

    /**
     * Fallback for local tracks without embedded art: uses
     * {@link ContentResolver#loadThumbnail} at 1024x1024 on API 29+, or
     * {@link #decodeMediaStore} at 1024px on older devices.
     */
    private static Bitmap decodeMediaStoreFull(Context ctx, Track t) {
        if (ctx == null || t == null) return null;
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            Uri[] candidates = new Uri[]{t.uri, t.artwork()};
            for (Uri u : candidates) {
                if (u == null) continue;
                try {
                    Bitmap b = ctx.getContentResolver().loadThumbnail(
                            u, new android.util.Size(1024, 1024), null);
                    if (b != null) return b;
                } catch (Throwable ignored) { }
            }
        }
        return decodeMediaStore(ctx, t, 1024);
    }

    /** Last resort only: the shrink-wrapped provider bitmap. */
    private static Bitmap decodeMediaStore(Context ctx, Track t, int targetPx) {
        Uri artUri = t.artwork();
        if (artUri == null) return null;
        try {
            ContentResolver cr = ctx.getContentResolver();
            int sample = 1;
            try (java.io.InputStream probeStream = cr.openInputStream(artUri)) {
                if (probeStream != null) {
                    BitmapFactory.Options probe = new BitmapFactory.Options();
                    probe.inJustDecodeBounds = true;
                    BitmapFactory.decodeStream(probeStream, null, probe);
                    sample = computeSample(probe.outWidth, probe.outHeight, targetPx);
                }
            }
            try (java.io.InputStream in = cr.openInputStream(artUri)) {
                if (in == null) return null;
                return BitmapFactory.decodeStream(in, null, options(sample));
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ---------------------------------------------------------------------- decoding

    private static BitmapFactory.Options options(int sampleSize) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = Math.max(1, sampleSize);
        // ARGB_8888 by name; on modern Android this is the default, on older
        // ones it is what keeps gradients clean instead of banded 565
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        o.inScaled = false;
        return o;
    }

    private static Bitmap decodeBytes(byte[] data, int sampleSize) {
        if (data == null || data.length == 0) return null;
        try {
            return BitmapFactory.decodeByteArray(data, 0, data.length, options(sampleSize));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap decodeFile(String path, int sampleSize) {
        try {
            return BitmapFactory.decodeFile(path, options(sampleSize));
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ------------------------------------------------------------------- sample math

    /**
     * Bounds-probe a byte array and return the sample size for a square.
     *
     * The array is already in memory — the caller read it once — so this costs
     * a header parse rather than a second MediaMetadataRetriever pass.
     */
    private static int computeSample(byte[] data, int targetPx) {
        if (data == null || data.length == 0 || targetPx <= 0) return 1;
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, probe);
            return computeSample(probe.outWidth, probe.outHeight, targetPx);
        } catch (Throwable ignored) {
            return 1;
        }
    }

    /**
    /**
     * A higher-resolution variant for callers that really do draw large — the
     * notification and lock-screen artwork. Same pipeline, a wider ceiling.
     */
    static Bitmap thumbLarge(Context ctx, Track t, int targetPx) {
        return thumb(ctx, t, Math.min(targetPx, COVER_PX));
    }

    /**
     * Sample size for a sidecar image file.
     *
     * A sidecar is usually a few hundred pixels and needs nothing, but a
     * scan-provided cover.jpg can be 3000px — so this probes the header first
     * rather than assuming.
     */
    private static int sampleForFile(String path, int targetPx) {
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, probe);
            return computeSample(probe.outWidth, probe.outHeight, targetPx);
        } catch (Throwable ignored) {
            return 1;
        }
    }

    private static int computeSample(int w, int h, int targetPx) {
        if (w <= 0 || h <= 0 || targetPx <= 0) return 1;
        int shortSide = Math.min(w, h);
        int sample = 1;
        while (shortSide / (sample * 2) >= targetPx) sample *= 2;
        return sample;
    }

    // ------------------------------------------------------------------ remote artwork

    static int estimateUrlResolution(String url) {
        return OnlineCatalogClient.estimateArtworkResolution(url);
    }

    private static void recordBestArtUrl(String itemId, String url) {
        if (itemId == null || itemId.isEmpty() || url == null || url.isEmpty()) return;
        String upgraded = OnlineCatalogClient.upgradeArtworkUrl(url);
        int res = estimateUrlResolution(upgraded);
        ITEM_BEST_URL.put(itemId, upgraded);
        ITEM_BEST_RES.put(itemId, res);
    }

    static boolean evictIfHigherResolutionAvailable(String itemId, String rawUrl) {
        if (itemId == null || itemId.trim().isEmpty() || rawUrl == null || rawUrl.trim().isEmpty()) {
            return false;
        }
        String upgraded = OnlineCatalogClient.upgradeArtworkUrl(rawUrl);
        int newRes = estimateUrlResolution(upgraded);
        String prevUrl = ITEM_BEST_URL.get(itemId);
        Integer prevResObj = ITEM_BEST_RES.get(itemId);
        int prevRes = prevResObj == null ? 0 : prevResObj;
        if (prevUrl != null && !prevUrl.equals(upgraded) && newRes > prevRes) {
            evictCachesForItem(itemId, prevUrl);
            ITEM_BEST_URL.put(itemId, upgraded);
            ITEM_BEST_RES.put(itemId, newRes);
            return true;
        }
        if (prevUrl == null) {
            ITEM_BEST_URL.put(itemId, upgraded);
            ITEM_BEST_RES.put(itemId, newRes);
        }
        return false;
    }

    private static void evictCachesForItem(String itemId, String oldUrl) {
        String idSuffix = ":" + itemId;
        String urlSuffix = (oldUrl == null || oldUrl.isEmpty()) ? null : ":" + oldUrl;
        for (String k : THUMBS.snapshot().keySet()) {
            if (k.endsWith(idSuffix) || (urlSuffix != null && k.endsWith(urlSuffix))) {
                THUMBS.remove(k);
            }
        }
        for (String k : FULL.snapshot().keySet()) {
            if (k.equals("f:" + itemId) || k.endsWith(idSuffix)
                    || (urlSuffix != null && k.endsWith(urlSuffix))) {
                FULL.remove(k);
            }
        }
    }

    private static boolean isLowResCachedBitmap(Bitmap bmp, String rawUrl, int targetPx) {
        if (bmp == null || bmp.isRecycled()) return true;
        String upgraded = OnlineCatalogClient.upgradeArtworkUrl(rawUrl);
        int urlRes = estimateUrlResolution(upgraded);
        if (urlRes >= 480 * 360 && targetPx >= 256) {
            int maxCachedDim = Math.max(bmp.getWidth(), bmp.getHeight());
            return maxCachedDim > 0 && maxCachedDim < Math.min(240, targetPx);
        }
        return false;
    }

    static Bitmap remoteThumb(String urlStr, int targetPx) {
        return remoteThumb(null, urlStr, targetPx);
    }

    static Bitmap remoteThumb(String itemId, String urlStr, int targetPx) {
        if (urlStr == null || urlStr.trim().isEmpty()) return null;
        String upgraded = OnlineCatalogClient.upgradeArtworkUrl(urlStr);
        if (itemId != null && !itemId.isEmpty()) {
            evictIfHigherResolutionAvailable(itemId, upgraded);
        }
        targetPx = Math.max(1, Math.min(targetPx, ONLINE_THUMB_PX));
        String key = "url:" + targetPx + ":" + upgraded;
        Bitmap hit = THUMBS.get(key);
        if (hit != null && !hit.isRecycled() && !isLowResCachedBitmap(hit, upgraded, targetPx)) {
            return hit;
        }
        Bitmap bmp = downloadBitmap(upgraded, targetPx);
        if (bmp != null) {
            THUMBS.put(key, bmp);
            if (itemId != null && !itemId.isEmpty()) {
                recordBestArtUrl(itemId, upgraded);
            }
        }
        return bmp;
    }

    static Bitmap downloadBitmap(String urlStr, int targetPx) {
        if (urlStr == null || urlStr.trim().isEmpty()) return null;
        String resolvedUrl = OnlineCatalogClient.upgradeArtworkUrl(urlStr);
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(resolvedUrl).openConnection();
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(15_000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                int total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > 8 * 1024 * 1024) return null;
                    out.write(buf, 0, n);
                }
                byte[] data = out.toByteArray();
                if (data.length == 0) return null;
                Bitmap decoded = decodeBytes(data, computeSample(data, targetPx));
                return centerCropSquareIfNeeded(decoded, resolvedUrl);
            }
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static Bitmap centerCropSquareIfNeeded(Bitmap bmp, String url) {
        if (bmp == null || bmp.isRecycled()) return bmp;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w <= 0 || h <= 0) return bmp;
        String lower = url == null ? "" : url.toLowerCase(java.util.Locale.US);
        boolean isLetterboxedVideoThumb = lower.contains("/hqdefault.jpg")
                || lower.contains("/sddefault.jpg");
        if (!isLetterboxedVideoThumb && w == h) return bmp;
        int cropSize;
        if (isLetterboxedVideoThumb && w == 480 && h == 360) {
            // 480x360 hqdefault includes 45px black bars top/bottom (16:9 content is 480x270)
            cropSize = 270;
        } else if (isLetterboxedVideoThumb && w > h) {
            cropSize = Math.min(w, Math.round(h * 0.75f));
        } else {
            cropSize = Math.min(w, h);
        }
        if (cropSize <= 0 || (cropSize == w && cropSize == h)) return bmp;
        int x = Math.max(0, (w - cropSize) / 2);
        int y = Math.max(0, (h - cropSize) / 2);
        try {
            Bitmap cropped = Bitmap.createBitmap(bmp, x, y, cropSize, cropSize);
            if (cropped != bmp) bmp.recycle();
            return cropped;
        } catch (Throwable ignored) {
            return bmp;
        }
    }

    // ----------------------------------------------------------------------- helpers

    /**
     * Real filesystem path for a MediaStore/content URI, or null when the file
     * is only reachable through the content resolver (SAF trees).
     */
    static String filePath(Context ctx, Uri uri) {
        if (uri == null) return null;
        if ("file".equals(uri.getScheme())) return uri.getPath();
        try {
            ContentResolver cr = ctx.getContentResolver();
            android.database.Cursor c = cr.query(uri,
                    new String[]{MediaStore.Audio.Media.DATA}, null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst()) {
                        String p = c.getString(0);
                        if (p != null && !p.isEmpty()) return p;
                    }
                } finally {
                    c.close();
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }
}
