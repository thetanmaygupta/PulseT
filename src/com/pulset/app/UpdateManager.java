package com.pulset.app;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure-Java GitHub Releases OTA updater & Material 3 centered update card
 * with live animated {@link WavyProgressView} APK downloader and
 * {@link UpdateFileProvider} installer handoff.
 */
public final class UpdateManager {

    static final String RELEASES_LATEST_URL =
            "https://api.github.com/repos/thetanmaygupta/PulseT/releases/latest";
    static final String RELEASES_PAGE_URL =
            "https://github.com/thetanmaygupta/PulseT/releases/latest";
    static final String USER_AGENT = "PulseT-Updater";

    static final String PREFS_NAME = "pulset_updates";
    static final String KEY_LAST_CHECK_MS = "last_check_ms";
    static final String KEY_CACHED_TAG = "cached_tag";
    static final String KEY_CACHED_NAME = "cached_name";
    static final String KEY_CACHED_URL = "cached_url";
    static final String KEY_CACHED_BODY = "cached_body";
    static final String KEY_CACHED_APK_URL = "cached_apk_url";
    static final String KEY_CACHED_APK_SIZE = "cached_apk_size";
    static final String KEY_DISMISSED_TAG = "dismissed_tag";
    static final long SILENT_INTERVAL_MS = 12L * 60L * 60L * 1000L;

    private static final int CARD_BG = 0xFF1B1C22;
    private static final int NOTES_BG = 0xFF131419;
    private static final int PILL_CURRENT_BG = 0xFF282932;
    private static final int TEXT_PRIMARY = 0xFFFFFFFF;
    private static final int TEXT_MUTED = 0xFF9E9EA8;
    private static final int BORDER_OUTLINE = 0xFF3A3B45;
    private static final int TRACK_INACTIVE = 0xFF2E303A;

    private static final AtomicBoolean MANUAL_BUSY = new AtomicBoolean(false);
    private static final AtomicBoolean SILENT_BUSY = new AtomicBoolean(false);
    private static volatile WeakReference<Runnable> upToDateCallbackRef =
            new WeakReference<>(null);
    private static volatile WeakReference<Dialog> activeDialogRef =
            new WeakReference<>(null);
    private static volatile ExecutorService executor;
    private static volatile Handler mainHandler;

    private UpdateManager() { }

    private static ExecutorService executor() {
        ExecutorService e = executor;
        if (e == null) {
            synchronized (UpdateManager.class) {
                e = executor;
                if (e == null) {
                    e = Executors.newSingleThreadExecutor();
                    executor = e;
                }
            }
        }
        return e;
    }

    private static Handler mainHandler() {
        Handler h = mainHandler;
        if (h == null) {
            synchronized (UpdateManager.class) {
                h = mainHandler;
                if (h == null) {
                    h = new Handler(Looper.getMainLooper());
                    mainHandler = h;
                }
            }
        }
        return h;
    }

    private static Context appContext(Context ctx) {
        Context app = ctx.getApplicationContext();
        return app != null ? app : ctx;
    }

