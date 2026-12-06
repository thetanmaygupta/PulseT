package com.pulset.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * BitChord-inspired online discovery hub rendered in pure Java Views on PulseT's
 * #0B0B0E Dark OLED canvas with #F5A623 Amber accents.
 */
final class OnlineHubView {

    private static final long SEARCH_DEBOUNCE_MS = 400L;
    static final int PULL_REFRESH_THRESHOLD_DP = 140;
    static final int AMBER = 0xFFF5A623;
    private static final int OLED_INK = 0xFF0B0B0E;
    private static final int CARD_SURFACE = 0xFF141419;
    private static final int CARD_STROKE = 0xFF22222C;

    private static final ExecutorService NETWORK_POOL =
            Executors.newFixedThreadPool(4, r -> {
                Thread t = new Thread(r, "pulset-catalog-net");
                t.setDaemon(true);
                return t;
            });

    interface ModeListener {
        void onModeChanged(boolean online);
    }

    interface OnTrackTap {
        void onTrackTap(Track t, List<Track> queue, int index);
    }

    static final class ModeSwitcher {
        final LinearLayout view;
        private final TextView localPill;
        private final TextView onlinePill;
        private boolean online = false;
        private Runnable onOnlineReselect;

        private ModeSwitcher(LinearLayout view, TextView localPill, TextView onlinePill) {
            this.view = view;
            this.localPill = localPill;
            this.onlinePill = onlinePill;
        }

        boolean isOnline() { return online; }

        void setOnOnlineReselect(Runnable r) {
            this.onOnlineReselect = r;
        }

        void setOnline(boolean online) {
            this.online = online;
            stylePill(localPill, !online);
            stylePill(onlinePill, online);
        }

        void refreshAccent(int accentColor) {
            stylePill(localPill, !online, accentColor);
            stylePill(onlinePill, online, accentColor);
        }

        private void stylePill(TextView tv, boolean active) {
            stylePill(tv, active, AccentManager.getAccentColor(tv.getContext()));
        }

