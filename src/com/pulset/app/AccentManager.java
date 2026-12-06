package com.pulset.app;

import android.content.Context;

/**
 * Single source of truth for the accent colour.
 *
 * Before this existed the accent was a name string ("coral") written into
 * SharedPreferences that nothing ever read back, while every view hardcoded
 * 0xFFFF9E9E. Picking Lavender in Settings therefore changed the name and
 * nothing else — the app stayed coral. The colour is now persisted as a real
 * ARGB int alongside its label, and every runtime accent asks this class.
 *
 * Callers should resolve the colour once per render pass and pass it in, rather
 * than reading SharedPreferences inside onDraw.
 */
final class AccentManager {

    /** Preference keys. Values are REAL ARGB ints, not names. */
    private static final String KEY_NAME = "accent_name";
    private static final String KEY_COLOR = "accent_color";
    /** The old name-only key. Read once so existing installs keep their pick. */
    private static final String KEY_LEGACY = "accent";

    /**
     * Fixed palette. Index order is the order Settings and Onboarding show.
     *
     * Amber leads and is the default: the app's warm accent now sits on a
     * near-black OLED canvas, and #F5A623 is the one swatch that reads as a lit
     * filament against #0B0B0E without vibrating. Coral moved to slot two.
     * "Sky" is gone and "Teal" takes its place — on a canvas this dark a pale
     * blue read as grey.
     */
    static final String[] NAMES = {"Amber", "Coral", "Teal", "Lavender", "Mint"};
    static final String[] KEYS = {"amber", "coral", "teal", "lavender", "mint"};

    /**
     * Everything the picker lists: the five swatches, then the one computed
     * mode.
     *
     * "Dynamic (Album Art)" is not a palette entry — there is no fixed colour
     * to store, because the colour depends on the current cover. What is
     * persisted is the MODE, and getAccentColor() resolves it live from
     * whatever CoverColorExtractor last published, falling back to Amber.
     */
    static final String[] ALL_NAMES = {
            "Amber", "Coral", "Teal", "Lavender", "Mint",
            "Dynamic (Album Art)",
    };

    /** Persisted when a computed mode is active, so the mode survives a restart. */
    private static final String KEY_MODE = "accent_mode";
    static final int MODE_FIXED = 0;
    static final int MODE_ALBUM_ART = 1;
    /**
     * Retired. "System (Material You)" was removed from the picker, but a
     * stored mode of 2 can still exist on an upgraded install, so the value
     * survives and resolves to the default rather than to something undefined.
     */
    static final int MODE_SYSTEM = 2;

    static final int[] COLORS = {
            0xFFF5A623, // Amber — the default
            0xFFFF6B57, // Warm Coral
            0xFF2FBFB0, // Teal
            0xFFB4A0F5, // Lavender
            0xFF7ED9A0, // Mint
    };

    /** The fallback accent, used with no cover art and as the first-run pick. */
    static final int DEFAULT = COLORS[0];

    private AccentManager() { }

    /**
     * In-memory copy so onDraw paths never touch SharedPreferences.
     *
     * Process-wide, and written by saveAccent() in the same process, so a pick
     * made in Settings is visible to every screen immediately. Guarded only
     * because a stale read here would be cosmetic, not a leak.
     */
    private static volatile int cached = 0;
    private static volatile boolean cacheValid = false;

    /**
     * The accent to paint with, always opaque.
     *
     * Fixed modes return the stored ARGB. ALBUM_ART resolves live to whatever
     * the cover extractor last published, falling back to Amber. The retired
     * SYSTEM mode also resolves to Amber.
     */
    static int getAccentColor(Context ctx) {
        if (mode(ctx) == MODE_FIXED && cacheValid) return cached;

        if (mode(ctx) == MODE_ALBUM_ART) {
            // never falls back to grey: the last published colour, or Amber
            return albumArtAccent == 0 ? DEFAULT : albumArtAccent;
        }
        if (mode(ctx) == MODE_SYSTEM) {
            // retired mode: an install that last selected Material You lands on
            // the default accent instead of a colour the app no longer shows
            return DEFAULT;
        }

        android.content.SharedPreferences sp = prefs(ctx);
        int stored = sp.getInt(KEY_COLOR, 0);
        if (stored == 0) {
            // first run after the upgrade: migrate the old name-based value
            stored = colorFor(sp.getString(KEY_LEGACY, KEYS[0]));
        }
        cached = stored;
        cacheValid = true;
        return stored;
    }

    /**
     * The last colour extracted from artwork, or 0 before anything has played.
     *
     * Process-wide and volatile: the extractor runs on a worker thread and the
     * result is read from onDraw paths, so the write has to be visible without
     * a lock.
     */
    private static volatile int albumArtAccent = 0;

    interface AccentListener { void onAccentChanged(int color); }

    private static final java.util.concurrent.CopyOnWriteArrayList<AccentListener> LISTENERS =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    static void addListener(AccentListener l) {
        if (l != null && !LISTENERS.contains(l)) LISTENERS.add(l);
    }

    static void removeListener(AccentListener l) {
        LISTENERS.remove(l);
    }

    static void notifyAccentChanged(int color) {
        for (AccentListener l : LISTENERS) {
            try { l.onAccentChanged(color); } catch (Throwable ignored) { }
        }
    }