    static SharedPreferences prefs(Context ctx) {
        return appContext(ctx).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    static boolean shouldCheckSilently(SharedPreferences sp, long nowMs) {
        long lastCheck = sp.getLong(KEY_LAST_CHECK_MS, 0L);
        return lastCheck <= 0L || nowMs < lastCheck || (nowMs - lastCheck) >= SILENT_INTERVAL_MS;
    }

    static void setOnUpToDateCallback(Runnable callback) {
        upToDateCallbackRef = new WeakReference<>(callback);
    }

    static boolean isReminderSuppressed(Context ctx, String tag) {
        if (ctx == null || tag == null || tag.trim().isEmpty()) return false;
        String dismissed = prefs(ctx).getString(KEY_DISMISSED_TAG, "");
        return tag.trim().equalsIgnoreCase(dismissed.trim());
    }

    static void suppressReminderForTag(Context ctx, String tag) {
        if (ctx == null || tag == null || tag.trim().isEmpty()) return;
        prefs(ctx).edit().putString(KEY_DISMISSED_TAG, tag.trim()).apply();
    }

    /**
     * Silent background check called from {@link MainActivity#onCreate}, rate-limited via
     * SharedPreferences to at most once every 12 hours. Never shows a Toast.
     */
    public static void checkSilently(final Context context) {
        if (context == null) return;
        final Context appCtx = appContext(context);
        final SharedPreferences sp = prefs(appCtx);
        if (!shouldCheckSilently(sp, System.currentTimeMillis())) return;
        if (!SILENT_BUSY.compareAndSet(false, true)) return;

        executor().execute(() -> {
            try {
                ReleaseInfo latest = fetchLatestRelease();
                long now = System.currentTimeMillis();
                String currentVer = currentVersionName(appCtx);
                if (latest != null && isNewerVersion(latest.tagName, currentVer)) {
                    cacheUpdate(sp, latest, now);
                    if (context instanceof Activity && !isReminderSuppressed(appCtx, latest.tagName)) {
                        final Activity act = (Activity) context;
                        mainHandler().post(() -> {
                            if (!act.isFinishing() && !act.isDestroyed()) {
                                showUpdateDialog(act, latest, true);
                            }
                        });
                    }
                } else {
                    clearCachedUpdate(sp, now);
                }
            } catch (Exception ignored) {
            } finally {
                SILENT_BUSY.set(false);
            }
        });
    }

    /**
     * Opens the Material 3 centered update dialog directly from Settings -> About -> Updates
     * or the {@code PulseT · Brownie 1.2} card, showing current release notes even when already
     * up to date.
     */
    public static void openUpdateDialog(final Activity activity) {
        checkForUpdates(activity, upToDateCallbackRef.get(), true);
    }

    public static void checkForUpdates(final Activity activity) {
        checkForUpdates(activity, upToDateCallbackRef.get(), true);
    }

    public static void checkForUpdates(final Activity activity, final Runnable onUpToDate) {
        checkForUpdates(activity, onUpToDate, true);
    }

    private static void checkForUpdates(final Activity activity,
                                        final Runnable onUpToDate,
                                        final boolean alwaysShowCard) {
        if (activity == null) return;
        if (!MANUAL_BUSY.compareAndSet(false, true)) return;

        toast(activity, "Checking for updates...");
        final Context appCtx = appContext(activity);
        final SharedPreferences sp = prefs(appCtx);
        executor().execute(() -> {
            try {
                ReleaseInfo latest = fetchLatestRelease();
                long now = System.currentTimeMillis();
                String currentVer = currentVersionName(appCtx);
                boolean hasUpdate = latest != null && isNewerVersion(latest.tagName, currentVer);

                if (hasUpdate) {
                    cacheUpdate(sp, latest, now);
                    mainHandler().post(() -> {
                        if (!activity.isFinishing() && !activity.isDestroyed()) {
                            showUpdateDialog(activity, latest, true);
                        }
                    });
                    return;
                }

                clearCachedUpdate(sp, now);
                final Runnable cb = onUpToDate != null
                        ? onUpToDate : upToDateCallbackRef.get();
                if (cb != null) {
                    mainHandler().post(cb);
                }

                if (alwaysShowCard) {
                    final ReleaseInfo displayInfo = new ReleaseInfo(
                            "v" + currentVer,
                            "PulseT v" + currentVer + " (Brownie)",
                            RELEASES_PAGE_URL,
                            defaultCurrentNotes(),
                            "",
                            0L);
                    mainHandler().post(() -> {
                        if (!activity.isFinishing() && !activity.isDestroyed()) {
                            showUpdateDialog(activity, displayInfo, false);
                        }
                    });
                } else {
                    toast(appCtx, latestVersionText(appCtx));
                }
            } catch (IOException e) {
                ReleaseInfo cached = getCachedUpdate(appCtx);
                if (alwaysShowCard && cached != null) {
                    mainHandler().post(() -> {
                        if (!activity.isFinishing() && !activity.isDestroyed()) {
                            showUpdateDialog(activity, cached,
                                    isNewerVersion(cached.tagName, currentVersionName(appCtx)));
                        }
                    });
                } else {
                    toast(appCtx, "Unable to check updates right now");
                }
            } catch (Exception e) {
                toast(appCtx, "Unable to check updates right now");
            } finally {
                MANUAL_BUSY.set(false);
            }
        });
    }

    static void cacheUpdate(SharedPreferences sp, ReleaseInfo latest, long checkedAtMs) {
        String displayName = (latest.name == null || latest.name.isEmpty())
                ? latest.tagName : latest.name;
        String targetUrl = (latest.htmlUrl == null || latest.htmlUrl.isEmpty())
                ? RELEASES_PAGE_URL : latest.htmlUrl;
        sp.edit()
                .putLong(KEY_LAST_CHECK_MS, checkedAtMs)
                .putString(KEY_CACHED_TAG, latest.tagName)
                .putString(KEY_CACHED_NAME, displayName)
                .putString(KEY_CACHED_URL, targetUrl)
                .putString(KEY_CACHED_BODY, latest.body == null ? "" : latest.body)
                .putString(KEY_CACHED_APK_URL, latest.apkUrl == null ? "" : latest.apkUrl)
                .putLong(KEY_CACHED_APK_SIZE, latest.apkSize)
                .apply();
    }

    static void clearCachedUpdate(SharedPreferences sp, long checkedAtMs) {
        sp.edit()
                .putLong(KEY_LAST_CHECK_MS, checkedAtMs)
                .remove(KEY_CACHED_TAG)
                .remove(KEY_CACHED_NAME)
                .remove(KEY_CACHED_URL)
                .remove(KEY_CACHED_BODY)
                .remove(KEY_CACHED_APK_URL)
                .remove(KEY_CACHED_APK_SIZE)
                .apply();
    }

    static void clearCache(Context ctx) {
        if (ctx == null) return;
        prefs(ctx).edit()
                .remove(KEY_CACHED_TAG)
                .remove(KEY_CACHED_NAME)
                .remove(KEY_CACHED_URL)
                .remove(KEY_CACHED_BODY)
                .remove(KEY_CACHED_APK_URL)
                .remove(KEY_CACHED_APK_SIZE)
                .apply();
    }

    static ReleaseInfo getCachedUpdate(Context ctx) {
        if (ctx == null) return null;
        Context appCtx = appContext(ctx);
        SharedPreferences sp = prefs(appCtx);
        String tag = sp.getString(KEY_CACHED_TAG, "");
        String name = sp.getString(KEY_CACHED_NAME, "");
        String url = sp.getString(KEY_CACHED_URL, "");
        String body = sp.getString(KEY_CACHED_BODY, "");
        String apkUrl = sp.getString(KEY_CACHED_APK_URL, "");
        long apkSize = sp.getLong(KEY_CACHED_APK_SIZE, 0L);
        if (tag == null || tag.isEmpty()) return null;
        if (!isNewerVersion(tag, currentVersionName(appCtx))) {
            clearCache(appCtx);
            return null;
        }
        String displayName = (name == null || name.isEmpty()) ? tag : name;
        String htmlUrl = (url == null || url.isEmpty()) ? RELEASES_PAGE_URL : url;
        return new ReleaseInfo(tag, displayName, htmlUrl, body, apkUrl, apkSize);
    }

    static final class ReleaseInfo {
        final String tagName;
        final String name;
        final String htmlUrl;
        final String body;
        final String apkUrl;
        final long apkSize;

        ReleaseInfo(String tagName, String name, String htmlUrl) {
            this(tagName, name, htmlUrl, "", "", 0L);
        }

        ReleaseInfo(String tagName, String name, String htmlUrl,
                    String body, String apkUrl, long apkSize) {
            this.tagName = tagName == null ? "" : tagName;
            this.name = name == null ? "" : name;
            this.htmlUrl = htmlUrl == null ? "" : htmlUrl;
            this.body = body == null ? "" : body;
            this.apkUrl = apkUrl == null ? "" : apkUrl;
            this.apkSize = Math.max(0L, apkSize);
        }
    }

    static ReleaseInfo parseReleaseJson(String raw) throws Exception {
        JSONObject json = new JSONObject(raw);
        String tagName = json.optString("tag_name", "").trim();
        String name = json.optString("name", "").trim();
        String htmlUrl = json.optString("html_url", "").trim();
        String body = json.optString("body", "");
        String apkUrl = "";
        long apkSize = 0L;

        JSONArray assets = json.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) continue;
                String assetName = asset.optString("name", "").toLowerCase(Locale.US);
                String contentType = asset.optString("content_type", "").toLowerCase(Locale.US);
                String dlUrl = asset.optString("browser_download_url", "").trim();
                if ((assetName.endsWith(".apk")
                        || "application/vnd.android.package-archive".equals(contentType))
                        && !dlUrl.isEmpty()) {
                    apkUrl = dlUrl;
                    apkSize = asset.optLong("size", 0L);
                    break;
                }
            }
        }
        return new ReleaseInfo(tagName, name, htmlUrl, body, apkUrl, apkSize);
    }

    private static ReleaseInfo fetchLatestRelease() throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(RELEASES_LATEST_URL).openConnection();
        conn.setRequestMethod("GET");
        conn.setRequestProperty("User-Agent", USER_AGENT);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        try {
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return null;
            }
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            String raw = readStream(conn.getInputStream());
            return parseReleaseJson(raw);
        } finally {
            conn.disconnect();
        }
    }

    // ================================================== Material 3 Update Card UI

    private static void showUpdateDialog(final Activity activity,
                                         final ReleaseInfo info,
                                         final boolean updateAvailable) {
        Dialog existing = activeDialogRef.get();
        if (existing != null && existing.isShowing()) {
            try { existing.dismiss(); } catch (Exception ignored) { }
        }

        final int accent = AccentManager.getAccentColor(activity);
        final String curVer = currentVersionName(activity);
        final String curLabel = formatTag(curVer);
        final String newLabel = formatTag(info.tagName.isEmpty() ? curVer : info.tagName);

        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        activeDialogRef = new WeakReference<>(dialog);

        // Root card: 28dp corner radius, #1B1C22 surface
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(activity, 22), dp(activity, 22), dp(activity, 22), dp(activity, 20));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(dp(activity, 28));
        cardBg.setColor(CARD_BG);
        cardBg.setStroke(Math.max(1, dp(activity, 1)), 0xFF2B2C35);
        card.setBackground(cardBg);

        // ---- Header ----
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        final FrameLayout badge = new FrameLayout(activity);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(activity, 14));
        badgeBg.setColor((accent & 0x00FFFFFF) | 0x26000000);
        badge.setBackground(badgeBg);

        ImageView badgeIcon = new ImageView(activity);
        badgeIcon.setImageResource(R.drawable.ic_download);
        badgeIcon.setColorFilter(accent);
        badge.addView(badgeIcon, new FrameLayout.LayoutParams(
                dp(activity, 22), dp(activity, 22), Gravity.CENTER));
        header.addView(badge, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));

        LinearLayout titleCol = new LinearLayout(activity);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(activity, 14);

        final TextView titleTv = new TextView(activity);
        titleTv.setText(updateAvailable ? "Update Available" : "You're Up to Date");
        titleTv.setTextColor(TEXT_PRIMARY);
        titleTv.setTextSize(20f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(titleTv);

        final TextView subTv = new TextView(activity);
        subTv.setText(updateAvailable
                ? "A new version is ready"
                : "Running " + curLabel + " Brownie");
        subTv.setTextColor(TEXT_MUTED);
        subTv.setTextSize(13f);
        subTv.setPadding(0, dp(activity, 2), 0, 0);
        titleCol.addView(subTv);
        header.addView(titleCol, tlp);
        card.addView(header);

        // ---- Version Comparison (Current -> New) ----
        LinearLayout versionRow = new LinearLayout(activity);
        versionRow.setOrientation(LinearLayout.HORIZONTAL);
        versionRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams vrlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vrlp.topMargin = dp(activity, 18);
        vrlp.bottomMargin = dp(activity, 18);

        versionRow.addView(versionChipColumn(activity, "Current", curLabel,
                PILL_CURRENT_BG, TEXT_PRIMARY));

        TextView arrow = new TextView(activity);
        arrow.setText("\u2192");
        arrow.setTextColor(TEXT_MUTED);
        arrow.setTextSize(18f);
        arrow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.leftMargin = dp(activity, 14);
        alp.rightMargin = dp(activity, 14);
        alp.topMargin = dp(activity, 14);
        versionRow.addView(arrow, alp);

        versionRow.addView(versionChipColumn(activity,
                updateAvailable ? "New" : "Latest",
                newLabel,
                accent,
                0xFF0B0B0E));
        card.addView(versionRow, vrlp);

        // ---- What's New Box ----
        TextView whatsNewLabel = new TextView(activity);
        whatsNewLabel.setText("What's New");
        whatsNewLabel.setTextColor(TEXT_PRIMARY);
        whatsNewLabel.setTextSize(14f);
        whatsNewLabel.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(whatsNewLabel);

        LinearLayout notesWrap = new LinearLayout(activity);
        notesWrap.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable notesBg = new GradientDrawable();
        notesBg.setCornerRadius(dp(activity, 16));
        notesBg.setColor(NOTES_BG);
        notesWrap.setBackground(notesBg);
        notesWrap.setPadding(dp(activity, 14), dp(activity, 14),
                dp(activity, 14), dp(activity, 14));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(activity, 8);
        nlp.bottomMargin = dp(activity, 18);

        MaxHeightScrollView notesScroll = new MaxHeightScrollView(activity, dp(activity, 180));
        notesScroll.setVerticalScrollBarEnabled(true);
        TextView notesTv = new TextView(activity);
        notesTv.setText(formatReleaseNotes(info.body));
        notesTv.setTextColor(0xFFD6D6DE);
        notesTv.setTextSize(12.5f);
        notesTv.setLineSpacing(dp(activity, 3), 1.08f);
        notesScroll.addView(notesTv, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        notesWrap.addView(notesScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(notesWrap, nlp);

        // ---- Action Containers (Idle vs Live Wavy Download) ----
        final LinearLayout idleBox = new LinearLayout(activity);
        idleBox.setOrientation(LinearLayout.VERTICAL);

        final LinearLayout downloadBox = new LinearLayout(activity);
        downloadBox.setOrientation(LinearLayout.VERTICAL);
        downloadBox.setVisibility(View.GONE);

        // Primary CTA pill: 48dp rounded pill filled with live accent
        final boolean hasApkAsset = info.apkUrl != null && !info.apkUrl.trim().isEmpty();
        LinearLayout primaryBtn = new LinearLayout(activity);
        primaryBtn.setOrientation(LinearLayout.HORIZONTAL);
        primaryBtn.setGravity(Gravity.CENTER);
        primaryBtn.setClickable(true);
        primaryBtn.setFocusable(true);
        GradientDrawable primaryBg = new GradientDrawable();
        primaryBg.setCornerRadius(dp(activity, 999));
        primaryBg.setColor(accent);
        primaryBtn.setBackground(primaryBg);

        ImageView ctaIcon = new ImageView(activity);
        ctaIcon.setImageResource(R.drawable.ic_download);
        ctaIcon.setColorFilter(0xFF0B0B0E);
        LinearLayout.LayoutParams cilp = new LinearLayout.LayoutParams(
                dp(activity, 18), dp(activity, 18));
        cilp.rightMargin = dp(activity, 8);
        primaryBtn.addView(ctaIcon, cilp);

        TextView ctaLabel = new TextView(activity);
        ctaLabel.setText(hasApkAsset ? "Download & Install" : "Open GitHub Releases");
        ctaLabel.setTextColor(0xFF0B0B0E);
        ctaLabel.setTextSize(14.5f);
        ctaLabel.setTypeface(Typeface.DEFAULT_BOLD);
        primaryBtn.addView(ctaLabel);
        primaryBtn.setVisibility(updateAvailable ? View.VISIBLE : View.GONE);
        idleBox.addView(primaryBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 48)));

        // Bottom row: "Don't remind" + outlined "Later" pill (or single full-width "Close")
        LinearLayout bottomRow = new LinearLayout(activity);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brlp.topMargin = updateAvailable ? dp(activity, 10) : 0;

        TextView dontRemindBtn = new TextView(activity);
        dontRemindBtn.setText("Don't remind");
        dontRemindBtn.setTextColor(TEXT_MUTED);
        dontRemindBtn.setTextSize(13.5f);
        dontRemindBtn.setGravity(Gravity.CENTER);
        dontRemindBtn.setPadding(dp(activity, 12), dp(activity, 10),
                dp(activity, 12), dp(activity, 10));
        dontRemindBtn.setClickable(true);
        dontRemindBtn.setFocusable(true);
        dontRemindBtn.setVisibility(updateAvailable ? View.VISIBLE : View.GONE);
        bottomRow.addView(dontRemindBtn, new LinearLayout.LayoutParams(
                0, dp(activity, 42), 1f));

        TextView laterBtn = new TextView(activity);
        laterBtn.setText(updateAvailable ? "Later" : "Close");
        laterBtn.setTextColor(TEXT_PRIMARY);
        laterBtn.setTextSize(13.5f);
        laterBtn.setTypeface(Typeface.DEFAULT_BOLD);
        laterBtn.setGravity(Gravity.CENTER);
        laterBtn.setClickable(true);
        laterBtn.setFocusable(true);
        GradientDrawable laterBg = new GradientDrawable();
        laterBg.setCornerRadius(dp(activity, 999));
        laterBg.setColor(Color.TRANSPARENT);
        laterBg.setStroke(Math.max(1, dp(activity, 1)), BORDER_OUTLINE);
        laterBtn.setBackground(laterBg);
        LinearLayout.LayoutParams lblp = new LinearLayout.LayoutParams(
                0, dp(activity, updateAvailable ? 42 : 48), 1f);
        lblp.leftMargin = updateAvailable ? dp(activity, 10) : 0;
        bottomRow.addView(laterBtn, lblp);
        idleBox.addView(bottomRow, brlp);

        // ---- Live Wavy Download State UI ----
        final WavyProgressView wavyView = new WavyProgressView(activity);
        wavyView.setAccentColor(accent);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 26));
        wlp.topMargin = dp(activity, 2);
        wlp.bottomMargin = dp(activity, 8);
        downloadBox.addView(wavyView, wlp);

        LinearLayout statsRow = new LinearLayout(activity);
        statsRow.setOrientation(LinearLayout.HORIZONTAL);
        statsRow.setGravity(Gravity.CENTER_VERTICAL);

        final TextView bytesTv = new TextView(activity);
        bytesTv.setText(formatMbProgress(0L, info.apkSize));
        bytesTv.setTextColor(TEXT_MUTED);
        bytesTv.setTextSize(12.5f);
        statsRow.addView(bytesTv, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView pctTv = new TextView(activity);
        pctTv.setText("0%");
        pctTv.setTextColor(accent);
        pctTv.setTextSize(13.5f);
        pctTv.setTypeface(Typeface.DEFAULT_BOLD);
        statsRow.addView(pctTv);
        downloadBox.addView(statsRow);

        TextView cancelBtn = new TextView(activity);
        cancelBtn.setText("Cancel");
        cancelBtn.setTextColor(TEXT_PRIMARY);
        cancelBtn.setTextSize(13.5f);
        cancelBtn.setTypeface(Typeface.DEFAULT_BOLD);
        cancelBtn.setGravity(Gravity.CENTER);
        cancelBtn.setClickable(true);
        cancelBtn.setFocusable(true);
        GradientDrawable cancelBg = new GradientDrawable();
        cancelBg.setCornerRadius(dp(activity, 999));
        cancelBg.setColor(Color.TRANSPARENT);
        cancelBg.setStroke(Math.max(1, dp(activity, 1)), BORDER_OUTLINE);
        cancelBtn.setBackground(cancelBg);
        LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 44));
        cblp.topMargin = dp(activity, 14);
        downloadBox.addView(cancelBtn, cblp);

        card.addView(idleBox);
        card.addView(downloadBox);

        // ---- Listeners & Download Controller ----
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final ObjectAnimator[] pulseAnim = new ObjectAnimator[1];

        final Runnable stopPulse = () -> {
            if (pulseAnim[0] != null) {
                pulseAnim[0].cancel();
                pulseAnim[0] = null;
            }
            badge.setAlpha(1f);
            wavyView.setAnimating(false);
        };

        dontRemindBtn.setOnClickListener(v -> {
            suppressReminderForTag(activity, info.tagName);
            dialog.dismiss();
        });
        laterBtn.setOnClickListener(v -> dialog.dismiss());
        cancelBtn.setOnClickListener(v -> {
            cancelled.set(true);
            stopPulse.run();
            downloadBox.setVisibility(View.GONE);
            idleBox.setVisibility(View.VISIBLE);
            titleTv.setText(updateAvailable ? "Update Available" : "You're Up to Date");
            subTv.setText(updateAvailable
                    ? "A new version is ready"
                    : "Running latest release (" + curLabel + ")");
        });

        primaryBtn.setOnClickListener(v -> {
            if (!hasApkAsset) {
                String url = info.htmlUrl.isEmpty() ? RELEASES_PAGE_URL : info.htmlUrl;
                try {
                    Intent viewIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    viewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    activity.startActivity(viewIntent);
                } catch (Exception ignored) { }
                dialog.dismiss();
                return;
            }

            cancelled.set(false);
            idleBox.setVisibility(View.GONE);
            downloadBox.setVisibility(View.VISIBLE);
            titleTv.setText("Downloading...");
            subTv.setText(newLabel + " \u00B7 PulseT APK");
            wavyView.setProgress(0f);
            wavyView.setAnimating(true);
            bytesTv.setText(formatMbProgress(0L, info.apkSize));
            pctTv.setText("0%");

            ObjectAnimator pulse = ObjectAnimator.ofFloat(badge, View.ALPHA, 1f, 0.42f);
            pulse.setDuration(680);
            pulse.setRepeatMode(ValueAnimator.REVERSE);
            pulse.setRepeatCount(ValueAnimator.INFINITE);
            pulse.setInterpolator(new AccelerateDecelerateInterpolator());
            pulse.start();
            pulseAnim[0] = pulse;

            downloadApkAsync(activity, info, cancelled, new DownloadCallback() {
                @Override public void onProgress(long downloaded, long total) {
                    if (cancelled.get() || !dialog.isShowing()) return;
                    long denom = total > 0L ? total : info.apkSize;
                    float frac = denom > 0L
                            ? Math.max(0f, Math.min(1f, (float) downloaded / (float) denom))
                            : 0f;
                    int pct = Math.round(frac * 100f);
                    wavyView.setProgress(frac);
                    bytesTv.setText(formatMbProgress(downloaded, denom));
                    pctTv.setText(pct + "%");
                }

                @Override public void onComplete(File apkFile) {
                    stopPulse.run();
                    if (cancelled.get()) return;
                    wavyView.setProgress(1f);
                    pctTv.setText("100%");
                    try { dialog.dismiss(); } catch (Exception ignored) { }
                    launchApkInstaller(activity, apkFile);
                }

                @Override public void onError(String message) {
                    stopPulse.run();
                    if (cancelled.get()) return;
                    downloadBox.setVisibility(View.GONE);
                    idleBox.setVisibility(View.VISIBLE);
                    titleTv.setText(updateAvailable ? "Update Available" : "You're Up to Date");
                    subTv.setText(updateAvailable
                            ? "A new version is ready"
                            : "Running latest release (" + curLabel + ")");
                    Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
                }
            });
        });

        dialog.setOnDismissListener(d -> {
            cancelled.set(true);
            stopPulse.run();
        });

        // Wrap card in centered container with horizontal margin
        FrameLayout wrapper = new FrameLayout(activity);
        wrapper.setPadding(dp(activity, 20), dp(activity, 24),
                dp(activity, 20), dp(activity, 24));
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int maxW = Math.min(dm.widthPixels - dp(activity, 40), dp(activity, 380));
        wrapper.addView(card, new FrameLayout.LayoutParams(
                maxW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dialog.setContentView(wrapper);

        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setGravity(Gravity.CENTER);
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.setDimAmount(0.68f);
        }
        dialog.show();
    }

    private static LinearLayout versionChipColumn(Context ctx, String caption,
                                                  String versionText,
                                                  int pillColor, int textColor) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView cap = new TextView(ctx);
        cap.setText(caption);
        cap.setTextColor(TEXT_MUTED);
        cap.setTextSize(11f);
        cap.setPadding(0, 0, 0, dp(ctx, 5));
        col.addView(cap);

        TextView pill = new TextView(ctx);
        pill.setText(versionText);
        pill.setTextColor(textColor);
        pill.setTextSize(13.5f);
        pill.setTypeface(Typeface.DEFAULT_BOLD);
        pill.setGravity(Gravity.CENTER);
        pill.setIncludeFontPadding(false);
        pill.setPadding(dp(ctx, 16), dp(ctx, 7), dp(ctx, 16), dp(ctx, 7));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(ctx, 999));
        bg.setColor(pillColor);
        pill.setBackground(bg);
        col.addView(pill);
        return col;
    }

    // ================================================== APK Download & Installer

    interface DownloadCallback {
        void onProgress(long downloaded, long total);
        void onComplete(File apkFile);
        void onError(String message);
    }

    private static void downloadApkAsync(final Activity activity,
                                         final ReleaseInfo info,
                                         final AtomicBoolean cancelled,
                                         final DownloadCallback cb) {
        final Context appCtx = appContext(activity);
        executor().execute(() -> {
            HttpURLConnection conn = null;
            File outFile = UpdateFileProvider.updateApkFile(appCtx);
            File tmpFile = new File(outFile.getParentFile(), "PulseT-update.tmp");
            try {
                if (tmpFile.exists()) tmpFile.delete();
                conn = openFollowingRedirects(info.apkUrl);
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new IOException("HTTP " + code);
                }
                long total = conn.getContentLength();
                if (total <= 0L) total = info.apkSize;
                final long finalTotal = total;

                byte[] buf = new byte[16 * 1024];
                long downloaded = 0L;
                long lastUiUpdate = 0L;

                try (InputStream in = conn.getInputStream();
                     FileOutputStream fos = new FileOutputStream(tmpFile)) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelled.get()) {
                            tmpFile.delete();
                            return;
                        }
                        fos.write(buf, 0, n);
                        downloaded += n;
                        long now = System.currentTimeMillis();
                        if (now - lastUiUpdate >= 45L) {
                            lastUiUpdate = now;
                            final long snap = downloaded;
                            mainHandler().post(() -> cb.onProgress(snap, finalTotal));
                        }
                    }
                    fos.flush();
                }

                if (cancelled.get()) {
                    tmpFile.delete();
                    return;
                }
                if (outFile.exists()) outFile.delete();
                if (!tmpFile.renameTo(outFile)) {
                    throw new IOException("Unable to finalize update file");
                }
                final long doneBytes = outFile.length();
                mainHandler().post(() -> {
                    cb.onProgress(doneBytes, finalTotal > 0L ? finalTotal : doneBytes);
                    cb.onComplete(outFile);
                });
            } catch (Exception e) {
                if (tmpFile.exists()) tmpFile.delete();
                mainHandler().post(() -> cb.onError("Download failed \u2014 please try again"));
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private static HttpURLConnection openFollowingRedirects(String rawUrl) throws IOException {
        String current = rawUrl;
        for (int hops = 0; hops < 6; hops++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.trim().isEmpty()) {
                    throw new IOException("Redirect without Location");
                }
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects");
    }

    static void launchApkInstaller(Activity activity, File apkFile) {
        if (activity == null || apkFile == null || !apkFile.isFile()) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && !activity.getPackageManager().canRequestPackageInstalls()) {
                Toast.makeText(activity,
                        "Allow 'Install unknown apps' for PulseT to complete update",
                        Toast.LENGTH_LONG).show();
                Intent permIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                permIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(permIntent);
                return;
            }
            Uri contentUri = UpdateFileProvider.uriForUpdateApk(activity);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(contentUri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(install);
        } catch (Exception e) {
            Toast.makeText(activity, "Unable to launch package installer",
                    Toast.LENGTH_SHORT).show();
        }
    }

    // ================================================== Custom Views & Helpers

    /**
     * Pure-Java animated sine-wave progress bar painted directly on {@link Canvas}
     * with live dynamic accent wave + {@code #2E303A} track + end dot.
     */
    static final class WavyProgressView extends View {
        private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path wavePath = new Path();

        private float progress = 0f;
        private float phase = 0f;
        private boolean animating = false;
        private final float strokePx;
        private final float ampPx;
        private final float wavelengthPx;
        private final float dotRadiusPx;

        WavyProgressView(Context ctx) {
            super(ctx);
            float d = ctx.getResources().getDisplayMetrics().density;
            strokePx = 3.5f * d;
            ampPx = 3.5f * d;
            wavelengthPx = 22f * d;
            dotRadiusPx = 4.5f * d;

            wavePaint.setStyle(Paint.Style.STROKE);
            wavePaint.setStrokeWidth(strokePx);
            wavePaint.setStrokeCap(Paint.Cap.ROUND);
            wavePaint.setStrokeJoin(Paint.Join.ROUND);
            wavePaint.setColor(AccentManager.DEFAULT);

            trackPaint.setStyle(Paint.Style.STROKE);
            trackPaint.setStrokeWidth(strokePx);
            trackPaint.setStrokeCap(Paint.Cap.ROUND);
            trackPaint.setColor(TRACK_INACTIVE);

            dotPaint.setStyle(Paint.Style.FILL);
            dotPaint.setColor(AccentManager.DEFAULT);
        }

        void setAccentColor(int color) {
            wavePaint.setColor(color);
            dotPaint.setColor(color);
            invalidate();
        }

        void setProgress(float fraction) {
            progress = Math.max(0f, Math.min(1f, fraction));
            invalidate();
        }

        void setAnimating(boolean on) {
            animating = on;
            if (on) postInvalidateOnAnimation();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float pad = dotRadiusPx + strokePx;
            float left = pad;
            float right = Math.max(left + 1f, getWidth() - pad);
            float cy = getHeight() * 0.5f;
            float span = right - left;
            float px = left + span * progress;

            if (px + dotRadiusPx * 1.4f < right) {
                canvas.drawLine(px + dotRadiusPx * 1.4f, cy, right, cy, trackPaint);
            }

            if (px > left + 1f) {
                wavePath.reset();
                float step = Math.max(2f, span / 96f);
                boolean first = true;
                for (float x = left; x <= px; x += step) {
                    float angle = (float) ((x - left) * (2.0 * Math.PI / wavelengthPx) - phase);
                    float y = cy + (float) Math.sin(angle) * ampPx;
                    if (first) {
                        wavePath.moveTo(x, y);
                        first = false;
                    } else {
                        wavePath.lineTo(x, y);
                    }
                }
                float endAngle = (float) ((px - left) * (2.0 * Math.PI / wavelengthPx) - phase);
                float endY = cy + (float) Math.sin(endAngle) * ampPx;
                wavePath.lineTo(px, endY);
                canvas.drawPath(wavePath, wavePaint);
                canvas.drawCircle(px, endY, dotRadiusPx, dotPaint);
            } else {
                canvas.drawCircle(left, cy, dotRadiusPx, dotPaint);
            }

            if (animating) {
                phase += 0.16f;
                postInvalidateOnAnimation();
            }
        }
    }

    private static final class MaxHeightScrollView extends ScrollView {
        private final int maxHeightPx;

        MaxHeightScrollView(Context ctx, int maxHeightPx) {
            super(ctx);
            this.maxHeightPx = maxHeightPx;
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int bounded = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, bounded);
        }
    }

    static String formatReleaseNotes(String rawBody) {
        if (rawBody == null || rawBody.trim().isEmpty()) {
            return defaultCurrentNotes();
        }
        String cleaned = rawBody
                .replaceAll("(?s)<!--.*?-->", "")
                .replace("\r\n", "\n");
        String[] lines = cleaned.split("\n");
        List<String> out = new ArrayList<>();
        boolean skipSection = false;

        for (String line : lines) {
            String t = line.trim();
            if (t.isEmpty()) continue;

            // Filter out markdown tables (installation/build tables, checksums, etc.)
            if (t.startsWith("|")) continue;
            if (t.matches("^[-:|\\s]+$")) continue;

            if (t.startsWith("#")) {
                String heading = stripMarkdown(t.replaceFirst("^#+\\s*", "")).trim();
                String lower = heading.toLowerCase(Locale.US);
                if (lower.contains("install") || lower.contains("build")
                        || lower.contains("checksum") || lower.contains("sha256")
                        || lower.contains("download")) {
                    skipSection = true;
                    continue;
                }
                skipSection = false;
                if (!heading.isEmpty()) {
                    if (!out.isEmpty()) out.add("");
                    out.add(heading);
                }
                continue;
            }

            if (skipSection) continue;

            boolean isBullet = t.startsWith("- ") || t.startsWith("* ") || t.startsWith("\u2022 ");
            String item = isBullet ? t.substring(2).trim() : t;
            item = stripMarkdown(item).trim();
            if (item.isEmpty()) continue;

            String lower = item.toLowerCase(Locale.US);
            if (lower.startsWith("sha256:") || lower.startsWith("md5:")) continue;

            out.add("\u2022 " + item);
        }

        if (out.isEmpty()) return defaultCurrentNotes();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < out.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(out.get(i));
        }
        return sb.toString();
    }

    private static String stripMarkdown(String s) {
        if (s == null) return "";
        return s.replaceAll("\\[([^\\]]+)\\]\\([^)]+\\)", "$1")
                .replace("**", "")
                .replace("__", "")
                .replace("`", "");
    }

    private static String defaultCurrentNotes() {
        return "PulseT v1.2 (Brownie)\n"
                + "\u2022 3-tab DSP Equalizer (Graphic EQ, Tone & Spatial, Output & Dynamics)\n"
                + "\u2022 Zero-pop MediaPlayer & WebAudioEngine smooth volume ramp startup\n"
                + "\u2022 Media notification Like & far-right Close controls (Android 13+ / HyperOS)\n"
                + "\u2022 Time-synced LRCLIB lyrics, Sleep Timer & SAF JSON backup/restore";
    }

    static String formatMbProgress(long downloadedBytes, long totalBytes) {
        double dlMb = downloadedBytes / (1024.0 * 1024.0);
        if (totalBytes > 0L) {
            double totMb = totalBytes / (1024.0 * 1024.0);
            return String.format(Locale.US, "%.1f / %.1f MB", dlMb, totMb);
        }
        return String.format(Locale.US, "%.1f MB", dlMb);
    }

    private static String formatTag(String ver) {
        String s = ver == null ? "" : ver.trim();
        if (s.isEmpty()) return "v1.2";
        return (s.startsWith("v") || s.startsWith("V")) ? ("v" + s.substring(1)) : ("v" + s);
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    static boolean isNewerVersion(String remoteTag, String currentVersion) {
        if (remoteTag == null || remoteTag.trim().isEmpty()) return false;
        int[] remote = parseSemver(remoteTag);
        int[] current = parseSemver(currentVersion);
        int len = Math.max(remote.length, current.length);
        for (int i = 0; i < len; i++) {
            int r = i < remote.length ? remote[i] : 0;
            int c = i < current.length ? current[i] : 0;
            if (r != c) return r > c;
        }
        return false;
    }

    private static int[] parseSemver(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        int dash = s.indexOf('-');
        if (dash >= 0) s = s.substring(0, dash);
        int space = s.indexOf(' ');
        if (space >= 0) s = s.substring(0, space);
        if (s.isEmpty()) return new int[]{0};
        String[] parts = s.split("\\.");
        int[] nums = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String digits = parts[i].replaceAll("[^0-9]", "");
            nums[i] = digits.isEmpty() ? 0 : Integer.parseInt(digits);
        }
        return nums;
    }

    private static String currentVersionName(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (pi != null && pi.versionName != null && !pi.versionName.trim().isEmpty()) {
                return pi.versionName.trim();
            }
        } catch (Exception ignored) {
        }
        return "1.2";
    }

    private static String latestVersionText(Context ctx) {
        return "You're on the latest version (v" + currentVersionName(ctx) + ")";
    }

    private static String readStream(InputStream in) throws IOException {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[4096];
            int n;
            while ((n = br.read(buf)) > 0) {
                sb.append(buf, 0, n);
            }
        }
        return sb.toString();
    }

    private static void toast(final Context ctx, final String msg) {
        mainHandler().post(() -> Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show());
    }
}
