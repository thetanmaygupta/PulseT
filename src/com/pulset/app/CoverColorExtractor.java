package com.pulset.app;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.util.LruCache;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pulls one vibrant, readable accent colour out of album artwork.
 *
 * <h3>Why it is written by hand</h3>
 * This project links no third-party code, so there is no off-the-shelf
 * extractor to call. The direct approach is small enough to own outright:
 * sample, reject the pixels that cannot give a good accent, average the rest,
 * then force the result into a range that works on a black OLED background.
 *
 * <h3>The two rejections that matter</h3>
 * <ul>
 *   <li><b>Near-black and near-white are discarded.</b> A typical cover is
 *       mostly one or the other — a dark film poster is 80% shadow, a bright one
 *       is 80% sky. Averaging those in gives grey, and a grey accent on a black
 *       UI is invisible.</li>
 *   <li><b>Near-grey is discarded.</b> A pixel with saturation below 0.18 has no
 *       hue worth keeping; including it only dilutes the colour that does.</li>
 * </ul>
 *
 * <h3>The HSV clamp</h3>
 * Whatever survives is forced into saturation 0.50–0.78 and value 0.82–0.94.
 * That is the band where a colour stays legible as text and as a 2dp line on
 * #0B0B0E: below 0.50 saturation it reads as washed out, above 0.78 it vibrates
 * against the OLED black, and below 0.82 value it disappears into the
 * background. The band is deliberately narrow — a cover accent is a highlight,
 * not a surface, and the one thing it must never do is compete with the
 * artwork it was sampled from.
 */
final class CoverColorExtractor {

    /** Fallback when the art is missing, unreadable or monochrome. */
    static final int FALLBACK = AccentManager.DEFAULT;

    /** Temporary scaled dimension strictly for dominant accent-color extraction. */
    static final int PALETTE_SIZE = 128;

    private static final float SAT_MIN = 0.50f;
    private static final float SAT_MAX = 0.78f;
    private static final float VAL_MIN = 0.82f;
    private static final float VAL_MAX = 0.94f;

    /** Pixels at or beyond these are treated as background, not colour. */
    private static final float LUMA_BLACK = 0.12f;
    private static final float LUMA_WHITE = 0.92f;
    /** Below this a pixel carries no usable hue. */
    private static final float SAT_FLOOR = 0.18f;

