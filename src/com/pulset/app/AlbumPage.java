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
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full-screen Dark OLED (#0B0B0E) album detail page overlaying BrowsePage above
 * the mini-player and bottom navigation bar. Supports both Online catalog
 * and Local library albums.
 */
public class AlbumPage extends Page {

    private static final int OLED_BG = 0xFF0B0B0E;
    private static final int OLED_INK = 0xFF0B0B0E;
    private static final int AMBER = 0xFFF5A623;

    private static final ExecutorService LOAD_POOL =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "pulset-album-load");
                t.setDaemon(true);
                return t;
            });

    private final OnlineCatalogClient.AlbumCard onlineAlbum;
    private final Track seedTrack;
    private final String localKey;
    private final String localTitle;
    private String onlinePlaylistName;
    private final boolean isOnlineAlbum;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ArrayList<Track> albumTracks = new ArrayList<>();

    private LinearLayout topBar;
    private TextView badgeLabel;
    private ListView listView;
    private TrackAdapter adapter;
    private ImageView coverImg;
    private ImageView coverFallback;
    private TextView titleView;
    private TextView subtitleView;
    private ProgressBar loadingSpinner;
    private TextView statusView;
    private TextView playAllBtn;
    private TextView shuffleBtn;
    private ImageView saveAlbumBtn;
    private OnlineCatalogClient.AlbumCard resolvedOnlineAlbumCard;
    private boolean destroyed = false;
    private final AccentManager.AccentListener accentListener = color -> ui.post(this::onThemeChanged);

    AlbumPage(OnlineCatalogClient.AlbumCard onlineAlbum) {
        super(-1);
        this.onlineAlbum = onlineAlbum;
        this.seedTrack = null;
        this.localKey = null;
        this.localTitle = null;
        this.onlinePlaylistName = null;
        this.isOnlineAlbum = true;
    }

    AlbumPage(Track onlineTrack) {
        super(-1);
        this.onlineAlbum = null;
        this.seedTrack = onlineTrack;
        this.localKey = null;
        this.localTitle = null;
        this.onlinePlaylistName = null;
        this.isOnlineAlbum = true;
    }

    AlbumPage(String localKey, String localTitle) {
        super(-1);
        this.onlineAlbum = null;
        this.seedTrack = null;
        this.localKey = localKey;
        this.localTitle = localTitle;
        this.onlinePlaylistName = null;
        this.isOnlineAlbum = false;
    }

    static AlbumPage forOnlinePlaylist(String playlistName) {
        return new AlbumPage(playlistName);
    }

    private AlbumPage(String onlinePlaylistName) {
        super(-1);
        this.onlineAlbum = null;
        this.seedTrack = null;
        this.localKey = null;
        this.localTitle = null;
        this.onlinePlaylistName = onlinePlaylistName;
        this.isOnlineAlbum = false;
    }

    @Override void onCreate(Activity host) {
        this.host = host;

        LinearLayout root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(OLED_BG);
        root.setClickable(true);
        root.setFocusable(true);

        // Top bar: ← back arrow + ALBUM label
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
        badgeLabel.setText(onlinePlaylistName != null
                ? "ONLINE PLAYLIST"
                : (isOnlineAlbum ? "ONLINE ALBUM" : "ALBUM"));
        badgeLabel.setTextColor(acc);
        badgeLabel.setTypeface(Typeface.DEFAULT_BOLD);
        badgeLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        badgeLabel.setLetterSpacing(0.14f);
        topBar.addView(badgeLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (onlinePlaylistName != null) {
            ImageView moreBtn = new ImageView(host);
            moreBtn.setImageResource(R.drawable.ic_more_vert);
            moreBtn.setColorFilter(0xFFFFFFFF);
            moreBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
            moreBtn.setClickable(true);
            moreBtn.setFocusable(true);
            moreBtn.setContentDescription("Playlist options");
            moreBtn.setOnClickListener(v -> OnlineHubView.showOnlinePlaylistOptionsSheet(
                    host,
                    onlinePlaylistName,
                    updatedName -> {
                        onlinePlaylistName = updatedName;
                        loadAlbumData();
                        if (host instanceof MainActivity) {
                            ((MainActivity) host).refreshPlaylistCounts();
                        }
                    },
                    () -> {
                        if (host instanceof MainActivity) {
                            ((MainActivity) host).refreshPlaylistCounts();
                            ((MainActivity) host).popPage();
                        }
                    }));
            topBar.addView(moreBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));
        } else if (isOnlineAlbum) {
            saveAlbumBtn = new ImageView(host);
            saveAlbumBtn.setImageResource(R.drawable.ic_heart_outline);
            saveAlbumBtn.setColorFilter(0xFFFFFFFF);
            saveAlbumBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
            saveAlbumBtn.setClickable(true);
            saveAlbumBtn.setFocusable(true);
            saveAlbumBtn.setContentDescription("Save album");
            saveAlbumBtn.setOnClickListener(v -> {
                if (resolvedOnlineAlbumCard == null || resolvedOnlineAlbumCard.browseId.isEmpty()) {
                    return;
                }
                boolean saved = Playlists.toggleSavedOnlineAlbum(host, resolvedOnlineAlbumCard);
                updateSaveAlbumIcon(saved);
                if (host instanceof MainActivity) {
                    ((MainActivity) host).refreshPlaylistCounts();
                }
            });
            topBar.addView(saveAlbumBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }

        // Tracklist ListView with scrollable 140dp cover header
        listView = new ListView(host);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setClipToPadding(false);
        listView.setVerticalScrollBarEnabled(false);
        listView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        listView.setPadding(dp(16), 0, dp(16), dp(24));
        root.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        View header = buildHeader();
        listView.addHeaderView(header, null, false);

        final TrackOptions.Remote remote = onlinePlaylistName != null
                ? (Playlists.ONLINE_LIKED_NAME.equalsIgnoreCase(onlinePlaylistName)
                        ? TrackOptions.Remote.liked()
                        : TrackOptions.Remote.playlist(onlinePlaylistName))
                : TrackOptions.Remote.LIBRARY;
        adapter = new TrackAdapter(host);
        adapter.setRemote(remote);
        adapter.setOnRowTap(t -> playFromTrack(t));
        adapter.setOnOptions((t, longPress) ->
                TrackOptions.show(host, t, remote, onlinePlaylistName == null ? null : tr -> {
                    Playlists.removeOnlineTrack(host, onlinePlaylistName, tr.key());
                    loadAlbumData();
                    if (host instanceof MainActivity) {
                        ((MainActivity) host).refreshPlaylistCounts();
                    }
                }));
        listView.setAdapter(adapter);

        listView.setOnItemClickListener((AdapterView<?> av, View v, int pos, long id) -> {
            int idx = pos - listView.getHeaderViewsCount();
            if (idx >= 0 && idx < albumTracks.size()) {
                playFromIndex(idx);
            }
        });

        view = root;
        AccentManager.addListener(accentListener);
        onThemeChanged();
        loadAlbumData();
    }

    private View buildHeader() {
        LinearLayout header = new LinearLayout(host);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setGravity(Gravity.CENTER_HORIZONTAL);
        header.setPadding(dp(4), dp(10), dp(4), dp(14));

        // 140dp x 140dp rounded album cover
        int artSize = dp(140);
        FrameLayout coverBox = new FrameLayout(host);
        GradientDrawable coverBg = new GradientDrawable();
        coverBg.setCornerRadius(dp(16));
        coverBg.setColor(0xFF141419);
        coverBg.setStroke(dp(1), 0xFF242430);
        coverBox.setBackground(coverBg);
        coverBox.setClipToOutline(true);
        header.addView(coverBox, new LinearLayout.LayoutParams(artSize, artSize));

        coverFallback = new ImageView(host);
        coverFallback.setImageResource(R.drawable.ic_album_round);
        coverFallback.setColorFilter(0xFF6E6A76);
        FrameLayout.LayoutParams fbLp = new FrameLayout.LayoutParams(dp(44), dp(44));
        fbLp.gravity = Gravity.CENTER;
        coverBox.addView(coverFallback, fbLp);

        coverImg = new ImageView(host);
        coverImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverBox.addView(coverImg, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Bold Album Title
        titleView = new TextView(host);
        titleView.setTextColor(0xFFFFFFFF);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        titleView.setGravity(Gravity.CENTER);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(14);
        header.addView(titleView, tLp);

        // Artist, Year & track count
        subtitleView = new TextView(host);
        subtitleView.setTextColor(0xFF9A9AA4);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        subtitleView.setGravity(Gravity.CENTER);
        subtitleView.setMaxLines(2);
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(4);
        header.addView(subtitleView, sLp);

        // Full-width Amber Play All + dark Shuffle pill buttons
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
            if (albumTracks.isEmpty()) return;
            if (host instanceof MainActivity) {
                ((MainActivity) host).playQueue(new ArrayList<>(albumTracks), 0);
            }
        });
        shuffleBtn.setOnClickListener(v -> {
            if (albumTracks.isEmpty()) return;
            ArrayList<Track> shuffled = new ArrayList<>(albumTracks);
            Collections.shuffle(shuffled);
            if (host instanceof MainActivity) {
                ((MainActivity) host).playQueue(shuffled, 0);
            }
        });

        loadingSpinner = new ProgressBar(host);
        loadingSpinner.setIndeterminate(true);
        loadingSpinner.setIndeterminateTintList(ColorStateList.valueOf(acc));
        loadingSpinner.setVisibility(View.GONE);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        spLp.topMargin = dp(14);
        spLp.gravity = Gravity.CENTER_HORIZONTAL;
        header.addView(loadingSpinner, spLp);

        statusView = new TextView(host);
        statusView.setTextColor(0xFF9A9AA4);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(0, dp(10), 0, dp(8));
        statusView.setVisibility(View.GONE);
        header.addView(statusView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return header;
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

    private void updateSaveAlbumIcon(boolean saved) {
        if (saveAlbumBtn == null || host == null) return;
        saveAlbumBtn.setImageResource(saved ? R.drawable.ic_heart_filled : R.drawable.ic_heart_outline);
        saveAlbumBtn.setColorFilter(saved ? AccentManager.getAccentColor(host) : 0xFFFFFFFF);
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

    private void loadAlbumData() {
        if (isOnlineAlbum && (onlineAlbum != null || seedTrack != null)) {
            final String initTitle = onlineAlbum != null
                    ? (onlineAlbum.title.isEmpty() ? "Album" : onlineAlbum.title)
                    : (seedTrack.album.isEmpty() ? seedTrack.title : seedTrack.album);
            final String initArtist = onlineAlbum != null ? onlineAlbum.artist : seedTrack.artist;
            final String initYear = onlineAlbum != null ? onlineAlbum.year : "";
            final String initArt = onlineAlbum != null ? onlineAlbum.artworkUrl : seedTrack.artworkUrl;
            final String initBrowseId = onlineAlbum != null
                    ? onlineAlbum.browseId
                    : (seedTrack.albumBrowseId == null ? "" : seedTrack.albumBrowseId);
            final String initBrowseParams = onlineAlbum != null
                    ? onlineAlbum.params
                    : (seedTrack.albumBrowseParams == null ? "" : seedTrack.albumBrowseParams);

            titleView.setText(initTitle);
            subtitleView.setText(formatAlbumSubtitle(initArtist, initYear, -1));
            loadRemoteHeaderArt(initArt);
            resolvedOnlineAlbumCard = new OnlineCatalogClient.AlbumCard(
                    initBrowseId, initTitle, initArtist, initYear, initArt, initBrowseParams);
            updateSaveAlbumIcon(Playlists.isOnlineAlbumSaved(host, initBrowseId));

            if (loadingSpinner != null) loadingSpinner.setVisibility(View.VISIBLE);
            statusView.setText("Loading album tracks\u2026");
            statusView.setVisibility(View.VISIBLE);

            LOAD_POOL.execute(() -> {
                try {
                    OnlineCatalogClient.AlbumDetails details =
                            OnlineCatalogClient.fetchAlbumDetails(
                                    host, initBrowseId, initBrowseParams, initTitle, initArtist);

                    String resolvedBrowseId = details.browseId.isEmpty() ? initBrowseId : details.browseId;
                    String resolvedTitle = details.title.isEmpty() ? initTitle : details.title;
                    String resolvedArtist = details.artist.isEmpty() ? initArtist : details.artist;
                    String resolvedYear = details.year.isEmpty() ? initYear : details.year;
                    String resolvedArt = details.artworkUrl.isEmpty() ? initArt : details.artworkUrl;

                    List<Track> fetched = details.tracks;
                    ArrayList<Track> normalized = new ArrayList<>(fetched.size());
                    for (Track t : fetched) {
                        if (t == null) continue;
                        String art = !resolvedArt.isEmpty() ? resolvedArt : t.artworkUrl;
                        String artist = t.artist.isEmpty() ? resolvedArtist : t.artist;
                        String album = t.album.isEmpty() ? resolvedTitle : t.album;
                        Track nt = Track.online(t.videoId, t.title, artist, album,
                                t.durationMs, art, resolvedBrowseId);
                        nt.musicVideoType = t.musicVideoType;
                        nt.albumBrowseParams = t.albumBrowseParams;
                        normalized.add(nt);
                    }
                    final String fBrowseId = resolvedBrowseId;
                    final String fTitle = resolvedTitle;
                    final String fArtist = resolvedArtist;
                    final String fYear = resolvedYear;
                    final String fArt = resolvedArt;
                    ui.post(() -> {
                        if (destroyed) return;
                        if (loadingSpinner != null) loadingSpinner.setVisibility(View.GONE);
                        titleView.setText(fTitle);
                        resolvedOnlineAlbumCard = new OnlineCatalogClient.AlbumCard(
                                fBrowseId, fTitle, fArtist, fYear, fArt, initBrowseParams);
                        updateSaveAlbumIcon(Playlists.isOnlineAlbumSaved(host, fBrowseId));
                        if (!fArt.isEmpty() && !fArt.equals(coverImg.getTag())) {
                            loadRemoteHeaderArt(fArt);
                        }
                        albumTracks.clear();
                        albumTracks.addAll(normalized);
                        if (albumTracks.isEmpty()) {
                            statusView.setText("No playable tracks found in this album.");
                            statusView.setVisibility(View.VISIBLE);
                            setButtonsEnabled(false);
                        } else {
                            statusView.setVisibility(View.GONE);
                            setButtonsEnabled(true);
                        }
                        subtitleView.setText(formatAlbumSubtitle(
                                fArtist, fYear, albumTracks.size()));
                        syncPlayhead();
                    });
                } catch (Exception e) {
                    ui.post(() -> {
                        if (destroyed) return;
                        if (loadingSpinner != null) loadingSpinner.setVisibility(View.GONE);
                        statusView.setText("Failed to load album: " + e.getMessage());
                        statusView.setVisibility(View.VISIBLE);
                        setButtonsEnabled(false);
                    });
                }
            });
            return;
        }

        if (onlinePlaylistName != null) {
            titleView.setText(onlinePlaylistName);
            if (coverFallback != null) {
                coverFallback.setImageResource(
                        Playlists.ONLINE_LIKED_NAME.equalsIgnoreCase(onlinePlaylistName)
                                ? R.drawable.ic_heart_filled : R.drawable.ic_playlist);
                coverFallback.setVisibility(View.VISIBLE);
            }
            if (coverImg != null) coverImg.setImageDrawable(null);
            ArrayList<Track> listTracks = new ArrayList<>();
            for (Playlists.Playlist p : Playlists.loadOnline(host)) {
                if (onlinePlaylistName.equalsIgnoreCase(p.name)) {
                    listTracks.addAll(Playlists.tracks(host, p));
                    break;
                }
            }
            albumTracks.clear();
            albumTracks.addAll(listTracks);
            subtitleView.setText(formatAlbumSubtitle("Online Playlist", "", albumTracks.size()));
            setButtonsEnabled(!albumTracks.isEmpty());
            if (albumTracks.isEmpty()) {
                statusView.setText("No tracks in this playlist yet.");
                statusView.setVisibility(View.VISIBLE);
            } else {
                statusView.setVisibility(View.GONE);
                ArrayList<String> artUrls = Playlists.resolvePlaylistCoverArtUrls(albumTracks);
                if (!artUrls.isEmpty()) {
                    loadRemoteHeaderArt(artUrls.get(0));
                }
            }
            syncPlayhead();
            return;
        }

        // Local album
        String albumTitle = localTitle != null && !localTitle.isEmpty() ? localTitle : "Album";
        String matchName = albumTitle;
        String matchArtist = "";
        if (localKey != null && localKey.startsWith("al:")) {
            String body = localKey.substring(3);
            int bar = body.lastIndexOf('|');
            matchName = bar > 0 ? body.substring(0, bar) : body;
            if (bar > 0 && bar + 1 < body.length()) {
                matchArtist = body.substring(bar + 1);
            }
        }
        titleView.setText(albumTitle);

        ArrayList<Track> matched = new ArrayList<>();
        for (Track t : Database.all(host)) {
            if (Library.albumNameFor(t).equalsIgnoreCase(matchName)) {
                matched.add(t);
            }
        }
        albumTracks.clear();
        albumTracks.addAll(matched);
        if (matchArtist.isEmpty() && !albumTracks.isEmpty()) {
            matchArtist = albumTracks.get(0).artist;
        }
        subtitleView.setText(formatAlbumSubtitle(matchArtist, "", albumTracks.size()));
        setButtonsEnabled(!albumTracks.isEmpty());
        if (albumTracks.isEmpty()) {
            statusView.setText("No tracks found in this album.");
            statusView.setVisibility(View.VISIBLE);
        } else {
            statusView.setVisibility(View.GONE);
            loadLocalHeaderArt(albumTracks.get(0));
        }
        syncPlayhead();
    }

    private static String formatAlbumSubtitle(String artist, String year, int count) {
        StringBuilder sb = new StringBuilder();
        if (artist != null && !artist.trim().isEmpty()) sb.append(artist.trim());
        if (year != null && !year.trim().isEmpty()) {
            if (sb.length() > 0) sb.append(" \u00B7 ");
            sb.append(year.trim());
        }
        if (count >= 0) {
            if (sb.length() > 0) sb.append(" \u00B7 ");
            sb.append(count).append(count == 1 ? " track" : " tracks");
        }
        return sb.toString();
    }

    private void loadRemoteHeaderArt(final String url) {
        if (url == null || url.isEmpty() || coverImg == null) return;
        coverImg.setTag(url);
        AlbumArtHelper.submit(() -> {
            String albumKey = onlineAlbum != null ? onlineAlbum.browseId : null;
            Bitmap b = AlbumArtHelper.remoteThumb(albumKey, url, AlbumArtHelper.ONLINE_THUMB_PX);
            if (b == null) return;
            ui.post(() -> {
                if (!destroyed && url.equals(coverImg.getTag())) {
                    coverImg.setImageBitmap(b);
                    if (coverFallback != null) coverFallback.setVisibility(View.GONE);
                }
            });
        });
    }

    private void loadLocalHeaderArt(final Track t) {
        if (t == null || coverImg == null) return;
        final String key = t.key();
        coverImg.setTag(key);
        AlbumArtHelper.submit(() -> {
            Bitmap b = AlbumArtHelper.full(host, t);
            if (b == null) return;
            ui.post(() -> {
                if (!destroyed && key.equals(coverImg.getTag())) {
                    coverImg.setImageBitmap(b);
                    if (coverFallback != null) coverFallback.setVisibility(View.GONE);
                }
            });
        });
    }

    private void playFromTrack(Track t) {
        if (t == null) return;
        int idx = 0;
        for (int i = 0; i < albumTracks.size(); i++) {
            if (albumTracks.get(i).key().equals(t.key())) {
                idx = i;
                break;
            }
        }
        playFromIndex(idx);
    }

    private void playFromIndex(int index) {
        if (index < 0 || index >= albumTracks.size()) return;
        if (host instanceof MainActivity) {
            ((MainActivity) host).playQueue(new ArrayList<>(albumTracks), index);
        }
    }

    void syncPlayhead() {
        if (adapter == null) return;
        PlayerService svc = PlayerService.peek();
        Track cur = svc == null ? null : svc.current();
        String key = cur == null ? null : cur.key();
        boolean playing = svc != null && svc.isPlaying();
        adapter.setData(new ArrayList<>(albumTracks), key, playing);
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
        if (listView != null) {
            listView.setPadding(listView.getPaddingLeft(), listView.getPaddingTop(),
                    listView.getPaddingRight(), Math.max(dp(24), px));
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
        if (adapter != null) adapter.setAccent(acc);
    }

    @Override void onDestroy() {
        destroyed = true;
        AccentManager.removeListener(accentListener);
        super.onDestroy();
    }
}
