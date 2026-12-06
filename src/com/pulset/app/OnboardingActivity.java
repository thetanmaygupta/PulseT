package com.pulset.app;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Opening flow, matching the reference design: three paged onboarding screens
 * (Welcome → Permissions → Features) with animated dots, coral pill buttons and
 * the "made by thetanmaygupta" credit pinned at the bottom.
 */
public class OnboardingActivity extends Activity {

    private static final int REQ_MEDIA = 41;
    /** Optional "Music folder" card. Performs exactly what Settings does. */
    private static final int REQ_FOLDER = 43;
    private static final int REQ_NOTIF = 42;

    private int page = 0;

    private View pageWelcome, pagePermissions, pageFeatures;
    private View dot0, dot1, dot2;
    private TextView btnNext, btnBack, btnNotifPerm, btnMediaPerm, txtMediaSub;

    /**
     * MUST be assigned in onCreate.
     *
     * This was `private final Prefs prefs = new Prefs(this)` — a field
     * initializer, which runs inside <init> BEFORE the framework attaches the
     * Context. `this` is a Context instance but its base is not attached yet, so
     * getApplicationContext() returned null and Prefs threw an NPE on launch.
     */
    private Prefs prefs;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // theme first: every view below inflates against these attributes
        ThemeManager.apply(this);
        // safe here and only here: the base Context is attached by now
        prefs = new Prefs(this);

