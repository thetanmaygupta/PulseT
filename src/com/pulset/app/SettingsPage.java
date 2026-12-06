package com.pulset.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Settings, grouped the way a real music app groups them:
 *   General · Appearance · Player & audio · About
 * Every option appears exactly once.
 *
 * <p>This is a {@link Page} rather than an Activity. Settings lives inside
 * MainActivity's pageSlot as a persistent tab, so switching to it and back does
 * not create a window; the row tree is built once and kept.
 *
 * <h3>Live repaint instead of recreate()</h3>
 * Changing theme or accent used to call {@code recreate()}, which was fine for
 * a standalone Activity and unacceptable in-place: it would tear down the
 * whole MainActivity and every other page with it. Instead the page rebuilds
 * its own row tree from the current theme and asks the host to repaint the
 * chrome around it. See {@link #onThemeChanged()}.
 */
public class SettingsPage extends Page {

    private Prefs prefs;
    private LinearLayout content;
    private ScrollView scroll;
    /** The page title; the only thing here that can collide with the clock. */
    private TextView title;
    /** Set while build() is running, so onChange does not fight the first paint. */
    private boolean building;
    /** Set while a dialog is open, so its own dismiss does not double-refresh. */
    private boolean refreshing;
    private int builtAccent;
    private TextView updatesSubView;
    private TextView updatesNewBadge;
    private final Runnable onUpdatesUpToDate = this::resetUpdatesRowToDefault;
    private int sheetToken;
    private boolean destroyed;
    private final AccentManager.AccentListener accentListener = color -> {
        if (host != null && !destroyed) {
            host.runOnUiThread(() -> {
                if (!destroyed) onThemeChanged();
            });
        }
    };

    SettingsPage() {
        super(MainActivity.TAB_SETTINGS);
    }

    @Override void onCreate(Activity host) {
        this.host = host;
        prefs = new Prefs(host);
        view = build();
        AccentManager.addListener(accentListener);
    }

    @Override void onDestroy() {
        destroyed = true;
        AccentManager.removeListener(accentListener);
        dismissSheet();
        super.onDestroy();
    }

    /**
     * The status-bar inset goes on the title, plus a fixed 16dp of air.
     *
     * It used to be Math.max(px, dp(10)), which is a floor, not an addition:
     * on any device whose status bar is shorter than 10dp it fell back to 10
     * and on everything else it used the bare inset, so the Settings title sat
     * flush under the clock while every other page had breathing room. Adding
     * the 16dp means the title always clears the system bar by a constant
     * amount instead of by "however tall the bar happens to be".
     */
    @Override void applyTopInset(int px) {
        super.applyTopInset(px);
        if (title == null) return;
        title.setPadding(title.getPaddingLeft(), px + dp(16),
                title.getPaddingRight(), title.getPaddingBottom());
    }

    /**
     * Always opens at the top.
     *
     * Settings is a long scroll and it is a tab, so the ScrollView instance
     * survives a trip to the Library and back. Without this it came back to
     * wherever it had been left — open Settings, scroll to ABOUT, go play a
     * song, come back, and the page is still at the bottom with the title gone.
     */
    @Override void onShow() {
        super.onShow();
        if (builtAccent != accentOf()) {
            onThemeChanged();
        } else {
            if (updatesSubView != null) updatesSubView.setTextColor(accentOf());
            refreshUpdatesRow();
        }
        if (scroll == null) return;
        // Twice, on purpose. The immediate call covers the common case — the
        // page is already laid out because every tab is prewarmed — and the
        // posted call covers the first-ever show, where the ScrollView has not
        // measured yet and scrollTo() is a no-op. scrollTo(0, 0) is idempotent,
        // so running it twice costs nothing and removes the ordering question.
        scroll.scrollTo(0, 0);
        scroll.post(() -> scroll.scrollTo(0, 0));
    }

    @Override void onResume() {
        super.onResume();
        refreshUpdatesRow();
    }

    // ------------------------------------------------------------------ scaffolding

    private View build() {
        LinearLayout root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.surface(host));

        int pad = dp(18);

        // Just the title: Settings is a top-level tab now, so it has no back
        // chevron and no window of its own. The status-bar inset arrives from
        // MainActivity (see applyTopInset below).
        title = new TextView(host);
        title.setText("Settings");
        title.setTextColor(ThemeManager.text(host));
        title.setTextSize(26);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setPadding(pad, dp(10), pad, dp(2));
        root.addView(title);

        // search
        EditText search = new EditText(host);
        search.setHint("Search settings");
        search.setTextColor(ThemeManager.text(host));
        search.setHintTextColor(ThemeManager.text3(host));
        search.setTextSize(13.5f);
        search.setSingleLine(true);
        search.setBackground(ThemeManager.inputBg(host));
        search.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(pad, 0, pad, dp(4));
        root.addView(search, slp);

        scroll = new ScrollView(host);
        // 16dp of tail, on top of the dock's own clearance.
        //
        // This was 88dp, which was a guess at "48dp capsule + 8dp lift + the
        // system gesture inset" and overshot badly: the ABOUT / profile card
        // ended with a stretch of empty surface under it that read as a black
        // void below the last row. The dock is a floating overlay, not part of
        // this page's layout — it does not shorten the scroll area at all — so
        // the only thing this padding has to do is stop the final row from
        // butting into the capsule's top edge.
        scroll.setClipToPadding(false);
        scroll.setPadding(0, 0, 0, dp(16));
        // The glow at the end of a scroll is a system affordance, and on an OLED
        // black page it draws a grey band across the empty tail. A settings list
        // does not need to advertise that it has reached the bottom.
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        content = new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, dp(6), pad, 0);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        buildAllRows();

        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                filterRows(s.toString().trim().toLowerCase());
            }
        });
        return root;
    }

    private final List<View> searchTargets = new ArrayList<>();
    private final List<String> searchText = new ArrayList<>();

    private void filterRows(String q) {
        for (int i = 0; i < searchTargets.size(); i++) {
            View v = searchTargets.get(i);
            boolean show = q.isEmpty() || searchText.get(i).contains(q);
            v.setVisibility(show ? View.VISIBLE : View.GONE);
        }
    }

    private void refreshRows() {
        content.removeAllViews();
        searchTargets.clear();
        searchText.clear();
        buildAllRows();
    }

    private void buildAllRows() {
        builtAccent = accentOf();
        updatesSubView = null;
        updatesNewBadge = null;
        // ---------------- GENERAL ----------------
        section("GENERAL");
        row("Library", "Rescan device audio, pick a folder",
                R.drawable.tile_blue, R.drawable.ic_st_folder, view -> showLibraryDialog());
        // "Skip voice-note formats" and "Hide video files" are gone on purpose.
        // Both are now permanently on inside Scanner (see the constants there):
        // a music player that offers to list voice memos and MP4s is offering a
        // worse library, and asking the user to make that call was noise in a
        // section that only needs three rows.
        //
        // one row that does both jobs: the switch turns the filter on and off,
        // the "45 s" pill next to it opens the length picker. Previously this
        // was a switch plus a second row that only existed to be tapped.
        clipRow();

        // ---------------- APPEARANCE ----------------
        //
        // The Theme row is gone (Round V item 3). PulseT has one locked dark
        // OLED palette; the only appearance choice left is the accent, and the
        // artwork-tinted variant of it. A picker that offered Light/Glass/
        // System would be offering themes the app can no longer draw.
        section("APPEARANCE");
        row("Accent colour", prefs.accentName(),
                R.drawable.tile_pink, R.drawable.ic_st_palette, view -> showAccentDialog());

        // ---------------- PLAYER & AUDIO ----------------
        section("PLAYER & AUDIO");
        row("Crossfade", prefs.crossfadeSec() == 0 ? "Off" : prefs.crossfadeSec() + " s",
                R.drawable.tile_blue, R.drawable.ic_st_crossfade, view -> showCrossfadeDialog());
        switchRow("Gapless playback", "Join tracks without a gap",
                R.drawable.tile_blue, R.drawable.ic_st_link, prefs.gapless(),
                prefs::setGapless);
        switchRow("Skip silence", "Jump past long silent stretches",
                R.drawable.tile_yellow, R.drawable.ic_st_waveform, prefs.skipSilence(), on -> {
                    prefs.setSkipSilence(on);
                    PlayerService s = PlayerService.peek();
                    if (s != null) s.setSkipSilence(on);
                });
        switchRow("Resume on launch", "Start with the last track paused",
                R.drawable.tile_pink, R.drawable.ic_st_resume, prefs.resumeOnLaunch(),
                prefs::setResumeOnLaunch);
        switchRow("Pause when unplugged", "Stop when headphones disconnect",
                R.drawable.tile_orange, R.drawable.ic_st_plug, prefs.pauseOnUnplug(),
                prefs::setPauseOnUnplug);
        switchRow("Resume on Bluetooth / DAC connect",
                "Auto-resume playback on wireless or USB DAC connect",
                R.drawable.tile_blue, R.drawable.ic_bluetooth, prefs.resumeOnBtDac(),
                prefs::setResumeOnBtDac);
        row("ReplayGain", prefs.replayGainLabel(),
                R.drawable.tile_orange, R.drawable.ic_eq_limit,
                view -> showReplayGainDialog());
        row("External Stream Source", prefs.externalStreamHost(),
                R.drawable.tile_purple, R.drawable.ic_st_waveform,
                view -> showExternalStreamDialog());

        // ---------------- ONLINE & STORAGE ----------------
        section("ONLINE & STORAGE");
        row("Preferred Languages", prefs.preferredLanguagesLabel(),
                R.drawable.tile_green, R.drawable.ic_st_link,
                view -> showPreferredLanguagesDialog());
        row("Catalog Provider URL / Config", prefs.catalogProviderHost(),
                R.drawable.tile_blue, R.drawable.ic_st_link,
                view -> showCatalogProviderDialog());
        row("Streaming quality", prefs.streamQualityLabel(),
                R.drawable.tile_purple, R.drawable.ic_hq,
                view -> showStreamQualityDialog());
        row("Clear lyrics & artwork cache", cacheSizeSummary(),
                R.drawable.tile_yellow, R.drawable.ic_refresh,
                view -> clearCacheNow());

        // ---------------- BACKUP & RESTORE ----------------
        section("BACKUP & RESTORE");
        row("Export backup (.json)", "Choose a folder to save playlists, EQ & settings",
                R.drawable.tile_green, R.drawable.ic_download,
                view -> exportBackup());
        row("Import backup (.json)", "Choose any .json backup file to restore playlists, EQ & settings",
                R.drawable.tile_blue, R.drawable.ic_history,
                view -> importBackup());

        // ---------------- ABOUT ----------------
        section("ABOUT");

        // Updates and the credit row are ONE card.
        //
        // They were two loose blocks stacked on the canvas: a bare row, then a
        // panel with a different radius and a different fill, four dp apart. The
        // ABOUT section therefore ended with two objects that were about the same
        // product and looked like they came from two different screens. Grouping
        // them is also what PLAYER & AUDIO does — one card, rows inside, hairlines
        // between — so the last thing on the page now matches the rest of it.
        LinearLayout about = cardGroup();
        about.addView(updatesRow());
        about.addView(groupDivider());
        about.addView(debugLogsRow());
        about.addView(groupDivider());
        about.addView(aboutRow());

        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(4);
        content.addView(about, alp);
    }

    // The Updates sheet, its two pills and its ACTION_VIEW launcher went with
    // the OTA brief. Nothing called them: the row toasts instead, and dead
    // plumbing behind a live row is a trap for whoever greps for "Updates"
    // next and finds two behaviours, one of which cannot happen.

    // ------------------------------------------------------------------ row builders

    private void section(String label) {
        TextView t = new TextView(host);
        t.setText(label);
        t.setTextColor(accentOf());
        t.setTextSize(11.5f);
        t.setLetterSpacing(0.14f);
        t.setTypeface(Utils.font(host, Utils.JOST_MEDIUM));
        t.setPadding(dp(4), dp(20), dp(4), dp(8));
        content.addView(t);
        searchTargets.add(t);
        searchText.add(label.toLowerCase());
    }

    private interface RowAction { void onRow(View v); }
    private interface SwitchAction { void onToggle(boolean on); }

    /**
     * A 36dp badge's fill: the row's hue at 16% alpha over the card.
     *
     * 0x29 is 41/255 — 16% to the nearest step. It is applied to the colour's
     * own RGB rather than to white, so an amber badge is a pale amber and a
     * teal badge is a pale teal; a single neutral tint would make every row's
     * badge identical and the colour would stop carrying any meaning.
     */
    private int badgeTint(int rgb) {
        return (rgb & 0x00FFFFFF) | (0x29 << 24);
    }

    /**
     * The glyph inside the badge.
     *
     * Full-strength hue, lightened toward white so it stays legible on the 16%
     * wash: the raw swatch sits at roughly 60% luminance, which against a dark
     * card reads as a smudge at 18dp rather than as a drawn mark.
     */
    private int badgeIcon(int rgb) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        int lr = Math.min(255, r + (255 - r) * 35 / 100);
        int lg = Math.min(255, g + (255 - g) * 35 / 100);
        int lb = Math.min(255, b + (255 - b) * 35 / 100);
        return 0xFF000000 | (lr << 16) | (lg << 8) | lb;
    }

    private int tileColorFor(int tileRes) {
        switch (tileRes) {
            case R.drawable.tile_pink: return 0xFFF26FA0;
            case R.drawable.tile_green: return 0xFF3FBF6F;
            case R.drawable.tile_orange: return 0xFFFFA36C;
            case R.drawable.tile_purple: return 0xFFA78BFA;
            case R.drawable.tile_blue: return 0xFF4CC3F2;
            case R.drawable.tile_yellow: return 0xFFF5C542;
            case R.drawable.tile_slate: return 0xFF2A2930;
            default: return 0xFF3FBF6F;
        }
    }

    /**
     * The Updates row: uniform dark tile + live-accent subtitle (or Amber NEW
     * pill + "Update available: <name> — tap to open" when a newer release is
     * cached), wired to the native GitHub Releases OTA updater ({@link UpdateManager}).
     */
    private LinearLayout updatesRow() {
        LinearLayout row = badgeRow(0xFF1C1C23, 0xFFE4E4EC,
                R.drawable.ic_refresh,
                "Updates", "Check GitHub Releases for updates", true);

        TextView newBadge = new TextView(host);
        newBadge.setText("NEW");
        newBadge.setTextSize(10f);
        newBadge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        newBadge.setTextColor(0xFF0B0B0E);
        newBadge.setLetterSpacing(0.06f);
        newBadge.setGravity(Gravity.CENTER);
        newBadge.setIncludeFontPadding(false);
        newBadge.setPadding(dp(7), dp(3), dp(7), dp(3));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(999));
        badgeBg.setColor(0xFFF5A623);
        newBadge.setBackground(badgeBg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = dp(8);
        blp.rightMargin = dp(8);
        newBadge.setVisibility(View.GONE);
        row.addView(newBadge, blp);
        updatesNewBadge = newBadge;

        ImageView chev = new ImageView(host);
        chev.setImageResource(R.drawable.ic_chevron_left);
        chev.setRotation(180);
        chev.setColorFilter(ThemeManager.text3(host));
        row.addView(chev, new LinearLayout.LayoutParams(dp(16), dp(16)));
        row.setOnClickListener(v -> {
            UpdateManager.setOnUpToDateCallback(onUpdatesUpToDate);
            UpdateManager.checkForUpdates(host);
        });
        refreshUpdatesRow();
        return row;   // the caller owns the grouping now
    }

    private LinearLayout debugLogsRow() {
        LinearLayout row = badgeRow(0xFF1C1C23, 0xFFE4E4EC,
                R.drawable.ic_st_logs,
                "Save debug logs", "Export diagnostic playback & network logs", false);
        ImageView chev = new ImageView(host);
        chev.setImageResource(R.drawable.ic_chevron_left);
        chev.setRotation(180);
        chev.setColorFilter(ThemeManager.text3(host));
        row.addView(chev, new LinearLayout.LayoutParams(dp(16), dp(16)));
        row.setOnClickListener(v -> {
            if (host instanceof MainActivity) {
                ((MainActivity) host).launchSaveDebugLogsPicker();
            }
        });
        return row;
    }

    static String collectDebugLogReport(Context ctx, PlayerService svc) {
        StringBuilder sb = new StringBuilder();
        String ver = "1.2";
        String codename = "Brownie";
        try {
            ver = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
            codename = ctx.getString(R.string.codename);
        } catch (Exception ignored) { }

        OutputDevices out = OutputDevices.current(ctx);
        Track cur = svc == null ? null : svc.current();
        int sampleRateHz = 0;
        if (cur != null && cur.streamSampleRateHz > 0) {
            sampleRateHz = cur.streamSampleRateHz;
        } else if (WebAudioEngine.isActive() && WebAudioEngine.detectedSampleRateHz() > 0) {
            sampleRateHz = WebAudioEngine.detectedSampleRateHz();
        } else if (cur != null) {
            try {
                AudioInfo info = AudioInfo.read(ctx, cur);
                if (info != null && info.sampleRate > 0) sampleRateHz = info.sampleRate;
            } catch (Exception ignored) { }
        }
        if (sampleRateHz <= 0 && out != null && out.sampleRate > 0) {
            sampleRateHz = out.sampleRate;
        }
        String srText = sampleRateHz > 0 ? (sampleRateHz + " Hz") : "system default";
        String playerState;
        if (svc == null) {
            playerState = "unbound";
        } else if (cur == null) {
            playerState = "idle (no track)";
        } else {
            playerState = (svc.isCurrentlyPlaying() ? "playing" : "paused")
                    + " | " + (cur.isOnline ? "online" : "local")
                    + " | " + (cur.title == null ? "unknown" : cur.title)
                    + " [" + (svc.index() + 1) + "/" + svc.queueSnapshot().size() + "]";
        }

        sb.append("=== PulseT Diagnostic Log ===\n");
        sb.append("App: PulseT v").append(ver).append(' ').append(codename).append('\n');
        sb.append("Timestamp: ")
                .append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(new Date()))
                .append('\n');
        sb.append("Android OS: Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("Audio Output: ").append(out == null ? "unknown" : out.name);
        if (out != null && out.detail != null && !out.detail.isEmpty()) {
            sb.append(" (").append(out.detail).append(')');
        }
        sb.append('\n');
        sb.append("Sample Rate: ").append(srText).append('\n');
        sb.append("Player State: ").append(playerState).append('\n');
        sb.append("=============================\n\n");

        Process proc = null;
        try {
            proc = new ProcessBuilder("logcat", "-d", "-v", "time").start();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                int lines = 0;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                    lines++;
                    if (lines >= 4000) {
                        sb.append("... [truncated at 4000 lines] ...\n");
                        break;
                    }
                }
            }
            proc.waitFor();
        } catch (Exception e) {
            sb.append("[logcat unavailable: ")
                    .append(e.getClass().getSimpleName())
                    .append(": ").append(e.getMessage()).append("]\n");
        } finally {
            if (proc != null) proc.destroy();
        }
        return sb.toString();
    }

    private void refreshUpdatesRow() {
        if (updatesSubView == null) return;
        UpdateManager.ReleaseInfo cached = UpdateManager.getCachedUpdate(host);
        if (cached != null && UpdateManager.isNewerVersion(cached.tagName, versionName())) {
            String cachedName = cached.name.isEmpty() ? cached.tagName : cached.name;
            updatesSubView.setText("Update available: " + cachedName + " \u2014 tap to open");
            updatesSubView.setTextColor(0xFFF5A623);
            if (updatesNewBadge != null) updatesNewBadge.setVisibility(View.VISIBLE);
        } else {
            if (cached != null) UpdateManager.clearCache(host);
            updatesSubView.setText("Check GitHub Releases for updates");
            updatesSubView.setTextColor(accentOf());
            if (updatesNewBadge != null) updatesNewBadge.setVisibility(View.GONE);
        }
    }

    private void resetUpdatesRowToDefault() {
        if (updatesSubView != null) {
            updatesSubView.setText("Check GitHub Releases for updates");
            updatesSubView.setTextColor(ThemeManager.text2(host));
        }
        if (updatesNewBadge != null) {
            updatesNewBadge.setVisibility(View.GONE);
        }
    }

    /**
     * A settings row whose badge colours are given literally.
     *
     * <p>baseRow() derives its badge from the tile table, which is right for the
     * eleven rows sharing that vocabulary. This takes the colours outright, so one
     * row can sit a shade off the rest without an entry in a table nothing else
     * reads.
     */
    private LinearLayout badgeRow(int tileColor, int iconColor, int iconRes,
                                  String title, String sub) {
        return badgeRow(tileColor, iconColor, iconRes, title, sub, false);
    }

    /**
     * The same row, with its SUBTITLE able to carry the live accent.
     *
     * <p>The Updates row sits directly above the PulseT credit, whose first line
     * ("Now playing, everywhere.") is already accent-coloured. With a grey
     * second line above an accent one, the card read as two unrelated rows: one
     * finished, one still a placeholder. Tying the subtitle to the same colour as
     * the line below it makes the pairing deliberate — and it is the honest
     * reading of the row too, since the feature it announces is part of the same
     * product the credit names.
     *
     * <p>{@code accentSub} is a build-time decision, not a live binding, because
     * {@link #onThemeChanged()} throws the whole row tree away and rebuilds it —
     * so the colour is re-read on every accent change, and per-bind (the way
     * {@code TrackAdapter.liveAccent()} does it for list rows) would only be
     * belt-and-braces on a view that never outlives a single accent.
     */
    private LinearLayout badgeRow(int tileColor, int iconColor, int iconRes,
                                  String title, String sub, boolean accentSub) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(9), dp(6), dp(9));
        row.setBackground(ThemeManager.rowBg(host));
        row.setClickable(true);
        row.setFocusable(true);

        FrameLayout tile = new FrameLayout(host);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(BADGE_RADIUS_DP));
        g.setColor(tileColor);
        g.setStroke(Math.max(1, dp(1)), 0xFF282832);
        tile.setBackground(g);
        row.addView(tile, new LinearLayout.LayoutParams(
                dp(BADGE_SIZE_DP), dp(BADGE_SIZE_DP)));

        ImageView icon = new ImageView(host);
        icon.setImageResource(iconRes);
        icon.setColorFilter(iconColor);
        tile.addView(icon, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));

        LinearLayout texts = new LinearLayout(host);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        xlp.leftMargin = dp(13);
        row.addView(texts, xlp);

        TextView t = new TextView(host);
        t.setText(title);
        t.setTextColor(ThemeManager.text(host));
        t.setTextSize(14.5f);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);

        TextView s2 = new TextView(host);
        s2.setText(sub);
        s2.setTextColor(accentSub ? accentOf() : ThemeManager.text2(host));
        if (accentSub && "Updates".equals(title)) updatesSubView = s2;
        s2.setTextSize(11.5f);
        s2.setSingleLine(true);
        s2.setEllipsize(android.text.TextUtils.TruncateAt.END);
        s2.setPadding(0, dp(2), 0, 0);
        texts.addView(s2);

        row.setTag(t);
        searchTargets.add(row);
        searchText.add((title + " " + sub).toLowerCase());
        return row;
    }

    /**
     * A rounded card that groups rows, in the shape PLAYER & AUDIO uses.
     *
     * <h3>#141418, 18dp, 1dp #23232B</h3>
     * Materials reads as a card when it is a shade OFF the surface it sits on and
     * carries its own rim. #141418 is that shade against this page's #0E0E13 —
     * close enough that it never competes with the row content, far enough that
     * the grouping edge is visible without a shadow. The rim is deliberately the
     * dimmest line in the app: at #23232B it separates the card from the canvas
     * without drawing a box around the content.
     *
     * <p>Returns the inner column, so a caller adds rows and dividers to that and
     * the padding and clipping belong to the card.
     */
    private LinearLayout cardGroup() {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(18));
        g.setColor(0xFF141418);
        g.setStroke(Math.max(1, dp(1)), 0xFF23232B);
        card.setBackground(g);
        card.setClipToOutline(true);
        card.setPadding(dp(4), dp(4), dp(4), dp(4));
        return card;
    }

    /** A 1dp rule between grouped rows, inset to the badge column. */
    private View groupDivider() {
        View v = new View(host);
        v.setBackgroundColor(0xFF23232B);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.leftMargin = dp(60);       // badge 40 + 13 gap + 4 card pad: the text column
        lp.rightMargin = dp(8);
        v.setLayoutParams(lp);
        return v;
    }

    /** Badge geometry, stated once: 38dp square, 11dp radius. */
    /**
     * Badge geometry, stated once: 40dp square, 11dp radius.
     *
     * <p>38 -> 40 in the brand pass. The ABOUT card now stacks two badges
     * directly on top of each other — the indigo Updates tile and the white
     * PulseT tile — where every other badge in the app is seen one at a time.
     * Two 38dp tiles read as two different objects at slightly different
     * weights; at 40dp with the same 11dp radius they read as one column, which
     * is the whole point of grouping the rows.
     *
     * <p>The 11dp radius is deliberately not scaled with the side. Half the side
     * is a circle, and an 18dp glyph inside a circle has no straight edge to sit
     * against — the corner radius has to stay small enough to leave one.
     */
    static final int BADGE_SIZE_DP = 38;
    static final int BADGE_RADIUS_DP = 11;

    /** The white brand tile's corner radius, in dp, at badge size. */
    static final int BRAND_TILE_RADIUS_DP = 11;

    private View baseRow(int tileRes, int iconRes, String title, String sub) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(9), dp(6), dp(9));
        row.setBackground(ThemeManager.rowBg(host));
        row.setClickable(true);
        row.setFocusable(true);

        // 38dp dark rounded-square tile (#1C1C23 fill, 1dp #282832 border)
        // at an 11dp radius, holding an 18dp 1.8dp line-art glyph.
        FrameLayout tile = new FrameLayout(host);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(BADGE_RADIUS_DP));
        g.setColor(0xFF1C1C23);
        g.setStroke(Math.max(1, dp(1)), 0xFF282832);
        tile.setBackground(g);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                dp(BADGE_SIZE_DP), dp(BADGE_SIZE_DP));
        row.addView(tile, tlp);

        ImageView icon = new ImageView(host);
        icon.setImageResource(iconRes);
        icon.setColorFilter(iconRes == R.drawable.ic_st_palette ? accentOf() : 0xFFE4E4EC);
        tile.addView(icon, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));

        LinearLayout texts = new LinearLayout(host);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        xlp.leftMargin = dp(13);
        row.addView(texts, xlp);

        TextView t = new TextView(host);
        t.setText(title);
        t.setTextColor(ThemeManager.text(host));
        t.setTextSize(14.5f);
        // Round V item 5: row titles are bold. The subtitle underneath stays
        // regular weight, so the row reads as a headline and a caption rather
        // than as two lines of the same rank.
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);

        if (sub != null && !sub.isEmpty()) {
            TextView s = new TextView(host);
            s.setText(sub);
            s.setTextColor(ThemeManager.text2(host));
            s.setTextSize(11.5f);
            s.setSingleLine(true);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            s.setPadding(0, dp(2), 0, 0);
            texts.addView(s);
        }
        row.setTag(t);
        searchTargets.add(row);
        searchText.add((title + " " + (sub == null ? "" : sub)).toLowerCase());
        return row;
    }

    private void row(String title, String sub, int tileRes, int iconRes, RowAction action) {
        LinearLayout row = (LinearLayout) baseRow(tileRes, iconRes, title, sub);
        ImageView chev = new ImageView(host);
        chev.setImageResource(R.drawable.ic_chevron_left);
        chev.setRotation(180);
        chev.setColorFilter(ThemeManager.text3(host));
        row.addView(chev, new LinearLayout.LayoutParams(dp(16), dp(16)));
        row.setOnClickListener(v -> action.onRow(v));
        content.addView(row);
    }

    /** Short-clip filter: switch on the right, threshold pill opens the picker. */
    private void clipRow() {
        final int seconds = prefs.minClipSeconds();
        LinearLayout row = (LinearLayout) baseRow(R.drawable.tile_green, R.drawable.ic_st_timer,
                "Hide short clips", "Skip anything under " + seconds + " s");

        TextView length = new TextView(host);
        length.setText(seconds + " s");
        length.setTextSize(11.5f);
        length.setTypeface(Utils.font(host, Utils.JOST_MEDIUM));
        length.setTextColor(accentOf());
        length.setBackground(ThemeManager.rounded(host, 999f,
                AccentManager.withAlpha(accentOf(), 0x22), accentOf(), 1f));
        length.setPadding(dp(10), dp(5), dp(10), dp(5));
        length.setOnClickListener(v -> showClipLengthDialog());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        row.addView(length, lp);

        final boolean[] on = {prefs.hideShortClips()};
        TextView pill = new TextView(host);
        paintSwitch(pill, on[0]);
        row.addView(pill);
        row.setOnClickListener(v -> {
            on[0] = !on[0];
            paintSwitch(pill, on[0]);
            prefs.setHideShortClips(on[0]);
            // No toast: paintSwitch() above already flipped the control, which
            // is the confirmation. A toast on top of a switch that visibly moved
            // is pure noise.
        });
        content.addView(row);
    }

    private void switchRow(String title, String sub, int tileRes, int iconRes,
                           boolean initial, SwitchAction action) {
        LinearLayout row = (LinearLayout) baseRow(tileRes, iconRes, title, sub);
        final boolean[] state = {initial};
        TextView pill = new TextView(host);
        paintSwitch(pill, initial);
        row.addView(pill);
        row.setOnClickListener(v -> {
            state[0] = !state[0];
            paintSwitch(pill, state[0]);
            action.onToggle(state[0]);
        });
        content.addView(row);
    }

    /**
     * The compact dark-white pill toggle.
     *
     * 46 x 26dp at a 13dp radius, and deliberately NOT a Switch: a Material
     * thumb switch is 52dp wide with a 20dp knob and reads as a form control
     * from another app. This is a pill that says On or Off, which is the whole
     * state, and it is one tap to change either way.
     *
     * Off: #1E1E24 with #C4C4D0 text — present, legible, clearly not active.
     * On:  the live accent, with onAccent text so the label stays contrasting
     *      whatever swatch is selected (amber and mint both need dark text;
     *      lavender would too, and a white label would vanish on mint).
     */
    private void paintSwitch(TextView pill, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(13));
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                dp(46), dp(26));
        pill.setLayoutParams(lp);
        pill.setGravity(android.view.Gravity.CENTER);
        if (on) {
            g.setColor(accentOf());
            pill.setText("On");
            pill.setTextColor(ThemeManager.onAccent(host));
        } else {
            g.setColor(0xFF1E1E24);
            pill.setText("Off");
            pill.setTextColor(0xFFC4C4D0);
        }
        pill.setBackground(g);
        pill.setTextSize(11f);
        pill.setTypeface(Utils.font(host, Utils.JOST_MEDIUM), android.graphics.Typeface.BOLD);
    }

    /** Compact about block: one horizontal row, the credit is a real link. */
    private LinearLayout aboutRow() {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        // No fill and no radius of its own: it is a ROW of the grouped card now.
        // It only takes the row background so the press state still reads.
        card.setBackground(ThemeManager.rowBg(host));
        card.setPadding(dp(10), dp(11), dp(8), dp(11));

        // The brand tile, at exactly the geometry the Updates badge above it
        // uses: same 40dp box, same 11dp radius, same start edge. It was a 48dp
        // image in a 10dp-padded row, which put its left edge 4dp inside the
        // Updates badge's and made the two rows look misaligned by accident
        // rather than grouped on purpose.
        ImageView logo = new ImageView(host);
        logo.setImageResource(R.drawable.logo_tile_new);
        GradientDrawable tileBg = new GradientDrawable();
        tileBg.setCornerRadius(dp(BRAND_TILE_RADIUS_DP));
        // A crisp off-white (#F4F4F6) ground behind the vector, so the 11dp corner is CLIPPED.
        tileBg.setColor(0xFFF4F4F6);
        logo.setBackground(tileBg);
        logo.setClipToOutline(true);
        logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        LinearLayout.LayoutParams lglp = new LinearLayout.LayoutParams(
                dp(BADGE_SIZE_DP), dp(BADGE_SIZE_DP));
        // and aligned with the Updates badge, which sits inside a 6dp-inset row
        lglp.leftMargin = dp(2);
        card.addView(logo, lglp);

        LinearLayout col = new LinearLayout(host);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.leftMargin = dp(13);
        card.addView(col, colLp);

        TextView name = new TextView(host);
        name.setText("PulseT");
        name.setTextColor(ThemeManager.text(host));
        name.setTextSize(15);
        name.setTypeface(Utils.font(host, Utils.JOST_MEDIUM));
        col.addView(name);

        TextView ed = new TextView(host);
        ed.setText("Now playing, everywhere.");
        ed.setTextColor(accentOf());
        ed.setTextSize(11.5f);
        col.addView(ed);

        // The whole credit line reads as one tappable block: the studio name,
        // the edition and the author ("thetanmaygupta" in bold pure white).
        String creditLine = "PulseT \u00B7 " + host.getString(R.string.codename) + " "
                + versionName() + " \u00B7 made by thetanmaygupta";
        android.text.SpannableString creditSpan = new android.text.SpannableString(creditLine);
        int authorAt = creditLine.indexOf("thetanmaygupta");
        if (authorAt >= 0) {
            int authorEnd = authorAt + "thetanmaygupta".length();
            creditSpan.setSpan(new android.text.style.ForegroundColorSpan(Color.WHITE),
                    authorAt, authorEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            creditSpan.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    authorAt, authorEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        TextView made = new TextView(host);
        made.setText(creditSpan);
        made.setTextColor(ThemeManager.text2(host));
        made.setTextSize(11.5f);
        made.setPadding(0, dp(3), 0, 0);
        col.addView(made);

        // trailing chevron: the one affordance that says "this row goes somewhere"
        TextView chev = new TextView(host);
        chev.setText("\u203A");
        chev.setTextColor(ThemeManager.text3(host));
        chev.setTextSize(20);
        chev.setPadding(dp(8), 0, 0, 0);
        card.addView(chev);

        card.setOnClickListener(view -> openProfile());
        AnimHelper.attachPressScale(card);
        return card;
    }

    private void openProfile() {
        // A sub-screen inside pageSlot, not a new window: the dock stays put
        // and back pops it. MainActivity owns the stack.
        ((MainActivity) host).pushProfile();
    }

    private String versionName() {
        try {
            PackageInfo pi = host.getPackageManager()
                    .getPackageInfo(host.getPackageName(), 0);
            return pi.versionName;
        } catch (Exception e) {
            return "1.2";
        }
    }

    // ------------------------------------------------------------------ sheets
    //
    // Every dialog in Settings used to be an AlertDialog. On this app that is a
    // visible bug, not a style preference: Material's dialog is a #323234 slab
    // with 2dp corners floating over an OLED page, and every other surface the
    // user touches — the ••• sheet, the speed sheet, the queue — is a #16161B
    // panel with a 24dp top radius and a 1dp rim. A sharp grey box in the middle
    // of Settings read as a different application interrupting this one.
    //
    // These four helpers are the whole surface area of the replacement: a panel
    // (handle + title + optional body), a row-list variant, and a footer with
    // rounded Cancel / Apply pills. Everything below is assembled from them, so
    // there is one definition of what a Settings sheet looks like.

    /** The dialog currently on screen, so a second tap cannot stack two. */
    private AlertDialog sheet;

    /**
     * Builds the panel: handle, title, then whatever the caller adds.
     *
     * The panel is returned as a LinearLayout the caller keeps appending to; the
     * caller finishes with {@link #presentSheet(LinearLayout)}.
     */
    private LinearLayout sheetPanel(String title) {
        // The kit's panel, not a bare LinearLayout. A plain container cannot be
        // intercepted (see SheetKit.SheetPanel), so building one here meant
        // Settings sheets — Library, Accent colour, and the rest — silently had
        // no swipe-to-dismiss while every other sheet did.
        LinearLayout col = SheetKit.panel(host);
        col.setOrientation(LinearLayout.VERTICAL);

        // The surface, corners and rim come from SheetKit, so a Settings sheet
        // and a ••• sheet cannot drift apart. Only the inner padding is local.
        col.setBackground(SheetKit.surface(host));
        col.setPadding(dp(18), 0, dp(18), dp(20));

        // The kit's real handle: a 48dp touch target that brightens on press and
        // drives the drag. This used to be a hand-rolled 36x4 View inside a 22dp
        // FrameLayout — the same pill to look at, and untouchable. It also means
        // Settings sheets get the same centred pill geometry as every other
        // sheet instead of a locally re-derived one.
        col.addView(SheetKit.header(host, 0));

        TextView t = new TextView(host);
        t.setText(title);
        t.setTextSize(17f);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(0xFFFFFFFF);
        t.setIncludeFontPadding(false);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = dp(14);
        t.setLayoutParams(tlp);
        col.addView(t);
        return col;
    }

    /** A caption line inside a sheet. */
    private TextView sheetCaption(String text) {
        TextView t = new TextView(host);
        t.setText(text);
        t.setTextSize(12f);
        t.setTextColor(ThemeManager.text2(host));
        t.setIncludeFontPadding(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        t.setLayoutParams(lp);
        return t;
    }

    /**
     * A 48dp single-choice row: label, optional trailing value, accent check.
     *
     * Replaces AlertDialog's setSingleChoiceItems, whose rows are radio buttons
     * on a grey slab. Here the selection is the accent tick on the right, which
     * is the same vocabulary the rest of the app uses for "this one is on".
     */
    private LinearLayout sheetChoice(String label, boolean selected, Runnable onClick) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), 0, dp(10), 0);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        g.setColor(selected ? (accentOf() & 0x00FFFFFF) | 0x22 << 24 : Color.TRANSPARENT);
        row.setBackground(g);
        row.setClickable(true);

        TextView t = new TextView(host);
        t.setText(label);
        t.setTextSize(14.5f);
        t.setTextColor(selected ? accentOf() : 0xFFF5F5F7);
        if (selected) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (selected) {
            TextView tick = new TextView(host);
            tick.setText("\u2713");
            tick.setTextSize(15f);
            tick.setTextColor(accentOf());
            tick.setIncludeFontPadding(false);
            row.addView(tick);
        }
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    /**
     * The footer: a rounded Cancel and Apply, right-aligned.
     *
     * Cancel is a bordered transparent pill and Apply is the accent pill, so the
     * two never read as equally weighted. Both are 999dp-radius, matching the
     * pills in the rest of Settings.
     */
    private LinearLayout sheetFooter(String applyLabel, Runnable onApply) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        row.setLayoutParams(lp);

        TextView cancel = new TextView(host);
        cancel.setText("Cancel");
        cancel.setTextSize(13.5f);
        cancel.setTypeface(Utils.font(host, Utils.JOST_MEDIUM));
        cancel.setTextColor(0xFFD0D0D8);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(dp(18), 0, dp(18), 0);
        cancel.setBackground(ThemeManager.rounded(host, 999f, Color.TRANSPARENT,
                0x26FFFFFF, 1f));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        clp.rightMargin = dp(10);
        cancel.setLayoutParams(clp);
        cancel.setOnClickListener(v -> dismissSheet());
        row.addView(cancel);

        TextView apply = new TextView(host);
        apply.setText(applyLabel);
        apply.setTextSize(13.5f);
        apply.setTypeface(Utils.font(host, Utils.JOST_BOLD));
        apply.setTextColor(ThemeManager.onAccentFor(host, accentOf()));
        apply.setGravity(Gravity.CENTER);
        apply.setPadding(dp(20), 0, dp(20), 0);
        apply.setBackground(ThemeManager.rounded(host, 999f, accentOf(), 0, 0f));
        apply.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));
        apply.setOnClickListener(v -> {
            dismissSheet();
            if (onApply != null) onApply.run();
        });
        row.addView(apply);
        return row;
    }

    /**
     * Presents a finished panel as a bottom sheet.
     *
     * There is no flush flag any more. Every sheet is flush — the window owns
     * the bottom edge and the clearance is padding inside the panel — so a
     * parameter that could only ever be true was a second place for the rule to
     * be stated wrongly.
     */
    private void presentSheet(LinearLayout panel) {
        dismissSheet();
        final int token = ++sheetToken;
        sheet = SheetKit.show(host, panel, null, null, 0.88f, () -> {
            if (sheetToken == token) dismissSheet();
        });
    }

    /**
     * The one exit: programmatic close, the swipe gesture, and back all land
     * here. The field is cleared BEFORE the dismiss call so a dismiss() that
     * synchronously re-enters cannot see a stale dialog.
     */
    private void dismissSheet() {
        final android.app.AlertDialog d = sheet;
        sheet = null;
        if (d != null && d.isShowing()) d.dismiss();
    }

    // ------------------------------------------------------------------ dialogs

    private void showLibraryDialog() {
        final LinearLayout panel = sheetPanel("Library");
        panel.addView(sheetCaption("Where should PulseT look for audio?"));

        final String[] options = {
                "Rescan device audio",
                "Choose a folder\u2026",
                "Scan all device audio"};
        // A scan of the whole device is the slow one, so it is last and its
        // label says so; the other two are seconds.
        for (int i = 0; i < options.length; i++) {
            final int w = i;
            panel.addView(sheetChoice(options[i], false, () -> {
                dismissSheet();
                MainActivity m = (MainActivity) host;
                if (w == 0) m.runLibraryAction("rescan");
                else if (w == 1) m.runLibraryAction("pick_folder");
                else m.runLibraryAction("scan_all");
            }));
        }
        panel.addView(sheetFooter("Done", null));
        presentSheet(panel);
    }

    /**
     * The clip-length slider: 15 s to 320 s in 5-second steps.
     *
     * A slider rather than a list because the range is 61 values — a dialog
     * long enough to need its own scroll for a setting most people set once was
     * the wrong control. The live label above the track means the value is
     * readable while dragging, and the summary line underneath states the rule
     * in words ("Skip anything under 320 s") so the number is never ambiguous.
     */
    private void showClipLengthDialog() {
        final int min = Prefs.CLIP_MIN_SEC;
        final int max = Prefs.CLIP_MAX_SEC;
        final int step = Prefs.CLIP_STEP_SEC;

        final LinearLayout col = sheetPanel("Hide clips under");

        final TextView value = new TextView(host);
        value.setTextSize(28f);
        value.setTypeface(Utils.font(host, Utils.JOST_BOLD));
        value.setTextColor(accentOf());
        value.setIncludeFontPadding(false);
        value.setText(prefs.minClipSeconds() + " s");
        col.addView(value);

        final TextView summary = new TextView(host);
        summary.setTextSize(12f);
        summary.setTextColor(ThemeManager.text2(host));
        summary.setPadding(0, dp(4), 0, dp(14));
        summary.setText("Skip anything under " + prefs.minClipSeconds() + " s");
        col.addView(summary);

        final SeekBar bar = new SeekBar(host);
        // SeekBar is integer-only, so the slider counts STEPS and the value is
        // derived: step * seekbar progress + min. That keeps 5-second granularity
        // without a custom thumb or a floating-point adapter.
        final int steps = (max - min) / step;
        bar.setMax(steps);
        bar.setProgress(Math.round((prefs.minClipSeconds() - min) / (float) step));
        bar.setPadding(dp(4), dp(4), dp(4), dp(4));
        // the slider follows the accent like every other control in the app; a
        // default-blue SeekBar on an amber page is the giveaway that this used
        // to be a stock dialog
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(accentOf()));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(accentOf()));
        col.addView(bar);

        final int[] chosen = {prefs.minClipSeconds()};
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                chosen[0] = min + progress * step;
                value.setText(chosen[0] + " s");
                summary.setText("Skip anything under " + chosen[0] + " s");
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });

        // Apply commits the step and turns the switch on in the same tap: the
        // user opened the length picker, so they want the filter active, and a
        // second trip to flip the switch was the definition of a redundant step.
        col.addView(sheetFooter("Apply", () -> {
            prefs.setMinClipSeconds(chosen[0]);
            prefs.setHideShortClips(true);
            refreshRowsQuietly();
        }));
        presentSheet(col);
    }

    /**
     * Accent picker: five fixed swatches, then Dynamic (Album Art).
     *
     * "System (Material You)" is gone (item 1 of this round). A single-choice
     * list is used rather than a row of swatches because it shows the selected
     * state for the computed mode too, which a swatch cannot.
     */
    private void showAccentDialog() {
        final int checked = AccentManager.currentIndex(host);
        final LinearLayout panel = sheetPanel("Accent colour");
        panel.addView(sheetCaption("Every accent surface follows this choice."));

        // One row per option, each with a filled swatch dot in its own colour so
        // the names are decoration and the colour is the control. A single-choice
        // list of names was the old shape and it made the user translate
        // "Amber" into a colour in their head.
        for (int w = 0; w < AccentManager.ALL_NAMES.length; w++) {
            final int idx = w;
            boolean isDynamic = w >= AccentManager.COLORS.length;
            int swatch = isDynamic ? accentOf() : AccentManager.COLORS[w];
            panel.addView(sheetAccentRow(AccentManager.ALL_NAMES[w], swatch,
                    w == checked, isDynamic, () -> {
                dismissSheet();
                int fixed = AccentManager.COLORS.length;
                if (idx < fixed) {
                    // persists the ARGB int, not just the label, so every
                    // screen that resolves AccentManager picks it up
                    prefs.setAccent(idx);
                    ((MainActivity) host).repaintAll();
                    refreshRowsQuietly();
                } else {
                    AccentManager.saveMode(host, AccentManager.MODE_ALBUM_ART);
                    ((MainActivity) host).repaintAll();
                    refreshRowsQuietly();
                }
            }));
        }
        panel.addView(sheetFooter("Done", null));
        presentSheet(panel);
    }

    /**
     * One accent row: a swatch dot, the name, and the accent tick when current.
     *
     * Not a reuse of sheetChoice() because the swatch has to carry its own
     * colour — the whole point of an accent picker is that you choose with your
     * eyes, and a list of words with a tick beside one of them asks the reader
     * to remember what "Mint" looked like.
     */
    private LinearLayout sheetAccentRow(String name, int swatch, boolean selected,
                                        boolean dynamic, Runnable onClick) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), 0, dp(10), 0);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        g.setColor(selected ? ((accentOf() & 0x00FFFFFF) | (0x22 << 24)) : Color.TRANSPARENT);
        row.setBackground(g);
        row.setClickable(true);

        if (dynamic) {
            // the album-art mode has no single colour, so its swatch is the
            // accent half-clipped against a neutral: a dot split down the middle
            FrameLayout dot = new FrameLayout(host);
            dot.setLayoutParams(new LinearLayout.LayoutParams(dp(22), dp(22)));
            GradientDrawable half = new GradientDrawable();
            half.setShape(GradientDrawable.OVAL);
            half.setColor(accentOf());
            View a = new View(host);
            a.setBackground(half);
            dot.addView(a, new FrameLayout.LayoutParams(dp(22), dp(22)));
            View b = new View(host);
            GradientDrawable rest = new GradientDrawable();
            rest.setShape(GradientDrawable.OVAL);
            rest.setColor(0xFF3A3A44);
            b.setBackground(rest);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(11), dp(22));
            blp.leftMargin = dp(11);
            dot.addView(b, blp);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(22), dp(22));
            dlp.rightMargin = dp(12);
            row.addView(dot, dlp);
        } else {
            View dot = new View(host);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(swatch);
            dot.setBackground(dg);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(22), dp(22));
            dlp.rightMargin = dp(12);
            row.addView(dot, dlp);
        }

        TextView t = new TextView(host);
        t.setText(name);
        t.setTextSize(14.5f);
        t.setTextColor(selected ? accentOf() : 0xFFF5F5F7);
        if (selected) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        row.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (selected) {
            TextView tick = new TextView(host);
            tick.setText("\u2713");
            tick.setTextSize(15f);
            tick.setTextColor(accentOf());
            tick.setIncludeFontPadding(false);
            row.addView(tick);
        }
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    private void showSongInfo() {
        PlayerService s = PlayerService.peek();
        final Track t = s == null ? null : s.current();
        if (t == null) { toast("Nothing is playing"); return; }
        final AudioInfo[] info = {AudioInfo.cached(t)};
        final OutputDevices[] out = {OutputDevices.current(host)};
        final LinearLayout col = sheetPanel("Song info & stats");
        final TextView body = new TextView(host);
        body.setTextColor(ThemeManager.text2(host));
        body.setTextSize(12.5f);
        body.setTypeface(android.graphics.Typeface.MONOSPACE);
        body.setLineSpacing(dp(3), 1f);
        // the stats block is the one thing in Settings that can outgrow the
        // screen; a fixed bottom margin keeps the Close pill reachable
        col.addView(body);
        renderInfo(body, t, info[0], out[0], s);
        col.addView(sheetFooter("Close", null));
        presentSheet(col);
        // refine off the UI thread (reads the file when not cached yet).
        //
        // The row is written through a captured view, so the sheet may already be
        // dismissed by the time the read finishes — that is fine, the TextView is
        // still alive and simply is not on screen. What is NOT fine is running
        // the continuation after the Activity is finishing, so both ends of the
        // hand-off check it.
        new Thread(() -> {
            final AudioInfo read = AudioInfo.readCached(host, t);
            if (host.isFinishing()) return;
            host.runOnUiThread(() -> {
                if (host.isFinishing()) return;
                renderInfo(body, t, read,
                        OutputDevices.current(host), PlayerService.peek());
            });
        }).start();
    }

    private void renderInfo(TextView body, Track t, AudioInfo info,
                            OutputDevices out, PlayerService s) {
        StringBuilder b = new StringBuilder();
        b.append("Title     ").append(t.title).append('\n');
        b.append("Artist    ").append(t.artist.isEmpty() ? "\u2014" : t.artist).append('\n');
        b.append("Album     ").append(t.album.isEmpty() ? "\u2014" : t.album).append('\n');
        b.append("Codec     ").append(info == null || info.formatLabel().isEmpty()
                ? "\u2014" : info.formatLabel()).append('\n');
        b.append("Sample    ").append(info == null || info.sampleRateLabel().isEmpty()
                ? "device default" : info.sampleRateLabel()).append('\n');
        b.append("Depth     ").append(info != null && info.hasRealDepth()
                ? info.bitDepthLabel() : "n/a (lossy)").append('\n');
        b.append("Bitrate   ").append(info == null || info.bitrateLabel().isEmpty()
                ? "\u2014" : info.bitrateLabel()).append('\n');
        b.append("Channels  ").append(info == null || info.channelsLabel().isEmpty()
                ? "\u2014" : info.channelsLabel()).append('\n');
        b.append("Duration  ").append(Utils.fmtDuration(
                s != null && s.durationMs() > 0 ? s.durationMs() : t.durationMs)).append('\n');
        b.append("Output    ").append(out == null ? "\u2014" : out.name).append('\n');
        b.append("Route     ").append(out == null || out.detail.isEmpty()
                ? "\u2014" : out.detail);
        body.setText(b.toString());
    }

    private void showCrossfadeDialog() {
        final int[] values = {0, 3, 5, 8, 12};
        String[] labels = {"Off", "3 seconds", "5 seconds", "8 seconds", "12 seconds"};
        int checked = 0;
        for (int i = 0; i < values.length; i++) if (values[i] == prefs.crossfadeSec()) checked = i;
        final LinearLayout panel = sheetPanel("Crossfade");
        panel.addView(sheetCaption(
                "Overlap the end of one track with the start of the next."));
        for (int i = 0; i < labels.length; i++) {
            final int w = i;
            panel.addView(sheetChoice(labels[i], w == checked, () -> {
                dismissSheet();
                prefs.setCrossfade(values[w]);
                refreshRowsQuietly();
            }));
        }
        panel.addView(sheetFooter("Done", null));
        presentSheet(panel);
    }

    private void confirmReset() {
        final LinearLayout panel = sheetPanel("Reset player state?");
        final TextView body = new TextView(host);
        body.setText("Clears the saved queue, resume positions and timers. "
                + "Your files and settings stay untouched.");
        body.setTextSize(13f);
        body.setTextColor(ThemeManager.text2(host));
        body.setLineSpacing(dp(3), 1f);
        panel.addView(body);

        // "Reset" in the accent rather than a red: this app has no destructive
        // red anywhere else, and the thing being cleared is a resume point, not
        // anything the user cannot recreate by pressing play.
        panel.addView(sheetFooter("Reset", () -> {
            host.getSharedPreferences("pulset", Activity.MODE_PRIVATE).edit()
                    .remove("queue").remove("index").remove("position")
                    .remove("pos_key").remove("pos_value").apply();
            refreshRowsQuietly();
        }));
        presentSheet(panel);
    }

    private void showPreferredLanguagesDialog() {
        final LinearLayout panel = sheetPanel("Preferred Languages");
        final boolean isAuto = !Prefs.LANG_MODE_PINNED.equals(prefs.languageMode())
                || prefs.pinnedLanguages().isEmpty();
        final java.util.List<String> detected = prefs.detectedTopLanguages(5);
        final java.util.Map<String, Integer> scores = prefs.languageAffinityScores();

        StringBuilder cap = new StringBuilder();
        if (detected.isEmpty()) {
            cap.append("Using regional defaults (IN / en) until online listening history is recorded.");
        } else {
            cap.append("Detected from listening: ");
            for (int i = 0; i < detected.size(); i++) {
                String code = detected.get(i);
                int w = scores.containsKey(code) ? scores.get(code) : 0;
                if (i > 0) cap.append(", ");
                cap.append(Prefs.languageDisplayName(code)).append(" (").append(w).append(")");
            }
        }
        panel.addView(sheetCaption(cap.toString()));

        panel.addView(sheetChoice("Auto (Learned from listening)", isAuto, () -> {
            dismissSheet();
            prefs.setLanguageMode(Prefs.LANG_MODE_AUTO);
            refreshRowsQuietly();
        }));

        final java.util.List<String> pinned = new java.util.ArrayList<>(prefs.pinnedLanguages());
        android.widget.ScrollView sv = new android.widget.ScrollView(host);
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        for (final String code : Prefs.SUPPORTED_LANG_CODES) {
            boolean selected = !isAuto && pinned.contains(code);
            String label = "Pin: " + Prefs.languageDisplayName(code);
            list.addView(sheetChoice(label, selected, () -> {
                java.util.List<String> next = new java.util.ArrayList<>(prefs.pinnedLanguages());
                if (next.contains(code)) next.remove(code);
                else next.add(code);
                prefs.setPinnedLanguages(next);
                prefs.setLanguageMode(next.isEmpty()
                        ? Prefs.LANG_MODE_AUTO : Prefs.LANG_MODE_PINNED);
                dismissSheet();
                refreshRowsQuietly();
                showPreferredLanguagesDialog();
            }));
        }
        sv.addView(list);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(220));
        panel.addView(sv, svLp);

        if (prefs.totalLanguageAffinityScore() > 0) {
            panel.addView(sheetChoice("Reset learned weights", false, () -> {
                dismissSheet();
                prefs.resetLanguageAffinity();
                prefs.setLanguageMode(Prefs.LANG_MODE_AUTO);
                refreshRowsQuietly();
                android.widget.Toast.makeText(host, "Learned language weights reset",
                        android.widget.Toast.LENGTH_SHORT).show();
            }));
        }

        panel.addView(sheetFooter("Done", null));
        presentSheet(panel);
    }

    private void showCatalogProviderDialog() {
        final LinearLayout panel = sheetPanel("Catalog Provider URL / Config");
        panel.addView(sheetCaption(
                "Optional catalog API base URL, API key, and custom request headers. "
                        + "Leave blank to use the built-in open catalog (or enter a custom JSON/REST endpoint)."));

        final EditText urlInput = new EditText(host);
        urlInput.setHint("https://catalog.example.com/v1");
        urlInput.setText(prefs.catalogProviderUrl());
        urlInput.setTextColor(ThemeManager.text(host));
        urlInput.setHintTextColor(ThemeManager.text3(host));
        urlInput.setTextSize(13.5f);
        urlInput.setSingleLine(true);
        urlInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setBackground(ThemeManager.inputBg(host));
        urlInput.setPadding(dp(16), dp(11), dp(16), dp(11));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.bottomMargin = dp(8);
        panel.addView(urlInput, ilp);

        final EditText keyInput = new EditText(host);
        keyInput.setHint("Optional API Key");
        keyInput.setText(prefs.catalogApiKey());
        keyInput.setTextColor(ThemeManager.text(host));
        keyInput.setHintTextColor(ThemeManager.text3(host));
        keyInput.setTextSize(13.5f);
        keyInput.setSingleLine(true);
        keyInput.setBackground(ThemeManager.inputBg(host));
        keyInput.setPadding(dp(16), dp(11), dp(16), dp(11));
        panel.addView(keyInput, ilp);

        final EditText headersInput = new EditText(host);
        headersInput.setHint("Optional Headers (e.g. X-Custom: value)");
        headersInput.setText(prefs.catalogRequestHeaders());
        headersInput.setTextColor(ThemeManager.text(host));
        headersInput.setHintTextColor(ThemeManager.text3(host));
        headersInput.setTextSize(13.5f);
        headersInput.setMinLines(2);
        headersInput.setMaxLines(4);
        headersInput.setBackground(ThemeManager.inputBg(host));
        headersInput.setPadding(dp(16), dp(11), dp(16), dp(11));
        panel.addView(headersInput, ilp);

        if (!prefs.catalogProviderUrl().isEmpty() || !prefs.catalogApiKey().isEmpty()
                || !prefs.catalogRequestHeaders().isEmpty()) {
            panel.addView(sheetChoice("Reset to Built-in Open Catalog", false, () -> {
                dismissSheet();
                prefs.setCatalogProviderUrl("");
                prefs.setCatalogApiKey("");
                prefs.setCatalogRequestHeaders("");
                OnlineCatalogClient.setCatalogConfig("", "", "");
                refreshRowsQuietly();
            }));
        }

        panel.addView(sheetFooter("Save", () -> {
            String raw = urlInput.getText().toString().trim();
            if (!raw.isEmpty() && !raw.startsWith("http://") && !raw.startsWith("https://")) {
                raw = "https://" + raw;
            }
            String key = keyInput.getText().toString().trim();
            String hdr = headersInput.getText().toString().trim();
            prefs.setCatalogProviderUrl(raw);
            prefs.setCatalogApiKey(key);
            prefs.setCatalogRequestHeaders(hdr);
            OnlineCatalogClient.setCatalogConfig(raw, key, hdr);
            refreshRowsQuietly();
        }));
        presentSheet(panel);
        if (sheet != null && sheet.getWindow() != null) {
            sheet.getWindow().clearFlags(
                    android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            sheet.getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    private void showExternalStreamDialog() {
        final LinearLayout panel = sheetPanel("External Stream Source");
        panel.addView(sheetCaption(
                "Optional JSON resolver endpoint returning {\"url\", \"codec\", \"sampleRate\", \"bitrate\"} "
                        + "for high-bitrate playback with 5-band EQ. Leave blank for default WebAudioEngine."));

        final EditText input = new EditText(host);
        input.setHint("https://resolver.example.com/stream");
        input.setText(prefs.externalStreamSource());
        input.setTextColor(ThemeManager.text(host));
        input.setHintTextColor(ThemeManager.text3(host));
        input.setTextSize(13.5f);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        input.setBackground(ThemeManager.inputBg(host));
        input.setPadding(dp(16), dp(11), dp(16), dp(11));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.bottomMargin = dp(8);
        panel.addView(input, ilp);

        if (!prefs.externalStreamSource().isEmpty()) {
            panel.addView(sheetChoice("Turn Off (Use Default WebAudioEngine)", false, () -> {
                dismissSheet();
                prefs.setExternalStreamSource("");
                refreshRowsQuietly();
            }));
        }

        panel.addView(sheetFooter("Save", () -> {
            String raw = input.getText().toString().trim();
            if (!raw.isEmpty() && !raw.startsWith("http://") && !raw.startsWith("https://")) {
                raw = "https://" + raw;
            }
            prefs.setExternalStreamSource(raw);
            refreshRowsQuietly();
        }));
        presentSheet(panel);
        if (sheet != null && sheet.getWindow() != null) {
            sheet.getWindow().clearFlags(
                    android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            sheet.getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    private void showReplayGainDialog() {
        final String[] modes = {Prefs.RG_OFF, Prefs.RG_TRACK, Prefs.RG_ALBUM};
        final String[] labels = {"Off", "Track", "Album"};
        String cur = prefs.replayGainMode();
        final LinearLayout panel = sheetPanel("ReplayGain");
        panel.addView(sheetCaption(
                "Normalize loudness using REPLAYGAIN_TRACK_GAIN / REPLAYGAIN_ALBUM_GAIN "
                        + "tags or perceptual leveling."));
        for (int i = 0; i < modes.length; i++) {
            final String mode = modes[i];
            panel.addView(sheetChoice(labels[i], mode.equals(cur), () -> {
                dismissSheet();
                prefs.setReplayGainMode(mode);
                PlayerService s = PlayerService.peek();
                if (s != null) s.setReplayGainMode(mode);
                refreshRowsQuietly();
            }));
        }
        panel.addView(sheetFooter("Done", null));
        presentSheet(panel);
    }

    private void showStreamQualityDialog() {
        final String[] modes = {Prefs.QUALITY_AUTO, Prefs.QUALITY_HIGH, Prefs.QUALITY_DATA_SAVER};
        final String[] labels = {"Auto", "High", "Data Saver"};
        String cur = prefs.streamQuality();
        final LinearLayout panel = sheetPanel("Streaming quality");
        panel.addView(sheetCaption("Preferred bitrate profile for online streams."));
        for (int i = 0; i < modes.length; i++) {
            final String q = modes[i];
            panel.addView(sheetChoice(labels[i], q.equals(cur), () -> {
                dismissSheet();
                prefs.setStreamQuality(q);
                WebAudioEngine.setStreamQuality(q);
                refreshRowsQuietly();
            }));
        }
        panel.addView(sheetFooter("Done", null));
        presentSheet(panel);
    }

    private String cacheSizeSummary() {
        long bytes = dirSizeBytes(host.getCacheDir());
        return formatCacheSize(bytes) + " cached";
    }

    static String formatCacheSize(long bytes) {
        if (bytes <= 0L) return "0 KB";
        if (bytes < 1024L * 1024L) {
            long kb = Math.max(1L, Math.round(bytes / 1024.0));
            return kb + " KB";
        }
        double mb = bytes / (1024.0 * 1024.0);
        return String.format(java.util.Locale.US, "%.1f MB", mb);
    }

    private static long dirSizeBytes(java.io.File dir) {
        if (dir == null || !dir.exists()) return 0L;
        if (dir.isFile()) return dir.length();
        long total = 0L;
        java.io.File[] children = dir.listFiles();
        if (children == null) return 0L;
        for (java.io.File child : children) {
            total += dirSizeBytes(child);
        }
        return total;
    }

    private static void clearCacheDirectory(java.io.File dir) {
        if (dir == null || !dir.exists()) return;
        java.io.File[] children = dir.listFiles();
        if (children == null) return;
        for (java.io.File child : children) {
            String lower = child.getName().toLowerCase(java.util.Locale.US);
            if (lower.contains("webview") || lower.contains("chromium")) {
                continue;
            }
            deleteRecursive(child);
        }
    }

    private static void deleteRecursive(java.io.File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            java.io.File[] children = f.listFiles();
            if (children != null) {
                for (java.io.File c : children) deleteRecursive(c);
            }
        }
        try { f.delete(); } catch (Exception ignored) { }
    }

    private void clearCacheNow() {
        AlbumArtHelper.clearMemoryCaches();
        new Thread(() -> {
            clearCacheDirectory(host.getCacheDir());
            if (host.isFinishing() || destroyed) return;
            host.runOnUiThread(() -> {
                if (host.isFinishing() || destroyed) return;
                refreshRowsQuietly();
                toast("Cleared lyrics & artwork cache");
            });
        }).start();
    }

    private void exportBackup() {
        if (host instanceof MainActivity) {
            ((MainActivity) host).launchExportBackupPicker();
            return;
        }
        new Thread(() -> {
            BackupManager.Result res = BackupManager.exportToDownloads(host);
            if (host.isFinishing() || destroyed) return;
            host.runOnUiThread(() -> {
                if (host.isFinishing() || destroyed) return;
                toast(res.message);
            });
        }).start();
    }

    private void importBackup() {
        if (host instanceof MainActivity) {
            ((MainActivity) host).launchImportBackupPicker();
            return;
        }
        new Thread(() -> {
            BackupManager.Result res = BackupManager.importFromDownloads(host);
            if (host.isFinishing() || destroyed) return;
            host.runOnUiThread(() -> {
                if (host.isFinishing() || destroyed) return;
                toast(res.message);
                if (res.ok) {
                    if (host instanceof MainActivity) {
                        ((MainActivity) host).repaintAll();
                    }
                    refreshRowsQuietly();
                }
            });
        }).start();
    }

    // ------------------------------------------------------------------ live theme

    /**
     * Rebuilds every row against the current theme, in place.
     *
     * Called by {@link MainActivity#repaintAll()} after the theme or accent
     * changed. The row tree is thrown away and rebuilt rather than recoloured
     * view by view: the rows are cheap to build, and a per-view repaint is the
     * kind of code that silently misses the one control nobody remembered.
     */
    void onThemeChanged() {
        if (content == null) return;
        int y = scroll == null ? 0 : scroll.getScrollY();
        content.removeAllViews();
        searchTargets.clear();
        searchText.clear();
        buildAllRows();
        if (scroll != null) scroll.scrollTo(0, y);
        view.setBackgroundColor(ThemeManager.bg(host));
    }

    /** Repaints after a setting changed without a theme change. */
    private void refreshRowsQuietly() {
        if (building) return;
        onThemeChanged();
    }

    private FrameLayout iconCircle(int iconRes) {
        FrameLayout f = new FrameLayout(host);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0x22FFFFFF);
        g.setStroke(dp(1), 0x1AFFFFFF);
        f.setBackground(g);
        ImageView ic = new ImageView(host);
        ic.setImageResource(iconRes);
        ic.setColorFilter(Color.WHITE);
        f.addView(ic, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        return f;
    }

    private void toast(String s) { Toast.makeText(host, s, Toast.LENGTH_SHORT).show(); }

    /** The live accent, resolved once per call. */
    private int accentOf() { return AccentManager.getAccentColor(host); }
}
