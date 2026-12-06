package com.pulset.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.LightingColorFilter;
import android.graphics.Paint;
import android.util.LruCache;

/**
 * Renders a vector glyph at a given brightness with a soft luminous halo behind
 * it, sized to the view's volume.
 *
 * <h3>Why this is a bitmap and not a shadow layer</h3>
 * The obvious way to glow an icon is {@code Paint.setShadowLayer} on the view's
 * paint. That does not work here, for two independent reasons:
 *
 *  1. {@code setShadowLayer} is a {@code TextView} method. An {@code ImageView}
 *     has no paint to put a shadow on.
 *  2. Even reaching the drawable's own paint would not help: a
 *     {@code VectorDrawable} rasterises through a paint it owns privately, so
 *     there is no supported way to inject a shadow layer into it.
 *
 * So the halo is produced the honest way: rasterise the vector once into a small
 * bitmap, blur a masked copy of it, and composite the blurred copy under the
 * crisp copy on one canvas. The result is a real glow — the halo follows the
 * glyph's silhouette, because it is the glyph's own alpha — and it costs nothing
 * at draw time.
 *
 * <h3>Why it is cached</h3>
 * Volume changes come from the rocker, so they arrive at human rates, but they
 * can arrive in a burst (hold the rocker down). Blurring a 48px bitmap 20 times
 * a second is still wasteful for an identical result, so the output is memoised
 * on (resource, alpha step). The alpha is quantised to {@link #STEPS} buckets —
 * finer than the eye can resolve in a halo, coarse enough that a full 0–100%
 * sweep hits 8 cache entries instead of 101.
 */
final class GlowIcon {

    /** Alpha buckets for the halo. 8 is finer than the halo can show. */
    private static final int STEPS = 8;

    /** 256 entries is ~1.2 MB at 16dp; the icon never needs more than a handful. */
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(256) {
        @Override protected int sizeOf(String k, Bitmap v) {
            return v.getByteCount() / 1024;
        }
    };

    private GlowIcon() { }

    /**
     * The composite for one icon at one brightness.
     *
     * @param ctx      for density and the resource table
     * @param resId    the vector to draw
     * @param sizePx   the view's size in px (the glyph fills it)
     * @param rgb      the glyph colour at this volume
     * @param glow     ￼0..1 halo intensity; 0 draws the crisp glyph only
     * @return a bitmap the caller can hand straight to setImageBitmap()
     */
    static Bitmap build(Context ctx, int resId, int sizePx, int rgb, float glow) {
        int step = glow <= 0.02f ? 0 : Math.max(1, Math.min(STEPS, Math.round(glow * STEPS)));
        String key = resId + ":" + sizePx + ":" + Integer.toHexString(rgb) + ":" + step;
        Bitmap cached = CACHE.get(key);
        if (cached != null && !cached.isRecycled()) return cached;

        // The halo needs room OUTSIDE the glyph, and it has to be room in the
        // BITMAP the blur runs over — not just in the destination canvas.
        // Blurring a size x size bitmap and then pasting it into a padded canvas
        // clips the glow exactly at the icon's own bounds, which is the one thing
        // padding was supposed to prevent. So the halo is a full x full bitmap
        // with the glyph inset into it, and the blur runs across all of it.
        int pad = step == 0 ? 0 : Math.max(2, Math.round(sizePx * 0.42f * step / STEPS));
        int full = sizePx + pad * 2;

        Bitmap out = Bitmap.createBitmap(full, full, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);

        Bitmap glyph = rasterise(ctx, resId, sizePx, rgb);

        if (step > 0) {
            // 1. the halo: the glyph's alpha, at full canvas size, blurred and
            //    tinted white. Drawn first, so the crisp copy lands on top.
            Bitmap halo = Bitmap.createBitmap(full, full, Bitmap.Config.ARGB_8888);
            Canvas hc = new Canvas(halo);
            hc.drawBitmap(glyph, pad, pad, null);
            tintWhite(halo);
            boxBlur(halo, Math.max(1, Math.round(pad * 0.62f)));

            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            // the halo is the glyph at full canvas size, so it lines up with the
            // crisp copy with no offset
            p.setAlpha(Math.round(255 * (0.28f + 0.72f * step / STEPS)));
            c.drawBitmap(halo, 0f, 0f, p);
            halo.recycle();
        }

        c.drawBitmap(glyph, pad, pad, null);
        glyph.recycle();

        CACHE.put(key, out);
        return out;
    }