    /** Called by MainActivity whenever the playing track's cover changes. */
    static void publishAlbumArtAccent(int color) {
        // normalize here as well as in the extractor: this is the only entry
        // point, so a bad value cannot reach the UI through a second path
        albumArtAccent = CoverColorExtractor.normalize(color);
    }

    /** Publishes the cover accent and notifies registered pages when Dynamic mode is active. */
    static void publishAlbumArtAccent(Context ctx, int color) {
        publishAlbumArtAccent(color);
        if (ctx != null && isAlbumArtMode(ctx)) {
            notifyAccentChanged(getAccentColor(ctx));
        }
    }

    /** False on devices where system_accent1_200 does not exist (pre-API-31). */
    static boolean isSystemAvailable(Context ctx) {
        try {
            return android.os.Build.VERSION.SDK_INT >= 31
                    && ctx.getResources().getIdentifier(
                            "system_accent1_200", "color", "android") != 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** True when the accent is supposed to follow the artwork. */
    static boolean isAlbumArtMode(Context ctx) {
        return mode(ctx) == MODE_ALBUM_ART;
    }

    /** The active computed mode, defaulting to {@link #MODE_ALBUM_ART} ("Dynamic (Album Art)"). */
    static int mode(Context ctx) {
        return prefs(ctx).getInt(KEY_MODE, MODE_ALBUM_ART);
    }

    /**
     * Material You's tertiary-ish accent.
     *
     * system_accent1_200 is the light, saturated member of the platform's
     * accent pair, which is the one that survives being drawn as a 2dp line on
     * black. Looked up by name rather than by R reference so this compiles
     * against a minSdk of 23; the lookup simply fails on pre-API-31 devices and
     * the fixed colour is used instead.
     */
    private static int systemAccent(Context ctx) {
        try {
            int id = ctx.getResources().getIdentifier(
                    "system_accent1_200", "color", "android");
            if (id != 0) {
                int c = ctx.getResources().getColor(id, null);
                return CoverColorExtractor.normalize(c);
            }
        } catch (Exception ignored) { }
        return DEFAULT;
    }

    /** Stores a computed mode. Clears the fixed cache so the switch is immediate. */
    static void saveMode(Context ctx, int newMode) {
        prefs(ctx).edit().putInt(KEY_MODE, newMode).apply();
        cacheValid = false;
        notifyAccentChanged(getAccentColor(ctx));
    }

    /** The chosen accent's display name, for the Settings row subtitle. */
    static String getAccentName(Context ctx) {
        int m = mode(ctx);
        if (m == MODE_ALBUM_ART) return "Dynamic (Album Art)";
        if (m == MODE_SYSTEM) return NAMES[0];
        android.content.SharedPreferences sp = prefs(ctx);
        String n = sp.getString(KEY_NAME, null);
        if (n != null && !n.isEmpty()) return n;
        // derive it from the colour so the two can never disagree
        int c = getAccentColor(ctx);
        for (int i = 0; i < COLORS.length; i++) {
            if (COLORS[i] == c) return NAMES[i];
        }
        return NAMES[0];
    }

    /** Persists the pick under both its label and its colour. */
    static void saveAccent(Context ctx, String name, int color) {
        prefs(ctx).edit()
                .putString(KEY_NAME, name)
                .putInt(KEY_COLOR, color)
                // choosing a fixed swatch must leave a computed mode, or the
                // pick would appear to do nothing while album-art mode is on
                .putInt(KEY_MODE, MODE_FIXED)
                .apply();
        cached = color;
        cacheValid = true;
        notifyAccentChanged(color);
    }

    /** Convenience for the Settings list, which picks by index. */
    static void saveAccent(Context ctx, int index) {
        int i = Math.max(0, Math.min(COLORS.length - 1, index));
        saveAccent(ctx, NAMES[i], COLORS[i]);
    }

    /** Index of the current accent in the palette, for single-choice dialogs. */
    static int currentIndex(Context ctx) {
        // the computed mode sits directly after the fixed palette in ALL_NAMES
        int m = mode(ctx);
        if (m == MODE_ALBUM_ART) return COLORS.length;
        if (m == MODE_SYSTEM) return 0;
        int c = getAccentColor(ctx);
        for (int i = 0; i < COLORS.length; i++) {
            if (COLORS[i] == c) return i;
        }
        return 0;
    }

    /** Maps one of the legacy name strings to its colour. */
    static int colorFor(String key) {
        if (key == null) return DEFAULT;
        for (int i = 0; i < KEYS.length; i++) {
            if (KEYS[i].equalsIgnoreCase(key.trim())) return COLORS[i];
        }
        return DEFAULT;
    }

    /**
     * A dimmed version of the accent, for fills that sit under white text or
     * behind a translucent scrim. 0x14 is ~8% opacity.
     */
    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    /**
     * Darkens the accent for the "on accent" colour used for glyphs drawn on
     * top of an accent fill. Coral's text has always been near-black.
     */
    static int onAccent() {
        return 0xFF0E0B0C;
    }

    private static android.content.SharedPreferences prefs(Context ctx) {
        // the same store Prefs uses, so there is only ever one
        return ctx.getApplicationContext()
                .getSharedPreferences("pulset", Context.MODE_PRIVATE);
    }

    /** Test seam: forget the memoised colour. */
    static void resetCache() {
        cacheValid = false;
    }
}