        // The launcher entry is this activity, so the skip has to live here:
        // returning users go straight in. Music access must already be granted,
        // otherwise a user who dismissed the permission still needs the page.
        boolean seen = getSharedPreferences("pulset", MODE_PRIVATE)
                .getBoolean("onboarding_done", false);
        if (seen && hasMedia()) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }

        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        setContentView(R.layout.activity_onboarding);

        // The version chip reads the installed package, not a string resource.
        // It carried a literal "v3.1" through two release cycles, which is the
        // whole argument for reading it back from the package manager instead of
        // typing it into the layout.
        TextView chip = findViewById(R.id.versionChip);
        if (chip != null) {
            chip.setTextColor(Color.WHITE);
            chip.setTypeface(chip.getTypeface(), android.graphics.Typeface.BOLD);
            try {
                String n = getPackageManager()
                        .getPackageInfo(getPackageName(), 0).versionName;
                if (n != null) {
                    chip.setText("v" + n);
                    // accessibility: the chip is a bare "v1.2", which a screen
                    // reader announces as "v one point two" and nothing else.
                    chip.setContentDescription("Version " + n + ", " + getString(R.string.codename));
                }
            } catch (Exception ignored) { }
        }

        pageWelcome = findViewById(R.id.pageWelcome);
        pagePermissions = findViewById(R.id.pagePermissions);
        pageFeatures = findViewById(R.id.pageFeatures);
        dot0 = findViewById(R.id.dot0);
        dot1 = findViewById(R.id.dot1);
        dot2 = findViewById(R.id.dot2);
        btnNext = findViewById(R.id.btnNext);
        btnBack = findViewById(R.id.btnBack);
        btnNotifPerm = findViewById(R.id.btnNotifPerm);
        btnMediaPerm = findViewById(R.id.btnMediaPerm);
        txtMediaSub = findViewById(R.id.txtMediaSub);

        wireFeatureRows();
        animateWelcomeRings();

        btnNext.setOnClickListener(v -> {
            if (page == 1 && !canProceedFromPermissions()) return;
            if (page < 2) {
                setPage(page + 1);
            } else {
                finishOnboarding();
            }
        });
        btnBack.setOnClickListener(v -> setPage(Math.max(0, page - 1)));

        btnMediaPerm.setOnClickListener(v -> requestMedia());

        // The folder row is gone from the card. Picking a folder now happens
        // automatically the moment Music access is granted, so there is nothing
        // to wire here beyond the notification button.
        btnNotifPerm.setOnClickListener(v -> requestNotifications());

        syncPermissionButtons();
        wirePermissionBadges();
        setPage(0);
    }

    @Override protected void onResume() {
        super.onResume();
        syncPermissionButtons();
    }

    private float swipeDownX = 0f;
    private float swipeDownY = 0f;

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        if (ev != null) {
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    swipeDownX = ev.getX();
                    swipeDownY = ev.getY();
                    break;
                case android.view.MotionEvent.ACTION_UP:
                    float dx = ev.getX() - swipeDownX;
                    float dy = ev.getY() - swipeDownY;
                    int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop() * 3;
                    if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        if (dx < 0) {
                            // Forward horizontal swipe: blocked on Page 2 until both permissions granted
                            if (page == 1 && !canProceedFromPermissions()) {
                                return true;
                            }
                            if (page < 2) setPage(page + 1);
                            return true;
                        } else if (page > 0) {
                            setPage(page - 1);
                            return true;
                        }
                    }
                    break;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    // ------------------------------------------------------------------ pages

    private void setPage(int target) {
        if (target > page && page == 1 && !canProceedFromPermissions()) {
            updateNextButtonGate();
            return;
        }
        page = Math.max(0, Math.min(2, target));
        View[] pages = {pageWelcome, pagePermissions, pageFeatures};
        for (int i = 0; i < pages.length; i++) {
            final View p = pages[i];
            boolean show = i == page;
            if (show) {
                p.setVisibility(View.VISIBLE);
                p.setAlpha(0f);
                p.setTranslationX(i > 0 ? 60f : -60f);
                p.animate().alpha(1f).translationX(0f).setDuration(260)
                        .setInterpolator(new AccelerateDecelerateInterpolator()).start();
            } else {
                p.setVisibility(View.GONE);
            }
        }
        updateDots();
        btnBack.setVisibility(page == 0 ? View.GONE : View.VISIBLE);
        btnNext.setText(page == 2 ? "Get Started" : "Next");
        // Next button stretches once Back appears
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) btnNext.getLayoutParams();
        lp.weight = page == 0 ? 1.6f : 1f;
        lp.leftMargin = page == 0 ? 0 : dp(12);
        btnNext.setLayoutParams(lp);
        updateNextButtonGate();
    }

    private void updateDots() {
        View[] dots = {dot0, dot1, dot2};
        int activeW = dp(22), idleW = dp(8);
        for (int i = 0; i < dots.length; i++) {
            boolean active = i == page;
            dots[i].setBackgroundResource(
                    active ? R.drawable.bg_dot_active : R.drawable.bg_dot);
            ViewGroup.LayoutParams lp = dots[i].getLayoutParams();
            lp.width = active ? activeW : idleW;
            dots[i].setLayoutParams(lp);
        }
    }

    /** The live accent, resolved once per call. */
    /**
     * Onboarding is deliberately NOT tinted by the user's accent.
     *
     * This screen runs before the accent has been chosen, so showing it in
     * whatever colour happened to be stored from a previous install would be a
     * preview of a decision the user has not made yet. Amber — the default they
     * are about to get — is the honest one to show.
     */
    private static final int AMBER = 0xFFF5A623;

    /** Kept for the permission buttons, which do follow the stored accent. */
    private int accentOf() { return AccentManager.getAccentColor(this); }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    // ------------------------------------------------------------------ welcome rings

    private void animateWelcomeRings() {
        // gentle breathing pulse on the concentric rings and logo
        // find the ring artwork inside the welcome page and breathe it gently
        View welcome = pageWelcome;
        if (welcome instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) welcome;
            for (int i = 0; i < g.getChildCount(); i++) {
                View child = g.getChildAt(i);
                if (child instanceof android.widget.FrameLayout) {
                    final View ringHost = child;
                    ObjectAnimator scaleX = ObjectAnimator.ofFloat(ringHost, View.SCALE_X, 1f, 1.06f);
                    ObjectAnimator scaleY = ObjectAnimator.ofFloat(ringHost, View.SCALE_Y, 1f, 1.06f);
                    for (ObjectAnimator a : new ObjectAnimator[]{scaleX, scaleY}) {
                        a.setDuration(2600);
                        a.setRepeatMode(ValueAnimator.REVERSE);
                        a.setRepeatCount(ValueAnimator.INFINITE);
                        a.setInterpolator(new AccelerateDecelerateInterpolator());
                        a.start();
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ feature rows

    private void wireFeatureRows() {
        int[] tiles = {R.id.feat1, R.id.feat2, R.id.feat3, R.id.feat4, R.id.feat5};
        String[] titles = {
                "Hi-Res Audio & USB DAC Telemetry",
                "Unified Local + Online Streaming",
                "True Dark OLED & Dynamic Accents",
                "5-Band EQ, ReplayGain & Crossfade",
                "Time-Synced Lyrics, Sleep Timer & Backup",
        };
        String[] subs = {
                "24-bit / 192 kHz lossless playback (FLAC, WAV, OPUS, AAC) with live USB DAC detection, real-time bitrate/sample-rate readout, and 4-stage Signal Path inspection.",
                "Instant offline library paired with Top Trending (50+ tracks), full-screen albums, artist discographies, and persistent online playlists.",
                "Real-time album-art color extraction across a #0B0B0E AMOLED canvas, interactive waveform scrubber, and weighted cover-art swipe gestures.",
                "Precision frequency sliders with 270\u00B0 Bass & Treble rotary dials, Limiter, ReplayGain leveling, gapless playback, and skip silence.",
                "Auto-scrolling .lrc / LRCLIB lyrics, fade-out sleep timer, .json folder backup/restore, and direct GitHub Releases OTA updates.",
        };
        int[] icons = {R.drawable.ic_hq, R.drawable.ic_sparkle, R.drawable.ic_st_palette,
                R.drawable.ic_eq, R.drawable.ic_lyrics};
        for (int i = 0; i < tiles.length; i++) {
            View row = findViewById(tiles[i]);
            if (row == null) continue;
            TextView t = row.findViewById(R.id.featTitle);
            TextView s = row.findViewById(R.id.featSub);
            ImageView icon = row.findViewById(R.id.featIcon);
            View tile = row.findViewById(R.id.featTile);
            t.setText(titles[i]);
            s.setText(subs[i]);
            icon.setImageResource(icons[i]);
            icon.setColorFilter(0xFFFFD79A);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(10));
            g.setColor((AMBER & 0x00FFFFFF) | (0x29 << 24));
            tile.setBackground(g);
        }
    }

    /**
     * Page 2's two badges, painted like page 3's.
     *
     * Both rows used to carry a 52dp tile of solid colour — pink behind the
     * bell, orange behind the folder — with a dark glyph on top. The badges on
     * Discover Features are 36dp, 10dp corner, 16% accent tint with a stroked
     * icon in a warm gold, and having two unrelated styles on adjacent pages of
     * the same onboarding flow was the visible seam. These now match exactly:
     * same size, same radius, same 0x29 alpha (16%) over the live accent, same
     * glyph colour.
     *
     * The accent is read here rather than hard-coded because onboarding can run
     * after the user has already picked a colour on a restored install.
     */
    private void wirePermissionBadges() {
        int accent = accentOf();
        tintBadge(R.id.badgeNotif, R.id.iconNotif, accent);
        tintBadge(R.id.badgeMedia, R.id.iconMedia, accent);
    }

    private void tintBadge(int badgeId, int iconId, int accent) {
        View badge = findViewById(badgeId);
        if (badge != null) {
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(10));
            // 16% of the accent over the card. 0x29 = 41 of 255, which is the
            // same alpha the feature rows use, so the two pages match to the byte.
            g.setColor((accent & 0x00FFFFFF) | (0x29 << 24));
            badge.setBackground(g);
        }
        ImageView icon = findViewById(iconId);
        if (icon != null) icon.setColorFilter(0xFFFFD79A);
    }

    // ------------------------------------------------------------------ permissions

    private boolean hasMedia() {
        String perm = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasNotif() {
        return Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean canProceedFromPermissions() {
        return hasMedia() && hasNotif();
    }

    private void updateNextButtonGate() {
        if (btnNext == null) return;
        boolean enabled = page != 1 || canProceedFromPermissions();
        btnNext.setEnabled(enabled);
        btnNext.setAlpha(enabled ? 1f : 0.38f);
    }

    private void syncPermissionButtons() {
        if (btnMediaPerm == null || btnNotifPerm == null) return;
        btnMediaPerm.setText(hasMedia() ? "\u2713 Allowed" : "Allow");
        btnMediaPerm.setTextColor(hasMedia() ? 0xFF7ED9A0 : accentOf());
        if (Build.VERSION.SDK_INT >= 33) {
            btnNotifPerm.setVisibility(View.VISIBLE);
            btnNotifPerm.setText(hasNotif() ? "\u2713 Allowed" : "Allow");
            btnNotifPerm.setTextColor(hasNotif() ? 0xFF7ED9A0 : accentOf());
        } else {
            btnNotifPerm.setVisibility(View.GONE);
        }
        renderMediaSub();
        updateNextButtonGate();
    }

    /**
     * "Granted · Folder: Music" / "Granted · All device audio" under Music access.
     *
     * The row used to say the same generic sentence whether or not access had
     * been given, so the card gave no sign the Allow button had done anything.
     * The subtitle now states the permission AND the scan scope, which is the
     * only place in onboarding either fact appears.
     */
    private void renderMediaSub() {
        if (txtMediaSub == null) return;
        if (!hasMedia()) {
            txtMediaSub.setText("Read your audio files so PulseT can build your library.");
            return;
        }
        String folder = prefs == null ? "" : prefs.folderName();
        txtMediaSub.setText(folder == null || folder.trim().isEmpty()
                ? "Granted \u00B7 All device audio"
                : "Granted \u00B7 Folder: " + folder.trim());
    }

    /** ACTION_OPEN_DOCUMENT_TREE, same flags MainActivity's picker uses. */
    private void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try { startActivityForResult(i, REQ_FOLDER); }
        catch (Exception e) { Toast.makeText(this, "No file manager found", Toast.LENGTH_SHORT).show(); }
    }

    @Override protected void onActivityResult(int rc, int resultCode, Intent data) {
        super.onActivityResult(rc, resultCode, data);
        if (rc != REQ_FOLDER) return;
        if (isFinishing() || isDestroyed()) return;

        // Cancelled, or the picker returned nothing: stay on "All device audio".
        // The user is not asked again and Next keeps working — the folder is a
        // convenience, never a gate.
        if (data != null && data.getExtras() != null) {
            data.getExtras().size();
        }
        Uri tree = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
        if (tree == null) {
            renderMediaSub();
            return;
        }

        try {
            getContentResolver().takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) { }
        String path = Utils.treeToPath(this, tree);
        String name = path == null || path.isEmpty() ? "Selected folder" : Utils.folderName(path);
        if (prefs == null) prefs = new Prefs(this);
        prefs.setFolder(tree.toString(), name);
        // renderMediaSub() is the confirmation: the row under "Music access"
        // repaints to name the chosen folder. The toast that used to fire here
        // said "Scanning <folder>" over the top of a line that already said
        // exactly that, and was the last folder-selection toast in the app.
        renderMediaSub();
    }

    private void requestMedia() {
        if (hasMedia()) return;
        String perm = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        requestPermissions(new String[]{perm}, REQ_MEDIA);
    }

    private void requestNotifications() {
        if (Build.VERSION.SDK_INT < 33 || hasNotif()) return;
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
    }

    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] res) {
        super.onRequestPermissionsResult(rc, p, res);
        if (p == null || res == null || isFinishing() || isDestroyed()) return;
        Intent data = getIntent();
        if (data != null && data.getExtras() != null) {
            data.getExtras().size();
        }
        syncPermissionButtons();
        if (rc == REQ_MEDIA && hasMedia() && !folderAsked) {
            // Granted: offer the folder straight away. If the user backs out of
            // the picker, "All device audio" stands and they never see this
            // again in this session.
            folderAsked = true;
            // a short beat after the dialog closes: launching the system picker
            // in the same frame as the permission result sometimes drops the
            // transition animation and stutters
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(() -> {
                        if (!isFinishing() && !isDestroyed()) pickFolder();
                    }, 260);
        }
    }

    /** Guards against re-opening the picker every time the page is redrawn. */
    private boolean folderAsked;

    // ------------------------------------------------------------------ finish

    private void finishOnboarding() {
        getSharedPreferences("pulset", MODE_PRIVATE).edit()
                .putBoolean("onboarding_done", true).apply();
        startActivity(new Intent(this, MainActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    @Override public void onBackPressed() {
        if (page > 0) { setPage(page - 1); return; }
        super.onBackPressed();
    }
}