        private void stylePill(TextView tv, boolean active, int accentColor) {
            Context ctx = tv.getContext();
            if (active) {
                int acc = accentColor != 0 ? accentColor : AMBER;
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(ctx, 999));
                bg.setColor(acc);
                tv.setBackground(bg);
                tv.setTextColor(ThemeManager.onAccentFor(ctx, acc));
                tv.setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                tv.setBackground(null);
                tv.setTextColor(0xFF9A9AA4);
                tv.setTypeface(Typeface.DEFAULT);
            }
        }
    }

    /** Sleek Dark OLED two-pill switcher: Local (default) | Online. */
    static ModeSwitcher buildModeSwitcher(Context ctx, boolean initialOnline,
                                            ModeListener listener) {
        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.HORIZONTAL);
        container.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(ctx, 3);
        container.setPadding(pad, pad, pad, pad);

        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setCornerRadius(dp(ctx, 999));
        trackBg.setColor(0xFF14141A);
        trackBg.setStroke(dp(ctx, 1), 0xFF24242E);
        container.setBackground(trackBg);

        TextView localPill = makePill(ctx, "Local");
        TextView onlinePill = makePill(ctx, "Online");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, dp(ctx, 32), 1f);
        container.addView(localPill, lp);
        container.addView(onlinePill, lp);

        ModeSwitcher sw = new ModeSwitcher(container, localPill, onlinePill);
        sw.setOnline(initialOnline);

        localPill.setOnClickListener(v -> {
            if (!sw.isOnline()) return;
            sw.setOnline(false);
            if (listener != null) listener.onModeChanged(false);
        });
        onlinePill.setOnClickListener(v -> {
            if (sw.isOnline()) {
                if (sw.onOnlineReselect != null) sw.onOnlineReselect.run();
                return;
            }
            sw.setOnline(true);
            if (listener != null) listener.onModeChanged(true);
        });
        return sw;
    }

    private static TextView makePill(Context ctx, String label) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setIncludeFontPadding(false);
        return tv;
    }

    // ------------------------------------------------------------------ hub UI

    private final Activity host;
    private final int sidePadDp;
    private final LinearLayout root;
    private final EditText searchEdit;
    private final TextView clearBtn;

    // Home feed (YOUR ONLINE PLAYLISTS + NEW RELEASES + TOP TRENDING + TOP ALBUMS + QUICK PICKS + MUSIC FOR YOU)
    private final FrameLayout homeContainer;
    private final PullRefreshScrollView homeScroll;
    private final LinearLayout homeContent;
    private final LinearLayout refreshPill;
    private final ProgressBar refreshSpinner;
    private final TextView refreshPillText;
    private final ArrayList<TextView> sectionHeaderLabels = new ArrayList<>(6);
    private TextView onlinePlaylistsHeader;
    private TextView newReleasesHeader;
    private TextView topTrendingHeader;
    private TextView topAlbumsHeader;
    private TextView quickPicksHeader;
    private TextView musicForYouHeader;
    private TextView resultsHeader;
    private final TextView newPlaylistBtn;
    private final LinearLayout onlinePlaylistsRow;
    private final TextView newReleasesStatus;
    private final LinearLayout newReleasesRow;
    private final TextView trendingStatus;
    private final LinearLayout trendingRow;
    private final TextView albumsStatus;
    private final LinearLayout albumsRow;
    private final TextView quickPicksStatus;
    private final LinearLayout quickPicksRow;
    private final TextView mfyStatus;
    private final TextView mfySubtitle;
    private final LinearLayout mfyListContainer;

    // Search results mode (RESULTS)
    private final LinearLayout searchPanel;
    private final TextView resultsStatus;
    private final LinearLayout stateBox;
    private final TextView stateMsg;
    private final TextView retryBtn;
    private final ListView resultsListView;
    private final TrackAdapter searchAdapter;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ArrayList<Track> newReleasesTracks = new ArrayList<>();
    private final ArrayList<Track> trendingTracks = new ArrayList<>();
    private final ArrayList<OnlineCatalogClient.AlbumCard> topAlbums = new ArrayList<>();
    private final ArrayList<Track> quickPicksTracks = new ArrayList<>();
    private final ArrayList<Track> musicForYou = new ArrayList<>();
    private String musicForYouSubtitle = "";
    private OnTrackTap onTrackTap;
    private Runnable pendingSearch;
    private int searchSeq = 0;
    private int homeLoadSeq = 0;
    private int pendingHomeSections = 0;
    private boolean homeLoaded = false;
    private boolean homeLoading = false;
    private String activeQuery = "";

    OnlineHubView(Activity host) {
        this(host, 16);
    }

    OnlineHubView(Activity host, int sidePadDp) {
        this.host = host;
        this.sidePadDp = sidePadDp;

        root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));

        // Search online catalog bar
        LinearLayout searchBar = new LinearLayout(host);
        searchBar.setOrientation(LinearLayout.HORIZONTAL);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setPadding(dp(host, 14), 0, dp(host, 10), 0);
        GradientDrawable searchBg = new GradientDrawable();
        searchBg.setCornerRadius(dp(host, 14));
        searchBg.setColor(0xFF14141A);
        searchBg.setStroke(dp(host, 1), 0xFF262632);
        searchBar.setBackground(searchBg);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(host, 44));
        sbLp.setMargins(dp(host, sidePadDp), dp(host, 10), dp(host, sidePadDp), 0);
        root.addView(searchBar, sbLp);

        ImageView searchIcon = new ImageView(host);
        searchIcon.setImageResource(R.drawable.ic_search);
        searchIcon.setColorFilter(0xFF8E8E98);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(host, 16), dp(host, 16));
        icLp.rightMargin = dp(host, 10);
        searchBar.addView(searchIcon, icLp);

        searchEdit = new EditText(host);
        searchEdit.setHint("Search songs, albums, artists...");
        searchEdit.setHintTextColor(0xFF70707C);
        searchEdit.setTextColor(0xFFFFFFFF);
        searchEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        searchEdit.setBackground(null);
        searchEdit.setSingleLine(true);
        searchEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        searchEdit.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchEdit.setPadding(0, dp(host, 8), 0, dp(host, 8));
        searchBar.addView(searchEdit, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        clearBtn = new TextView(host);
        clearBtn.setText("\u00D7");
        clearBtn.setTextColor(0xFF9A9AA4);
        clearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        clearBtn.setGravity(Gravity.CENTER);
        clearBtn.setPadding(dp(host, 8), 0, dp(host, 8), 0);
        clearBtn.setVisibility(View.GONE);
        searchBar.addView(clearBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(host, 36)));

        // ---------------- HOME SCROLL (YOUR ONLINE PLAYLISTS + NEW RELEASES + TOP TRENDING + TOP ALBUMS + QUICK PICKS + MUSIC FOR YOU)
        homeContainer = new FrameLayout(host);
        root.addView(homeContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        homeScroll = new PullRefreshScrollView(host);
        homeScroll.setVerticalScrollBarEnabled(false);
        homeScroll.setFillViewport(true);
        homeContainer.addView(homeScroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        homeContent = new LinearLayout(host);
        homeContent.setOrientation(LinearLayout.VERTICAL);
        homeContent.setPadding(0, dp(host, 6), 0, dp(host, 24));
        homeScroll.addView(homeContent, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));

        // Minimalist Dark OLED (#0B0B0E) pull-to-refresh pill
        int acc = AccentManager.getAccentColor(host);
        if (acc == 0) acc = AMBER;
        refreshPill = new LinearLayout(host);
        refreshPill.setOrientation(LinearLayout.HORIZONTAL);
        refreshPill.setGravity(Gravity.CENTER_VERTICAL);
        refreshPill.setPadding(dp(host, 14), dp(host, 8), dp(host, 14), dp(host, 8));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setCornerRadius(dp(host, 999));
        pillBg.setColor(OLED_INK);
        pillBg.setStroke(dp(host, 1), acc);
        refreshPill.setBackground(pillBg);
        refreshPill.setElevation(dp(host, 6));
        refreshPill.setVisibility(View.GONE);

        refreshSpinner = new ProgressBar(host, null, android.R.attr.progressBarStyleSmall);
        refreshSpinner.setIndeterminate(true);
        refreshSpinner.setIndeterminateTintList(ColorStateList.valueOf(acc));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(dp(host, 16), dp(host, 16));
        spLp.rightMargin = dp(host, 8);
        refreshPill.addView(refreshSpinner, spLp);

        refreshPillText = new TextView(host);
        refreshPillText.setText("Pull to refresh");
        refreshPillText.setTextColor(acc);
        refreshPillText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        refreshPillText.setTypeface(Typeface.DEFAULT_BOLD);
        refreshPill.addView(refreshPillText);

        FrameLayout.LayoutParams rpLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        rpLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        rpLp.topMargin = dp(host, 12);
        homeContainer.addView(refreshPill, rpLp);

        // Section 0: YOUR ONLINE PLAYLISTS (+ New Playlist, Online Liked Songs, user online playlists, saved albums)
        newPlaylistBtn = addSectionHeader(homeContent, "YOUR ONLINE PLAYLISTS");
        newPlaylistBtn.setText("+ New Playlist");
        newPlaylistBtn.setTextColor(ThemeManager.onAccentFor(host, acc));
        newPlaylistBtn.setTypeface(Typeface.DEFAULT_BOLD);
        newPlaylistBtn.setPadding(dp(host, 10), dp(host, 4), dp(host, 10), dp(host, 4));
        GradientDrawable npBg = new GradientDrawable();
        npBg.setCornerRadius(dp(host, 999));
        npBg.setColor(acc);
        newPlaylistBtn.setBackground(npBg);
        newPlaylistBtn.setClickable(true);
        newPlaylistBtn.setFocusable(true);
        newPlaylistBtn.setOnClickListener(v -> {
            if (host instanceof MainActivity) {
                ((MainActivity) host).promptCreateOnlinePlaylist(this::refreshOnlinePlaylists);
            }
        });
        HorizontalScrollView playlistsScroll = new HorizontalScrollView(host);
        playlistsScroll.setHorizontalScrollBarEnabled(false);
        playlistsScroll.setClipToPadding(false);
        playlistsScroll.setPadding(dp(host, sidePadDp), dp(host, 4), dp(host, sidePadDp), dp(host, 4));
        homeContent.addView(playlistsScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        onlinePlaylistsRow = new LinearLayout(host);
        onlinePlaylistsRow.setOrientation(LinearLayout.HORIZONTAL);
        playlistsScroll.addView(onlinePlaylistsRow, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        // Section 1: NEW RELEASES
        newReleasesStatus = addSectionHeader(homeContent, "NEW RELEASES");
        newReleasesStatus.setOnClickListener(v -> {
            if ("Unavailable".contentEquals(newReleasesStatus.getText()) && !homeLoading) {
                loadHomeSections(true);
            }
        });
        HorizontalScrollView newReleasesScroll = new HorizontalScrollView(host);
        newReleasesScroll.setHorizontalScrollBarEnabled(false);
        newReleasesScroll.setClipToPadding(false);
        newReleasesScroll.setPadding(dp(host, sidePadDp), dp(host, 4), dp(host, sidePadDp), dp(host, 4));
        homeContent.addView(newReleasesScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        newReleasesRow = new LinearLayout(host);
        newReleasesRow.setOrientation(LinearLayout.HORIZONTAL);
        newReleasesScroll.addView(newReleasesRow, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        // Section 2: TOP TRENDING
        trendingStatus = addSectionHeader(homeContent, "TOP TRENDING");
        trendingStatus.setOnClickListener(v -> {
            if ("Unavailable".contentEquals(trendingStatus.getText()) && !homeLoading) {
                loadHomeSections(true);
            }
        });
        HorizontalScrollView trendingScroll = new HorizontalScrollView(host);
        trendingScroll.setHorizontalScrollBarEnabled(false);
        trendingScroll.setClipToPadding(false);
        trendingScroll.setPadding(dp(host, sidePadDp), dp(host, 4), dp(host, sidePadDp), dp(host, 4));
        homeContent.addView(trendingScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        trendingRow = new LinearLayout(host);
        trendingRow.setOrientation(LinearLayout.HORIZONTAL);
        trendingScroll.addView(trendingRow, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        // Section 3: TOP ALBUMS
        albumsStatus = addSectionHeader(homeContent, "TOP ALBUMS");
        HorizontalScrollView albumsScroll = new HorizontalScrollView(host);
        albumsScroll.setHorizontalScrollBarEnabled(false);
        albumsScroll.setClipToPadding(false);
        albumsScroll.setPadding(dp(host, sidePadDp), dp(host, 4), dp(host, sidePadDp), dp(host, 4));
        homeContent.addView(albumsScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        albumsRow = new LinearLayout(host);
        albumsRow.setOrientation(LinearLayout.HORIZONTAL);
        albumsScroll.addView(albumsRow, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        // Section 4: QUICK PICKS
        quickPicksStatus = addSectionHeader(homeContent, "QUICK PICKS");
        HorizontalScrollView quickPicksScroll = new HorizontalScrollView(host);
        quickPicksScroll.setHorizontalScrollBarEnabled(false);
        quickPicksScroll.setClipToPadding(false);
        quickPicksScroll.setPadding(dp(host, sidePadDp), dp(host, 4), dp(host, sidePadDp), dp(host, 4));
        homeContent.addView(quickPicksScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        quickPicksRow = new LinearLayout(host);
        quickPicksRow.setOrientation(LinearLayout.HORIZONTAL);
        quickPicksScroll.addView(quickPicksRow, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        // Section 5: MUSIC FOR YOU
        mfyStatus = addSectionHeader(homeContent, "MUSIC FOR YOU");
        mfySubtitle = new TextView(host);
        mfySubtitle.setTextColor(0xFF9A9AA4);
        mfySubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        mfySubtitle.setSingleLine(true);
        mfySubtitle.setEllipsize(TextUtils.TruncateAt.END);
        mfySubtitle.setVisibility(View.GONE);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.setMargins(dp(host, sidePadDp + 2), 0, dp(host, sidePadDp + 2), dp(host, 6));
        homeContent.addView(mfySubtitle, subLp);

        mfyListContainer = new LinearLayout(host);
        mfyListContainer.setOrientation(LinearLayout.VERTICAL);
        mfyListContainer.setPadding(dp(host, sidePadDp), 0, dp(host, sidePadDp), 0);
        homeContent.addView(mfyListContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // ---------------- SEARCH RESULTS PANEL
        searchPanel = new LinearLayout(host);
        searchPanel.setOrientation(LinearLayout.VERTICAL);
        searchPanel.setVisibility(View.GONE);
        root.addView(searchPanel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        resultsStatus = addSectionHeader(searchPanel, "RESULTS");

        stateBox = new LinearLayout(host);
        stateBox.setOrientation(LinearLayout.VERTICAL);
        stateBox.setGravity(Gravity.CENTER);
        stateBox.setPadding(dp(host, 24), dp(host, 24), dp(host, 24), dp(host, 24));
        stateBox.setVisibility(View.GONE);
        searchPanel.addView(stateBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        stateMsg = new TextView(host);
        stateMsg.setTextColor(0xFF9A9AA4);
        stateMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        stateMsg.setGravity(Gravity.CENTER);
        stateBox.addView(stateMsg);

        retryBtn = new TextView(host);
        retryBtn.setText("Retry");
        retryBtn.setTextColor(OLED_INK);
        retryBtn.setTypeface(Typeface.DEFAULT_BOLD);
        retryBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        retryBtn.setPadding(dp(host, 20), dp(host, 9), dp(host, 20), dp(host, 9));
        GradientDrawable retryBg = new GradientDrawable();
        retryBg.setCornerRadius(dp(host, 999));
        retryBg.setColor(AMBER);
        retryBtn.setBackground(retryBg);
        retryBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(host, 14);
        stateBox.addView(retryBtn, rLp);

        resultsListView = new ListView(host);
        resultsListView.setDivider(null);
        resultsListView.setDividerHeight(0);
        resultsListView.setClipToPadding(false);
        resultsListView.setVerticalScrollBarEnabled(false);
        resultsListView.setPadding(dp(host, sidePadDp), 0, dp(host, sidePadDp), dp(host, 24));
        searchPanel.addView(resultsListView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        searchAdapter = new TrackAdapter(host);
        resultsListView.setAdapter(searchAdapter);

        wireEvents();
    }

    private TextView addSectionHeader(LinearLayout parent, String title) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(host, sidePadDp + 2), dp(host, 14), dp(host, sidePadDp + 2), dp(host, 4));
        parent.addView(row, lp);

        TextView label = new TextView(host);
        label.setText(title);
        int acc = AccentManager.getAccentColor(host);
        label.setTextColor(acc != 0 ? acc : AMBER);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setLetterSpacing(0.12f);
        row.addView(label, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if ("YOUR ONLINE PLAYLISTS".equals(title)) {
            onlinePlaylistsHeader = label;
            sectionHeaderLabels.add(label);
        } else if ("NEW RELEASES".equals(title)) {
            newReleasesHeader = label;
            sectionHeaderLabels.add(label);
        } else if ("TOP TRENDING".equals(title)) {
            topTrendingHeader = label;
            sectionHeaderLabels.add(label);
        } else if ("TOP ALBUMS".equals(title)) {
            topAlbumsHeader = label;
            sectionHeaderLabels.add(label);
        } else if ("QUICK PICKS".equals(title)) {
            quickPicksHeader = label;
            sectionHeaderLabels.add(label);
        } else if ("MUSIC FOR YOU".equals(title)) {
            musicForYouHeader = label;
            sectionHeaderLabels.add(label);
        } else if ("RESULTS".equals(title)) {
            resultsHeader = label;
        }

        TextView status = new TextView(host);
        status.setTextColor(0xFF787884);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        row.addView(status, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return status;
    }

    List<TextView> sectionHeaders() {
        return new ArrayList<>(sectionHeaderLabels);
    }

    View view() { return root; }

    void setOnTrackTap(OnTrackTap listener) {
        this.onTrackTap = listener;
    }

    ArrayList<Track> items() {
        if (!activeQuery.isEmpty() && searchAdapter.getCount() > 0) {
            return searchAdapter.items();
        }
        ArrayList<Track> combined = new ArrayList<>(musicForYou);
        if (combined.isEmpty()) combined.addAll(trendingTracks);
        if (combined.isEmpty()) combined.addAll(newReleasesTracks);
        if (combined.isEmpty()) combined.addAll(quickPicksTracks);
        return combined;
    }

    private void dispatchTrackTap(Track t, List<Track> sourceList, int posHint) {
        if (t == null) return;
        hideKeyboard();
        ArrayList<Track> queue = sourceList != null ? new ArrayList<>(sourceList) : new ArrayList<>();
        int idx = -1;
        for (int i = 0; i < queue.size(); i++) {
            if (queue.get(i).key().equals(t.key())) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            if (posHint >= 0 && posHint < queue.size()) idx = posHint;
            else {
                queue.add(0, t);
                idx = 0;
            }
        }
        if (onTrackTap != null) {
            onTrackTap.onTrackTap(t, queue, idx);
        } else if (host instanceof MainActivity) {
            ((MainActivity) host).playQueue(queue, idx);
        }
    }

    private void wireEvents() {
        clearBtn.setOnClickListener(v -> searchEdit.setText(""));

        retryBtn.setOnClickListener(v -> {
            if (activeQuery.isEmpty()) loadHomeSections(true);
            else runSearchNow(activeQuery);
        });

        searchAdapter.setOnRowTap(t -> dispatchTrackTap(t, searchAdapter.items(), -1));
        searchAdapter.setOnOptions((t, longPress) ->
                TrackOptions.show(host, t, TrackOptions.Remote.LIBRARY, null));

        resultsListView.setOnItemClickListener((AdapterView<?> av, View v, int pos, long id) -> {
            Track t = searchAdapter.getItem(pos);
            dispatchTrackTap(t, searchAdapter.items(), pos);
        });

        searchEdit.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                if (pendingSearch != null) ui.removeCallbacks(pendingSearch);
                String q = searchEdit.getText() == null ? ""
                        : searchEdit.getText().toString().trim();
                activeQuery = q;
                hideKeyboard();
                if (q.isEmpty()) showHomeMode();
                else runSearchNow(q);
                return true;
            }
            return false;
        });

        searchEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                String q = s == null ? "" : s.toString().trim();
                clearBtn.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
                if (pendingSearch != null) ui.removeCallbacks(pendingSearch);
                activeQuery = q;
                if (q.isEmpty()) {
                    searchSeq++;
                    showHomeMode();
                    return;
                }
                final String target = q;
                showSearchPendingMode(target);
                pendingSearch = () -> runSearchNow(target);
                ui.postDelayed(pendingSearch, SEARCH_DEBOUNCE_MS);
            }
        });
    }

    void onActivated() {
        applyAccent(AccentManager.getAccentColor(host));
        if (activeQuery.isEmpty() && !homeLoaded && !homeLoading) {
            loadHomeSections(false);
        }
    }

    void scrollToTopAndRefresh() {
        if (!activeQuery.isEmpty()) {
            clearQuery();
        }
        if (homeScroll != null) {
            homeScroll.smoothScrollTo(0, 0);
        }
        if (!homeLoading) {
            showRefreshingIndicator();
            loadHomeSections(true);
        }
    }

    void refreshOnlinePlaylists() {
        if (onlinePlaylistsRow == null) return;
        onlinePlaylistsRow.removeAllViews();
        ArrayList<Playlists.Playlist> lists = Playlists.loadOnline(host);
        for (int i = 0; i < lists.size(); i++) {
            onlinePlaylistsRow.addView(buildOnlinePlaylistCard(lists.get(i)));
        }
        ArrayList<Playlists.SavedAlbum> savedAlbums = Playlists.loadSavedOnlineAlbums(host);
        for (int i = 0; i < savedAlbums.size(); i++) {
            onlinePlaylistsRow.addView(buildSavedOnlineAlbumCard(savedAlbums.get(i)));
        }
    }

    private View buildSavedOnlineAlbumCard(final Playlists.SavedAlbum sa) {
        int cardW = dp(host, 136);
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(host, 14));
        bg.setColor(CARD_SURFACE);
        bg.setStroke(dp(host, 1), CARD_STROKE);
        card.setBackground(bg);
        card.setClickable(true);
        card.setFocusable(true);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                cardW, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, 0, dp(host, 10), 0);
        card.setLayoutParams(clp);

        FrameLayout artBox = new FrameLayout(host);
        GradientDrawable artBg = new GradientDrawable();
        artBg.setCornerRadii(new float[]{
                dp(host, 14), dp(host, 14), dp(host, 14), dp(host, 14), 0, 0, 0, 0});
        artBg.setColor(0xFF1C1C24);
        artBox.setBackground(artBg);
        artBox.setClipToOutline(true);
        card.addView(artBox, new LinearLayout.LayoutParams(cardW, cardW));

        ImageView fallback = new ImageView(host);
        fallback.setImageResource(R.drawable.ic_album_round);
        fallback.setColorFilter(0xFF6E6A76);
        FrameLayout.LayoutParams fbLp = new FrameLayout.LayoutParams(dp(host, 30), dp(host, 30));
        fbLp.gravity = Gravity.CENTER;
        artBox.addView(fallback, fbLp);

        ImageView art = new ImageView(host);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artBox.addView(art, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        TextView albumPill = makeBadge("ALBUM", 0xCC181820, 0xFFE4E4EC);
        FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        bLp.gravity = Gravity.TOP | Gravity.END;
        bLp.setMargins(0, dp(host, 8), dp(host, 8), 0);
        artBox.addView(albumPill, bLp);

        loadRemoteUrlThumb(sa.browseId, sa.artworkUrl, art, fallback);

        LinearLayout meta = new LinearLayout(host);
        meta.setOrientation(LinearLayout.VERTICAL);
        meta.setPadding(dp(host, 10), dp(host, 8), dp(host, 10), dp(host, 10));
        card.addView(meta, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(host);
        title.setText(sa.title.isEmpty() ? "Saved Album" : sa.title);
        title.setTextColor(0xFFFFFFFF);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(title);

        String subText = sa.artist;
        if (!sa.year.isEmpty()) {
            subText = subText.isEmpty() ? sa.year : subText + " \u00B7 " + sa.year;
        }
        TextView sub = new TextView(host);
        sub.setText(subText.isEmpty() ? "Saved Album" : subText);
        sub.setTextColor(0xFF9A9AA4);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(host, 3);
        meta.addView(sub, sLp);

        card.setOnClickListener(v -> {
            if (host instanceof MainActivity) {
                ((MainActivity) host).pushAlbum(sa.toAlbumCard());
            }
        });
        card.setOnLongClickListener(v -> {
            Playlists.removeSavedOnlineAlbum(host, sa.browseId);
            Toast.makeText(host, "Removed saved album", Toast.LENGTH_SHORT).show();
            refreshOnlinePlaylists();
            return true;
        });
        return card;
    }

    private View buildOnlinePlaylistCard(final Playlists.Playlist p) {
        int cardW = dp(host, 136);
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(host, 14));
        bg.setColor(CARD_SURFACE);
        bg.setStroke(dp(host, 1), CARD_STROKE);
        card.setBackground(bg);
        card.setClickable(true);
        card.setFocusable(true);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                cardW, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, 0, dp(host, 10), 0);
        card.setLayoutParams(clp);

        FrameLayout artBox = new FrameLayout(host);
        GradientDrawable artBg = new GradientDrawable();
        artBg.setCornerRadii(new float[]{
                dp(host, 14), dp(host, 14), dp(host, 14), dp(host, 14), 0, 0, 0, 0});
        artBg.setColor(0xFF1C1C24);
        artBox.setBackground(artBg);
        artBox.setClipToOutline(true);
        card.addView(artBox, new LinearLayout.LayoutParams(cardW, cardW));

        boolean isLiked = Playlists.ONLINE_LIKED_NAME.equalsIgnoreCase(p.name);
        ImageView fallback = new ImageView(host);
        fallback.setImageResource(isLiked ? R.drawable.ic_heart_filled : R.drawable.ic_playlist);
        fallback.setColorFilter(isLiked ? AccentManager.getAccentColor(host) : 0xFF9A9AA4);
        FrameLayout.LayoutParams fbLp = new FrameLayout.LayoutParams(dp(host, 34), dp(host, 34));
        fbLp.gravity = Gravity.CENTER;
        artBox.addView(fallback, fbLp);

        ArrayList<Track> resolved = Playlists.tracks(host, p);
        ArrayList<String> coverUrls = Playlists.resolvePlaylistCoverArtUrls(resolved);
        if (coverUrls.size() >= 4) {
            LinearLayout collage = new LinearLayout(host);
            collage.setOrientation(LinearLayout.VERTICAL);
            artBox.addView(collage, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

            int idx = 0;
            for (int r = 0; r < 2; r++) {
                LinearLayout row = new LinearLayout(host);
                row.setOrientation(LinearLayout.HORIZONTAL);
                collage.addView(row, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
                for (int c = 0; c < 2; c++) {
                    ImageView cell = new ImageView(host);
                    cell.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    row.addView(cell, new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
                    String artUrl = coverUrls.get(idx++);
                    loadRemoteUrlThumb(p.name + ":" + idx, artUrl, cell, fallback);
                }
            }
        } else {
            ImageView art = new ImageView(host);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            artBox.addView(art, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            if (!coverUrls.isEmpty()) {
                loadRemoteUrlThumb(p.name + ":0", coverUrls.get(0), art, fallback);
            }
        }

        LinearLayout meta = new LinearLayout(host);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.setPadding(dp(host, 10), dp(host, 8), dp(host, 4), dp(host, 10));
        card.addView(meta, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout textCol = new LinearLayout(host);
        textCol.setOrientation(LinearLayout.VERTICAL);
        meta.addView(textCol, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(host);
        title.setText(p.name);
        title.setTextColor(0xFFFFFFFF);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(title);

        int count = resolved.size();
        TextView sub = new TextView(host);
        sub.setText(count + (count == 1 ? " track" : " tracks"));
        sub.setTextColor(0xFF9A9AA4);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(host, 3);
        textCol.addView(sub, sLp);

        ImageView moreBtn = new ImageView(host);
        moreBtn.setImageResource(R.drawable.ic_more_vert);
        moreBtn.setColorFilter(0xFF9A9AA4);
        moreBtn.setPadding(dp(host, 6), dp(host, 6), dp(host, 6), dp(host, 6));
        moreBtn.setClickable(true);
        moreBtn.setFocusable(true);
        moreBtn.setContentDescription("Playlist options");
        meta.addView(moreBtn, new LinearLayout.LayoutParams(dp(host, 28), dp(host, 28)));

        Runnable openOptions = () -> showOnlinePlaylistOptionsSheet(
                host,
                p.name,
                newName -> {
                    refreshOnlinePlaylists();
                    if (host instanceof MainActivity) {
                        ((MainActivity) host).refreshPlaylistCounts();
                    }
                },
                () -> {
                    refreshOnlinePlaylists();
                    if (host instanceof MainActivity) {
                        ((MainActivity) host).refreshPlaylistCounts();
                    }
                });

        moreBtn.setOnClickListener(v -> openOptions.run());
        card.setOnLongClickListener(v -> {
            openOptions.run();
            return true;
        });

        card.setOnClickListener(v -> {
            if (host instanceof MainActivity) {
                ((MainActivity) host).pushOnlinePlaylist(p.name);
            }
        });
        return card;
    }

    interface OnlinePlaylistRenameCallback {
        void onUpdated(String updatedName);
    }

    static void showOnlinePlaylistOptionsSheet(final Activity host,
                                               final String playlistName,
                                               final OnlinePlaylistRenameCallback onUpdated,
                                               final Runnable onDeleted) {
        if (host == null || playlistName == null) return;
        final boolean isLiked = Playlists.ONLINE_LIKED_NAME.equalsIgnoreCase(playlistName);
        int count = 0;
        for (Playlists.Playlist pl : Playlists.loadOnline(host)) {
            if (playlistName.equalsIgnoreCase(pl.name)) {
                count = Playlists.tracks(host, pl).size();
                break;
            }
        }

        final LinearLayout panel = SheetKit.panel(host);
        panel.setPadding(dp(host, 18), 0, dp(host, 18), dp(host, 16));
        panel.addView(SheetKit.header(host));

        TextView title = new TextView(host);
        title.setText(playlistName);
        title.setTextSize(17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFFFFFFF);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        panel.addView(title);

        TextView sub = new TextView(host);
        sub.setText(count + (count == 1 ? " track" : " tracks"));
        sub.setTextSize(12.5f);
        sub.setTextColor(0xFF9A9AA4);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(host, 2);
        slp.bottomMargin = dp(host, 12);
        panel.addView(sub, slp);

        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];
        if (isLiked) {
            panel.addView(sheetActionRow(host, "Clear liked songs", 0xFFE5484D, () ->
                    SheetKit.close(holder[0], () -> promptClearOnlineLikedSheet(host, onUpdated))));
        } else {
            panel.addView(sheetActionRow(host, "Rename playlist", 0xFFFFFFFF, () ->
                    SheetKit.close(holder[0], () -> promptRenameOnlinePlaylistSheet(
                            host, playlistName, onUpdated))));
            View div = new View(host);
            div.setBackgroundColor(0x14FFFFFF);
            panel.addView(div, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(host, 1))));
            panel.addView(sheetActionRow(host, "Delete playlist", 0xFFE5484D, () ->
                    SheetKit.close(holder[0], () -> promptDeleteOnlinePlaylistSheet(
                            host, playlistName, onDeleted))));
        }

        holder[0] = SheetKit.show(host, panel, null, null, 0.55f, null);
    }

    private static void promptRenameOnlinePlaylistSheet(final Activity host,
                                                        final String oldName,
                                                        final OnlinePlaylistRenameCallback onUpdated) {
        final LinearLayout panel = SheetKit.panel(host);
        panel.setPadding(dp(host, 18), 0, dp(host, 18), dp(host, 16));
        panel.addView(SheetKit.header(host));

        TextView title = new TextView(host);
        title.setText("Rename playlist");
        title.setTextSize(17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFFFFFFF);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = dp(host, 12);
        panel.addView(title, tlp);

        final EditText input = new EditText(host);
        input.setText(oldName);
        input.setHint("Playlist name");
        input.setHintTextColor(0xFF747480);
        input.setTextColor(0xFFFFFFFF);
        input.setTextSize(15f);
        input.setSingleLine(true);
        input.setPadding(dp(host, 14), dp(host, 12), dp(host, 14), dp(host, 12));
        GradientDrawable inBg = new GradientDrawable();
        inBg.setCornerRadius(dp(host, 14));
        inBg.setColor(0xFF0B0B0E);
        inBg.setStroke(Math.max(1, dp(host, 1)), 0xFF282834);
        input.setBackground(inBg);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.bottomMargin = dp(host, 14);
        panel.addView(input, ilp);

        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];
        int acc = AccentManager.getAccentColor(host);
        TextView saveBtn = sheetPillBtn(host, "Save", acc, ThemeManager.onAccentFor(host, acc), () -> {
            String next = input.getText().toString().trim();
            if (next.isEmpty()) {
                input.setError("Give the playlist a name");
                return;
            }
            if (next.equals(oldName)) {
                SheetKit.close(holder[0], null);
                return;
            }
            if (!Playlists.renameOnline(host, oldName, next)) {
                input.setError("Name unavailable or already exists");
                return;
            }
            SheetKit.close(holder[0], () -> {
                Toast.makeText(host, "Renamed to " + next, Toast.LENGTH_SHORT).show();
                if (onUpdated != null) onUpdated.onUpdated(next);
            });
        });
        panel.addView(saveBtn);

        holder[0] = SheetKit.show(host, panel, null, null, 0.65f, null);
        if (holder[0] != null && holder[0].getWindow() != null) {
            holder[0].getWindow().clearFlags(
                    android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            holder[0].getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        input.requestFocus();
        input.setSelection(input.getText().length());
    }

    private static void promptDeleteOnlinePlaylistSheet(final Activity host,
                                                        final String name,
                                                        final Runnable onDeleted) {
        final LinearLayout panel = SheetKit.panel(host);
        panel.setPadding(dp(host, 18), 0, dp(host, 18), dp(host, 16));
        panel.addView(SheetKit.header(host));

        TextView title = new TextView(host);
        title.setText("Delete \u201C" + name + "\u201D?");
        title.setTextSize(17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFFFFFFF);
        panel.addView(title);

        TextView msg = new TextView(host);
        msg.setText("Removes this online playlist from your saved library.");
        msg.setTextSize(13f);
        msg.setTextColor(0xFF9A9AA4);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(host, 6);
        mlp.bottomMargin = dp(host, 16);
        panel.addView(msg, mlp);

        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];
        panel.addView(sheetPillBtn(host, "Delete playlist", 0xFFE5484D, 0xFFFFF5F5, () -> {
            Playlists.deleteOnline(host, name);
            SheetKit.close(holder[0], () -> {
                Toast.makeText(host, "Deleted " + name, Toast.LENGTH_SHORT).show();
                if (onDeleted != null) onDeleted.run();
            });
        }));

        TextView cancel = sheetPillBtn(host, "Cancel", 0x1AFFFFFF, 0xFFFFFFFF,
                () -> SheetKit.close(holder[0], null));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(host, 8);
        cancel.setLayoutParams(clp);
        panel.addView(cancel);

        holder[0] = SheetKit.show(host, panel, null, null, 0.55f, null);
    }

    private static void promptClearOnlineLikedSheet(final Activity host,
                                                    final OnlinePlaylistRenameCallback onUpdated) {
        final LinearLayout panel = SheetKit.panel(host);
        panel.setPadding(dp(host, 18), 0, dp(host, 18), dp(host, 16));
        panel.addView(SheetKit.header(host));

        TextView title = new TextView(host);
        title.setText("Clear liked songs?");
        title.setTextSize(17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFFFFFFF);
        panel.addView(title);

        TextView msg = new TextView(host);
        msg.setText("Online Liked Songs stays pinned, and all liked tracks inside it are cleared.");
        msg.setTextSize(13f);
        msg.setTextColor(0xFF9A9AA4);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(host, 6);
        mlp.bottomMargin = dp(host, 16);
        panel.addView(msg, mlp);

        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];
        panel.addView(sheetPillBtn(host, "Clear liked songs", 0xFFE5484D, 0xFFFFF5F5, () -> {
            Playlists.clearOnlineLiked(host);
            SheetKit.close(holder[0], () -> {
                Toast.makeText(host, "Cleared Online Liked Songs", Toast.LENGTH_SHORT).show();
                if (onUpdated != null) onUpdated.onUpdated(Playlists.ONLINE_LIKED_NAME);
            });
        }));

        TextView cancel = sheetPillBtn(host, "Cancel", 0x1AFFFFFF, 0xFFFFFFFF,
                () -> SheetKit.close(holder[0], null));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(host, 8);
        cancel.setLayoutParams(clp);
        panel.addView(cancel);

        holder[0] = SheetKit.show(host, panel, null, null, 0.55f, null);
    }

    private static TextView sheetActionRow(Activity host, String label, int color, Runnable onClick) {
        TextView row = new TextView(host);
        row.setText(label);
        row.setTextSize(15f);
        row.setTypeface(Typeface.DEFAULT_BOLD);
        row.setTextColor(color);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(host, 6), dp(host, 14), dp(host, 6), dp(host, 14));
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    private static TextView sheetPillBtn(Activity host, String label, int bgColor,
                                          int fgColor, Runnable onClick) {
        TextView btn = new TextView(host);
        btn.setText(label);
        btn.setTextSize(14.5f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(fgColor);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(0, dp(host, 13), 0, dp(host, 13));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(host, 24));
        bg.setColor(bgColor);
        btn.setBackground(bg);
        btn.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btn.setOnClickListener(v -> onClick.run());
        return btn;
    }

    void applyDockClearance(int px) {
        int padBottom = Math.max(dp(host, 16), px);
        if (resultsListView != null) {
            resultsListView.setPadding(resultsListView.getPaddingLeft(),
                    resultsListView.getPaddingTop(),
                    resultsListView.getPaddingRight(), padBottom);
        }
        if (homeContent != null) {
            homeContent.setPadding(homeContent.getPaddingLeft(),
                    homeContent.getPaddingTop(),
                    homeContent.getPaddingRight(), padBottom);
        }
    }

    void applyAccent(int accentColor) {
        int acc = accentColor != 0 ? accentColor : AccentManager.getAccentColor(host);
        if (acc == 0) acc = AMBER;
        for (TextView header : sectionHeaderLabels) {
            if (header != null) header.setTextColor(acc);
        }
        if (onlinePlaylistsHeader != null) onlinePlaylistsHeader.setTextColor(acc);
        if (newReleasesHeader != null) newReleasesHeader.setTextColor(acc);
        if (topTrendingHeader != null) topTrendingHeader.setTextColor(acc);
        if (topAlbumsHeader != null) topAlbumsHeader.setTextColor(acc);
        if (quickPicksHeader != null) quickPicksHeader.setTextColor(acc);
        if (musicForYouHeader != null) musicForYouHeader.setTextColor(acc);
        if (resultsHeader != null) resultsHeader.setTextColor(acc);
        if (refreshPill != null) {
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setCornerRadius(dp(host, 999));
            pillBg.setColor(OLED_INK);
            pillBg.setStroke(dp(host, 1), acc);
            refreshPill.setBackground(pillBg);
        }
        if (refreshSpinner != null) {
            refreshSpinner.setIndeterminateTintList(ColorStateList.valueOf(acc));
        }
        if (refreshPillText != null) {
            refreshPillText.setTextColor(acc);
        }
        if (newPlaylistBtn != null) {
            GradientDrawable npBg = new GradientDrawable();
            npBg.setCornerRadius(dp(host, 999));
            npBg.setColor(acc);
            newPlaylistBtn.setBackground(npBg);
            newPlaylistBtn.setTextColor(ThemeManager.onAccentFor(host, acc));
        }
        if (retryBtn != null) {
            GradientDrawable retryBg = new GradientDrawable();
            retryBg.setCornerRadius(dp(host, 999));
            retryBg.setColor(acc);
            retryBtn.setBackground(retryBg);
            retryBtn.setTextColor(ThemeManager.onAccentFor(host, acc));
        }
        if (searchAdapter != null) searchAdapter.setAccent(acc);
        refreshOnlinePlaylists();
        syncPlayhead();
    }

    void syncPlayhead() {
        PlayerService svc = PlayerService.peek();
        Track cur = svc == null ? null : svc.current();
        String key = cur == null ? null : cur.key();
        boolean playing = svc != null && svc.isPlaying();
        searchAdapter.setCurrent(key, playing);
        updateMusicForYouPlayhead(key, playing);
    }

    private void updateMusicForYouPlayhead(String currentKey, boolean playing) {
        if (mfyListContainer == null) return;
        int accent = AccentManager.getAccentColor(host);
        int normal = ThemeManager.text(host);
        int muted = ThemeManager.text3(host);
        int count = Math.min(mfyListContainer.getChildCount(), musicForYou.size());
        for (int i = 0; i < count; i++) {
            View row = mfyListContainer.getChildAt(i);
            Track t = musicForYou.get(i);
            boolean isCurrent = currentKey != null && currentKey.equals(t.key());
            TextView title = row.findViewById(R.id.itemTitle);
            ImageView playingIcon = row.findViewById(R.id.itemPlayingIcon);
            if (title != null) title.setTextColor(isCurrent ? accent : normal);
            if (playingIcon != null) {
                playingIcon.setColorFilter(isCurrent ? accent : muted);
                playingIcon.setVisibility(isCurrent && playing ? View.VISIBLE : View.GONE);
            }
        }
    }

    boolean hasQuery() {
        return !activeQuery.isEmpty();
    }

    void clearQuery() {
        searchEdit.setText("");
    }

    private void showHomeMode() {
        searchPanel.setVisibility(View.GONE);
        if (stateBox != null) stateBox.setVisibility(View.GONE);
        if (homeContainer != null) homeContainer.setVisibility(View.VISIBLE);
        homeScroll.setVisibility(View.VISIBLE);
        if (!homeLoaded && !homeLoading) {
            loadHomeSections(false);
        }
    }

    private void showSearchPendingMode(final String query) {
        if (homeContainer != null) homeContainer.setVisibility(View.GONE);
        homeScroll.setVisibility(View.GONE);
        if (refreshPill != null) refreshPill.setVisibility(View.GONE);
        searchPanel.setVisibility(View.VISIBLE);
        resultsStatus.setText("Searching\u2026");
        if (searchAdapter.getCount() == 0) {
            showState("Searching for \u201C" + query + "\u201D\u2026", false);
        }
    }

    private void showPullHint(float pullPx, boolean pastThreshold) {
        if (refreshPill == null || homeContent == null) return;
        homeContent.setTranslationY(pullPx);
        refreshPill.setVisibility(pullPx > dp(host, 12) ? View.VISIBLE : View.GONE);
        float alpha = Math.min(1f, Math.max(0f, pullPx / dp(host, 60)));
        refreshPill.setAlpha(alpha);
        if (refreshSpinner != null) {
            refreshSpinner.setVisibility(pastThreshold ? View.VISIBLE : View.GONE);
        }
        if (refreshPillText != null) {
            refreshPillText.setText(pastThreshold ? "Release to refresh" : "Pull to refresh");
        }
    }

    private void showRefreshingIndicator() {
        if (refreshPill == null || homeContent == null) return;
        homeContent.animate().translationY(dp(host, 48)).setDuration(150).start();
        refreshPill.setVisibility(View.VISIBLE);
        refreshPill.setAlpha(1f);
        if (refreshSpinner != null) refreshSpinner.setVisibility(View.VISIBLE);
        if (refreshPillText != null) refreshPillText.setText("Refreshing catalog\u2026");
    }

    private void collapseRefreshIndicator() {
        if (homeContent != null) {
            homeContent.animate().translationY(0f).setDuration(200).start();
        }
        if (refreshPill != null) {
            refreshPill.animate().alpha(0f).setDuration(180).withEndAction(() -> {
                if (!homeLoading && refreshPill != null) {
                    refreshPill.setVisibility(View.GONE);
                    refreshPill.setAlpha(1f);
                }
            }).start();
        }
    }

    private void onHomeSectionDone(int seq) {
        if (seq != homeLoadSeq) return;
        pendingHomeSections--;
        if (pendingHomeSections <= 0) {
            pendingHomeSections = 0;
            homeLoaded = true;
            homeLoading = false;
            collapseRefreshIndicator();
        }
    }

    private void loadHomeSections(final boolean forceRefresh) {
        final int seq = ++homeLoadSeq;
        homeLoading = true;
        pendingHomeSections = 5;
        if (forceRefresh) {
            OnlineCatalogClient.clearCatalogCache(host);
        }
        newReleasesStatus.setText("Loading\u2026");
        trendingStatus.setText("Loading\u2026");
        albumsStatus.setText("Loading\u2026");
        quickPicksStatus.setText("Loading\u2026");
        mfyStatus.setText("Loading\u2026");

        // 1. NEW RELEASES (newly added songs tailored to Preferred Languages)
        NETWORK_POOL.execute(() -> {
            try {
                List<Track> fetched = OnlineCatalogClient.fetchNewReleases(host, forceRefresh);
                ui.post(() -> {
                    if (seq != homeLoadSeq) return;
                    newReleasesTracks.clear();
                    newReleasesTracks.addAll(fetched);
                    newReleasesStatus.setText(newReleasesTracks.size() + " tracks");
                    renderTrackCarousel(newReleasesRow, newReleasesTracks);
                    onHomeSectionDone(seq);
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (seq != homeLoadSeq) return;
                    newReleasesStatus.setText("Unavailable");
                    onHomeSectionDone(seq);
                });
            }
        });

        // 2. TOP TRENDING (24-50 tracks)
        NETWORK_POOL.execute(() -> {
            try {
                List<Track> fetched = OnlineCatalogClient.fetchTopTrendingSongs(host, forceRefresh);
                ui.post(() -> {
                    if (seq != homeLoadSeq) return;
                    trendingTracks.clear();
                    trendingTracks.addAll(fetched);
                    trendingStatus.setText(trendingTracks.size() + " tracks");
                    renderTrendingCarousel();
                    onHomeSectionDone(seq);
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (seq != homeLoadSeq) return;
                    trendingStatus.setText("Unavailable");
                    onHomeSectionDone(seq);
                });
            }
        });

        // 3. TOP ALBUMS (20-24 studio album cards)
        NETWORK_POOL.execute(() -> {
            try {
                List<OnlineCatalogClient.AlbumCard> fetched =
                        OnlineCatalogClient.fetchTopAlbums(host, forceRefresh);
                ui.post(() -> {
                    if (seq != homeLoadSeq) return;
                    topAlbums.clear();
                    topAlbums.addAll(fetched);
                    albumsStatus.setText(topAlbums.size() + " albums");
                    renderAlbumsCarousel();
                    onHomeSectionDone(seq);
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (seq != homeLoadSeq) return;
                    albumsStatus.setText("Unavailable");
                    onHomeSectionDone(seq);
                });
            }
        });

        // 4. QUICK PICKS
        NETWORK_POOL.execute(() -> {
            try {
                List<Track> fetched = OnlineCatalogClient.fetchQuickPicks(host, forceRefresh);
                ui.post(() -> {
                    if (seq != homeLoadSeq) return;
                    quickPicksTracks.clear();
                    quickPicksTracks.addAll(fetched);
                    quickPicksStatus.setText(quickPicksTracks.size() + " tracks");
                    renderTrackCarousel(quickPicksRow, quickPicksTracks);
                    onHomeSectionDone(seq);
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (seq != homeLoadSeq) return;
                    quickPicksStatus.setText("Unavailable");
                    onHomeSectionDone(seq);
                });
            }
        });

        // 5. MUSIC FOR YOU (seeded 20-40 tracks)
        NETWORK_POOL.execute(() -> {
            try {
                OnlineCatalogClient.MusicForYouResult res =
                        OnlineCatalogClient.fetchMusicForYou(host, forceRefresh);
                ui.post(() -> {
                    if (seq != homeLoadSeq) return;
                    musicForYou.clear();
                    musicForYou.addAll(res.tracks);
                    musicForYouSubtitle = res.subtitle;
                    if (!musicForYouSubtitle.isEmpty()) {
                        mfySubtitle.setText(musicForYouSubtitle);
                        mfySubtitle.setVisibility(View.VISIBLE);
                    } else {
                        mfySubtitle.setVisibility(View.GONE);
                    }
                    mfyStatus.setText(musicForYou.size() + " tracks");
                    renderMusicForYouRows();
                    onHomeSectionDone(seq);
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (seq != homeLoadSeq) return;
                    mfyStatus.setText("Unavailable");
                    onHomeSectionDone(seq);
                });
            }
        });
    }

    // ------------------------------------------------------------------ Track carousels (136dp)

    private void renderTrendingCarousel() {
        renderTrackCarousel(trendingRow, trendingTracks);
    }

    private void renderTrackCarousel(LinearLayout row, List<Track> list) {
        if (row == null) return;
        row.removeAllViews();
        for (int i = 0; i < list.size(); i++) {
            final int pos = i;
            final Track t = list.get(i);
            row.addView(buildTrackCarouselCard(t, pos, list));
        }
    }

    private View buildTrackCarouselCard(final Track t, final int pos, final List<Track> queue) {
        int cardW = dp(host, 136);
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(host, 14));
        bg.setColor(CARD_SURFACE);
        bg.setStroke(dp(host, 1), CARD_STROKE);
        card.setBackground(bg);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                cardW, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.rightMargin = dp(host, 10);
        card.setLayoutParams(clp);

        // 136dp cover art container
        FrameLayout artBox = new FrameLayout(host);
        GradientDrawable artBg = new GradientDrawable();
        artBg.setCornerRadii(new float[]{
                dp(host, 14), dp(host, 14), dp(host, 14), dp(host, 14), 0, 0, 0, 0});
        artBg.setColor(0xFF1C1C24);
        artBox.setBackground(artBg);
        artBox.setClipToOutline(true);
        card.addView(artBox, new LinearLayout.LayoutParams(cardW, cardW));

        ImageView fallback = new ImageView(host);
        fallback.setImageResource(R.drawable.ic_note);
        fallback.setColorFilter(0xFF6E6A76);
        FrameLayout.LayoutParams fbLp = new FrameLayout.LayoutParams(dp(host, 28), dp(host, 28));
        fbLp.gravity = Gravity.CENTER;
        artBox.addView(fallback, fbLp);

        ImageView art = new ImageView(host);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artBox.addView(art, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        loadTrackCardThumb(t, art, fallback);

        LinearLayout meta = new LinearLayout(host);
        meta.setOrientation(LinearLayout.VERTICAL);
        meta.setPadding(dp(host, 10), dp(host, 8), dp(host, 10), dp(host, 10));
        card.addView(meta, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(host);
        title.setText(t.title);
        title.setTextColor(0xFFFFFFFF);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        title.setLines(2);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(title);

        TextView artist = new TextView(host);
        artist.setText(t.artist.isEmpty() ? "Online Artist" : t.artist);
        artist.setTextColor(0xFF9A9AA4);
        artist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        artist.setSingleLine(true);
        artist.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(host, 3);
        meta.addView(artist, aLp);

        card.setOnClickListener(v -> dispatchTrackTap(t, queue, pos));
        card.setOnLongClickListener(v -> {
            TrackOptions.show(host, t, TrackOptions.Remote.LIBRARY, null);
            return true;
        });
        return card;
    }

    // ------------------------------------------------------------------ TOP ALBUMS cards (144dp)

    private void renderAlbumsCarousel() {
        albumsRow.removeAllViews();
        for (int i = 0; i < topAlbums.size(); i++) {
            albumsRow.addView(buildAlbumCard(topAlbums.get(i)));
        }
    }

    private View buildAlbumCard(final OnlineCatalogClient.AlbumCard c) {
        int cardW = dp(host, 144);
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(host, 14));
        bg.setColor(CARD_SURFACE);
        bg.setStroke(dp(host, 1), CARD_STROKE);
        card.setBackground(bg);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                cardW, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.rightMargin = dp(host, 10);
        card.setLayoutParams(clp);

        // 144dp cover art container
        FrameLayout artBox = new FrameLayout(host);
        GradientDrawable artBg = new GradientDrawable();
        artBg.setCornerRadii(new float[]{
                dp(host, 14), dp(host, 14), dp(host, 14), dp(host, 14), 0, 0, 0, 0});
        artBg.setColor(0xFF1C1C24);
        artBox.setBackground(artBg);
        artBox.setClipToOutline(true);
        card.addView(artBox, new LinearLayout.LayoutParams(cardW, cardW));

        ImageView fallback = new ImageView(host);
        fallback.setImageResource(R.drawable.ic_album_round);
        fallback.setColorFilter(0xFF6E6A76);
        FrameLayout.LayoutParams fbLp = new FrameLayout.LayoutParams(dp(host, 30), dp(host, 30));
        fbLp.gravity = Gravity.CENTER;
        artBox.addView(fallback, fbLp);

        ImageView art = new ImageView(host);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artBox.addView(art, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        TextView albumPill = makeBadge("ALBUM", 0xCC181820, 0xFFE4E4EC);
        FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        bLp.gravity = Gravity.TOP | Gravity.END;
        bLp.setMargins(0, dp(host, 8), dp(host, 8), 0);
        artBox.addView(albumPill, bLp);

        loadRemoteUrlThumb(c.browseId, c.artworkUrl, art, fallback);

        LinearLayout meta = new LinearLayout(host);
        meta.setOrientation(LinearLayout.VERTICAL);
        meta.setPadding(dp(host, 10), dp(host, 8), dp(host, 10), dp(host, 10));
        card.addView(meta, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(host);
        title.setText(c.title);
        title.setTextColor(0xFFFFFFFF);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        title.setLines(2);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(title);

        String subText = c.artist;
        if (!c.year.isEmpty()) {
            subText = subText.isEmpty() ? c.year : subText + " \u00B7 " + c.year;
        }
        TextView sub = new TextView(host);
        sub.setText(subText.isEmpty() ? "Album" : subText);
        sub.setTextColor(0xFF9A9AA4);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(host, 3);
        meta.addView(sub, sLp);

        card.setOnClickListener(v -> {
            if (host instanceof MainActivity) {
                ((MainActivity) host).pushAlbum(c);
            }
        });
        return card;
    }

    // ------------------------------------------------------------------ MUSIC FOR YOU vertical rows

    private void renderMusicForYouRows() {
        if (mfyListContainer == null) return;
        mfyListContainer.removeAllViews();
        for (int i = 0; i < musicForYou.size(); i++) {
            final int pos = i;
            final Track t = musicForYou.get(i);
            mfyListContainer.addView(buildTrackRowView(t,
                    () -> dispatchTrackTap(t, musicForYou, pos)));
        }
    }

    private View buildTrackRowView(final Track t, final Runnable onTap) {
        View v = LayoutInflater.from(host).inflate(R.layout.item_track, null, false);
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
        sub.setText(t.artist.isEmpty() ? "Unknown artist" : t.artist);
        durView.setText(t.durationMs > 0 ? Utils.fmtDuration(t.durationMs) : "");

        playingIcon.setColorFilter(isCurrent ? accent : ThemeManager.text3(host));
        playingIcon.setVisibility(isCurrent && playing ? View.VISIBLE : View.GONE);

        if (badgeView != null) {
            badgeView.setText("");
            badgeView.setVisibility(View.GONE);
        }

        loadTrackCardThumb(t, thumb, fallback);

        if (more != null) {
            more.setOnClickListener(vv -> {
                vv.setPressed(false);
                TrackOptions.show(host, t, TrackOptions.Remote.LIBRARY, null);
            });
        }
        v.setOnClickListener(vv -> { if (onTap != null) onTap.run(); });
        v.setOnLongClickListener(vv -> {
            TrackOptions.show(host, t, TrackOptions.Remote.LIBRARY, null);
            return true;
        });
        return v;
    }

    // ------------------------------------------------------------------ Search results mode

    private void runSearchNow(final String query) {
        final int seq = ++searchSeq;
        if (homeContainer != null) homeContainer.setVisibility(View.GONE);
        homeScroll.setVisibility(View.GONE);
        if (refreshPill != null) refreshPill.setVisibility(View.GONE);
        searchPanel.setVisibility(View.VISIBLE);
        resultsStatus.setText("Searching\u2026");
        if (searchAdapter.getCount() == 0) {
            showState("Searching for \u201C" + query + "\u201D\u2026", false);
        }
        NETWORK_POOL.execute(() -> {
            try {
                List<Track> found = OnlineCatalogClient.filterTeasers(
                        OnlineCatalogClient.searchSongs(host, query));
                if (!found.isEmpty()) {
                    try { new Prefs(host).addOnlineSearch(query); } catch (Exception ignored) { }
                }
                ui.post(() -> {
                    if (seq != searchSeq || !query.equals(activeQuery)) return;
                    if (found.isEmpty()) {
                        showState("No songs found for \u201C" + query + "\u201D", false);
                    } else {
                        showSearchTracks(new ArrayList<>(found), found.size() + " results");
                    }
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (seq != searchSeq || !query.equals(activeQuery)) return;
                    showState("Search failed. Check your connection and retry.", true);
                });
            }
        });
    }

    private void showSearchTracks(ArrayList<Track> tracks, String status) {
        resultsStatus.setText(status);
        stateBox.setVisibility(View.GONE);
        resultsListView.setVisibility(View.VISIBLE);
        PlayerService svc = PlayerService.peek();
        Track cur = svc == null ? null : svc.current();
        boolean playing = svc != null && svc.isPlaying();
        searchAdapter.setData(tracks, cur == null ? null : cur.key(), playing);
    }

    private void showState(String message, boolean allowRetry) {
        resultsStatus.setText("");
        resultsListView.setVisibility(View.GONE);
        stateBox.setVisibility(View.VISIBLE);
        stateMsg.setText(message);
        retryBtn.setVisibility(allowRetry ? View.VISIBLE : View.GONE);
    }

    // ------------------------------------------------------------------ image & UI helpers

    private TextView makeBadge(String text, int bgColor, int fgColor) {
        TextView tv = new TextView(host);
        tv.setText(text);
        tv.setTextColor(fgColor);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
        tv.setPadding(dp(host, 6), dp(host, 2), dp(host, 6), dp(host, 2));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(999f);
        bg.setColor(bgColor);
        tv.setBackground(bg);
        return tv;
    }

    private void loadTrackCardThumb(final Track t, final ImageView view, final ImageView fallback) {
        if (t == null || view == null) return;
        final String key = t.key();
        view.setTag(key);
        Bitmap cached = AlbumArtHelper.cachedAnySize(t);
        if (cached != null) {
            view.setImageBitmap(cached);
            if (fallback != null) fallback.setVisibility(View.GONE);
            return;
        }
        view.setImageDrawable(null);
        if (fallback != null) fallback.setVisibility(View.VISIBLE);
        AlbumArtHelper.submit(() -> {
            Bitmap b = AlbumArtHelper.thumb(host, t, AlbumArtHelper.ONLINE_THUMB_PX);
            if (b == null) return;
            view.post(() -> {
                if (key.equals(view.getTag())) {
                    view.setImageBitmap(b);
                    if (fallback != null) fallback.setVisibility(View.GONE);
                }
            });
        });
    }

    private void loadRemoteUrlThumb(final String itemId, final String url,
                                    final ImageView view, final ImageView fallback) {
        if (url == null || url.isEmpty() || view == null) return;
        view.setTag(url);
        view.setImageDrawable(null);
        if (fallback != null) fallback.setVisibility(View.VISIBLE);
        AlbumArtHelper.submit(() -> {
            Bitmap b = AlbumArtHelper.remoteThumb(itemId, url, AlbumArtHelper.ONLINE_THUMB_PX);
            if (b == null) return;
            view.post(() -> {
                if (url.equals(view.getTag())) {
                    view.setImageBitmap(b);
                    if (fallback != null) fallback.setVisibility(View.GONE);
                }
            });
        });
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager)
                    host.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && searchEdit != null) {
                imm.hideSoftInputFromWindow(searchEdit.getWindowToken(), 0);
            }
        } catch (Exception ignored) { }
    }

    private static int dp(Context ctx, int d) {
        return Math.round(d * ctx.getResources().getDisplayMetrics().density);
    }

    /** Pure-Java pull-to-refresh ScrollView with 140dp downward overscroll threshold. */
    private final class PullRefreshScrollView extends ScrollView {
        private final int touchSlop;
        private float downX = 0f;
        private float downY = 0f;
        private float currentPullPx = 0f;
        private boolean draggingDown = false;

        PullRefreshScrollView(Context ctx) {
            super(ctx);
            this.touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (homeLoading || getScrollY() > 0) {
                draggingDown = false;
                return super.onInterceptTouchEvent(ev);
            }
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    downY = ev.getY();
                    currentPullPx = 0f;
                    draggingDown = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    float dy = ev.getY() - downY;
                    float dx = Math.abs(ev.getX() - downX);
                    if (dy > touchSlop && dy > dx && getScrollY() == 0) {
                        draggingDown = true;
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    draggingDown = false;
                    break;
            }
            return super.onInterceptTouchEvent(ev);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (!homeLoading && getScrollY() == 0) {
                int thresholdPx = dp(getContext(), PULL_REFRESH_THRESHOLD_DP);
                int maxPullPx = dp(getContext(), 180);
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = ev.getY();
                        currentPullPx = 0f;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dy = ev.getY() - downY;
                        if (draggingDown || (dy > touchSlop && getScrollY() == 0)) {
                            draggingDown = true;
                            currentPullPx = Math.min(maxPullPx, Math.max(0f, dy));
                            showPullHint(currentPullPx, currentPullPx >= thresholdPx);
                            return true;
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (draggingDown) {
                            boolean trigger = currentPullPx >= thresholdPx;
                            draggingDown = false;
                            currentPullPx = 0f;
                            if (trigger && !homeLoading) {
                                showRefreshingIndicator();
                                loadHomeSections(true);
                            } else {
                                collapseRefreshIndicator();
                            }
                            return true;
                        }
                        break;
                }
            }
            return super.onTouchEvent(ev);
        }
    }
}