    private static final class AsyncHolder {
        static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "pulset-palette");
            t.setPriority(Thread.MIN_PRIORITY);
            t.setDaemon(true);
            return t;
        });
        static final LruCache<String, Integer> CACHE = new LruCache<String, Integer>(160) {
            @Override protected int sizeOf(String key, Integer value) { return 1; }
        };
    }

    private CoverColorExtractor() { }

    static String cacheKey(Track t) {
        if (t == null) return "";
        if (t.isOnline) {
            if (t.artworkUrl != null && !t.artworkUrl.isEmpty()) return t.artworkUrl;
            if (t.videoId != null && !t.videoId.isEmpty()) return "yt:" + t.videoId;
        }
        return t.key();
    }

    static Integer cachedAccent(Track t) {
        String k = cacheKey(t);
        if (k.isEmpty()) return null;
        return AsyncHolder.CACHE.get(k);
    }

    static int cachedOrExtract(Track t, Bitmap art) {
        String k = cacheKey(t);
        if (!k.isEmpty()) {
            Integer hit = AsyncHolder.CACHE.get(k);
            if (hit != null) return hit;
        }
        int c = from(art);
        if (!k.isEmpty() && art != null && !art.isRecycled()) {
            AsyncHolder.CACHE.put(k, c);
        }
        return c;
    }

    static void submit(Runnable r) {
        if (r == null) return;
        try {
            AsyncHolder.POOL.execute(r);
        } catch (Throwable ignored) { }
    }

    /**
     * The accent for this artwork, or {@link #FALLBACK}.
     *
     * Creates a temporary 128x128 scaled copy strictly for dominant-color
     * extraction so full-resolution display bitmaps stay untouched in memory.
     */
    static int from(Bitmap art) {
        if (art == null || art.isRecycled() || art.getWidth() <= 0 || art.getHeight() <= 0) {
            return FALLBACK;
        }

        Bitmap sampleBmp = art;
        boolean createdScaled = false;
        if (art.getWidth() > PALETTE_SIZE || art.getHeight() > PALETTE_SIZE) {
            try {
                sampleBmp = Bitmap.createScaledBitmap(art, PALETTE_SIZE, PALETTE_SIZE, true);
                createdScaled = (sampleBmp != art);
            } catch (Throwable ignored) {
                sampleBmp = art;
            }
        }

        try {
            int stepX = Math.max(1, sampleBmp.getWidth() / 64);
            int stepY = Math.max(1, sampleBmp.getHeight() / 64);

            double r = 0, g = 0, b = 0;
            double weight = 0;
            float[] hsv = new float[3];

            for (int y = 0; y < sampleBmp.getHeight(); y += stepY) {
                for (int x = 0; x < sampleBmp.getWidth(); x += stepX) {
                    int px;
                    try {
                        px = sampleBmp.getPixel(x, y);
                    } catch (Exception e) {
                        continue;
                    }
                    int a = Color.alpha(px);
                    if (a < 128) continue;                 // transparent padding

                    Color.colorToHSV(px, hsv);
                    float s = hsv[1];
                    float v = hsv[2];

                    if (v <= LUMA_BLACK || v >= LUMA_WHITE) continue;
                    if (s < SAT_FLOOR) continue;

                    // weight by saturation and by how far from the extremes the
                    // pixel sits: a vivid mid-tone counts for far more than a
                    // barely-tinted shadow
                    double w = s * (1.0 - Math.abs(v - 0.55) * 1.4);
                    if (w <= 0) continue;

                    r += Color.red(px) * w;
                    g += Color.green(px) * w;
                    b += Color.blue(px) * w;
                    weight += w;
                }
            }

            if (weight <= 0) return FALLBACK;

            int avg = Color.rgb(
                    clamp255((int) Math.round(r / weight)),
                    clamp255((int) Math.round(g / weight)),
                    clamp255((int) Math.round(b / weight)));

            return normalize(avg);
        } finally {
            if (createdScaled && sampleBmp != null && sampleBmp != art) {
                try { sampleBmp.recycle(); } catch (Throwable ignored) { }
            }
        }
    }

    /**
     * Forces a colour into the saturated-but-not-neon band.
     *
     * Hue is preserved exactly; only saturation and value are adjusted. That is
     * what keeps a blue cover blue and a warm cover warm while making both
     * legible against black.
     */
    static int normalize(int color) {
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        int b = color & 0xFF;

        // Plain arithmetic instead of Color.colorToHSV / Color.HSVToColor.
        // Two reasons: the conversion is the only part of this class with real
        // branching, so it is worth being able to test it off-device; and not
        // depending on the framework's float packing keeps the arithmetic
        // explicit. Hue is carried through untouched either way.
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        float v = max / 255f;
        float d = max - min;
        float sat = max == 0 ? 0f : d / (float) max;

        // A true grey carries no hue. Clamping its saturation up would invent
        // one — a black-and-white sleeve would come out salmon — so it keeps
        // the brand colour instead of a fabricated tint.
        if (d == 0f) return FALLBACK;

        sat = Math.max(SAT_MIN, Math.min(SAT_MAX, sat));
        v = Math.max(VAL_MIN, Math.min(VAL_MAX, v));

        float hue;                                    // degrees, 0..360
        if (d == 0f) {
            hue = 0f;
        } else if (max == r) {
            hue = 60f * (((g - b) / d) % 6f);
        } else if (max == g) {
            hue = 60f * (((b - r) / d) + 2f);
        } else {
            hue = 60f * (((r - g) / d) + 4f);
        }
        if (hue < 0f) hue += 360f;

        int out = hsvToRgb(hue, sat, v);
        return 0xFF000000 | (out & 0x00FFFFFF);
    }

    /** Standard HSV to RGB, hue in degrees, sat and value in 0..1. */
    private static int hsvToRgb(float h, float s, float v) {
        float c = v * s;
        float hp = h / 60f;
        float x = c * (1f - Math.abs((hp % 2f) - 1f));
        float r, g, b;
        if (hp < 1f)      { r = c; g = x; b = 0; }
        else if (hp < 2f) { r = x; g = c; b = 0; }
        else if (hp < 3f) { r = 0; g = c; b = x; }
        else if (hp < 4f) { r = 0; g = x; b = c; }
        else if (hp < 5f) { r = x; g = 0; b = c; }
        else              { r = c; g = 0; b = x; }
        float m = v - c;
        return (Math.round((r + m) * 255f) << 16)
                | (Math.round((g + m) * 255f) << 8)
                | Math.round((b + m) * 255f);
    }

    private static int clamp255(int v) {
        return Math.max(0, Math.min(255, v));
    }
}
