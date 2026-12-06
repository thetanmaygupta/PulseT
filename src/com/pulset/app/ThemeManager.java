package com.pulset.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

/**
 * The four PulseT themes: Dark, Light, Glass and System.
 *
 * <h3>How a theme is switched</h3>
 * Every surface colour resolves from a theme attribute (see {@code attrs.xml}),
 * and a theme is just a {@code <style>} that fills those attributes in. So
 * switching theme is switching <em>style</em>, which is exactly what the
 * platform's own day/night support does:
 *
 * <ol>
 *   <li>{@link #apply(Activity)} runs first thing in {@code onCreate}, before
 *       {@code setContentView}, and calls {@code setTheme()} with the style the
 *       stored mode maps to.</li>
 *   <li>Layouts and drawables then inflate against those attributes, so
 *       {@code @color/text} and friends are already the right colour.</li>
 *   <li>When the user picks a different theme, the screen calls
 *       {@code recreate()} — no manual repainting of a tree whose child count
 *       nobody counted, and no view left behind holding a stale colour.</li>
 * </ol>
 *
 * A hand-rolled "walk the tree and recolour" pass was the obvious alternative
 * and is the wrong one here: PulseT builds most screens in code, so there is no
 * reliable way to know which of a few hundred views is a surface, which is a
 * label, and which is deliberately a fixed colour.
 *
 * <h3>Glass</h3>
 * Glass is not "dark with transparency". The page shows the playing cover,
 * blurred and washed dark, and the cards float on it as frosted panes. On API
 * 31+ the window also asks the compositor for a real backdrop blur; below that
 * the alpha alone carries it.
 *
 * <h3>Rules this class obeys</h3>
 * No static initialiser reads a colour, and nothing takes a Context in a field
 * initializer. {@link #mode} is the only entry point that needs one and it is
 * always called after {@code super.onCreate()}.
 */
final class ThemeManager {

    private ThemeManager() { }

    // ---------------------------------------------------------------- modes

    /**
     * There is one theme.
     *
     * PulseT shipped four (Dark, Light, Glass, System) and the picker that
     * switched between them was removed in Round V item 3: the app now has a
     * single locked dark OLED palette, and the only thing the user chooses is
     * the accent. These constants survive as named values — code that asks
     * "is it light?" or "is it glass?" still compiles and now answers false —
     * rather than being deleted, because the stored preference {@code
     * theme_mode} may still hold any of the old ints on an upgraded install.
     */
    static final int MODE_DARK = 0;
    static final int MODE_LIGHT = 1;
    static final int MODE_GLASS = 2;
    static final int MODE_SYSTEM = 3;

    /** Kept for the version-1 preference reader; there is no picker any more. */
    static final String[] ALL_NAMES = { "Dark", "Light", "Glass (Transparent)", "System" };

    private static final String KEY = "theme_mode";
    private static final String PREFS = "pulset";

    /**
     * Always MODE_DARK.
     *
     * The stored value is deliberately ignored rather than migrated: an install
     * that last ran with "Glass" selected must land on the locked palette, not
     * on Glass, and there is no path by which a user can select another mode
     * now that the picker is gone.
     */
    static int mode(Context ctx) { return MODE_DARK; }