    /** The crisp glyph at exactly sizePx, tinted to rgb. */
    private static Bitmap rasterise(Context ctx, int resId, int sizePx, int rgb) {
        Bitmap b = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Drawable d = ctx.getDrawable(resId);
        if (d == null) return b;
        d.setBounds(0, 0, sizePx, sizePx);
        // the vector's own fill is white; a LightingColorFilter maps white to rgb
        // and leaves everything else alone, which is cheaper than a full tint
        d.setColorFilter(new LightingColorFilter(rgb, 0));
        d.draw(c);
        return b;
    }

    /** Keeps the alpha, forces the colour to white, so the halo reads as light. */
    private static void tintWhite(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        for (int i = 0; i < px.length; i++) {
            int a = px[i] >>> 24;
            px[i] = (a << 24) | 0x00FFFFFF;
        }
        b.setPixels(px, 0, w, 0, 0, w, h);
    }

    /**
     * A separable box blur, three passes.
     *
     * Three box passes converge on a Gaussian closely enough that the difference
     * is invisible, and each pass is O(n) per axis regardless of radius, which
     * is what makes a per-volume-change blur affordable at all.
     */
    private static void boxBlur(Bitmap b, int radius) {
        int w = b.getWidth(), h = b.getHeight();
        if (w < 2 || h < 2 || radius < 1) return;
        int[] src = new int[w * h];
        int[] dst = new int[w * h];
        b.getPixels(src, 0, w, 0, 0, w, h);

        for (int pass = 0; pass < 3; pass++) {
            blurAxis(src, dst, w, h, radius, true);
            blurAxis(dst, src, w, h, radius, false);
        }
        b.setPixels(src, 0, w, 0, 0, w, h);
    }

    private static void blurAxis(int[] in, int[] out, int w, int h, int r, boolean horiz) {
        int len = horiz ? w : h;
        int other = horiz ? h : w;
        int[] line = new int[len];
        for (int o = 0; o < other; o++) {
            for (int i = 0; i < len; i++) {
                line[i] = horiz ? in[o * w + i] : in[i * w + o];
            }
            int aSum = 0, rSum = 0, gSum = 0, bSum = 0, n = 0;
            // prime the window
            for (int i = -r; i <= r; i++) {
                if (i < 0 || i >= len) continue;
                int p = line[i];
                aSum += p >>> 24; rSum += (p >> 16) & 0xFF;
                gSum += (p >> 8) & 0xFF; bSum += p & 0xFF; n++;
            }
            for (int i = 0; i < len; i++) {
                int p = ((aSum / Math.max(1, n)) << 24)
                        | ((rSum / Math.max(1, n)) << 16)
                        | ((gSum / Math.max(1, n)) << 8)
                        | (bSum / Math.max(1, n));
                if (horiz) out[o * w + i] = p; else out[i * w + o] = p;

                int add = i + r + 1, rem = i - r;
                if (add < len) {
                    int q = line[add];
                    aSum += q >>> 24; rSum += (q >> 16) & 0xFF;
                    gSum += (q >> 8) & 0xFF; bSum += q & 0xFF; n++;
                }
                if (rem >= 0) {
                    int q = line[rem];
                    aSum -= q >>> 24; rSum -= (q >> 16) & 0xFF;
                    gSum -= (q >> 8) & 0xFF; bSum -= q & 0xFF; n--;
                }
            }
        }
    }
}
