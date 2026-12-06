package com.pulset.app;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full-screen Dark OLED (#0B0B0E) online artist page overlaying MainActivity
 * above the mini-player and bottom navigation bar. Displays an artist header,
 * "TOP SONGS" vertical track list, and "ALBUMS" horizontal carousel powered by
 * {@link OnlineCatalogClient#searchSongs(String)} and
 * {@link OnlineCatalogClient#searchAlbums(String)}.
 */
public class ArtistPage extends Page {

    private static final int OLED_BG = 0xFF0B0B0E;
    private static final int OLED_INK = 0xFF0B0B0E;
    private static final int AMBER = 0xFFF5A623;

    private static final ExecutorService LOAD_POOL =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "pulset-artist-load");
                t.setDaemon(true);
                return t;
            });

    private final String artistName;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ArrayList<Track> topSongs = new ArrayList<>();
    private final ArrayList<OnlineCatalogClient.AlbumCard> albums = new ArrayList<>();

    private LinearLayout topBar;
    private TextView badgeLabel;
    private ScrollView scrollView;
    private LinearLayout contentCol;
    private ImageView avatarImg;
    private ImageView avatarFallback;
    private TextView subtitleView;
    private ProgressBar loadingSpinner;
    private TextView statusView;
    private TextView playAllBtn;
    private TextView shuffleBtn;
    private TextView songsHeading;
    private LinearLayout songsContainer;
    private TextView albumsHeading;
    private HorizontalScrollView albumsScroll;
    private LinearLayout albumsRow;
    private boolean destroyed = false;
    private final AccentManager.AccentListener accentListener = color -> ui.post(this::onThemeChanged);

    ArtistPage(String artistName) {
        super(-1);
        this.artistName = artistName == null ? "" : artistName.trim();
    }

    @Override void onCreate(Activity host) {
        this.host = host;

        LinearLayout root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(OLED_BG);
        root.setClickable(true);
        root.setFocusable(true);

        // Top bar: ← back button + ONLINE ARTIST label
        topBar = new LinearLayout(host);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(4), dp(8), dp(16), dp(6));
        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ImageView backBtn = new ImageView(host);
        backBtn.setImageResource(R.drawable.ic_chevron_left);
        backBtn.setColorFilter(0xFFFFFFFF);
        backBtn.setPadding(dp(14), dp(12), dp(14), dp(12));
        backBtn.setClickable(true);
        backBtn.setFocusable(true);
        backBtn.setOnClickListener(v -> {
            if (host instanceof MainActivity) ((MainActivity) host).popPage();
        });
        topBar.addView(backBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        int acc = AccentManager.getAccentColor(host);
        badgeLabel = new TextView(host);
        badgeLabel.setText("ONLINE ARTIST");
        badgeLabel.setTextColor(acc);
        badgeLabel.setTypeface(Typeface.DEFAULT_BOLD);
        badgeLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        badgeLabel.setLetterSpacing(0.14f);
        topBar.addView(badgeLabel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scrollView = new ScrollView(host);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        contentCol = new LinearLayout(host);
        contentCol.setOrientation(LinearLayout.VERTICAL);
        contentCol.setPadding(dp(16), dp(8), dp(16), dp(24));
        scrollView.addView(contentCol, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        buildHeader();

        songsHeading = makeSectionHeading("TOP SONGS");
        songsHeading.setVisibility(View.GONE);
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shLp.topMargin = dp(20);
        shLp.bottomMargin = dp(8);
        contentCol.addView(songsHeading, shLp);

        songsContainer = new LinearLayout(host);
        songsContainer.setOrientation(LinearLayout.VERTICAL);
        contentCol.addView(songsContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        albumsHeading = makeSectionHeading("ALBUMS");
        albumsHeading.setVisibility(View.GONE);
        LinearLayout.LayoutParams ahLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ahLp.topMargin = dp(22);
        ahLp.bottomMargin = dp(10);
        contentCol.addView(albumsHeading, ahLp);

        albumsScroll = new HorizontalScrollView(host);
        albumsScroll.setHorizontalScrollBarEnabled(false);
        albumsScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        albumsScroll.setVisibility(View.GONE);
        contentCol.addView(albumsScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        albumsRow = new LinearLayout(host);
        albumsRow.setOrientation(LinearLayout.HORIZONTAL);
        albumsScroll.addView(albumsRow, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        view = root;
        AccentManager.addListener(accentListener);
        onThemeChanged();
        loadArtistData();
    }

    private void buildHeader() {
        LinearLayout header = new LinearLayout(host);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setGravity(Gravity.CENTER_HORIZONTAL);
        header.setPadding(dp(4), dp(8), dp(4), dp(4));
        contentCol.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int artSize = dp(116);
        FrameLayout avatarBox = new FrameLayout(host);
        GradientDrawable avatarBg = new GradientDrawable();
        avatarBg.setShape(GradientDrawable.OVAL);
        avatarBg.setColor(0xFF141419);
        avatarBg.setStroke(dp(1), 0xFF242430);
        avatarBox.setBackground(avatarBg);
        avatarBox.setClipToOutline(true);
        header.addView(avatarBox, new LinearLayout.LayoutParams(artSize, artSize));

        avatarFallback = new ImageView(host);
        avatarFallback.setImageResource(R.drawable.ic_artist);
        avatarFallback.setColorFilter(0xFF6E6A76);
        FrameLayout.LayoutParams fbLp = new FrameLayout.LayoutParams(dp(42), dp(42));
        fbLp.gravity = Gravity.CENTER;
        avatarBox.addView(avatarFallback, fbLp);

        avatarImg = new ImageView(host);
        avatarImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatarBox.addView(avatarImg, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        TextView titleView = new TextView(host);
        titleView.setText(artistName.isEmpty() ? "Artist" : artistName);
        titleView.setTextColor(0xFFFFFFFF);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
        titleView.setGravity(Gravity.CENTER);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(12);
        header.addView(titleView, tLp);

        subtitleView = new TextView(host);
        subtitleView.setText("Online Artist");
        subtitleView.setTextColor(0xFF9A9AA4);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        subtitleView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(4);
        header.addView(subtitleView, sLp);

        LinearLayout btnRow = new LinearLayout(host);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setWeightSum(2f);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = dp(16);
        header.addView(btnRow, brLp);

        int acc = AccentManager.getAccentColor(host);
        playAllBtn = makeActionPill("Play All", acc, ThemeManager.onAccentFor(host, acc), 0);
        LinearLayout.LayoutParams paLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        paLp.rightMargin = dp(6);
        btnRow.addView(playAllBtn, paLp);

        shuffleBtn = makeActionPill("Shuffle", 0xFF181820, 0xFFFFFFFF, 0xFF2B2B36);
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        shLp.leftMargin = dp(6);
        btnRow.addView(shuffleBtn, shLp);

        setButtonsEnabled(false);
        playAllBtn.setOnClickListener(v -> {
            if (topSongs.isEmpty()) return;
            if (host instanceof MainActivity) {
                ((MainActivity) host).playQueue(new ArrayList<>(topSongs), 0);
            }
        });
        shuffleBtn.setOnClickListener(v -> {
            if (topSongs.isEmpty()) return;
            ArrayList<Track> shuffled = new ArrayList<>(topSongs);
            Collections.shuffle(shuffled);
            if (host instanceof MainActivity) {
                ((MainActivity) host).playQueue(shuffled, 0);
            }
        });

        loadingSpinner = new ProgressBar(host);
        loadingSpinner.setIndeterminate(true);
        loadingSpinner.setIndeterminateTintList(ColorStateList.valueOf(AccentManager.getAccentColor(host)));
        loadingSpinner.setVisibility(View.VISIBLE);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        spLp.topMargin = dp(16);
        spLp.gravity = Gravity.CENTER_HORIZONTAL;
        header.addView(loadingSpinner, spLp);

        statusView = new TextView(host);
        statusView.setTextColor(0xFF9A9AA4);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        statusView.setGravity(Gravity.CENTER);
        statusView.setText("Loading artist catalog\u2026");
        statusView.setPadding(0, dp(8), 0, dp(4));
        header.addView(statusView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private TextView makeSectionHeading(String text) {
        TextView tv = new TextView(host);
        tv.setText(text);
        tv.setTextColor(0xFF8E8E99);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setLetterSpacing(0.14f);
        return tv;
    }

    private TextView makeActionPill(String label, int bgColor, int fgColor, int strokeColor) {
        TextView btn = new TextView(host);
        btn.setText(label);
        btn.setTextColor(fgColor);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(bgColor);
        if (strokeColor != 0) bg.setStroke(dp(1), strokeColor);
        btn.setBackground(bg);
        btn.setClickable(true);
        btn.setFocusable(true);
        return btn;
    }

    private void setButtonsEnabled(boolean enabled) {
        float alpha = enabled ? 1f : 0.4f;
        if (playAllBtn != null) {
            playAllBtn.setEnabled(enabled);
            playAllBtn.setAlpha(alpha);
        }
        if (shuffleBtn != null) {
            shuffleBtn.setEnabled(enabled);
            shuffleBtn.setAlpha(alpha);
        }
    }

    private void loadArtistData() {
        if (artistName.isEmpty()) {
            if (loadingSpinner != null) loadingSpinner.setVisibility(View.GONE);
            statusView.setText("No artist name specified.");
            return;
        }
        LOAD_POOL.execute(() -> {
            List<Track> fetchedSongs = new ArrayList<>();
            List<OnlineCatalogClient.AlbumCard> fetchedAlbums = new ArrayList<>();
            Exception firstError = null;
            try {
                fetchedSongs = OnlineCatalogClient.searchSongs(host, artistName);
            } catch (Exception e) {
                firstError = e;
            }
            try {
                fetchedAlbums = OnlineCatalogClient.searchAlbums(host, artistName);
            } catch (Exception e) {
                if (firstError == null) firstError = e;
            }
            final List<Track> finalSongs = fetchedSongs;
            final List<OnlineCatalogClient.AlbumCard> finalAlbums = fetchedAlbums;
            final Exception err = firstError;

            ui.post(() -> {
                if (destroyed) return;
                if (loadingSpinner != null) loadingSpinner.setVisibility(View.GONE);

                topSongs.clear();
                topSongs.addAll(finalSongs);
                albums.clear();
                albums.addAll(finalAlbums);

                if (topSongs.isEmpty() && albums.isEmpty()) {
                    statusView.setText(err != null
                            ? "Could not load artist: " + err.getMessage()
                            : "No tracks or albums found for " + artistName);
                    statusView.setVisibility(View.VISIBLE);
                    setButtonsEnabled(false);
                    return;
                }

                statusView.setVisibility(View.GONE);
                setButtonsEnabled(!topSongs.isEmpty());
                subtitleView.setText(topSongs.size() + (topSongs.size() == 1 ? " song" : " songs")
                        + " \u00B7 " + albums.size()
                        + (albums.size() == 1 ? " album" : " albums"));

                String heroArt = "";
                if (!albums.isEmpty() && !albums.get(0).artworkUrl.isEmpty()) {
                    heroArt = albums.get(0).artworkUrl;
                } else if (!topSongs.isEmpty() && !topSongs.get(0).artworkUrl.isEmpty()) {
                    heroArt = topSongs.get(0).artworkUrl;
                }
                if (!heroArt.isEmpty()) loadAvatar(heroArt);

                renderSongs();
                renderAlbums();
            });
        });
    }

    private void loadAvatar(final String url) {
        if (avatarImg == null || url == null || url.isEmpty()) return;
        avatarImg.setTag(url);
        AlbumArtHelper.submit(() -> {
            Bitmap b = AlbumArtHelper.remoteThumb(url, 320);
            if (b == null) return;
            ui.post(() -> {
                if (!destroyed && url.equals(avatarImg.getTag())) {
                    avatarImg.setImageBitmap(b);
                    if (avatarFallback != null) avatarFallback.setVisibility(View.GONE);
                }
            });
        });
    }

    private void renderSongs() {
        if (songsContainer == null || songsHeading == null) return;
        songsContainer.removeAllViews();
        if (topSongs.isEmpty()) {
            songsHeading.setVisibility(View.GONE);
            return;
        }
        songsHeading.setVisibility(View.VISIBLE);
        for (int i = 0; i < topSongs.size(); i++) {
            final int pos = i;
            final Track t = topSongs.get(i);
            songsContainer.addView(buildSongRow(t, pos));
        }
    }

    private View buildSongRow(final Track t, final int pos) {
        View v = LayoutInflater.from(host).inflate(R.layout.item_track, songsContainer, false);
        PlayerService svc = PlayerService.peek();
        Track cur = svc == null ? null : svc.current();
        boolean isCurrent = cur != null && cur.key().equals(t.key());
        boolean playing = svc != null && svc.isPlaying();
        int accent = AccentManager.getAccentColor(host);

        TextView title = v.findViewById(R.id.itemTitle);
        TextView sub = v.findViewById(R.id.itemSub);
        TextView durView = v.findViewById(R.id.itemDur);
        TextView badgeView = v.findViewById(R.id.itemBadge);
        ImageView thumb = v.findViewById(R.id.itemThumb);
        ImageView fallback = v.findViewById(R.id.itemThumbFallback);
        ImageView playingIcon = v.findViewById(R.id.itemPlayingIcon);
        View more = v.findViewById(R.id.itemMore);

        title.setText(t.title);
        title.setTextColor(isCurrent ? accent : ThemeManager.text(host));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        String subText = t.album.isEmpty() ? t.artist : t.album;
        sub.setText(subText.isEmpty() ? "Online Artist" : subText);
        durView.setText(t.durationMs > 0 ? Utils.fmtDuration(t.durationMs) : "");

        playingIcon.setColorFilter(isCurrent ? accent : ThemeManager.text3(host));
        playingIcon.setVisibility(isCurrent && playing ? View.VISIBLE : View.GONE);

        if (badgeView != null) {
            badgeView.setText("");
            badgeView.setVisibility(View.GONE);
        }

        fallback.setVisibility(View.VISIBLE);
        thumb.setImageDrawable(null);
        if (!t.artworkUrl.isEmpty()) {
            final String key = t.artworkUrl;
            thumb.setTag(key);
            AlbumArtHelper.submit(() -> {
                Bitmap b = AlbumArtHelper.remoteThumb(key, 128);
                if (b == null) return;
                ui.post(() -> {
                    if (!destroyed && key.equals(thumb.getTag())) {
                        thumb.setImageBitmap(b);
                        fallback.setVisibility(View.GONE);
                    }
                });
            });
        }

        v.setOnClickListener(view -> {
            if (host instanceof MainActivity) {
                ((MainActivity) host).playQueue(new ArrayList<>(topSongs), pos);
            }
        });
        more.setOnClickListener(view ->
                TrackOptions.show(host, t, TrackOptions.Remote.LIBRARY, null));
        return v;
    }

    private void renderAlbums() {
        if (albumsRow == null || albumsHeading == null || albumsScroll == null) return;
        albumsRow.removeAllViews();
        if (albums.isEmpty()) {
            albumsHeading.setVisibility(View.GONE);
            albumsScroll.setVisibility(View.GONE);
            return;
        }
        albumsHeading.setVisibility(View.VISIBLE);
        albumsScroll.setVisibility(View.VISIBLE);
        for (int i = 0; i < albums.size(); i++) {
            final OnlineCatalogClient.AlbumCard c = albums.get(i);
            View card = buildAlbumCard(c);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    dp(148), ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(12);
            albumsRow.addView(card, lp);
        }
    }

    private View buildAlbumCard(final OnlineCatalogClient.AlbumCard c) {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(0xFF14141A);
        bg.setStroke(dp(1), 0xFF22222C);
        card.setBackground(bg);
        card.setClickable(true);
        card.setFocusable(true);

        FrameLayout artBox = new FrameLayout(host);
        GradientDrawable artBg = new GradientDrawable();
        artBg.setCornerRadii(new float[]{
                dp(14), dp(14), dp(14), dp(14), 0, 0, 0, 0});
        artBg.setColor(0xFF1B1B22);
        artBox.setBackground(artBg);
        artBox.setClipToOutline(true);
        card.addView(artBox, new LinearLayout.LayoutParams(dp(148), dp(148)));

        ImageView fallback = new ImageView(host);
        fallback.setImageResource(R.drawable.ic_album_round);
        fallback.setColorFilter(0xFF6E6A76);
        FrameLayout.LayoutParams fbLp = new FrameLayout.LayoutParams(dp(36), dp(36));
        fbLp.gravity = Gravity.CENTER;
        artBox.addView(fallback, fbLp);

        ImageView art = new ImageView(host);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artBox.addView(art, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        TextView albumPill = new TextView(host);
        albumPill.setText("ALBUM");
        albumPill.setTextColor(0xFFE4E4EC);
        albumPill.setTypeface(Typeface.DEFAULT_BOLD);
        albumPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        albumPill.setPadding(dp(7), dp(3), dp(7), dp(3));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setCornerRadius(dp(999));
        pillBg.setColor(0xCC181820);
        albumPill.setBackground(pillBg);
        FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        bLp.gravity = Gravity.TOP | Gravity.END;
        bLp.setMargins(0, dp(8), dp(8), 0);
        artBox.addView(albumPill, bLp);

        if (!c.artworkUrl.isEmpty()) {
            final String url = c.artworkUrl;
            art.setTag(url);
            AlbumArtHelper.submit(() -> {
                Bitmap b = AlbumArtHelper.remoteThumb(c.browseId, url, AlbumArtHelper.ONLINE_THUMB_PX);
                if (b == null) return;
                ui.post(() -> {
                    if (!destroyed && url.equals(art.getTag())) {
                        art.setImageBitmap(b);
                        fallback.setVisibility(View.GONE);
                    }
                });
            });
        }

        LinearLayout meta = new LinearLayout(host);
        meta.setOrientation(LinearLayout.VERTICAL);
        meta.setPadding(dp(10), dp(8), dp(10), dp(10));
        card.addView(meta, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(host);
        title.setText(c.title);
        title.setTextColor(0xFFFFFFFF);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        title.setLines(2);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(title);

        String subText = c.year.isEmpty() ? (c.artist.isEmpty() ? "Album" : c.artist)
                : (c.artist.isEmpty() ? c.year : c.artist + " \u00B7 " + c.year);
        TextView sub = new TextView(host);
        sub.setText(subText);
        sub.setTextColor(0xFF9A9AA4);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(3);
        meta.addView(sub, sLp);

        card.setOnClickListener(v -> {
            if (host instanceof MainActivity) {
                ((MainActivity) host).pushAlbum(c);
            }
        });
        return card;
    }

    void syncPlayhead() {
        if (!topSongs.isEmpty()) renderSongs();
    }

    @Override void onShow() {
        super.onShow();
        syncPlayhead();
    }

    @Override void onResume() {
        super.onResume();
        syncPlayhead();
    }

    @Override void applyTopInset(int px) {
        super.applyTopInset(px);
        if (topBar != null) {
            topBar.setPadding(topBar.getPaddingLeft(), px + dp(6),
                    topBar.getPaddingRight(), topBar.getPaddingBottom());
        }
    }

    @Override void applyDockClearance(int px) {
        super.applyDockClearance(px);
        if (contentCol != null) {
            contentCol.setPadding(contentCol.getPaddingLeft(), contentCol.getPaddingTop(),
                    contentCol.getPaddingRight(), Math.max(dp(24), px));
        }
    }

    @Override void onThemeChanged() {
        if (destroyed || host == null) return;
        int acc = AccentManager.getAccentColor(host);
        if (badgeLabel != null) badgeLabel.setTextColor(acc);
        if (playAllBtn != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(999));
            bg.setColor(acc);
            playAllBtn.setBackground(bg);
            playAllBtn.setTextColor(ThemeManager.onAccentFor(host, acc));
        }
        if (loadingSpinner != null) {
            loadingSpinner.setIndeterminateTintList(ColorStateList.valueOf(acc));
        }
        syncPlayhead();
    }

    @Override void onDestroy() {
        destroyed = true;
        AccentManager.removeListener(accentListener);
        super.onDestroy();
    }
}