    static void saveMode(Context ctx, int mode) {
        if (ctx == null) return;
        if (mode < 0 || mode >= ALL_NAMES.length) mode = MODE_DARK;
        ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY, mode).apply();
    }

    static String name(Context ctx) { return ALL_NAMES[mode(ctx)]; }

    /**
     * Resolves System into the concrete Dark or Light it currently means.
     * Nothing below this line has to ask the platform what time of day it is.
     */
    static int resolved(Context ctx) { return MODE_DARK; }

    static boolean isNight(Context ctx) {
        if (ctx == null) return true;
        int flags = ctx.getApplicationContext().getResources()
                .getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return flags == Configuration.UI_MODE_NIGHT_YES;
    }

    static boolean isGlass(Context ctx) { return false; }
    static boolean isLight(Context ctx) { return false; }
    static boolean isDark(Context ctx) { return resolved(ctx) == MODE_DARK; }

    /** The one style. Kept as a method so call sites do not change shape. */
    static int styleRes(Context ctx) { return R.style.Theme_PulseT; }

    // ---------------------------------------------------------------- colours

    /**
     * Resolves one of the theme attributes. The single place a colour is read.
     *
     * {@code fallback} is used when an Activity was created before this class
     * existed in its current form, or when a view is being coloured against a
     * Context whose theme has no such attribute — which should not happen, but
     * a missing colour is not worth a crash.
     */
    static int resolve(Context ctx, int attr, int fallback) {
        if (ctx == null) return fallback;
        TypedValue tv = new TypedValue();
        if (ctx.getTheme().resolveAttribute(attr, tv, true)) {
            if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT
                    && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                return tv.data;
            }
            if (tv.resourceId != 0) {
                try {
                    return ctx.getResources().getColor(tv.resourceId);
                } catch (Exception ignored) { }
            }
        }
        return fallback;
    }

    static int bg(Context ctx)      { return resolve(ctx, R.attr.colorBg, 0xFF0B0B0E); }
    static int card(Context ctx)    { return resolve(ctx, R.attr.colorCard, 0xFF16161B); }
    static int card2(Context ctx)   { return resolve(ctx, R.attr.colorCard2, 0xFF1C1C22); }
    static int text(Context ctx)    { return resolve(ctx, R.attr.colorText, 0xFFF5F5F7); }
    static int text2(Context ctx)   { return resolve(ctx, R.attr.colorText2, 0xFF8E8E9A); }
    static int text3(Context ctx)   { return resolve(ctx, R.attr.colorText3, 0xFF6E6E7A); }
    static int onAccent(Context ctx){ return resolve(ctx, R.attr.colorOnAccent, 0xFF0E0B0C); }
    static int stroke(Context ctx)  { return resolve(ctx, R.attr.colorStroke, 0x22FFFFFF); }
    static int dock(Context ctx)    { return resolve(ctx, R.attr.colorDock, 0xFF1C1C22); }

    /**
     * The tab/page canvas: #0E0E13.
     *
     * Deliberately one step off the Now Playing background rather than equal to
     * it. Now Playing is the OLED black; the three content screens sit a shade
     * above it so a card at #16161B has somewhere to lift from. Both are fully
     * opaque, which is the point of this round — the previous build let the
     * dock's fill and the page underneath blend into a single grey.
     */
    static int surface(Context ctx) { return 0xFF0E0E13; }

    /** 80% graphite — the dock and mini player only. */
    static int dockFrost(Context ctx) { return (dock(ctx) & 0x00FFFFFF) | (0xCC << 24); }

    /** The 1dp specular rim on those two bars. */
    static int dockFrostRim(Context ctx) { return 0x26FFFFFF; }
    static int sheet(Context ctx)   { return resolve(ctx, R.attr.colorSheet, 0xFF16161B); }

    /**
     * The accent for TEXT and glyphs on this theme.
     *
     * The five fixed accents were chosen against black. Coral on #FFFFFF is
     * only about 2.1:1, so Light walks the colour toward black just enough to
     * pass as small text while keeping its hue — the same coral, read as a
     * deeper one, rather than a different colour.
     *
     * Do NOT use this for a filled button or a wash. Coral darkened 42% is a
     * muddy maroon, and a 48dp play circle in it reads as a mistake rather than
     * as the accent. Fills use {@link #accentFill}, which stays at full
     * strength on every theme.
     */
    static int accent(Context ctx, int raw) {
        if (isLight(ctx)) return darkenForLight(raw);
        return raw;
    }

    /**
     * The accent for solid fills and translucent washes: the true colour, on
     * every theme. Text drawn on top of it goes through {@link #onAccentFor},
     * which already picks black or white by luminance.
     */
    static int accentFill(Context ctx, int raw) {
        return raw;
    }

    /**
     * Mixes {@code argb} 42% toward black. Enough to clear 4.5:1 on #FFFFFF
     * for every accent in the palette without the hue shifting perceptibly.
     */
    static int darkenForLight(int argb) {
        int a = (argb >>> 24) & 0xFF;
        float f = 0.58f;
        int r = Math.round(((argb >> 16) & 0xFF) * f);
        int g = Math.round(((argb >> 8) & 0xFF) * f);
        int b = Math.round((argb & 0xFF) * f);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** Black glyphs on an accent fill, except where the fill is too light. */
    static int onAccentFor(Context ctx, int accent) {
        return luminance(accent) > 0.45 ? 0xFF0E0B0C : 0xFFFFFFFF;
    }

    static int alpha(int colour, int a) { return (colour & 0x00FFFFFF) | (a << 24); }

    private static double luminance(int argb) {
        double r = linear((argb >> 16) & 0xFF);
        double g = linear((argb >> 8) & 0xFF);
        double b = linear(argb & 0xFF);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double linear(int c) {
        double s = c / 255.0;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    // ---------------------------------------------------------------- window

    /**
     * Installs the theme on an Activity. Call first in {@code onCreate}, before
     * {@code setContentView}, so every view inflates against the right style.
     */
    /** The style resource for the saved mode, resolved through System if needed. */
    static int styleFor(Activity a) {
        return styleRes(a);
    }

    static void apply(Activity a) {
        if (a == null) return;
        int style = styleRes(a);
        try {
            a.setTheme(style);
        } catch (Exception ignored) { }
        APPLIED.put(a, style);
        applyToWindow(a);
    }

    /**
     * Window-level chrome: transparency, system-bar icon polarity, and the
     * native backdrop blur in Glass on API 31+.
     */
    static void applyToWindow(Activity a) {
        if (a == null) return;
        Window w = a.getWindow();
        if (w == null) return;
        try {
            // ------------------------------------------------------------------
            // Window chrome: everything is transparent, nothing has elevation.
            //
            // A null window background is NOT sufficient on its own. The decor
            // window is a real window with its own surface, and on several OEM
            // builds the framework still paints a 1dp strip of colorPrimaryDark
            // along the top of it whenever FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS is
            // set and the status bar colour is transparent — step 0 of one pixel
            // at y = 0, above the clock. values/themes.xml already removes the
            // SOURCE colour (colorPrimary/colorPrimaryDark are both @color/bg)
            // and the content-overlay slot, but the strip survived on devices
            // whose status bar used the platform default before the theme
            // resolved. Clearing the decor's own background and setting an
            // explicit transparent status bar on the window handles the rest.
            // ------------------------------------------------------------------
            w.setBackgroundDrawable(null);
            View decor = w.getDecorView();
            if (decor != null && decor.getBackground() != null) {
                decor.setBackground(null);
            }
            // The content host the framework inserts between the decor and our
            // layout. It is a FrameLayout with no background by default, but a
            // previous build left one behind on some ROMs after a theme change,
            // and its default fill is the window background colour.
            View content = w.findViewById(android.R.id.content);
            if (content != null && content.getBackground() != null) {
                content.setBackground(null);
            }
            // No elevation anywhere on the decor path: elevation is rendered by
            // the platform as a shadow, and a shadow on a full-bleed view shows
            // up as a soft band along whichever edge it is nearest — the top one
            // here. The only elevated views in this app are the album card and
            // the dock, both of which sit well inside the window.
            if (decor != null && decor.getElevation() != 0f) {
                decor.setElevation(0f);
            }
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(0x00000000);
            w.setNavigationBarColor(0x00000000);
            if (Build.VERSION.SDK_INT >= 29) {
                w.setStatusBarContrastEnforced(false);
                w.setNavigationBarContrastEnforced(false);
            }
            if (Build.VERSION.SDK_INT >= 31) applyBlur(w, isGlass(a));
            systemBarIcons(w, isLight(a));
        } catch (Exception ignored) { }
    }

    /**
     * Called from onResume. If the stored theme no longer matches the one this
     * Activity was created with, it recreates — that is what makes a theme
     * changed in Settings reach the screen it was changed from, and every screen
     * sitting behind it in the back stack.
     *
     * The comparison is on the resolved style, not the raw mode, so System
     * flipping from night to day recreates exactly once too.
     */
    static void syncIfChanged(Activity a) {
        if (a == null || a.isFinishing()) return;
        int want = styleRes(a);
        // Theme.getThemeResId() is API 30. A WeakHashMap keyed by the Activity
        // does the same job on every level we ship to, and lets go of a
        // finished Activity without a leak.
        Integer had = APPLIED.get(a);
        if (had != null && had.intValue() != want) {
            try {
                a.recreate();
            } catch (Exception ignored) { }
        }
    }

    /** Activity -> the style it was last created with. */
    private static final java.util.WeakHashMap<Activity, Integer> APPLIED =
            new java.util.WeakHashMap<>();

    /** Re-applied from onResume: another screen may have changed the mode. */
    static void refreshWindow(Activity a) {
        if (a == null) return;
        Window w = a.getWindow();
        if (w == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 31) applyBlur(w, isGlass(a));
            systemBarIcons(w, isLight(a));
        } catch (Exception ignored) { }
    }

    private static void systemBarIcons(Window w, boolean lightGlyphsOnLightBg) {
        View decor = w.getDecorView();
        int flags = decor.getSystemUiVisibility();
        if (lightGlyphsOnLightBg) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        } else {
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        decor.setSystemUiVisibility(flags);
    }

    /**
     * Real backdrop blur, API 31+.
     *
     * The blur radius lives on the window's LayoutParams and is only honoured
     * when the cross-window blur feature is enabled — a radius on its own is
     * silently a no-op. Both steps are wrapped because the radius is capped by
     * the device and dropped entirely under a low-power policy, and a theme is
     * not a reason to take the process down.
     */
    static void applyBlur(Window w, boolean on) {
        if (on) return;   // nothing in this app requests a blur any more
        try {
            WindowManager.LayoutParams lp = w.getAttributes();
            // Clears a radius left on the window by a previous build, which
            // would otherwise survive this install and blur every screen.
            if (lp.getBlurBehindRadius() != 0) {
                lp.setBlurBehindRadius(0);
                w.setAttributes(lp);
            }
        } catch (Throwable ignored) { }
    }

    /**
     * Rounded rectangle in the current palette.
     *
     * Restored after a slice removed it along with the retired backdrop code.
     * strokeDp of 0 or a fully transparent strokeColour means "no border".
     */
    static GradientDrawable rounded(Context ctx, float radiusDp, int fill,
                                    int strokeColour, float strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(radiusDp * ctx.getResources().getDisplayMetrics().density);
        g.setColor(fill);
        if (strokeColour != 0 && ((strokeColour >>> 24) & 0xFF) > 0) {
            g.setStroke(Math.max(1, Math.round(strokeDp
                    * ctx.getResources().getDisplayMetrics().density)), strokeColour);
        }
        return g;
    }

    // ------------------------------------------------------- retired: glass backdrop
    //
    // ThemeManager.glassBackdrop(cover, accent) lived here: it drew the cover
    // into a 96x160 bitmap, washed it dark and added an accent bloom, to serve
    // as the full-page backdrop behind a translucent theme. Both the theme and
    // the backdrop are gone. The page tint is now a GradientDrawable built in
    // MainActivity.applyBackgroundTint — no bitmap, no decode, nothing to blur.

    /**
     * The library filter pills and the small nav tiles.
     *
     * These were a static {@code #18FFFFFF} fill, which reads correctly on the
     * dark theme and disappears on Light. On Glass it also has no rim, so the
     * pills were the one surface the frosted treatment did not reach.
     */
    static GradientDrawable pillBg(Context ctx, float radiusDp) {
        if (isGlass(ctx)) {
            // 20% pane plus the crisper glass rim, same as every other surface
            return rounded(ctx, radiusDp, card(ctx), stroke(ctx), 1f);
        }
        return rounded(ctx, radiusDp, card2(ctx), 0, 0f);
    }

    /** Rounded surface in the current theme. radiusDp of 999 gives a pill. */
    static GradientDrawable panel(Context ctx, float radiusDp) {
        return rounded(ctx, radiusDp, card(ctx), stroke(ctx), 1f);
    }

    /**
     * The full-screen scrim that sits over the ambient cover.
     *
     * scrim_hero.xml is a fixed #8C-to-#F7 black gradient: it is tuned so white
     * text stays legible over an arbitrary cover on the Dark theme. Glass wants
     * the opposite trade — the whole point of the theme is that the artwork
     * shows through — so it gets a far lighter wash, and the cards supply the
     * contrast instead. Dark, Light and System keep the XML gradient.
     */
    static android.graphics.drawable.Drawable scrim(Context ctx) {
        if (!isGlass(ctx)) return null;   // keep the XML gradient
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                        new int[]{ 0x73060608, 0x4D060608, 0x33060608 });
        return g;
    }

    /**
     * The floating navigation capsule.
     *
     * Frosted, deliberately: 80% graphite with a 1dp specular rim. This is the
     * only translucent surface in the app, because it is the only one that sits
     * over scrolling content — a list row sliding under a 20%-transparent pill
     * reads as depth, whereas the same treatment on a page would just make the
     * text behind it unreadable. Matches bg_nav_capsule.xml, which is what the
     * layout inflates before this runs.
     */
    static GradientDrawable dockBg(Context ctx) {
        GradientDrawable g = rounded(ctx, 999f, dockFrost(ctx), 0, 0f);
        g.setStroke(1, dockFrostRim(ctx));
        return g;
    }

    /** Search fields and text inputs. */
    static GradientDrawable inputBg(Context ctx) {
        return rounded(ctx, 20f, card2(ctx), 0, 0f);
    }

    /**
     * A list row's resting and pressed states.
     *
     * bg_row.xml is a <selector> over two transparent-ish fills; pressed is the
     * raised surface, and on Light that has to darken rather than lighten, so
     * the two states cannot both come from one literal.
     */
    static android.graphics.drawable.Drawable rowBg(Context ctx) {
        GradientDrawable rest = rounded(ctx, 14f, 0x00000000, 0, 0f);
        GradientDrawable pressed = rounded(ctx, 14f, card2(ctx), 0, 0f);
        android.graphics.drawable.StateListDrawable d =
                new android.graphics.drawable.StateListDrawable();
        d.addState(new int[]{ android.R.attr.state_pressed }, pressed);
        d.addState(new int[]{}, rest);
        return d;
    }

    /**
     * The floating mini player's body.
     *
     * One rounded rect, 20dp, frosted like the dock capsule and rimmed with the
     * same 1dp 15% white. It replaces the two-band miniTop/miniBottom pair: the
     * card no longer splits into a content strip and a scrubber strip, so there
     * is no seam to hide and no reason to paint it in two pieces.
     */
    static GradientDrawable miniCapsule(Context ctx) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(20f * ctx.getResources().getDisplayMetrics().density);
        g.setColor(dockFrost(ctx));
        g.setStroke(1, dockFrostRim(ctx));
        return g;
    }

}
