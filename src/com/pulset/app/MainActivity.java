package com.pulset.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.database.ContentObserver;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The player. Four icon-only destinations: Player · Equalizer · Library · Settings.
 * Equalizer opens as a full-screen page and Settings as its own activity, so this
 * screen only ever swaps between the cover and the library list.
 */
public class MainActivity extends Activity {

    private static final int REQ_AUDIO_PERM = 11;

    /**
     * The Playing Next header's cover size, in pixels, stated once.
     *
     * <p>144 matches what this header has always asked for: a 48dp box with
     * headroom for a 3x density screen, without decoding a full cover for a
     * thumbnail. It is named because renderQueueHeader() asks the cache and the
     * worker for the SAME size — when those two diverge, the header re-decodes a
     * cover it already holds, which is the bug it was added to kill.
     */
    private static final int HEADER_ART_PX = 144;
    private static final int REQ_TREE = 12;
    private static final int REQ_NOTIF_PERM = 13;
    private static final int REQ_BT_PERM = 14;
    private static final int REQ_EXPORT_BACKUP = 15;
    private static final int REQ_IMPORT_BACKUP = 16;
    private static final int REQ_SAVE_DEBUG_LOGS = 17;

    private static final String PREFS_LIKES = "liked";

    private PlayerService service;
    private ServiceConnection serviceConn;
    private boolean bound = false, startingBound = false, scannedThisLaunch = false;
    private boolean userWantsPlayback = false;

    private final Handler ui = new Handler(Looper.getMainLooper());

    // views — player page
    private ImageView imgArt, icArtFallback, imgPlayPause, imgRepeat,
            imgShuffle, imgLike, imgOutput, imgSleep, imgLyrics;
    private TextView txtTitle, txtArtist, txtAlbum, txtElapsed, txtRemain, txtQuality,
            txtOutput, txtEmptyAction, lyricsStatus;
    private WaveView seekbar;   // the SoundCloud-style bar scrubber
    private View pageCover, pageQueue, miniBar, artWrapper, playCircle,
            btnSleep, btnShuffle, btnLyrics, lyricsPanel;
    private android.widget.ScrollView lyricsScroll;
    private LinearLayout lyricsLines;
    private MiniPlayer mini;

    private boolean lyricsMode = false;
    private String lyricsForKey = "";
    private LyricsManager.Result currentLyrics = null;
    private int activeLyricIdx = -1;
    private long lastManualLyricScrollMs = 0L;
    private final ArrayList<TextView> lyricLineViews = new ArrayList<>();
    private volatile String pendingDebugLogReport = "";
    private List<Track> pendingQueueTracks;
    private int pendingQueueIndex = 0;

    /** Double-tap / swipe on the Now Playing cover. */
    private ArtGestures artGestures;
    /** Live accent, resolved in onResume so the picker takes effect at once. */
    private int accent = AccentManager.DEFAULT;
    private AccentManager.AccentListener accentListener;
    private ListView listTracks;
    private EditText edtSearch;
    private TrackAdapter adapter;
    private OnlineHubView libraryOnlineHub;
    private OnlineHubView.ModeSwitcher librarySwitcher;
    private View libraryLocalBody;
    private FrameLayout libraryOnlineSlot;
    private boolean artistTargetOnline = false;

    // nav
    private View[] navItems;
    private ImageView[] navIcons;

    // ------------------------------------------------------------ single-activity nav

    /** The four dock destinations. The values are also the tab indices. */
    static final int TAB_NOW_PLAYING = 0;
    static final int TAB_EQUALIZER = 1;
    static final int TAB_LIBRARY = 2;
    static final int TAB_SETTINGS = 3;

    /**
     * The four persistent pages.
     *
     * Built lazily, then kept for the life of the activity. Switching tabs is a
     * visibility change and a 140ms fade, never an inflation — which is the
     * whole point of collapsing five activities into one.
     */
    private Page[] pages = new Page[4];
    /** -1 until the first page is attached; selectTab keys off it. */
    private int currentTab = -1;

    /**
     * Drilled-in screens (albums, artists, playlists, a detail list, the
     * developer profile) live here, newest last. Each is a view that fills
     * pageSlot; popping one animates it out and removes it.
     *
     * A plain ArrayList rather than a back stack object: the only operations
     * are push, pop, peek and "is it empty", and the index is the depth the
     * back handler reports.
     */
    private final ArrayList<Page> overlay = new ArrayList<>();
    private FrameLayout pageSlot;
    /**
     * The status-bar height, cached here in the host's single inset listener.
     *
     * Pages are full-bleed inside pageSlot and cannot install their own
     * listeners (there is one window), so the host measures once and every
     * page asks for it in applyInsets().
     */
    private int statusBarInset = 0;
    /** True while a page transition is running, so taps cannot interleave. */
    private boolean transitioning = false;

    private ArrayList<Track> allTracks = new ArrayList<>();
    private String filter = "";
    private String sortMode = "title";
    private boolean userSeeking = false;

    // artwork / codec / output
    private Bitmap artBitmap;
    private String artBitmapKey = "";
    private AudioInfo currentInfo = AudioInfo.UNKNOWN;

    /**
     * What the transport button is currently drawing: true = pause glyph, i.e.
     * the UI believes audio is playing. Kept as state rather than derived from
     * the service because the optimistic toggle has to invert what the user can
     * actually see (see togglePlay).
     */
    private boolean glyphShowingPause = false;
    private boolean miniGlyphShowingPause = false;
    private String infoForKey = "";
    private OutputDevices output = OutputDevices.UNKNOWN;
    private final OutputDevices watcher = OutputDevices.watch();

    /**
     * Codec + headset charge. Null until the first Bluetooth route is seen, so a
     * session that never touches Bluetooth never opens a profile proxy.
     */
    private BluetoothTelemetry bluetooth;

    /**
     * One Bluetooth permission prompt per launch, at most.
     *
     * The prompt is raised on the first A2DP route, not at startup, and never
     * again after a decision — including a refusal. Re-asking on every route
     * change would be the nagging the rest of the app is careful to avoid, and
     * BLUETOOTH_CONNECT buys a readout rather than a function, so a refusal is
     * a perfectly reasonable answer.
     */
    private boolean bluetoothAsked;

    // ------------------------------------------------------------------ lifecycle

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // theme first: every view below inflates against these attributes
        ThemeManager.apply(this);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().setStatusBarContrastEnforced(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        setContentView(R.layout.activity_main);
        applyEdgeToEdge();
        ViewGroup webHost = findViewById(R.id.webAudioHost);
        if (webHost != null) {
            WebAudioEngine.attachHost(webHost);
        }

        bindViews();
        wireUi();
        Playlists.warmOnlineCache(this);
        accent = AccentManager.getAccentColor(this);
        applyBackgroundTint(accent);
        accentListener = color -> ui.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            int next = AccentManager.getAccentColor(MainActivity.this);
            applyBackgroundTint(next);
            if (next != accent) {
                accent = next;
                applyAccent();
                if (seekbar != null) seekbar.setAccent(accent);
                if (queueAdapter != null) refreshQueueSheet();
                if (currentTab >= 0) selectTabState(currentTab);
            }
        });
        AccentManager.addListener(accentListener);

        // Round V item 2: every tab exists before the first frame.
        //
        // Pages used to be built lazily on first visit, which meant the first
        // tap on Equalizer or Settings paid for inflation and a full
        // measure/layout pass — visible as a stutter and, on a slow device, as
        // a page that appeared a beat after the tab lit up. Building all four
        // here costs about 30ms once, before anything is on screen, and buys a
        // tab switch that is nothing but a crossfade.
        //
        // It must run before selectTab: selectTab walks the page array to hide
        // the tabs it is not switching to, and an unbuilt page is a null.
        prewarmPages();

        selectTab(TAB_NOW_PLAYING);
        ui.post(ticker);

        // app-internal broadcast: must be flagged NOT_EXPORTED on Android 14+
        IntentFilter f = new IntentFilter(BrowsePage.ACTION_LIBRARY_CHANGED);
        Compat.registerNotExported(this, libraryChanged, f);
        Compat.registerNotExported(this, closeAppReceiver,
                new IntentFilter(PlayerService.ACTION_APP_CLOSE));
        PlayerService.registerUiActivity(this);

        UpdateManager.checkSilently(this);
    }

    @Override protected void onStart() { super.onStart(); connectService(); }

    @Override protected void onResume() {
        super.onResume();
        for (Page p : pages) if (p != null && p.showing) p.onResume();
        for (Page p : overlay) p.onResume();
        ThemeManager.syncIfChanged(this);
        consumeOpenPlayer(getIntent());
        accent = AccentManager.getAccentColor(this);
        applyBackgroundTint(accent);
        applyAccent();
        watcher.start(this, ui, now -> {
            output = now;
            renderOutput();
            // A route change is the only reliable signal that a Bluetooth
            // audio device has actually connected, so the permission ask and
            // the telemetry start both hang off it.
            if (now.kind == OutputDevices.BLUETOOTH) onBluetoothAudioSeen();
            else stopBluetoothTelemetry();
        });
        // Coming back to the foreground re-reads charge and codec: the headset
        // ran its own battery down while the app was backgrounded.
        if (bluetooth != null) bluetooth.refresh();
        watchVolume();
        kickTicker();
        ViewGroup webHost = findViewById(R.id.webAudioHost);
        if (webHost != null) WebAudioEngine.attachHost(webHost);
    }

    @Override protected void onPause() {
        for (Page p : pages) if (p != null && p.showing) p.onPause();
        for (Page p : overlay) p.onPause();
        if (seekbar != null) seekbar.removeCallbacks(waveAnimRunnable);
        View dock = findViewById(R.id.miniDock);
        if (dock != null) dock.removeCallbacks(waveAnimRunnable);
        unwatchVolume();
        watcher.stop(this);
        // Released here rather than in onDestroy: the proxy is a bound service,
        // and holding it through a backgrounded app is exactly the leaked
        // connection the platform warns about. onResume re-opens it.
        stopBluetoothTelemetry();
        if ((service != null && service.isCurrentlyPlaying())
                || WebAudioEngine.isPlaying() || WebAudioEngine.userWantsPlay()) {
            WebAudioEngine.keepAliveOnBackground();
            android.webkit.WebView wv = WebAudioEngine.peekWebView();
            if (wv != null) {
                wv.onResume();
                wv.resumeTimers();
            }
        }
        super.onPause();
    }

    // ------------------------------------------------------------------ live volume

    /**
     * The "Phone speaker · Speaker · 93%" line has to track the volume rocker,
     * and there are three sources to catch it:
     *
     *  1. VOLUME_CHANGED_ACTION — broadcast by the system when STREAM_MUSIC
     *     changes. Best-effort: it is a hidden system broadcast, not part of the
     *     documented API, so some OEM builds do not deliver it.
     *  2. A ContentObserver on Settings.System — the authoritative fallback,
     *     because the volume row always lands in Settings.System.
     *  3. dispatchKeyEvent for the rocker keys, which fires a 50 ms delayed
     *     refresh after super handles the key (the stream value is written
     *     during super's handling, so reading before that would be stale).
     *
     * All three funnel into the same idempotent refresh, so double-firing is
     * harmless — it just reads the same number twice.
     */
    private boolean volumeWatched = false;

    private final BroadcastReceiver volumeChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            refreshVolume();
        }
    };

    private final ContentObserver volumeObserver = new ContentObserver(
            new Handler(Looper.getMainLooper())) {
        @Override public void onChange(boolean selfChange) {
            refreshVolume();
        }
        @Override public void onChange(boolean selfChange, Uri uri) {
            refreshVolume();
        }
    };

    private void watchVolume() {
        if (volumeWatched) return;
        volumeWatched = true;
        // the receiver still has to come off in onPause even if one of these
        // throws, so each registration is guarded separately
        try {
            registerReceiver(volumeChanged,
                    new IntentFilter("android.media.VOLUME_CHANGED_ACTION"));
        } catch (Exception ignored) { }
        try {
            getContentResolver().registerContentObserver(
                    Settings.System.CONTENT_URI, true, volumeObserver);
        } catch (Exception ignored) { }
        refreshVolume();
    }

    private void unwatchVolume() {
        if (!volumeWatched) return;
        volumeWatched = false;
        try { unregisterReceiver(volumeChanged); } catch (Exception ignored) { }
        try { getContentResolver().unregisterContentObserver(volumeObserver); }
        catch (Exception ignored) { }
    }

    /** Cheap: recomputes one percentage and repaints one line. */
    private void refreshVolume() {
        renderOutput();
        if (outputSheetCaption != null) {
            outputSheetCaption.setText(liveOutputDetail());
        }
    }

    /**
     * The caption under the big device name in the "Playing through" sheet.
     *
     * Deliberately the same builder as the Now Playing line so the sheet can
     * never show a different codec from the screen behind it. It drops the
     * device name because the sheet already prints it as its heading, which is
     * why it asks for the field-by-field line with the name suppressed.
     */
    private String liveOutputDetail() {
        if (output == null || output.kind == OutputDevices.NONE) return "";
        // The sheet prints something different from Now Playing on purpose.
        // Now Playing has one line and has to fit the codec, the quality, the
        // charge and the volume into it, so it gets the compact
        // "AAC 24-bit/48kHz · 100% · Vol 100%". The sheet has room to label the
        // fields, and it is the place a user opens to ask what the link is
        // actually doing, so it gets "Codec: AAC · 24-bit / 48 kHz ·
        // Battery: 100%".
        //
        // Both are built by BluetoothTelemetry, so the two surfaces can still
        // never disagree about what was negotiated — only about how much room
        // they have to say it.
        if (output.kind == OutputDevices.BLUETOOTH) {
            String link = output.linkDetail();
            if (!link.isEmpty()) return link;
        }
        // outputFacts() omits the device name on purpose: the sheet prints the
        // name as its heading, and Now Playing puts it in front of this string.
        return output.outputFacts(this);
    }

    /**
     * The rocker keys, so the percentage changes on screen the instant the
     * button is pressed rather than when the broadcast arrives.
     *
     * super.dispatchKeyEvent() is given first because it is what actually
     * applies the volume change; the refresh is posted 50 ms later so the
     * system stream has been written by the time it runs. Returning super's
     * result keeps normal volume behaviour intact.
     */
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        int code = e.getKeyCode();
        boolean rocker = code == android.view.KeyEvent.KEYCODE_VOLUME_UP
                || code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN;
        boolean handled = super.dispatchKeyEvent(e);
        if (rocker && (e.getAction() == android.view.KeyEvent.ACTION_DOWN
                || e.getAction() == android.view.KeyEvent.ACTION_UP)) {
            ui.postDelayed(this::refreshVolume, 50L);
        }
        return handled;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // The docked mini player on BrowseActivity / Equalizer opens the Now
        // Playing page here. MainActivity is singleTop, so the request arrives
        // as a new intent on the live instance rather than a new activity.
        consumeOpenPlayer(intent);
    }

    /**
     * Reads and clears the "open the player page" request.
     *
     * The extra is removed once handled, so coming back to this Activity via
     * Recents does not silently jump to the player page again.
     */
    private void consumeOpenPlayer(Intent i) {
        if (i == null) return;
        // openLibrary arrives from the Equalizer's nav bar, openPlayer from a
        // tapped mini player on any sub-screen. Both are cleared once handled so
        // returning via Recents does not re-jump.
        if (i.getBooleanExtra("openLibrary", false)) {
            i.removeExtra("openLibrary");
            selectTab(TAB_LIBRARY);
            return;
        }
        if (!i.getBooleanExtra("openPlayer", false)) return;
        i.removeExtra("openPlayer");
        selectTab(TAB_NOW_PLAYING);
    }

    @Override protected void onStop() {
        if ((service != null && service.isCurrentlyPlaying())
                || WebAudioEngine.isPlaying() || WebAudioEngine.userWantsPlay()) {
            WebAudioEngine.keepAliveOnBackground();
            android.webkit.WebView wv = WebAudioEngine.peekWebView();
            if (wv != null) {
                wv.onResume();
                wv.resumeTimers();
            }
        }
        if (bound && service != null && serviceConn != null) {
            service.setListener(null);
            try { unbindService(serviceConn); } catch (Exception ignored) { }
        }
        bound = false; serviceConn = null; service = null;
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (seekbar != null) seekbar.removeCallbacks(waveAnimRunnable);
        View dock = findViewById(R.id.miniDock);
        if (dock != null) dock.removeCallbacks(waveAnimRunnable);
        if (artGestures != null) artGestures.release();
        AccentManager.removeListener(accentListener);
        ui.removeCallbacksAndMessages(null);
        PlayerService.unregisterUiActivity(this);
        try { unregisterReceiver(libraryChanged); } catch (Exception ignored) { }
        try { unregisterReceiver(closeAppReceiver); } catch (Exception ignored) { }
        super.onDestroy();
    }

    private final BroadcastReceiver closeAppReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Build.VERSION.SDK_INT >= 21) finishAndRemoveTask();
            else finish();
        }
    };

    private final BroadcastReceiver libraryChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (service != null) {
                allTracks = libraryList();
                applyFilter();
                renderTrack(service.current(), service.index(), allTracks.size());
            }
        }
    };

    /** Settings hands work back here so every feature keeps a single home. */
    private void handleSettingsIntent() {
        Intent i = getIntent();
        if (i == null) return;
        String action = i.getStringExtra("action");
        if (action == null) return;
        i.removeExtra("action");
        switch (action) {
            case "rescan":
                if (hasAudioPermission()) scanLibraryAsync(false);
                else requestAudioPermission();
                break;
            case "pick_folder":
                launchFolderPicker();
                break;
            case "scan_all":
                // "Scan all device audio": clear the picked-tree filter so the
                // next scan walks MediaStore again
                new Prefs(this).setFolder(null, "");
                if (hasAudioPermission()) scanLibraryAsync(false);
                else requestAudioPermission();
                break;
            case "equalizer":
                openEqualizer();
                break;
            case "sleep":
                if (service != null) {
                    int minutes = i.getIntExtra("sleep_minutes", 0);
                    i.removeExtra("sleep_minutes");
                    service.setSleepTimer(minutes);
                    renderSleep(service.sleepEndAt());
                }
                break;
            case "library":
                selectTab(TAB_LIBRARY);
                break;
            default:
                break;
        }
    }

    // ------------------------------------------------------------------ binding

    private void bindViews() {
        imgArt = findViewById(R.id.imgArt);
        icArtFallback = findViewById(R.id.icArtFallback);
        playCircle = findViewById(R.id.playCircle);
        imgPlayPause = findViewById(R.id.imgPlay);
        imgRepeat = findViewById(R.id.imgRepeat);
        btnShuffle = findViewById(R.id.btnShuffle);
        imgShuffle = findViewById(R.id.imgShuffle);
        imgLike = findViewById(R.id.imgLike);
        imgOutput = findViewById(R.id.imgOutput);
        btnSleep = findViewById(R.id.btnSleep);
        imgSleep = findViewById(R.id.imgSleep);
        btnLyrics = findViewById(R.id.btnLyrics);
        imgLyrics = findViewById(R.id.imgLyrics);
        lyricsPanel = findViewById(R.id.lyricsPanel);
        lyricsScroll = findViewById(R.id.lyricsScroll);
        lyricsLines = findViewById(R.id.lyricsLines);
        lyricsStatus = findViewById(R.id.lyricsStatus);
        if (lyricsPanel != null) {
            GradientDrawable lbg = new GradientDrawable();
            lbg.setCornerRadius(dp(18));
            lbg.setColor(0xFF0B0B0E);
            lbg.setStroke(Math.max(1, dp(1)), 0xFF1F1F28);
            lyricsPanel.setBackground(lbg);
            lyricsPanel.setClipToOutline(true);
        }
        if (lyricsScroll != null) {
            lyricsScroll.setOnTouchListener((v, ev) -> {
                if (ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN
                        || ev.getActionMasked() == android.view.MotionEvent.ACTION_MOVE) {
                    lastManualLyricScrollMs = android.os.SystemClock.elapsedRealtime();
                    if (v.getParent() != null) {
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                }
                return false;
            });
        }

        txtTitle = findViewById(R.id.txtTitle);
        txtArtist = findViewById(R.id.txtArtist);
        txtAlbum = findViewById(R.id.txtAlbum);
        txtElapsed = findViewById(R.id.txtElapsed);
        txtRemain = findViewById(R.id.txtRemain);
        txtQuality = findViewById(R.id.txtQuality);

        txtOutput = findViewById(R.id.txtOutput);
        txtEmptyAction = findViewById(R.id.txtEmptyAction);

        seekbar = findViewById(R.id.wave);
        pageSlot = findViewById(R.id.pageSlot);
        pageCover = findViewById(R.id.pageCover);
        pageQueue = findViewById(R.id.pageQueue);
        miniBar = findViewById(R.id.miniCard);
        // The Now Playing page owns its own transport, so the docked bar is
        // hidden there and this Activity decides its visibility rather than
        // letting bind() force it visible on every track change.
        mini = new MiniPlayer(this, miniBar).hostOwnsVisibility();
        // The capsule's bar is draggable again — thumbless, but live. Drag
        // left or right and both clocks follow the finger; the seek commits on
        // release, so a scrub is one MediaPlayer call rather than one per pixel.
        mini.scrubbable(() -> service);
        mini.onClick(() -> selectTab(TAB_NOW_PLAYING))
                // Same entry point as the transport button. It used to call
                // service.toggle() directly, which meant the docked player was
                // the one surface with no optimistic paint — tap it and the
                // glyph waited for the service round trip.
                .onPlayToggle(this::togglePlay)
                // The capsule carries its own skips. Tap skips; hold winds the
                // track back or forward and commits one seek on release.
                .onSkip(() -> { if (service != null) service.prev(); },
                        () -> { if (service != null) service.next(); },
                        () -> service);
        artWrapper = findViewById(R.id.artWrapper);
        listTracks = findViewById(R.id.listTracks);
        // The dock rule has not run yet, so seed the tail from the layout rather
        // than waiting for the first capsule toggle — otherwise "All songs"
        // keeps its XML padding until something unrelated moves the bars.
        listTracks.setPadding(listTracks.getPaddingLeft(), listTracks.getPaddingTop(),
                listTracks.getPaddingRight(), dp(16));
        edtSearch = findViewById(R.id.edtSearch);

        navItems = new View[]{
                findViewById(R.id.tabCover), findViewById(R.id.tabEq),
                findViewById(R.id.tabQueue), findViewById(R.id.tabSettings)};
        navIcons = new ImageView[]{
                findViewById(R.id.icTabCover), findViewById(R.id.icTabEq),
                findViewById(R.id.icTabQueue), findViewById(R.id.icTabSettings)};

        adapter = new TrackAdapter(this);
        listTracks.setAdapter(adapter);
        // always scrolling: the setting was removed from Settings
        txtTitle.setSelected(true);
        txtArtist.setSelected(true);
        txtAlbum.setSelected(true);

        // 18 dp rounded corners, applied through a real outline provider.
        // A GradientDrawable background also yields an outline, but its corners
        // are not guaranteed to be the clip path on every OEM, which showed up
        // as a hairline of unclipped art. An explicit round-rect outline is
        // the clip, and setClipToOutline makes the ImageView honour it.
        //
        // Both outlines are SQUARE, and that is deliberate. SquareFrameLayout
        // gives the cover a square of side `min(width, allocatedHeight)` at the
        // top of a box that can be taller than it is wide, so the leftover
        // strip below the cover belongs to the card, not to the artwork. An
        // outline tracing `v.getHeight()` would therefore round the corners of
        // three sides' worth of empty plate and leave the cover's own bottom
        // corners square — the clip has to follow the cover, not the box.
        // 16dp per the card spec. The drawable placeholder behind the image
        // (bg_art_placeholder) still carries 18dp corners, but it is fully
        // covered by centre-cropped art whenever a cover loads, and it is the
        // clip below — not the drawable — that defines the visible corner.
        final float radius = dp(16);
        artWrapper.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline outline) {
                int side = Math.min(v.getWidth(), v.getHeight());
                outline.setRoundRect(0, 0, side, side, radius);
            }
        });
        artWrapper.setClipToOutline(true);

        imgArt.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline outline) {
                int side = Math.min(v.getWidth(), v.getHeight());
                outline.setRoundRect(0, 0, side, side, radius);
            }
        });
        imgArt.setClipToOutline(true);

        GradientDrawable plate = new GradientDrawable();
        plate.setColor(ThemeManager.sheet(this));
        artWrapper.setBackground(plate);
    }

    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    /**
     * Swap the transport glyph, nudging ▶ 2dp to the left.
     *
     * A play triangle is bottom-heavy on the right, so centred on its bounding
     * box it reads as sitting right of the button's axis — most visible when
     * it swaps with the symmetric ❚❚. The nudge applies to the play glyph
     * only; pause stays exactly on centre.
     */
    /**
     * Repaints the transport and the mini player from the service's real state.
     *
     * <p>Three surfaces, one source. The Now Playing button, the docked mini
     * player's button and the library row's playing bars all describe the same
     * fact, and any of them left stale is a lie in the same way. Called from
     * {@link #restoreUiFromService()} — which runs on every service bind — and
     * safe to call with no service, where it does nothing rather than guessing.
     */
    private void syncPlayGlyphFromService() {
        if (service == null) return;
        boolean playing = service.isPlaying();
        glyphShowingPause = playing;
        setPlayGlyph(playing);
        renderMiniPlayGlyph(playing);
        if (adapter != null) {
            Track cur = service.current();
            adapter.setCurrent(cur == null ? null : cur.key(), playing);
        }
    }

    private void setPlayGlyph(boolean playing) {
        glyphShowingPause = playing;
        if (imgPlayPause == null) return;
        imgPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        imgPlayPause.setColorFilter(0xFF0B0B0E);
        int shift = playing ? 0 : dp(1);
        imgPlayPause.setTranslationX(shift);
    }

    /**
     * Draw the cover wash behind the status bar instead of letting the system
     * paint a black band above the clock.
     *
     * The window is forced edge-to-edge, then ONLY the header container takes
     * the status-bar inset as top padding. That single padded view is what
     * keeps the ••• button clear of the clock.
     *
     * The header's own padding is the entire story: 6dp above the button and
     * 8dp below it, set here rather than in XML so the inset cannot double up
     * with a layout margin. That stacked 12dp gap plus an 8dp bottom margin is
     * what used to leave a ~55dp dead band between the status bar and the top
     * edge of the cover.
     */
    private void applyEdgeToEdge() {
        final View header = findViewById(R.id.pageCoverColumn);
        final View navBar = findViewById(R.id.bottomNav);
        // The capsule's drawable is a concrete dark fill (see colors.xml for why
        // drawable XML cannot reference theme attributes), so the themed fill is
        // built here and the XML one is replaced outright.
        if (navBar != null) navBar.setBackground(ThemeManager.dockBg(this));
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }

        View root = getWindow().getDecorView();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, navInset;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                top = insets.getInsets(
                        android.view.WindowInsets.Type.statusBars()).top;
                // The gesture bar / 3-button bar is a system window INSET, and
                // the window is edge-to-edge, so the nav bar's own padding has
                // to include it or the icons sit underneath the gesture pill.
                navInset = insets.getInsets(
                        android.view.WindowInsets.Type.navigationBars()).bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                navInset = insets.getSystemWindowInsetBottom();
            }

            statusBarInset = top;
            onStatusBarInset(top);

            // Lift the dock clear of the system gesture area.
            //
            // This MUST be the bottom MARGIN, not bottom padding. The dock is a
            // fixed 48dp capsule whose pill backgrounds fill each slot; padding
            // inside it would eat the height the icons live in, and the earlier
            // code compounded the mistake by also switching the height to
            // WRAP_CONTENT and setting minimumHeight to 58dp + inset. On devices
            // with a tall gesture inset the capsule grew taller than its own
            // background and the whole bar rendered shoved against the top of
            // its slot — which reads as "the dock jumped to y=0".
            //
            // The 8dp from the XML is kept as design breathing room and the
            // inset is added on top, so the pill always floats just above the
            // gesture bar regardless of how tall that bar is.
            if (navBar != null) {
                android.view.ViewGroup.LayoutParams vlp = navBar.getLayoutParams();
                if (vlp instanceof android.view.ViewGroup.MarginLayoutParams) {
                    android.view.ViewGroup.MarginLayoutParams mlp =
                            (android.view.ViewGroup.MarginLayoutParams) vlp;
                    mlp.bottomMargin = navInset + dp(8);
                    navBar.setLayoutParams(mlp);
                }
            }
            if (header != null) {
                // The cover page's column no longer takes the status-bar inset as
                // PADDING. It carries a fixed-height strut (npTopGap) above the
                // artwork instead, and this writes statusBarInset + 22dp into it.
                //
                // Padding was the wrong tool once the column gained weighted
                // children: LinearLayout subtracts padding before it distributes
                // weight, so an inset-as-padding silently changes how much slack
                // every strut gets. A fixed-height child is explicit — it is a
                // gap of a known size, and the weights then divide exactly the
                // space that is left, which is what "balanced" means here.
                View topGap = findViewById(R.id.npTopGap);
                if (topGap != null) {
                    android.view.ViewGroup.LayoutParams glp = topGap.getLayoutParams();
                    glp.height = top + dp(22);
                    topGap.setLayoutParams(glp);
                }
                header.setPadding(header.getPaddingLeft(), 0,
                        header.getPaddingRight(), header.getPaddingBottom());
                // The Library page is a sibling of the cover page and takes no
                // inset of its own, so its "Library" heading collided with the
                // status-bar clock. Inset its top too — same treatment the
                // Artists header gets.
                if (pageQueue != null) {
                    pageQueue.setPadding(pageQueue.getPaddingLeft(), top,
                            pageQueue.getPaddingRight(), pageQueue.getPaddingBottom());
                }
            }
            return insets;
        });
        root.requestApplyInsets();
    }

    private void connectService() {
        if (bound || startingBound) return;
        startingBound = true;
        Intent i = new Intent(this, PlayerService.class);
        startService(i);
        serviceConn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                service = ((PlayerService.Binder) binder).get();
                bound = true; startingBound = false;
                service.setListener(serviceListener);
                restoreUiFromService();
                maybeScanLibrary();
                handleSettingsIntent();
                if (pendingQueueTracks != null && !pendingQueueTracks.isEmpty()) {
                    List<Track> qt = pendingQueueTracks;
                    int qi = pendingQueueIndex;
                    pendingQueueTracks = null;
                    pendingQueueIndex = 0;
                    playQueue(qt, qi);
                }
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                bound = false; service = null;
            }
        };
        bindService(i, serviceConn, Context.BIND_AUTO_CREATE);
    }

    private final PlayerService.Listener serviceListener = new PlayerService.Listener() {
        @Override public void onTrackChanged(Track t, int idx, int total, boolean hasQueue) {
            runOnUiThread(() -> {
                renderTrack(t, idx, total);
                if (libraryOnlineHub != null) libraryOnlineHub.syncPlayhead();
                for (Page p : overlay) {
                    if (p instanceof BrowsePage) ((BrowsePage) p).syncOnlinePlayhead();
                    else if (p instanceof AlbumPage) ((AlbumPage) p).syncPlayhead();
                    else if (p instanceof ArtistPage) ((ArtistPage) p).syncPlayhead();
                }
            });
        }
        @Override public void onPlayStateChanged(boolean isPlaying) {
            runOnUiThread(() -> {
                setPlayGlyph(isPlaying);
                renderMiniPlayGlyph(isPlaying);
                if (adapter != null && service != null) {
                    Track cur = service.current();
                    // The key, not the queue index: see TrackAdapter.setData().
                    adapter.setCurrent(cur == null ? null : cur.key(), isPlaying);
                }
                if (libraryOnlineHub != null) libraryOnlineHub.syncPlayhead();
                for (Page p : overlay) {
                    if (p instanceof BrowsePage) ((BrowsePage) p).syncOnlinePlayhead();
                    else if (p instanceof AlbumPage) ((AlbumPage) p).syncPlayhead();
                    else if (p instanceof ArtistPage) ((ArtistPage) p).syncPlayhead();
                }
                kickTicker();
                updateProgress();
            });
        }
        @Override public void onResolvingChanged(boolean resolving, Track t) {
            runOnUiThread(() -> {
                if (mini != null) {
                    if (resolving) mini.setLoading(true, t);
                    else mini.bind(service);
                }
                renderQuality();
            });
        }
        @Override public void onProgressChanged() {
            runOnUiThread(() -> updateProgress());
        }
        @Override public void onLikeChanged() {
            runOnUiThread(() -> {
                renderLike();
                refreshPlaylistCounts();
            });
        }
        @Override public void onStreamError(String message) {
            runOnUiThread(() -> {
                if (seekbar != null) seekbar.setProgress(0f);
                if (txtElapsed != null) txtElapsed.setText("0:00");
                if (mini != null) mini.bind(service);
                renderQuality();
                updateProgress();
                if (message != null && !message.isEmpty()) {
                    Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
                }
            });
        }
        @Override public void onFlagsChanged(boolean shuf, int rep) {
            runOnUiThread(() -> {
                renderFlags(shuf, rep);
                if (queueAdapter != null) {
                    renderQueueFlags();
                    // shuffleRebuilt: the ORDER of upcoming tracks changed, not
                    // just a button's colour, so the list has to be re-read.
                    if (shuf != lastShuffleSeen) {
                        lastShuffleSeen = shuf;
                        refreshQueueSheet();
                    }
                }
            });
        }
        @Override public void onQueueChanged() {
            runOnUiThread(() -> {
                applyFilter();
                // The Playing Next sheet is a live view of the queue: anything
                // that edits the queue — its own rows, "Play next" from Track
                // Options, a track finishing — has to land in it immediately or
                // the sheet shows a queue that no longer exists.
                if (queueAdapter != null) refreshQueueSheet();
            });
        }
        @Override public void onSleepTimerChanged(long endAt) {
            runOnUiThread(() -> renderSleep(endAt));
        }
    };

    // ------------------------------------------------------------------ ui wiring

    private void wireUi() {
        // Tactile press feedback. One call per control, 0.94 scale over 120ms,
        // applied to the transport, the heart, the mini play button and the
        // library filter pills. Kept out of the click listeners so the two
        // concerns stay independent.
        for (int id : new int[]{R.id.btnPlay, R.id.btnPrev, R.id.btnNext,
                R.id.btnShuffle, R.id.btnRepeat, R.id.btnQueue, R.id.btnSleep,
                R.id.btnLike, R.id.btnLyrics, R.id.miniPlayBtn,
                // miniPrevBtn / miniNextBtn are NOT here: they own a touch
                // listener for tap-vs-hold (MiniPlayer.wireHold), and a second
                // setOnTouchListener would silently replace it. Their press
                // scale is applied inside that listener instead.
                R.id.navAll, R.id.navAlbums, R.id.navArtists, R.id.navPlaylists}) {
            AnimHelper.attachPressScale(findViewById(id));
        }
        // The filter pills and the search field are static @drawable shapes, so
        // their fill cannot follow the theme through XML (a drawable <solid>
        // must be a concrete colour — see colors.xml). Repaint them here so
        // Glass gives them the same 20% pane and 1dp rim as every other card.
        for (int id : new int[]{R.id.navAll, R.id.navAlbums, R.id.navArtists,
                R.id.navPlaylists}) {
            View pill = findViewById(id);
            if (pill != null) pill.setBackground(ThemeManager.pillBg(this, 19f));
        }
        // the search capsule is the parent of edtSearch, not the field itself:
        // the container carries the fill and the 13dp left inset for the icon
        View libSearch = findViewById(R.id.edtSearch);
        if (libSearch != null && libSearch.getParent() instanceof View) {
            ((View) libSearch.getParent())
                    .setBackground(ThemeManager.inputBg(this));
        }
        // the four capsule tabs get the same press, so tapping the bar feels
        // identical to tapping play
        for (View navItem : navItems) AnimHelper.attachPressScale(navItem);

        // bottom navigation
        navItems[0].setOnClickListener(v -> selectTab(TAB_NOW_PLAYING));
        navItems[1].setOnClickListener(v -> selectTab(TAB_EQUALIZER));
        navItems[2].setOnClickListener(v -> selectTab(TAB_LIBRARY));
        navItems[3].setOnClickListener(v -> selectTab(TAB_SETTINGS));

        // transport
        findViewById(R.id.btnPlay).setOnClickListener(v -> togglePlay());
        wireHoldToSeek(findViewById(R.id.btnPrev), false);
        wireHoldToSeek(findViewById(R.id.btnNext), true);
        if (btnShuffle != null) {
            btnShuffle.setOnClickListener(v -> {
                if (service == null) return;
                service.shuffleRemaining(!service.isShuffle());
            });
        }
        findViewById(R.id.btnRepeat).setOnClickListener(v -> {
            if (service == null) return;
            int next = (service.repeatMode() + 1) % 3;
            service.setRepeat(next);
            // No toast. The repeat button's own glyph carries the state change
            // (arrows -> arrows with a 1 -> plain arrows), and the glyph is
            // three inches above where a toast would have covered the transport.
        });

        findViewById(R.id.btnQueue).setOnClickListener(v -> showQueueSheet());
        if (btnSleep != null) btnSleep.setOnClickListener(v -> showSleepSheet());

        findViewById(R.id.btnLike).setOnClickListener(v -> toggleLike());
        findViewById(R.id.btnArtMore).setOnClickListener(v -> showTrackMenu());
        if (btnLyrics != null) btnLyrics.setOnClickListener(v -> toggleLyricsMode());

        // output pill → explains the current route
        findViewById(R.id.outputRow).setOnClickListener(v -> showOutputSheet());

        if (seekbar != null) {
            seekbar.setOnSeekListener(new WaveView.OnSeekListener() {
                @Override public void onSeek(float fraction) {
                    // live preview while the finger is down (optimistic UI)
                    if (service == null) return;
                    long d = service.durationMs();
                    if (d <= 0) return;
                    long pos = (long) (d * fraction);
                    txtElapsed.setText(Utils.fmtDuration(pos));
                    txtRemain.setText("-" + Utils.fmtDuration(Math.max(0, d - pos)));
                    Track cur = service.current();
                    if (cur != null && cur.isOnline) {
                        // WebAudioEngine debounces v.currentTime = ... by 120ms
                        service.seekTo(pos);
                    }
                }

                @Override public void onSeekFinished(float fraction) {
                    // commit seek (and persist position) on finger lift
                    if (service == null) return;
                    long d = service.durationMs();
                    if (d <= 0) return;
                    long pos = (long) (d * fraction);
                    txtElapsed.setText(Utils.fmtDuration(pos));
                    txtRemain.setText("-" + Utils.fmtDuration(Math.max(0, d - pos)));
                    service.seekToAndSave(pos);
                }
            });
        }

        // Now Playing cover gestures: double-tap toggles, swipe skips. Attached
        // once here and never detached — the page is a View inside this
        // Activity, not a separate screen, so there is no lifecycle of its own.
        if (imgArt != null) {
            // artWrapper is the rounded, elevated CARD; the gesture animates it
            // rather than the ImageView inside it
            artGestures = new ArtGestures(this, imgArt, artWrapper, artWrapper,
                    new ArtGestures.Listener() {
                /**
                 * Double-tap is a play/pause shortcut again.
                 *
                 * It was briefly spent on opening the lyrics sheet; with lyrics
                 * gone the gesture goes back to the transport, which is the
                 * thing a listener taps twice on a cover expecting to happen.
                 */
                @Override public void onDoubleTap() {
                    if (service == null || service.current() == null) {
                        // Silent: with an empty queue there is no track, no
                        // cover, and nothing this gesture could do. A toast
                        // over the transport said so at the cost of the one
                        // surface it covered.
                        return;
                    }
                    imgArt.performHapticFeedback(
                            android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                    togglePlay();
                }

                @Override public void onSwipeNext() {
                    if (service == null || !service.hasQueue()) return;
                    service.next();
                    ui.postDelayed(() -> updateProgress(), 80L);
                }

                @Override public void onSwipePrevious() {
                    if (service == null || !service.hasQueue()) return;
                    service.prev();
                    ui.postDelayed(() -> updateProgress(), 80L);
                }

                /**
                 * The next/previous track's cover, decoded on ArtGestures' own
                 * worker thread. Direction +1 is next, -1 is previous.
                 *
                 * Reads the queue directly rather than letting the service skip
                 * first: the whole point is to have the bitmap in hand before
                 * the track changes, so the swap is a setImageBitmap on the UI
                 * thread and nothing else.
                 */
                @Override public Bitmap decodeNeighbour(int direction) {
                    if (service == null || !service.hasQueue()) return null;
                    ArrayList<Track> q = service.queueSnapshot();
                    if (q.isEmpty()) return null;
                    int idx = service.index() + (direction > 0 ? 1 : -1);
                    // a swipe at the end of the queue wraps, matching what
                    // next() and prev() actually do
                    if (idx >= q.size()) idx = 0;
                    if (idx < 0) idx = q.size() - 1;
                    Track t = q.get(idx);
                    Bitmap bmp = AlbumArtHelper.full(getApplicationContext(), t);
                    if (bmp != null) {
                        CoverColorExtractor.cachedOrExtract(t, bmp);
                    }
                    return bmp;
                }

                @Override public void applyNeighbour(int direction, Bitmap artBmp) {
                    if (artBmp == null) return;   // let the normal load path win
                    Track neighbour = null;
                    if (service != null && service.hasQueue()) {
                        ArrayList<Track> q = service.queueSnapshot();
                        if (!q.isEmpty()) {
                            int idx = service.index() + (direction > 0 ? 1 : -1);
                            if (idx >= q.size()) idx = 0;
                            if (idx < 0) idx = q.size() - 1;
                            neighbour = q.get(idx);
                        }
                    }
                    artBitmap = artBmp;
                    artBitmapKey = neighbour != null ? neighbour.key() : "";
                    imgArt.setBackground(null);
                    imgArt.setImageBitmap(artBmp);
                    icArtFallback.setVisibility(View.GONE);
                    if (neighbour != null) {
                        Integer cachedColor = CoverColorExtractor.cachedAccent(neighbour);
                        if (cachedColor != null) {
                            AccentManager.publishAlbumArtAccent(MainActivity.this, cachedColor);
                            applyBackgroundTint(AccentManager.getAccentColor(MainActivity.this));
                        }
                    }
                }
            });
            artGestures.attach();
        }

        edtSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                filter = s.toString().trim().toLowerCase();
                findViewById(R.id.btnClearSearch).setVisibility(
                        filter.isEmpty() ? View.GONE : View.VISIBLE);
                applyFilter();
            }
        });
        findViewById(R.id.btnClearSearch).setOnClickListener(v -> edtSearch.setText(""));

        // First paint of the library list fades and rises in. Applied here so
        // the very first frame animates too; applyFilter() re-arms it after a
        // filter change.
        AnimHelper.animateListIn(listTracks);
        txtEmptyAction.setOnClickListener(v -> ensureMusicThenPlay());

        // library shortcuts → the browsing screens
        findViewById(R.id.navAll).setOnClickListener(v -> selectTab(TAB_LIBRARY));
        findViewById(R.id.navAlbums).setOnClickListener(v ->
                pushBrowse(BrowsePage.MODE_ALBUMS, null, null));
        findViewById(R.id.navArtists).setOnClickListener(v ->
                pushBrowse(BrowsePage.MODE_ARTISTS, null, null));
        findViewById(R.id.navPlaylists).setOnClickListener(v ->
                pushBrowse(BrowsePage.MODE_PLAYLISTS, null, null));

        // long-press a row to file it into a playlist without leaving the list
        listTracks.setOnItemLongClickListener((AdapterView<?> av, View v, int pos, long id) -> {
            Track t = adapter.getItem(pos);
            if (t == null) return false;
            showAddToPlaylist(t);
            return true;
        });

        // Every row in All songs gets the same options sheet as every other
        // list. All songs is a library list, so no Remove row is offered.
        adapter.setOnOptions((t, longPress) -> TrackOptions.show(
                this, t, TrackOptions.Remote.LIBRARY, null));
        // All songs: the row reports its own tap (TrackAdapter.OnRowTap), so the
        // gesture survives anything inside the row being focusable.
        adapter.setOnRowTap(this::playFromAllSongs);

        // Backstop only: a clickable row consumes its own gesture, so this fires
        // for rows that are not clickable. Both paths land on the same method.
        listTracks.setOnItemClickListener((AdapterView<?> av, View v, int pos, long id) ->
                playFromAllSongs(adapter.getItem(pos)));

        // Unified Local | Online hub switcher on Tab 3 (Library)
        FrameLayout switcherSlot = findViewById(R.id.libraryModeSwitcherSlot);
        libraryLocalBody = findViewById(R.id.libraryLocalBody);
        libraryOnlineSlot = findViewById(R.id.libraryOnlineSlot);
        if (switcherSlot != null && libraryLocalBody != null && libraryOnlineSlot != null) {
            libraryOnlineHub = new OnlineHubView(this, 0);
            libraryOnlineHub.setOnTrackTap((t, queue, index) -> playQueue(queue, index));
            libraryOnlineSlot.addView(libraryOnlineHub.view());
            librarySwitcher = OnlineHubView.buildModeSwitcher(this, false,
                    this::setLibraryOnlineMode);
            librarySwitcher.setOnOnlineReselect(() -> {
                if (libraryOnlineHub != null) libraryOnlineHub.scrollToTopAndRefresh();
            });
            switcherSlot.addView(librarySwitcher.view);
            setLibraryOnlineMode(false);
        }
    }

    private void setLibraryOnlineMode(boolean online) {
        if (libraryLocalBody != null) {
            libraryLocalBody.setVisibility(online ? View.GONE : View.VISIBLE);
        }
        if (libraryOnlineSlot != null) {
            libraryOnlineSlot.setVisibility(online ? View.VISIBLE : View.GONE);
        }
        if (online && libraryOnlineHub != null) {
            libraryOnlineHub.onActivated();
        }
    }

    /** Plays a single track directly (online or local). */
    void playTrack(Track t) {
        if (t == null) return;
        if (t.isOnline || (t.videoId != null && !t.videoId.isEmpty())) {
            ArrayList<Track> onlineRows = libraryOnlineHub != null
                    ? libraryOnlineHub.items() : new ArrayList<>();
            int pos = indexOfKey(onlineRows, t.key());
            if (pos < 0) {
                onlineRows = new ArrayList<>();
                onlineRows.add(t);
                pos = 0;
            }
            playQueue(onlineRows, pos);
        } else {
            playFromAllSongs(t);
        }
    }

    /** Plays a track list starting at {@code index}, routing online vs local queues cleanly. */
    void playQueue(List<Track> tracks, int index) {
        if (tracks == null || tracks.isEmpty()) return;
        if (service == null) {
            pendingQueueTracks = new ArrayList<>(tracks);
            pendingQueueIndex = index;
            connectService();
            Toast.makeText(this, "Player starting\u2026", Toast.LENGTH_SHORT).show();
            return;
        }
        int pos = Math.max(0, Math.min(index, tracks.size() - 1));
        Track target = tracks.get(pos);
        if (target == null) return;
        userWantsPlayback = true;
        boolean online = target.isOnline
                || (target.videoId != null && !target.videoId.isEmpty());
        if (online && mini != null) {
            mini.setLoading(true, target);
        }
        service.setQueue(new ArrayList<>(tracks), pos,
                online ? "Online Stream" : currentSourceLabel(), true, 0);
    }

    /** Plays an online track from the Online hub (shows mini-player loading). */
    void playOnlineFromHub(Track t, ArrayList<Track> contextList) {
        if (t == null) return;
        ArrayList<Track> rows = (contextList != null && !contextList.isEmpty())
                ? new ArrayList<>(contextList) : new ArrayList<>();
        int pos = indexOfKey(rows, t.key());
        if (pos < 0) {
            rows.add(0, t);
            pos = 0;
        }
        playQueue(rows, pos);
    }

    /**
     * The queue used to have its own tab. With four icon-only tabs it lives in
     * the track menu and simply lands on the library list, which already shows
     * the playing track marked.
     */
    private void showQueue() {
        selectTab(TAB_LIBRARY);
    }

    private void browse(String mode) {
        pushBrowse(mode, null, null);
    }

    /**
     * Plays a track from All songs, in All songs' context.
     *
     * <p>Shared by the row's own tap and by the list's item click, so there is
     * one definition of what "play this row" means. Skipping to a track already
     * in the queue jumps to it — that is the difference between "play this" and
     * "reload the library as the queue", and it is what makes tapping a row while
     * something is playing feel immediate rather than like a restart.
     */
    private void playFromAllSongs(Track t) {
        if (service == null || t == null) return;
        userWantsPlayback = true;
        ArrayList<Track> queue = service.queueSnapshot();
        int idx = indexOfKey(queue, t.key());
        if (idx >= 0) {
            service.playAt(idx, 0);
        } else {
            int pos = -1;
            ArrayList<Track> rows = adapter.items();
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).key().equals(t.key())) { pos = i; break; }
            }
            if (pos < 0) return;
            service.setQueue(new ArrayList<>(rows), pos, currentSourceLabel(), true, 0);
        }
        selectTab(TAB_NOW_PLAYING);
    }

    private int indexOfKey(ArrayList<Track> list, String key) {
        for (int i = 0; i < list.size(); i++) if (list.get(i).key().equals(key)) return i;
        return -1;
    }

    /** 0 player · 2 library. Equalizer and Settings are their own screens. */
    // ==================================================================== navigation

    /**
     * Switches to one of the four dock tabs.
     *
     * The outgoing page stays VISIBLE and fully opaque underneath; only the
     * incoming one fades 0 -> 1 over 140ms on a hardware layer, and the old page
     * is set GONE when that animation ends. Fading both at once would let the
     * window background show through the gap between them, which reads as a
     * flicker on a page whose background is itself translucent (Glass).
     *
     * Switching tabs also clears the overlay stack: the tabs are the top of the
     * hierarchy, so tapping Library while three drill-downs are open means "I
     * want the Library", not "I want the Library behind those three screens".
     */
    private void selectTab(int which) {
        if (which < 0 || which > TAB_SETTINGS) return;
        Page incoming = page(which);
        if (incoming == null || incoming.view == null) return;

        // First tab ever: nothing is showing, so there is nothing to fade from.
        // This is the onCreate path — currentTab is -1 until a page has been
        // attached, which is why the guard cannot be "which == currentTab".
        Page outgoing = currentTab < 0 ? null : pages[currentTab];
        if (incoming == outgoing && overlay.isEmpty()) return;

        clearOverlayInstantly();
        currentTab = which;
        selectTabState(which);
        showDockFor(which);

        // Every page is already inflated, measured and laid out (prewarmPages).
        // The tab that is not chosen goes INVISIBLE rather than GONE, so the
        // next switch back to it is a visibility flip and not a layout pass.
        for (Page p : pages) {
            if (p == null || p == incoming || p.view == null) continue;
            if (p.view.getVisibility() != View.VISIBLE) continue;
            setPageInteractive(p.view, false);
            p.view.setVisibility(View.INVISIBLE);
        }

        incoming.view.setVisibility(View.VISIBLE);
        setPageInteractive(incoming.view, true);

        if (outgoing == null || outgoing == incoming) {
            // Nothing to hand over from: show outright.
            incoming.view.setAlpha(1f);
            incoming.view.setLayerType(View.LAYER_TYPE_NONE, null);
            incoming.onShow();
            // onShow is where each page starts its own loops; the ticker also
            // has to be kicked here because onCreate posts it before the first
            // page exists.
            if (which == TAB_NOW_PLAYING) startNowPlayingLoops();
        } else {
            crossFade(outgoing, incoming);
        }
    }

    /**
     * Fades the incoming page in over the outgoing one — 110ms, decelerating.
     *
     * Both pages are already measured and laid out, so this is a pure alpha
     * animation on a hardware layer: no inflation, no measure, no layout. The
     * outgoing page is not faded and not hidden; it stays fully opaque
     * underneath for the whole fade and only goes INVISIBLE once the incoming
     * page has finished covering it. Fading both at once would let the window
     * background show through the gap between them.
     *
     * Deliberately faster than the 140ms it replaces: with nothing to lay out,
     * a long fade reads as lag rather than as polish.
     */
    private void crossFade(final Page outgoing, final Page incoming) {
        final View in = incoming.view;
        final View out = outgoing == null ? null : outgoing.view;

        in.setVisibility(View.VISIBLE);
        setPageInteractive(in, true);
        incoming.onShow();

        in.animate().cancel();
        in.setAlpha(0f);
        // Pre-warm: attach the hardware layer and post a layout pass BEFORE the
        // fade starts, so the first frame of the animation is not spent
        // uploading textures for a page that has just become visible.
        in.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        in.post(new Runnable() {
            @Override public void run() {
                if (in.getParent() != null) in.buildLayer();
            }
        });
        in.animate().alpha(1f)
                .setDuration(110)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        in.setLayerType(View.LAYER_TYPE_NONE, null);
                        in.setAlpha(1f);
                        if (out != null) {
                            // the swap happens here, after the incoming page is
                            // opaque, so there is never a frame showing the
                            // window background between the two
                            setPageInteractive(out, false);
                            out.setVisibility(View.INVISIBLE);
                            if (outgoing != incoming) outgoing.onHide();
                        }
                        transitioning = false;
                        // anything that arrived mid-fade gets its turn now
                        if (pendingPush != null) {
                            Page next = pendingPush;
                            pendingPush = null;
                            ui.post(() -> pushPage(next));
                        }
                    }
                })
                .start();
        transitioning = true;
    }

    /** A push that collided with a running crossfade. See pushPage(). */
    private Page pendingPush;

    /**
     * Builds all four tab pages and leaves the inactive ones INVISIBLE, not
     * GONE.
     *
     * INVISIBLE is the whole trick: a GONE view is skipped by measure and
     * layout entirely, so showing it again costs a full traversal. INVISIBLE
     * keeps the view measured at its final size — switching to it is a
     * visibility flip, with no layout pass and no inflation.
     *
     * Falls back to VISIBLE for the tab that is already current, and skips any
     * overlay that happens to be open, so this is safe to call again later.
     */
    private void prewarmPages() {
        for (int i = 0; i <= TAB_SETTINGS; i++) {
            Page p = page(i);
            if (p == null || p.view == null) continue;
            if (p.view.getParent() == null) Page.addTo(pageSlot, p.view);
            boolean active = (i == currentTab);
            setPageInteractive(p.view, active);
            p.view.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
            if (!active) p.view.setAlpha(1f);
        }
    }

    /**
     * Whether a page view can receive touches and accessibility focus.
     *
     * A pre-inflated but inactive page is INVISIBLE, which already stops it
     * drawing; this stops it behaving. Without the input flag a page covered by
     * the fade would still take a tap that landed on it, and without the
     * focus-block an accessibility walker would read all four pages in tree
     * order.
     */
    private void setPageInteractive(View v, boolean yes) {
        if (v == null) return;
        v.setClickable(yes);
        v.setFocusable(yes);
        if (v instanceof ViewGroup) {
            ((ViewGroup) v).setDescendantFocusability(yes
                    ? ViewGroup.FOCUS_AFTER_DESCENDANTS
                    : ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        }
    }

    // ---------------------------------------------------- hidden-page loops

    /**
     * True while the Now Playing page is on top. The 250ms progress ticker
     * checks this before doing any work, so a tick that was already queued when
     * the page was hidden costs one boolean read and nothing else.
     */
    private boolean nowPlayingLoopsOn = false;

    void startNowPlayingLoops() {
        nowPlayingLoopsOn = true;
        kickTicker();
        updateProgress();
    }

    /**
     * Leaves the Now Playing page — but does NOT necessarily stop the ticker.
     *
     * The capsule can still be on screen at this point (Library, Albums,
     * Artists, Playlists, Detail, Equalizer all show it), and it has a bar and
     * two clocks that must keep moving. Stopping here unconditionally is what
     * froze them: the page's own scrubber was the only thing the ticker was
     * written for, and it is the one readout that is NOT visible after this.
     */
    void stopNowPlayingLoops() {
        nowPlayingLoopsOn = false;
        kickTicker();
    }

    /**
     * Restarts the ticker if anything on screen needs it, stops it otherwise.
     *
     * Idempotent and safe to call from anywhere: it removes the pending tick
     * first, so two callers in one frame cannot double up the 250ms chain. This
     * is the single place that decides whether the chain is running, which is
     * what keeps the "stops when the page is hidden" bug from coming back in a
     * different call site.
     */
    private void kickTicker() {
        ui.removeCallbacks(ticker);
        if (progressVisible()) ui.post(ticker);
        kickWaveAnimation();
    }

    /** Lazily builds and returns the page for a tab index. */
    private Page page(int which) {
        if (pages[which] != null) return pages[which];
        Page p;
        switch (which) {
            case TAB_EQUALIZER: p = new EqualizerPage(); break;
            case TAB_LIBRARY:   p = new LibraryPage(); break;
            case TAB_SETTINGS:  p = new SettingsPage(); break;
            default:            p = new NowPlayingPage(); break;
        }
        p.onCreate(this);
        pages[which] = p;
        return p;
    }

    /**
     * Moves the Now Playing subtree into pageSlot and returns it.
     *
     * The player chrome is ~700 lines of XML that the activity's field wiring
     * already resolves by id. Rebuilding it as a page-owned layout would
     * duplicate all of that for no behavioural gain, so the page adopts the
     * existing view: it is detached from the page container it was inflated
     * into and re-attached inside pageSlot. Every findViewById still works,
     * because adoption does not change the subtree's ids.
     */
    View adoptCoverPage() {
        View cover = findViewById(R.id.pageCover);
        detachAndSlot(cover);
        return cover;
    }

    /** Same deal for Library. */
    View adoptLibraryPage() {
        View library = findViewById(R.id.pageQueue);
        detachAndSlot(library);
        return library;
    }

    /**
     * Re-parents a view into pageSlot at full size.
     *
     * pageCover/pageQueue were inflated inside the old page FrameLayout with
     * weighted layout params. Inside pageSlot those params are meaningless — a
     * weighted child of a FrameLayout is height 0 — so the params are replaced,
     * not reused.
     */
    private void detachAndSlot(View v) {
        if (v == null || pageSlot == null) return;
        View parent = (View) v.getParent();
        if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(v);
        pageSlot.addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        v.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------------ live repaint

    /**
     * Repaints the whole activity in place after a theme or accent change.
     *
     * This replaces {@code recreate()}. Recreating was correct when Settings
     * was its own Activity — it had no state worth keeping. Here it would tear
     * down all four pages, the overlay stack, the mini player's position and
     * the library's search text, for what is a colour change.
     *
     * <p>Three groups of things need repainting, and they are all covered:
     * <ul>
     *   <li>the static chrome — the dock capsule, the scrim, the pills —
     *       which is rebuilt from ThemeManager's builders</li>
     *   <li>the adopted page subtrees, whose surfaces were inflated from
     *       concrete @color resources and cannot follow an attribute</li>
     *   <li>pages that own their own builders (Settings, Equalizer), which get
     *       an {@link Page#onThemeChanged()} call</li>
     * </ul>
     */
    void repaintAll() {
        accent = AccentManager.getAccentColor(this);
        setTheme(ThemeManager.styleFor(this));
        applyToWindowChrome();

        // chrome + the adopted subtrees
        repaintSurfaces(findViewById(R.id.root));
        applyAccent();
        // The top wash is built from the accent, so a new swatch has to rebuild
        // it; without this the page keeps the previous colour's gradient until
        // the next track change.
        // The wash is the accent at 18%, and "the accent" already resolves to
        // the cover colour in Dynamic mode and to the swatch otherwise. So one
        // call covers both cases, and switching swatches retints immediately
        // instead of waiting for the next track.
        applyBackgroundTint(AccentManager.getAccentColor(this));
        renderQuality();
        renderLike();
        renderSleep(service == null ? 0 : service.sleepEndAt());

        // pages that rebuild themselves
        for (Page p : pages) {
            if (p != null) p.onThemeChanged();
        }
        for (Page p : overlay) p.onThemeChanged();

        // the dock's active pill is drawn from the accent, not the theme
        if (currentTab >= 0) selectTabState(currentTab);
    }

    /**
     * Walks the tree and repaints the surfaces whose fill was baked in at
     * inflation time.
     *
     * This is a targeted walk, not a generic re-theme: it touches the handful
     * of containers whose background is a concrete @color (a drawable <solid>
     * cannot hold a theme attribute — see colors.xml), and it keys off ids so a
     * decorative background is never mistaken for a themed one.
     */
    void repaintSurfaces(View v) {
        if (v == null) return;
        int id = v.getId();
        if (id == R.id.bottomNav) {
            // frosted, not opaque: 80% graphite with a specular rim
            v.setBackground(ThemeManager.dockBg(this));
        } else if (id == R.id.navAll || id == R.id.navAlbums
                || id == R.id.navArtists || id == R.id.navPlaylists) {
            v.setBackground(ThemeManager.pillBg(this, 19f));
        } else if (id == R.id.edtSearch && v.getParent() instanceof View) {
            ((View) v.getParent()).setBackground(ThemeManager.inputBg(this));
        } else if (id == R.id.miniCard) {
            // the two bands are children of the card; MiniPlayer rebuilds them
            if (mini != null) mini.applyTheme();
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) repaintSurfaces(g.getChildAt(i));
        }
    }

    /** Status/navigation bar tint and the blur flag, without re-applying insets. */
    private void applyToWindowChrome() {
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().setStatusBarContrastEnforced(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            // No blur-behind: nothing in the app is translucent enough to see
            // through any more, and the one translucent surface (the dock) is a
            // 80% solid fill, not a window-level blur.
            ThemeManager.applyBlur(getWindow(), false);
        }
    }

    // ------------------------------------------------------------------ page insets

    /**
     * Hands the current status-bar height to the pages that need it.
     *
     * Called from the window's inset listener and again whenever a page is
     * pushed, because a page that was created after the last inset pass has
     * never seen a number. The +8dp is the design gap between the system bar
     * and a page header, applied here so every page gets the same one.
     */
    private void onStatusBarInset(int top) {
        int pad = top + dp(8);
        if (!overlay.isEmpty()) {
            overlay.get(overlay.size() - 1).applyTopInset(pad);
        }
        // tab pages that draw their own header
        Page eq = pages[TAB_EQUALIZER];
        if (eq != null) eq.applyTopInset(pad);
        Page lib = pages[TAB_LIBRARY];
        if (lib != null) lib.applyTopInset(pad);
        Page set = pages[TAB_SETTINGS];
        if (set != null) set.applyTopInset(pad);
    }

    /** The cached status-bar height plus the 8dp page gap. */
    int topInset() {
        return statusBarInset + dp(8);
    }

    // ------------------------------------------------------------------ page services

    /** The service connection the pages borrow. */
    PlayerService service() { return service; }

    /** Re-runs the library filter; Library uses it on show. */
    void refreshLibrary() {
        applyFilter();
    }

    boolean hasLibraryFilter() {
        if (librarySwitcher != null && librarySwitcher.isOnline()
                && libraryOnlineHub != null && libraryOnlineHub.hasQuery()) {
            return true;
        }
        return filter != null && !filter.isEmpty();
    }

    void clearLibraryFilter() {
        if (librarySwitcher != null && librarySwitcher.isOnline()
                && libraryOnlineHub != null && libraryOnlineHub.hasQuery()) {
            libraryOnlineHub.clearQuery();
            return;
        }
        filter = "";
        if (edtSearch != null) edtSearch.setText("");
        applyFilter();
    }

    /**
     * Settings' Library row, now called directly instead of round-tripping
     * through an Intent to this same activity.
     */
    void runLibraryAction(String action) {
        if (action == null) return;
        switch (action) {
            case "pick_folder":
                launchFolderPicker();
                break;
            case "scan_all":
                // "Scan all device audio": clear the picked-tree filter so the
                // next scan walks MediaStore again
                new Prefs(this).setFolder(null, "");
                if (hasAudioPermission()) scanLibraryAsync(false);
                else requestAudioPermission();
                break;
            default:
                if (hasAudioPermission()) scanLibraryAsync(false);
                else requestAudioPermission();
                break;
        }
    }

    // ------------------------------------------------------------------ overlay stack

    /** Pushes a drilled-in browser screen. */
    void pushBrowse(String mode, String key, String title) {
        pushPage(new BrowsePage(mode, key, title));
    }

    /** Pushes the full-screen Dark OLED AlbumPage for an online album card. */
    void pushAlbum(OnlineCatalogClient.AlbumCard card) {
        if (card == null || card.browseId == null || card.browseId.isEmpty()) return;
        pushPage(new AlbumPage(card));
    }

    /** Pushes the full-screen Dark OLED AlbumPage for a local library album. */
    void pushLocalAlbum(String key, String title) {
        if (key == null || key.isEmpty()) return;
        pushPage(new AlbumPage(key, title));
    }

    /** Pushes the full-screen Dark OLED AlbumPage for an online playlist. */
    void pushOnlinePlaylist(String playlistName) {
        if (playlistName == null || playlistName.isEmpty()) return;
        pushPage(AlbumPage.forOnlinePlaylist(playlistName));
    }

    /** Pushes the developer profile. */
    void pushProfile() {
        pushPage(new ProfilePage());
    }

    /**
     * Pushes one page onto the overlay stack with a 140ms fade-in.
     *
     * The page below is left visible and opaque, exactly like a tab switch, so
     * the new screen arrives over a real background instead of over the window
     * colour.
     */
    private void pushPage(Page p) {
        if (p == null) return;
        // A push that arrives while a crossfade is in flight is DEFERRED, not
        // dropped.
        //
        // This used to `return` outright. The window is only ~140ms, but it is
        // exactly the window a sheet's exit animation lands in: tap a playlist,
        // the panel slides down, and the page it was supposed to open arrives a
        // hair early — into a transitioning=true — and the tap silently did
        // nothing. The person sees the sheet close and the screen not change,
        // which is indistinguishable from a dead button.
        //
        // Worse, the sheet had ALREADY been dismissed by then, so there was no
        // way to retry. Deferring is the honest answer: the page opens when the
        // transition it collided with has finished.
        if (transitioning) {
            pendingPush = p;
            return;
        }
        p.onCreate(this);
        Page.addTo(pageSlot, p.view);
        // a page built after the last inset pass has never seen a number
        if (statusBarInset > 0) p.applyTopInset(topInset());

        // Whoever is on top now stops counting as "showing" for lifecycle
        // purposes — but its VIEW stays visible, because it is what the new
        // page fades in over.
        if (!overlay.isEmpty()) {
            overlay.get(overlay.size() - 1).showing = false;
        } else if (currentTab >= 0 && pages[currentTab] != null) {
            pages[currentTab].showing = false;
        }
        overlay.add(p);

        p.onShow();
        p.view.setAlpha(0f);
        // same pre-warm as crossFade: layer attached and posted before the fade
        p.view.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        p.view.post(new Runnable() {
            @Override public void run() { if (p.view != null) p.view.buildLayer(); }
        });
        p.view.animate().alpha(1f).setDuration(140)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (p.view != null) p.view.setLayerType(View.LAYER_TYPE_NONE, null);
                    }
                });

        showDockForOverlay(p);
        syncLibrarySwitcherVisibility();
    }

    /**
     * Pops the top overlay page, fading it out and then removing it.
     *
     * @return true if there was a page to pop
     */
    boolean popPage() {
        if (overlay.isEmpty()) return false;
        final Page top = overlay.remove(overlay.size() - 1);

        final View v = top.view;
        if (v == null) return true;
        v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        v.animate().cancel();
        v.animate().alpha(0f).setDuration(140)
                .setInterpolator(new android.view.animation.AccelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (pageSlot != null) pageSlot.removeView(v);
                        top.onHide();
                        top.onDestroy();
                    }
                });

        top.onHide();
        // the page underneath is uncovered again: it is now the visible one
        if (!overlay.isEmpty()) {
            overlay.get(overlay.size() - 1).showing = true;
        } else if (currentTab >= 0 && pages[currentTab] != null) {
            pages[currentTab].showing = true;
        }
        showDockFor(currentTab);
        syncLibrarySwitcherVisibility();
        return true;
    }

    /** Empties the stack without animating — used when a tab is tapped. */
    private void clearOverlayInstantly() {
        for (int i = overlay.size() - 1; i >= 0; i--) {
            Page p = overlay.get(i);
            if (p.view != null && pageSlot != null) pageSlot.removeView(p.view);
            p.onHide();
            p.onDestroy();
        }
        overlay.clear();
        syncLibrarySwitcherVisibility();
    }

    private void syncLibrarySwitcherVisibility() {
        boolean hideSwitcher = !overlay.isEmpty();
        FrameLayout switcherSlot = findViewById(R.id.libraryModeSwitcherSlot);
        if (switcherSlot != null) {
            switcherSlot.setVisibility(hideSwitcher ? View.GONE : View.VISIBLE);
        }
        for (Page p : overlay) {
            if (p instanceof BrowsePage) {
                ((BrowsePage) p).setModeSwitcherVisible(false);
            }
        }
    }

    /** Drops every overlay page and lands on Now Playing. */
    void popToRoot() {
        clearOverlayInstantly();
        if (currentTab != TAB_NOW_PLAYING) selectTab(TAB_NOW_PLAYING);
    }

    // ------------------------------------------------------------------ dock + mini rules

    /**
     * The one place that decides whether the mini dock is on screen.
     *
     * <h3>Why this is centralized</h3>
     * The rule used to be spread across {@code showDockFor(tab)},
     * {@code showDockForOverlay(p)}, the Now Playing and Library pages' own
     * {@code onShow()} calls, and — critically — {@code renderQuality()}, which
     * runs on every metadata tick. Each of those had its own copy of the
     * conditions, and one of them was subtly wrong: {@code renderQuality()}
     * called {@code showMini(currentTab != TAB_NOW_PLAYING)}, which is true on
     * Settings and on Profile, so a track change or a progress broadcast could
     * bring the dock back on a screen whose whole point is not having it there.
     * There was no path where the dock was *supposed* to reappear; it was a
     * second, stale rule winning a race against the first.
     *
     * So the rule lives here and nowhere else. Everything that can change the
     * answer — a tab switch, a page becoming visible, a track change, a progress
     * broadcast, a route change — calls this instead of reasoning about it.
     *
     * <h3>The rule</h3>
     * Visible ONLY on Library, Equalizer, and the browse overlays opened from
     * them (Albums, Artists, Playlists, and the three detail screens), and only
     * when a track is actually loaded. GONE on Now Playing — it is the full
     * player — and GONE on Settings and Profile, which are decision screens.
     */
    void updateMiniDockVisibility() {
        if (mini == null) return;

        int screen = currentScreen();
        boolean wanted;
        switch (screen) {
            case SCREEN_LIBRARY:
            case SCREEN_EQUALIZER:
            case SCREEN_BROWSE:
                wanted = true;
                break;
            case SCREEN_NOW_PLAYING:
            case SCREEN_SETTINGS:
            case SCREEN_PROFILE:
            default:
                wanted = false;
                break;
        }

        boolean anyTrack = service != null && service.current() != null;
        boolean show = wanted && anyTrack;
        mini.setShown(show);
        if (show) {
            mini.bind(service);
            miniGlyphShowingPause = service != null && service.isPlaying();
            renderMiniPlayGlyph(miniGlyphShowingPause);
        }

        // The dock's own id, for the tests and for any future host view that
        // wraps it: a GONE miniDock means the FrameLayout collapses, so no
        // invisible band of padding is left behind on the clean screens either.
        View dock = findViewById(R.id.miniDock);
        if (dock != null) dock.setVisibility(show ? View.VISIBLE : View.GONE);

        // The bars have just moved, so every scrolling page's tail is stale.
        // Pushed from here because this method is the single place that decides
        // whether the capsule and the dock are on screen — a page cannot work
        // it out for itself without measuring, and measuring would be a second
        // source of truth for a number this class already knows.
        applyDockClearance();

        // Showing or hiding the capsule changes whether the 250ms ticker has
        // any work to do. Without this the chain would stay stopped after
        // leaving Now Playing, which is exactly the frozen-bar bug.
        kickTicker();
        if (show) updateProgress();
    }

    /**
     * Blank space that actually exists BELOW a page's root view, in pixels.
     *
     * <h3>Why this is 0, and why that is the whole point</h3>
     * {@code pageSlot} has {@code layout_weight="1"} inside the vertical column
     * that also holds {@code miniDock} and {@code bottomNav}. A weighted child is
     * measured to fill what is left after its rigid siblings, so the page ends
     * exactly at the top margin of whichever bar is visible. Nothing overlaps
     * the page — the capsule does not float over the list, it pushes it up.
     *
     * Pages that carried a 132dp tail were written for the opposite model (a
     * dock floating on top of a full-height list). Under the real model that
     * padding is reserved out of an already-shortened list, which is why the
     * last card stopped a band of empty canvas above the capsule.
     *
     * <h3>When it stops being 0</h3>
     * If a bar is ever switched to overlapping — a translucent capsule drawn
     * over the list for a scroll-behind effect, say — return that bar's overlap
     * here and every page's tail grows by it in the same frame. Computing it
     * rather than hard-coding it is the point: the number lives next to the
     * layout that creates it.
     */
    int dockClearancePx() {
        View slot = findViewById(R.id.pageSlot);
        View nav = findViewById(R.id.bottomNav);
        View dock = findViewById(R.id.miniDock);
        if (slot == null || nav == null) return 0;

        // Overlap, not gap. Both are siblings below the slot today, so the
        // overlap is zero; a VIEW's top edge measured in the slot's coordinate
        // space would be a negative number here and would mean real overlap.
        int overlap = 0;
        int slotBottom = slot.getBottom();
        if (nav.getVisibility() == View.VISIBLE && nav.getTop() < slotBottom) {
            overlap = Math.max(overlap, slotBottom - nav.getTop());
        }
        if (dock != null && dock.getVisibility() == View.VISIBLE
                && dock.getTop() < slotBottom) {
            overlap = Math.max(overlap, slotBottom - dock.getTop());
        }
        return overlap;
    }

    /** Pushes the current clearance to every page that scrolls. */
    private void applyDockClearance() {
        int px = dockClearancePx();
        for (Page p : pages) if (p != null) p.applyDockClearance(px);
        for (Page p : overlay) p.applyDockClearance(px);
        applyLibraryTail(px);
    }

    /**
     * The Library "All songs" list, which is chrome in this activity rather than
     * a {@link Page}, so it needs the same number written by hand.
     *
     * Same defect as the browse lists: the XML carried 136dp for a capsule that
     * pushes the list rather than covering it, so the last row stopped a finger's
     * width above the mini player with nothing in the gap.
     */
    // ------------------------------------------------------------ bluetooth

    /**
     * A Bluetooth audio route just appeared.
     *
     * <h3>Permission, then telemetry — never the other way round</h3>
     * On 12+ every call inside {@link BluetoothTelemetry} is guarded by
     * {@code BLUETOOTH_CONNECT}. Asking on the first real route (rather than at
     * launch) means the prompt arrives at a moment when its purpose is visible:
     * the user has just connected the exact device the app is about to describe.
     * If the prompt is declined, nothing is retried and nothing is reported —
     * {@link #liveOutputDetail()} simply produces the shorter line.
     */
    private void onBluetoothAudioSeen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            if (!bluetoothAsked) {
                bluetoothAsked = true;
                requestPermissions(
                        new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT_PERM);
            }
            // Declined or not yet answered: the route still works, the readout
            // is just shorter. No toast, no error state.
            return;
        }
        startBluetoothTelemetry();
    }

    private void startBluetoothTelemetry() {
        if (bluetooth == null) bluetooth = new BluetoothTelemetry(this, ui);
        bluetooth.start(r -> {
            // One place to stash it, so OutputDevices.liveDetail() and the
            // "Playing through" sheet cannot disagree about the codec.
            OutputDevices.setBluetoothReading(r);
            renderOutput();
            // The sheet can be open while a codec is renegotiated or the
            // headset's charge ticks down. Repaint its caption too, or it keeps
            // showing the reading it was built with.
            if (outputSheetCaption != null) {
                String detail = liveOutputDetail();
                if (!detail.isEmpty()) {
                    // The caption can be GONE if the sheet was opened before the
                    // link negotiated anything; the first reading to arrive has
                    // to bring it back, not just fill it.
                    outputSheetCaption.setVisibility(View.VISIBLE);
                    outputSheetCaption.setText(detail);
                }
            }
        });
    }

    private void stopBluetoothTelemetry() {
        if (bluetooth == null) return;
        bluetooth.stop();
        // Clearing the reading matters as much as stopping the proxy: a stale
        // "88%" on the next session would be a lie.
        OutputDevices.setBluetoothReading(null);
    }

    private void applyLibraryTail(int clearancePx) {
        if (listTracks != null) {
            listTracks.setPadding(listTracks.getPaddingLeft(), listTracks.getPaddingTop(),
                    listTracks.getPaddingRight(), clearancePx + dp(16));
        }
        if (libraryOnlineHub != null) {
            libraryOnlineHub.applyDockClearance(clearancePx + dp(16));
        }
    }

    // What the user is actually looking at, which is not always currentTab: the
    // browse overlays and the profile sit on top of whichever tab opened them.
    private static final int SCREEN_NOW_PLAYING = 0;
    private static final int SCREEN_EQUALIZER = 1;
    private static final int SCREEN_LIBRARY = 2;
    private static final int SCREEN_SETTINGS = 3;
    private static final int SCREEN_BROWSE = 4;
    private static final int SCREEN_PROFILE = 5;

    /**
     * Resolves the visible screen from the overlay stack, not from currentTab.
     *
     * An overlay is by definition what the user is looking at, so the top of
     * that stack wins. The profile is a specific overlay type with its own
     * answer; every other overlay is a browse/detail page and inherits the
     * dock rule of the tab beneath it — which only matters because Library and
     * Equalizer are the only tabs that ever show a dock, so a browse page opened
     * from Settings correctly gets none.
     */
    private int currentScreen() {
        if (!overlay.isEmpty()) {
            Page top = overlay.get(overlay.size() - 1);
            return (top instanceof ProfilePage) ? SCREEN_PROFILE : SCREEN_BROWSE;
        }
        switch (currentTab) {
            case TAB_NOW_PLAYING: return SCREEN_NOW_PLAYING;
            case TAB_EQUALIZER: return SCREEN_EQUALIZER;
            case TAB_LIBRARY: return SCREEN_LIBRARY;
            case TAB_SETTINGS: return SCREEN_SETTINGS;
            default: return SCREEN_LIBRARY;
        }
    }

    /** Kept as the named entry point for a tab switch. */
    private void showDockFor(int tab) {
        updateMiniDockVisibility();
    }

    /** Kept as the named entry point for an overlay push/pop. */
    private void showDockForOverlay(Page p) {
        updateMiniDockVisibility();
    }

    /** Tab 1 opens the full-screen equalizer; nothing is shown as a bottom sheet. */
    private void openEqualizer() {
        selectTab(TAB_EQUALIZER);
    }

    /** Icon-only bar: tint the glyph, and give the active tab the accent pill. */
    /**
     * Paints the active tab and animates the highlight into place.
     *
     * The dock is a capsule with 4dp of inner padding, and each slot fills the
     * rest of the height (56 - 8 = 48dp). The active slot gets a 999dp-radius
     * translucent accent capsule as its background — the same geometry as the
     * outer pill, one step smaller, which is what makes the highlight read as
     * nested inside the dock rather than as a rectangle drawn over it.
     *
     * The transition is a scale-and-fade on the incoming pill plus a fade on the
     * outgoing one. A sliding indicator would need a translating view between
     * four weighted slots, and the slots are not equal-width once the dock is
     * margin'd, so a scale pop is both simpler and more robust.
     */
    private void selectTabState(int index) {
        // Lock tab 1's glyph. It has always been the vinyl disc in XML, and no
        // code path should be able to swap it per-screen — but the equalizer
        // page holds a repeat icon of its own, and re-asserting the resource
        // here makes the invariant explicit rather than incidental.
        if (navIcons != null && navIcons.length > 0 && navIcons[0] != null) {
            navIcons[0].setImageResource(R.drawable.ic_nav_now_playing);
        }
        for (int i = 0; i < navItems.length; i++) {
            boolean on = i == index;
            int color = on ? accent : ThemeManager.text2(this);
            navIcons[i].setColorFilter(color);

            // A fresh drawable per tab, tinted to the accent: sharing one
            // instance would tint all four the same colour. The drawable is an
            // <inset> wrapping the shape, so it is flattened to the inner
            // GradientDrawable (setColor on the inset itself would throw).
            android.graphics.drawable.Drawable d =
                    getResources().getDrawable(R.drawable.bg_nav_pill_active, null).mutate();
            android.graphics.drawable.Drawable inner = d;
            if (d instanceof android.graphics.drawable.InsetDrawable) {
                inner = ((android.graphics.drawable.InsetDrawable) d).getDrawable();
            }
            if (inner instanceof android.graphics.drawable.GradientDrawable) {
                ((android.graphics.drawable.GradientDrawable) inner)
                        .setColor(AccentManager.withAlpha(
                                ThemeManager.accentFill(this, AccentManager.getAccentColor(this)),
                                on ? 0x33 : 0x00));
            }
            navItems[i].setBackground(d);

            if (on) {
                // pop in: starts slightly small and transparent, lands at rest
                navItems[i].setScaleX(0.86f);
                navItems[i].setScaleY(0.86f);
                navItems[i].setAlpha(0.4f);
                navItems[i].animate()
                        .scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(180)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .start();
            } else {
                // settle any in-flight pop so a fast tap sequence cannot leave a
                // deselected tab stuck at 0.86 scale
                navItems[i].animate().cancel();
                navItems[i].setScaleX(1f);
                navItems[i].setScaleY(1f);
                navItems[i].setAlpha(1f);
            }
            navItems[i].setPadding(0, 0, 0, 0);
        }
    }

    // ------------------------------------------------------- hold-to-seek

    /** Long-press threshold: below this a tap skips, at or above it scrubs. */
    private static final long HOLD_MS = 300;
    /** Scrub ticker period. */
    private static final long SCRUB_TICK_MS = 80;
    /** How far one tick moves the playhead: 80ms * 37.5 = 3s of travel. */
    private static final long SCRUB_STEP_MS = 375;

    private boolean scrubbing;
    private long scrubDeltaMs;
    private long scrubStartMs;
    private final Runnable scrubTick = new Runnable() {
        @Override public void run() {
            if (!scrubbing) return;
            PlayerService svc = service;
            if (svc == null) return;

            long dur = svc.durationMs();
            if (dur <= 0) {
                Track t = svc.current();
                if (t != null) dur = t.durationMs;
            }
            long base = scrubStartMs + scrubDeltaMs;
            if (dur > 0) base = Math.max(0, Math.min(dur, base));
            else base = Math.max(0, base);

            // Seek on every tick rather than on release. The player is already
            // decoding ahead, so a 12.5Hz stream of seeks is cheap, and it is
            // the only way the audio itself tracks the bar the user is dragging.
            svc.seekTo(base);

            // Paint immediately instead of waiting for the 250ms progress ticker:
            // a bar that lags the finger by three ticks does not read as scrubbing.
            if (dur > 0) {
                if (seekbar != null) seekbar.setProgress((float) base / (float) dur);
                txtElapsed.setText(Utils.fmtDuration(base));
                txtRemain.setText("-" + Utils.fmtDuration(Math.max(0, dur - base)));
            }
            if (mini != null) mini.syncProgress(svc);

            ui.postDelayed(this, SCRUB_TICK_MS);
        }
    };

    /**
     * Turns a transport button into tap-to-skip / hold-to-scrub.
     *
     * A tap under 300ms is handled on release (not on DOWN) so a press that
     * turns into a hold can be cancelled without the track having already
     * changed. Everything at or over 300ms becomes a scrub ticker at 80ms,
     * moving SCRUB_STEP_MS each tick — 3 seconds of travel per second of hold.
     *
     * @param forward true for ›› (later), false for ‹‹ (earlier)
     */
    private void wireHoldToSeek(final View button, final boolean forward) {
        if (button == null) return;
        button.setOnTouchListener(new View.OnTouchListener() {
            private boolean down;
            private boolean held;
            private float downX, downY;

            @Override public boolean onTouch(View v, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        down = true;
                        held = false;
                        downX = e.getX();
                        downY = e.getY();
                        // Same 0.88 scale the rest of the app uses, driven here
                        // rather than by AnimHelper so release can restore it
                        // without racing a second animator.
                        v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(90).start();
                        v.postDelayed(holdCheck, HOLD_MS);
                        return true;

                    case android.view.MotionEvent.ACTION_MOVE:
                        // 24dp of drift cancels: a scrub that turned into a
                        // scroll gesture should not keep seeking.
                        if (Math.abs(e.getX() - downX) > dp(24)
                                || Math.abs(e.getY() - downY) > dp(24)) {
                            down = false;
                            endHold(v);
                        }
                        return true;

                    case android.view.MotionEvent.ACTION_UP:
                        v.removeCallbacks(holdCheck);
                        if (down && !held) {
                            // a tap: skip, exactly as before
                            if (forward) {
                                userWantsPlayback = true;
                                if (service != null && service.hasQueue()) service.next();
                                else ensureMusicThenPlay();
                            } else {
                                if (service != null && service.hasQueue()) service.prev();
                            }
                        }
                        down = false;
                        endHold(v);
                        return true;

                    case android.view.MotionEvent.ACTION_CANCEL:
                        v.removeCallbacks(holdCheck);
                        down = false;
                        endHold(v);
                        return true;
                }
                return false;
            }

            private final Runnable holdCheck = new Runnable() {
                @Override public void run() {
                    if (!down) return;
                    held = true;
                    scrubbing = true;
                    scrubDeltaMs = 0;
                    scrubStartMs = service != null ? service.positionMs() : 0;
                    // The gesture confirms itself in the button's press scale
                    // and, one frame later, in the bar and both timestamps. It
                    // used to also fire a "Rewind" / "Fast-forward" toast, which
                    // is the one thing a toast must never do here: it lands at
                    // the bottom of the screen, directly over the transport row
                    // the user is holding, and it covers the very bar that is
                    // supposed to be showing the scrub. Removed outright.
                    button.animate().scaleX(1f).scaleY(1f).setDuration(90).start();
                    // Silence the player for the whole gesture. Scrubbing is a
                    // stream of seeks, and a MediaPlayer that keeps rendering
                    // between them produces exactly the choppy, half-word audio
                    // this is meant to remove — the visual scrub is the feedback,
                    // not the sound.
                    PlayerService svc = service;
                    if (svc != null) svc.setScrubMuted(true);
                    ui.post(scrubTick);
                    ui.postDelayed(scrubAdvance, SCRUB_TICK_MS);
                }
            };

            private final Runnable scrubAdvance = new Runnable() {
                @Override public void run() {
                    if (!scrubbing) return;
                    scrubDeltaMs += forward ? SCRUB_STEP_MS : -SCRUB_STEP_MS;
                    ui.postDelayed(this, SCRUB_TICK_MS);
                }
            };

            private void endHold(View ignored) {
                button.animate().scaleX(1f).scaleY(1f).setDuration(90).start();
                if (!scrubbing) return;
                scrubbing = false;
                ui.removeCallbacks(scrubTick);
                ui.removeCallbacks(scrubAdvance);
                // one final exact seek, because the ticker may have been
                // cancelled between its seek and its next scheduled frame
                if (service != null) service.seekToAndSave(scrubStartMs + scrubDeltaMs);
                // ...and then unmute. The seek is committed BEFORE the volume
                // comes back so the listener never hears a burst of the old
                // position followed by a jump.
                if (service != null) service.setScrubMuted(false);
                if (service != null) updateProgress();
            }
        });
    }

    /**
     * The playback ticker: 250ms, and it drives BOTH progress readouts.
     *
     * <h3>It used to stop when Now Playing was not on top</h3>
     * The guard was {@code if (!nowPlayingLoopsOn) return;}, written when the
     * only thing this updated was the Now Playing scrubber. Then the mini dock
     * gained a scrubber of its own and {@code updateProgress()} was extended to
     * call {@code mini.syncProgress()} — but the guard was not revisited. The
     * result is the bug in the report: the capsule's bar and both of its clocks
     * froze the moment you left Now Playing, which is precisely when the capsule
     * is on screen and the page's own scrubber is not.
     *
     * <h3>What it runs for now</h3>
     * Either readout being visible is enough. That is the whole condition: if
     * neither the page nor the capsule can be seen there is nothing to repaint
     * and re-posting would only wake the main thread for an offscreen playhead.
     *
     * The period stays 250ms; the capsule's own drag path repaints at 80ms while
     * a finger is down (see SCRUB_TICK_MS), so scrubbing is smooth without the
     * idle ticker costing four times what it needs to.
     */
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!progressVisible()) return;
            updateProgress();
            ui.postDelayed(this, 250);
        }
    };

    /**
     * True when some playhead is on screen: the Now Playing page, or the capsule.
     *
     * {@code miniDock} is the container, not the card, so this asks the view that
     * actually decides whether either is drawn rather than trusting a boolean.
     */
    private boolean progressVisible() {
        if (nowPlayingLoopsOn) return true;
        View dock = findViewById(R.id.miniDock);
        if (dock == null) return false;
        if (dock.getVisibility() != View.VISIBLE) return false;
        return mini != null && mini.isShown();
    }

    private void updateProgress() {
        if (service == null) return;
        long pos = service.positionMs();
        long dur = service.durationMs();
        if (dur <= 0) {
            Track t = service.current();
            if (t != null) dur = t.durationMs;
        }
        if (dur > 0) {
            if (seekbar != null) seekbar.setProgress((float) pos / (float) dur);
            txtElapsed.setText(Utils.fmtDuration(pos));
            txtRemain.setText("-" + Utils.fmtDuration(Math.max(0, dur - pos)));
        } else {
            if (seekbar != null) seekbar.setProgress(0f);
            txtElapsed.setText("0:00");
            txtRemain.setText("-0:00");
        }
        // same tick, same source of truth: the docked bar can never disagree
        // with the scrubber above it
        if (mini != null) mini.syncProgress(service);

        // ------------------------------------------------------------------
        // Reconcile the transport glyph with the actual player, every tick.
        //
        // This is the safety net, not the mechanism. The mechanism is the
        // service announcing its state (see PlayerService.setPlayingState); this
        // catches the case where an announcement was missed entirely — a service
        // that started a track during the bind handshake, a notification action
        // taken while the activity was stopped, an audio-focus grant that
        // resolved after the last callback. On a cold start these are all
        // ordinary, and the symptom is always the same: ▶ on a screen where
        // audio is audibly playing.
        //
        // Guarded on the glyph actually differing, so a steady state does no
        // work: two reads and an integer compare per tick. Writing the glyph
        // unconditionally would re-set the ImageResource 4x a second, which
        // cancels the drawable animation on some devices and is pure waste on
        // all of them.
        // ------------------------------------------------------------------
        boolean actuallyPlaying = service.isPlaying();
        if (glyphShowingPause != actuallyPlaying) {
            setPlayGlyph(actuallyPlaying);
            renderMiniPlayGlyph(actuallyPlaying);
        }
        if (miniGlyphShowingPause != actuallyPlaying) {
            renderMiniPlayGlyph(actuallyPlaying);
        }
        if (lyricsMode) {
            syncLyricsToPosition(pos);
        }
    }

    private final Runnable waveAnimRunnable = new Runnable() {
        @Override public void run() {
            if (service == null || !service.isPlaying() || !progressVisible()) return;
            updateWaveformFrame();
            View anchor = seekbar != null ? seekbar : findViewById(R.id.miniDock);
            if (anchor != null) anchor.postOnAnimation(this);
        }
    };

    private void kickWaveAnimation() {
        if (seekbar != null) seekbar.removeCallbacks(waveAnimRunnable);
        View dock = findViewById(R.id.miniDock);
        if (dock != null) dock.removeCallbacks(waveAnimRunnable);
        View anchor = seekbar != null ? seekbar : dock;
        if (service != null && service.isPlaying() && progressVisible() && anchor != null) {
            anchor.postOnAnimation(waveAnimRunnable);
        }
    }

    private void updateWaveformFrame() {
        if (service == null) return;
        long pos = service.positionMs();
        long dur = service.durationMs();
        if (dur <= 0) {
            Track t = service.current();
            if (t != null) dur = t.durationMs;
        }
        if (dur > 0) {
            if (seekbar != null) seekbar.setProgress((float) pos / (float) dur);
            txtElapsed.setText(Utils.fmtDuration(pos));
            txtRemain.setText("-" + Utils.fmtDuration(Math.max(0, dur - pos)));
        }
        if (mini != null) mini.syncProgress(service);
    }

    // ------------------------------------------------------------------ restore + scan

    private void restoreUiFromService() {
        if (service == null) return;
        // The transport glyph, from the service, on EVERY re-entry.
        //
        // It was only ever painted by the service's onPlayStateChanged callback
        // and by the optimistic tap. Neither fires on a fresh install: the app
        // binds to a service that has not started playing, the callback never
        // arrives, and the button keeps whatever the layout inflated — the play
        // icon. Grant the audio permission, let the scan finish, and the service
        // starts playing the restored track while the button still says play,
        // which is precisely the "tapping pause starts the music" state.
        //
        // Reading it here means every path that ends with a bound service — cold
        // start, permission grant, a reconnect after the service was killed —
        // agrees with the audio, because the audio is what is being read.
        syncPlayGlyphFromService();
        renderFlags(service.isShuffle(), service.repeatMode());
        renderSleep(service.sleepEndAt());
        if (service.hasQueue()) {
            allTracks = libraryList();
            Track t = service.current();
            if (t != null) renderTrack(t, service.index(), allTracks.size());
            applyFilter();
        } else {
            renderTrack(null, -1, 0);
        }
        updateMiniDockVisibility();
        updateProgress();
        kickTicker();
    }

    private void maybeScanLibrary() {
        if (scannedThisLaunch) return;
        scannedThisLaunch = true;
        requestNotificationsIfNeeded();

        String saved = new Prefs(this).folderUri();
        if (saved != null) {
            final Uri tree = Uri.parse(saved);
            new Thread(() -> {
                final ArrayList<Track> tracks = Scanner.scanTree(getApplicationContext(), tree);
                Database.set(getApplicationContext(), tracks);
                runOnUiThread(() -> {
                    if (service == null || tracks.isEmpty()) return;
                    publishQueue(tracks, new Prefs(this).folderName(), false);
                });
            }).start();
            return;
        }
        if (hasAudioPermission()) scanLibraryAsync(false);
        else requestAudioPermission();
    }

    private void publishQueue(ArrayList<Track> tracks, String source, boolean autoplay) {
        if (service == null) return;
        allTracks = new ArrayList<>(tracks);
        String sortKey = new Prefs(this).sortMode();
        ArrayList<Track> ordered = new ArrayList<>(tracks);
        sortMode = sortKey;
        sortList(ordered);
        if (!service.hasQueue()) {
            Prefs p = new Prefs(this);
            int idx = Math.min(Math.max(p.index(), 0), ordered.size() - 1);
            service.setQueue(ordered, idx, source, autoplay,
                    p.savedPositionFor(ordered.get(idx).key()));
        }
        restoreUiFromService();
        applyFilter();
    }

    private boolean hasAudioPermission() {
        String perm = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestAudioPermission() {
        String[] perms = Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.READ_MEDIA_AUDIO}
                : new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
        if (Build.VERSION.SDK_INT >= 33
                && shouldShowRequestPermissionRationale(Manifest.permission.READ_MEDIA_AUDIO)) {
            final LinearLayout col = sheet();
            col.addView(sheetTitle("Music access needed"));
            col.addView(sheetCaption("PulseT reads the audio files on this device to build "
                    + "your library. You can also pick a folder instead."));
            col.addView(sheetOption(R.drawable.ic_folder, "Allow access", true, () -> {
                dismissSheet();
                requestPermissions(perms, REQ_AUDIO_PERM);
            }));
            col.addView(sheetOption(R.drawable.ic_st_folder, "Pick a folder instead", false, () -> {
                dismissSheet();
                launchFolderPicker();
            }));
            showSheet(col, 0.5f);
            return;
        }
        requestPermissions(perms, REQ_AUDIO_PERM);
    }

    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] res) {
        super.onRequestPermissionsResult(rc, p, res);
        boolean granted = res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED;
        if (rc == REQ_AUDIO_PERM) {
            if (granted) scanLibraryAsync(userWantsPlayback);
            else { toast("No access \u2014 pick a folder instead"); renderTrack(null, -1, 0); }
            return;
        }
        if (rc == REQ_BT_PERM) {
            // Granted: start describing the link. Declined: do nothing at all.
            // The output line already reads correctly without the codec, and a
            // failure toast here would report a refusal the user just made on
            // purpose — exactly the kind of scolding the app avoids everywhere
            // else.
            if (granted && output != null && output.kind == OutputDevices.BLUETOOTH) {
                startBluetoothTelemetry();
            }
        }
    }

    private void requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF_PERM);
        }
    }

    private void scanLibraryAsync(boolean playAfter) {
        new Thread(() -> {
            final ArrayList<Track> tracks = Scanner.scanMediaStore(getApplicationContext());
            Database.set(getApplicationContext(), tracks);
            runOnUiThread(() -> {
                if (tracks.isEmpty()) {
                    renderTrack(null, -1, 0);
                    toast("No music found \u2014 try picking a folder");
                } else {
                    publishQueue(tracks, "Library", userWantsPlayback || playAfter);
                    // No toast: the Library subtitle renders "N tracks" from the
                    // very same list (BrowsePage.txtSub), so the count is already
                    // on screen the moment the page repaints.
                }
            });
        }).start();
    }

    // ------------------------------------------------------------------ rendering

    /**
     * Puts a marquee TextView back at character zero.
     *
     * A marquee that has scrolled to the end holds a positive {@code scrollX}.
     * Setting new text does not clear it, so if the next string is shorter than
     * the old one — or the view is recycled on a track change — the marquee
     * resumes from that offset and the beginning of the string is already
     * scrolled off the left edge. That is exactly the reported
     * {@code "Kher, A. R. Rahman & Prasoon Joshi"} truncation: the artist line
     * changed and the view kept scrolling from where the previous one had got
     * to.
     *
     * setSelected(false) stops the marquee and clears its internal offset;
     * scrollTo(0, 0) removes any residual scroll that was applied to the text
     * layout itself; setSelected(true) starts it again from the first glyph.
     */
    private void resetMarquee(TextView v) {
        if (v == null) return;
        v.setSelected(false);
        v.scrollTo(0, 0);
        v.setSelected(true);
    }

    private void renderTrack(Track t, int idx, int total) {
        if (t == null) {
            txtTitle.setText("Nothing playing");
            txtArtist.setText("Pick a song to begin");
            txtAlbum.setText("");
            resetMarquee(txtTitle);
            resetMarquee(txtArtist);
            txtQuality.setText("\u2014");
            imgArt.setImageDrawable(null);
            imgArt.setBackgroundResource(R.drawable.bg_art_placeholder);
            icArtFallback.setVisibility(View.VISIBLE);
            if (seekbar != null) seekbar.setProgress(0f);
            setPlayGlyph(false);
            txtEmptyAction.setVisibility(View.VISIBLE);
            renderLike();
            return;
        }
        txtEmptyAction.setVisibility(View.GONE);
        txtTitle.setText(t.title);
        txtArtist.setText(t.artist == null || t.artist.isEmpty()
                ? "Unknown artist" : t.artist);
        txtAlbum.setText(t.album);
        // both lines can overflow, and both must restart at the first character
        resetMarquee(txtTitle);
        resetMarquee(txtArtist);
        if (artBitmap == null || !t.key().equals(artBitmapKey)) {
            icArtFallback.setVisibility(View.VISIBLE);
            imgArt.setImageDrawable(null);
            imgArt.setBackgroundResource(R.drawable.bg_art_placeholder);
        } else {
            icArtFallback.setVisibility(View.GONE);
        }
        loadArtwork(t);
        loadCodecInfo(t);
        renderLike();
        if (lyricsMode) {
            loadLyricsFor(t);
        }
    }

    /** Reads real codec / bit-depth / sample-rate / bitrate off the UI thread. */
    private void loadCodecInfo(final Track t) {
        infoForKey = t.key();
        if (t.isOnline) {
            currentInfo = AudioInfo.fromOnlineTrack(t);
            renderQuality();
            return;
        }
        AudioInfo known = AudioInfo.cached(t);
        if (known != null) {
            currentInfo = known;
            renderQuality();
        } else {
            txtQuality.setText("reading\u2026");
        }
        AlbumArtHelper.submit(() -> {
            final AudioInfo info = AudioInfo.readCached(getApplicationContext(), t);
            runOnUiThread(() -> {
                if (!t.key().equals(infoForKey)) return;
                currentInfo = info;
                renderQuality();
                if (adapter != null) adapter.notifyDataSetChanged();
            });
        });
    }

    /**
     * Repaints every accent surface from the live colour.
     *
     * Most views read `accent` at draw time, but the play circle, the nav icons,
     * the heart and the scrubber cache their paint colour, so they have to be
     * re-fed whenever the user changes the pick. Called from onResume, which is
     * what makes a Settings change visible the moment you come back.
     */
    private void applyAccent() {
        // Bold 62dp circular center Play/Pause button filled with the live
        // dynamic album-art / theme accent and a high-contrast #0B0B0E glyph.
        if (playCircle != null) {
            GradientDrawable disc = new GradientDrawable();
            disc.setShape(GradientDrawable.OVAL);
            disc.setColor(accent);
            playCircle.setBackground(disc);
        }
        if (imgPlayPause != null) {
            imgPlayPause.setColorFilter(0xFF0B0B0E);
        }
        // active nav icon
        if (navItems != null && navItems.length > 0) selectTabState(currentTab);
        // heart + repeat + sleep + lyrics are colour-filtered at render time
        renderLike();
        renderLyricsToggle();
        renderFlags(service != null && service.isShuffle(),
                service == null ? new Prefs(this).repeat() : service.repeatMode());
        renderSleep(service == null ? 0 : service.sleepEndAt());
        // the scrubber caches its accent in a field
        if (seekbar != null) seekbar.setAccent(accent);
        // the mini player owns a ProgressBar, whose tint is a cached drawable
        // state and does not follow a field the way a Paint does
        if (mini != null) mini.accent(accent);
        // the codec/quality line and the bottom bar follow the accent too
        renderQuality();
        if (adapter != null) adapter.setAccent(accent);
        if (librarySwitcher != null) librarySwitcher.refreshAccent(accent);
        if (libraryOnlineHub != null) libraryOnlineHub.applyAccent(accent);
    }

    /**
     * Shows the docked bar only when the current page wants it AND a track is
     * loaded. Both conditions matter: on the library page with an empty queue
     * there is nothing to report, and the card would otherwise sit there
     * showing "Nothing playing".
     */
    /**
     * Superseded by {@link #updateMiniDockVisibility()}.
     *
     * The boolean-taking form is kept only because older call sites pass it; it
     * now ignores its argument and defers to the centralized rule. A parameter
     * that can contradict the rule is exactly how the dock kept reappearing on
     * Settings, so the parameter no longer decides anything.
     */
    @Deprecated
    void showMini(boolean wanted) {
        updateMiniDockVisibility();
    }

    /** The spec capsule on the Now Playing page, plus the docked mini player. */
    private void renderQuality() {
        Track cur = service != null ? service.current() : null;
        if (cur != null && cur.isOnline) {
            currentInfo = AudioInfo.fromOnlineTrack(cur);
            if (cur.streamUnavailable) {
                txtQuality.setText("STREAM UNAVAILABLE");
            } else {
                txtQuality.setText(currentInfo.onlineQualityLine());
            }
        } else {
            txtQuality.setText(currentInfo.hasAnything() ? currentInfo.qualityLine() : "\u2014");
        }
        // repaint through the ONE rule. This used to be
        // showMini(currentTab != TAB_NOW_PLAYING), which is true on Settings and
        // Profile — so every metadata tick re-showed the dock on screens that
        // are supposed to be clean. renderQuality() runs on every track change
        // and every progress broadcast, so that was not a rare race: it was a
        // reintroduction of the dock within a second of landing on Settings.
        if (mini != null) updateMiniDockVisibility();
        renderOutput();
    }

    /**
     * Repaints the output line: the route name, and the route's icon at the
     * live volume.
     *
     * The icon is chosen here from the AudioDeviceInfo the watcher reports —
     * USB DAC / dongle, Bluetooth A2DP, wired IEM, or the built-in speaker — and
     * then handed to applyVolumeGlow(), which is the only thing that touches the
     * ImageView. It used to be two writers: setImageResource for the route and
     * then a colour filter for the volume, with the resource silently replaced
     * on the next pass. One writer means the bitmap and the brightness can never
     * disagree about which route is being drawn.
     */
    private void renderOutput() {
        if (txtOutput == null || imgOutput == null) return;
        if (output == null || output.kind == OutputDevices.NONE) {
            txtOutput.setText("No output");
        } else {
            // formatOutputLine() re-reads STREAM_MUSIC on every call, so the
            // percentage is current rather than whatever it was when the route
            // was discovered, and it appends the codec and the headset charge
            // when those are known.
            //
            // The old path concatenated output.name + "  ·  " + liveDetail()
            // and skipped the detail when it started with the name. That guard
            // existed because the Bluetooth detail string used to BE a name
            // ("TWS / earbuds"); now it is a real detail, so every route gets
            // the same "name · facts" shape from one place.
            txtOutput.setText(output.formatOutputLine(this));
        }
        applyVolumeGlow(OutputDevices.volumePercent(this));
    }

    /** The vector for one route. USB and wired get distinct stroked glyphs. */
    private static int glyphFor(int kind) {
        switch (kind) {
            case OutputDevices.USB: return R.drawable.ic_usb_dac;
            case OutputDevices.BLUETOOTH: return R.drawable.ic_bluetooth;
            case OutputDevices.WIRED: return R.drawable.ic_headphones_out;
            default: return R.drawable.ic_speaker;
        }
    }

    /**
     * Ties the output icon's colour and glow to the live STREAM_MUSIC volume.
     *
     * At 0% the glyph is a muted grey at 45% alpha with no glow, because a muted
     * phone should not be advertising its output. As the rocker comes up the
     * colour is interpolated to pure white at 100%, and a white shadow layer is
     * faded in proportionally so the icon reads as warm at half and luminous at
     * full. The interpolation is done in sRGB component space between two fixed
     * endpoints rather than by scaling alpha over one colour: a 45%-alpha white
     * over the OLED canvas is a flat mid-grey, which is exactly what the dim end
     * is supposed to look like, but it would never have picked up the warmer
     * #555560 the brief asks for at the bottom of the range.
     *
     * Called from renderOutput(), which the volume receiver, the ContentObserver
     * and the rocker-key path all funnel into — so a rocker press repaints this
     * within one frame and a route change repaints it at the new route's volume
     * in the same pass.
     *
     * @param pct 0–100, or -1 when the platform will not report a volume
     */
    private void applyVolumeGlow(int pct) {
        if (imgOutput == null) return;
        // an unknown volume is treated as "full brightness, no dimming": the icon
        // still has to be legible when the platform declines to say the level
        float t = pct < 0 ? 1f : Math.max(0f, Math.min(1f, pct / 100f));

        // #555560 at silence, pure white at full. Interpolated per component in
        // sRGB rather than by fading one colour's alpha: a 45%-alpha white over
        // the OLED canvas is a flat grey, which would never pick up the warm
        // violet-grey the dim end is specified as.
        final int DIM_R = 0x55, DIM_G = 0x55, DIM_B = 0x60;
        int r = Math.round(DIM_R + (0xFF - DIM_R) * t);
        int g = Math.round(DIM_G + (0xFF - DIM_G) * t);
        int b = Math.round(DIM_B + (0xFF - DIM_B) * t);

        // 0.45f alpha at silence, opaque at full. The bitmap carries the colour,
        // so the view alpha is the only remaining knob.
        imgOutput.setAlpha(pct < 0 ? 1f : 0.45f + 0.55f * t);

        // The halo, plus the crisp glyph, composited by GlowIcon.
        //
        // setShadowLayer would be the one-liner here and it is unavailable twice
        // over: it is a TextView method rather than a View one, and a
        // VectorDrawable rasterises through a private paint, so there is no
        // supported way to get a shadow into it. GlowIcon builds the halo from
        // the glyph's own alpha instead — a real glow that follows the icon's
        // silhouette — and memoises it per (resource, brightness bucket).
        //
        // The bitmap is built from the 20dp layout size, not from the view's
        // measured width: the view has not been laid out on the first call, and
        // a first-frame rebuild at a different size would be a visible re-raster.
        int rgb = android.graphics.Color.rgb(r, g, b);
        // The raster must match the view, or the glyph is resampled and the
        // 2.2dp stroke loses its crispness at exactly the moment the icon is
        // brightest and most looked-at. This was still 16dp after the layout
        // moved to 20dp, which is a 20% upscale of every edge.
        int size = Math.max(1, Math.round(
                20 * getResources().getDisplayMetrics().density));
        int kind = output == null ? OutputDevices.NONE : output.kind;
        imgOutput.setImageBitmap(GlowIcon.build(this, glyphFor(kind), size, rgb, t));
    }

    /**
     * Cover art for Now Playing, plus the background tint.
     *
     * There is no blurred cover bitmap anywhere in this app any more. The old
     * path decoded the artwork, shrank it to 24px and drew it full-bleed behind
     * every screen; the cover was already on screen at 300dp, so the only thing
     * the second copy bought was a coloured haze and a per-track decode. What
     * replaces it is a clean gradient built from the extracted dominant colour:
     * a solid 18% wash at the top fading into the OLED canvas. It is a
     * GradientDrawable, so there is no bitmap, no blur pass and nothing to
     * scroll.
     */
    private void loadArtwork(final Track t) {
        imgArt.setTag(t.key());
        CoverColorExtractor.submit(() -> {
            final Bitmap b = AlbumArtHelper.full(MainActivity.this, t);
            final int cover = b == null ? CoverColorExtractor.FALLBACK
                    : coverColourFor(t, b);
            Bitmap miniScaled = null;
            if (b != null && b.getWidth() > 0 && b.getHeight() > 0) {
                try {
                    miniScaled = Bitmap.createScaledBitmap(b, 44,
                            Math.max(1, 44 * b.getHeight() / b.getWidth()), true);
                } catch (Throwable ignored) { }
            }
            final Bitmap finalMini = miniScaled;
            runOnUiThread(() -> {
                if (!t.key().equals(imgArt.getTag())) return;
                if (b != null) {
                    artBitmap = b;
                    artBitmapKey = t.key();
                    imgArt.setBackground(null);
                    imgArt.setImageBitmap(b);
                    icArtFallback.setVisibility(View.GONE);
                    if (finalMini != null) {
                        ImageView miniThumb = findViewById(R.id.miniThumb);
                        if (miniThumb != null) miniThumb.setImageBitmap(finalMini);
                    }
                    if (queueAdapter != null) renderQueueHeader();
                } else {
                    artBitmap = null;
                    artBitmapKey = "";
                    icArtFallback.setVisibility(View.VISIBLE);
                }
                AccentManager.publishAlbumArtAccent(MainActivity.this, cover);
                applyBackgroundTint(AccentManager.getAccentColor(MainActivity.this));
                if (AccentManager.isAlbumArtMode(MainActivity.this)) {
                    int next = AccentManager.getAccentColor(MainActivity.this);
                    if (next != accent) {
                        accent = next;
                        applyAccent();
                        if (seekbar != null) seekbar.setAccent(accent);
                        for (Page p : pages) {
                            if (p != null) p.onThemeChanged();
                        }
                        for (Page p : overlay) p.onThemeChanged();
                        if (queueAdapter != null) refreshQueueSheet();
                        if (currentTab >= 0) selectTabState(currentTab);
                    }
                }
                prewarmAdjacentArtwork(t);
            });
        });
    }

    private void prewarmAdjacentArtwork(Track current) {
        if (service == null || !service.hasQueue()) return;
        final ArrayList<Track> q = service.queueSnapshot();
        if (q.size() <= 1) return;
        final int idx = service.index();
        final Track nextT = q.get((idx + 1) % q.size());
        final Track prevT = q.get((idx - 1 + q.size()) % q.size());
        CoverColorExtractor.submit(() -> {
            for (Track cand : new Track[]{nextT, prevT}) {
                if (cand == null || (current != null && cand.key().equals(current.key()))) continue;
                Bitmap nb = AlbumArtHelper.full(getApplicationContext(), cand);
                if (nb != null) CoverColorExtractor.cachedOrExtract(cand, nb);
            }
        });
    }

    private final android.util.LruCache<String, Integer> coverColours =
            new android.util.LruCache<String, Integer>(128) {
                @Override protected int sizeOf(String key, Integer value) { return 1; }
            };

    private int coverColourFor(Track t, Bitmap b) {
        String key = t == null ? "" : t.key();
        Integer hit = coverColours.get(key);
        if (hit != null) return hit;
        int c = CoverColorExtractor.cachedOrExtract(t, b);
        coverColours.put(key, c);
        return c;
    }

    /**
     * The top wash: a subtle 24% accent fade from the status-bar edge into
     * pure #0B0B0E OLED black by the top of the album cover card.
     *
     * 0x3D is 61/255 (24% alpha). Keeping the gradient compact at the top
     * leaves the entire rest of the canvas pure #0B0B0E OLED black.
     */
    /** The colour the current wash is built from, so repaints are idempotent. */
    private int tintedWith = 0;

    private void applyBackgroundTint(int colour) {
        View root = findViewById(R.id.root);
        if (root == null) return;
        // Skipping an unchanged colour matters: this runs on every track change
        // and on every repaint, and allocating a drawable each time hands the
        // render thread a new background to re-record for no visible difference.
        if (colour == tintedWith && root.getBackground() != null) return;
        tintedWith = colour;
        int top = (colour & 0x00FFFFFF) | (0x3D << 24);
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, 0xFF0B0B0E, 0xFF0B0B0E, 0xFF0B0B0E,
                        0xFF0B0B0E, 0xFF0B0B0E, 0xFF0B0B0E, 0xFF0B0B0E});
        if (Build.VERSION.SDK_INT >= 29) {
            gd.setColors(new int[]{top, 0xFF0B0B0E, 0xFF0B0B0E},
                    new float[]{0f, 0.12f, 1f});
        }
        gd.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        root.setBackground(gd);
    }

    private Bitmap embeddedArt(Uri uri) {
        android.media.MediaMetadataRetriever mmr = new android.media.MediaMetadataRetriever();
        try {
            mmr.setDataSource(this, uri);
            byte[] pic = mmr.getEmbeddedPicture();
            if (pic != null) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 2;
                return BitmapFactory.decodeByteArray(pic, 0, pic.length, o);
            }
        } catch (Throwable ignored) {
        } finally {
            try { mmr.release(); } catch (Exception ignored) { }
        }
        return null;
    }

    private void renderFlags(boolean shuf, int rep) {
        if (imgShuffle != null) {
            imgShuffle.setColorFilter(shuf ? accent : ThemeManager.text2(this));
        }
        if (imgRepeat != null) {
            imgRepeat.setImageResource(rep == 2 ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
            imgRepeat.setColorFilter(rep == 0 ? ThemeManager.text2(this) : accent);
        }
    }

    /**
     * Paints the sleep timer's armed state.
     *
     * <h3>Where this lives now</h3>
     * The transport row is the five symmetric playback verbs, so the sleep glyph
     * is no longer on that row. The timer's state is still shown — as the third
     * pill in the Playing Next header, lit while a timer is armed — and this method
     * is what lights it. It is called from the sleep-timer listener, so arming a
     * timer from the sheet updates the pill without a rebuild.
     */
    private void renderSleep(long endAt) {
        boolean on = SleepTimerManager.isActive(endAt);
        SleepTimerManager.tintButtonIcon(imgSleep, on, accent, ThemeManager.text2(this));
        if (queueSleepPill == null) return;       // sheet not open: nothing to paint
        queueSleepPill.setBackground(on ? rounded(dp(10), tint(accent, 0x22))
                : rounded(dp(10), 0xFF201F24));
        ImageView sl = queueSleepPill.findViewById(R.id.qpSleepIcon);
        if (sl != null) sl.setColorFilter(on ? accent : ThemeManager.text2(this));
    }

    private void renderLyricsToggle() {
        if (imgLyrics != null) {
            imgLyrics.setColorFilter(lyricsMode ? accent : ThemeManager.text(this));
        }
        if (btnLyrics != null) {
            if (lyricsMode) {
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.OVAL);
                bg.setColor((accent & 0x00FFFFFF) | 0x28000000);
                bg.setStroke(Math.max(1, dp(1)), (accent & 0x00FFFFFF) | 0x66000000);
                btnLyrics.setBackground(bg);
            } else {
                btnLyrics.setBackgroundResource(R.drawable.bg_circle_22);
            }
        }
        if (lyricsMode && activeLyricIdx >= 0 && activeLyricIdx < lyricLineViews.size()) {
            lyricLineViews.get(activeLyricIdx).setTextColor(accent);
        }
    }

    private void toggleLyricsMode() {
        lyricsMode = !lyricsMode;
        if (artGestures != null) {
            artGestures.setGesturesEnabled(!lyricsMode);
        }
        renderLyricsToggle();
        if (lyricsPanel == null || imgArt == null) return;
        lyricsPanel.animate().cancel();
        imgArt.animate().cancel();
        if (icArtFallback != null) icArtFallback.animate().cancel();
        if (lyricsMode) {
            lyricsPanel.setVisibility(View.VISIBLE);
            lyricsPanel.setAlpha(0f);
            lyricsPanel.animate().alpha(1f).setDuration(220L).start();
            imgArt.animate().alpha(0.06f).setDuration(220L).start();
            if (icArtFallback != null) icArtFallback.animate().alpha(0f).setDuration(220L).start();
            Track cur = service == null ? null : service.current();
            loadLyricsFor(cur);
        } else {
            lyricsPanel.animate().alpha(0f).setDuration(200L)
                    .withEndAction(() -> {
                        if (!lyricsMode && lyricsPanel != null) {
                            lyricsPanel.setVisibility(View.GONE);
                        }
                    }).start();
            imgArt.animate().alpha(1f).setDuration(200L).start();
            if (icArtFallback != null) icArtFallback.animate().alpha(0.32f).setDuration(200L).start();
        }
    }

    private void loadLyricsFor(final Track t) {
        if (lyricsLines == null || lyricsStatus == null) return;
        if (t == null) {
            lyricsForKey = "";
            currentLyrics = null;
            lyricLineViews.clear();
            lyricsLines.removeAllViews();
            lyricsStatus.setText("Nothing playing");
            lyricsStatus.setVisibility(View.VISIBLE);
            return;
        }
        final String key = t.key();
        if (key.equals(lyricsForKey) && currentLyrics != null) {
            syncLyricsToPosition(service == null ? 0L : service.positionMs());
            return;
        }
        lyricsForKey = key;
        currentLyrics = null;
        activeLyricIdx = -1;
        lyricLineViews.clear();
        lyricsLines.removeAllViews();
        lyricsStatus.setText("Loading lyrics\u2026");
        lyricsStatus.setVisibility(View.VISIBLE);
        LyricsManager.fetchAsync(this, t, (resultKey, result) -> {
            if (!resultKey.equals(lyricsForKey)) return;
            renderLyricsResult(result);
        });
    }

    private void renderLyricsResult(LyricsManager.Result result) {
        if (lyricsLines == null || lyricsStatus == null) return;
        currentLyrics = result;
        activeLyricIdx = -1;
        lyricLineViews.clear();
        lyricsLines.removeAllViews();
        if (result == null || result.isEmpty()) {
            lyricsStatus.setText("No synced lyrics found");
            lyricsStatus.setVisibility(View.VISIBLE);
            return;
        }
        lyricsStatus.setVisibility(View.GONE);
        if (result.synced && !result.lines.isEmpty()) {
            for (int i = 0; i < result.lines.size(); i++) {
                final LyricsManager.Line line = result.lines.get(i);
                TextView tv = new TextView(this);
                tv.setText(line.text);
                tv.setTextColor(0xFF7D7D8A);
                tv.setTextSize(15.5f);
                tv.setTypeface(Typeface.DEFAULT_BOLD);
                tv.setLineSpacing(dp(3), 1.0f);
                tv.setPadding(dp(4), dp(8), dp(4), dp(8));
                tv.setClickable(true);
                tv.setFocusable(true);
                tv.setOnClickListener(v -> {
                    if (service == null) return;
                    lastManualLyricScrollMs = 0L;
                    service.seekToAndSave(line.timeMs);
                    syncLyricsToPosition(line.timeMs);
                    updateProgress();
                });
                lyricsLines.addView(tv, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                lyricLineViews.add(tv);
            }
            syncLyricsToPosition(service == null ? 0L : service.positionMs());
        } else {
            TextView plain = new TextView(this);
            plain.setText(result.plainText);
            plain.setTextColor(0xFFD0D0DA);
            plain.setTextSize(15f);
            plain.setLineSpacing(dp(5), 1.0f);
            plain.setPadding(dp(4), dp(8), dp(4), dp(12));
            lyricsLines.addView(plain, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private void syncLyricsToPosition(long posMs) {
        if (!lyricsMode || currentLyrics == null || !currentLyrics.synced
                || currentLyrics.lines.isEmpty() || lyricLineViews.isEmpty()) {
            return;
        }
        int nextIdx = LyricsManager.findActiveIndex(currentLyrics.lines, posMs);
        if (nextIdx == activeLyricIdx) return;
        if (activeLyricIdx >= 0 && activeLyricIdx < lyricLineViews.size()) {
            TextView prev = lyricLineViews.get(activeLyricIdx);
            prev.setTextColor(0xFF7D7D8A);
            prev.setTextSize(15.5f);
        }
        activeLyricIdx = nextIdx;
        if (activeLyricIdx >= 0 && activeLyricIdx < lyricLineViews.size()) {
            final TextView cur = lyricLineViews.get(activeLyricIdx);
            cur.setTextColor(accent);
            cur.setTextSize(17.5f);
            long sinceManual = android.os.SystemClock.elapsedRealtime() - lastManualLyricScrollMs;
            if (lyricsScroll != null && sinceManual > 2200L) {
                cur.post(() -> {
                    if (lyricsScroll == null) return;
                    int y = Math.max(0, cur.getTop() - lyricsScroll.getHeight() / 3);
                    lyricsScroll.smoothScrollTo(0, y);
                });
            }
        }
    }

    private void renderLike() {
        if (imgLike == null) return;
        Track cur = service == null ? null : service.current();
        boolean liked = false;
        if (cur != null) {
            if (cur.isOnline || (cur.videoId != null && !cur.videoId.isEmpty())) {
                liked = Playlists.isOnlineLiked(this, cur);
            } else {
                liked = likedSet(this).contains(cur.key());
            }
        }
        imgLike.setImageResource(liked ? R.drawable.ic_heart_filled : R.drawable.ic_heart);
        imgLike.setColorFilter(liked ? accent : ThemeManager.text(this));
    }

    static java.util.HashSet<String> likedSet(Context ctx) {
        java.util.HashSet<String> set = new java.util.HashSet<>();
        String raw = ctx.getSharedPreferences("pulset", Context.MODE_PRIVATE)
                .getString(PREFS_LIKES, "");
        if (raw != null && !raw.isEmpty()) {
            for (String k : raw.split("\n")) {
                if (k != null && !k.isEmpty() && !k.startsWith("yt:")) set.add(k);
            }
        }
        return set;
    }

    /**
     * Play/pause, from the transport button or a double-tap on the cover.
     * Both paths must go through here so "start playback from nothing" is
     * handled once.
     */
    /**
     * Play/pause, with the glyph flipped before the command is sent.
     *
     * The old path was {@code service.toggle()} and nothing else: the button
     * did not change until the service broadcast came back, and on a cold or
     * not-yet-prepared player that is not a broadcast at all. {@code play()}
     * returns early when {@code !prepared}, so tapping a track and then tapping
     * pause could leave the button showing "play" for as long as the FLAC took
     * to prepare — the two-second dead tap this fixes.
     *
     * The order matters: paint, then command. The service's own
     * onPlayStateChanged still arrives and re-paints the same value, which
     * costs nothing and is what keeps the glyph honest if the service refuses
     * (a lost audio focus, a track that failed to open).
     */
    private void togglePlay() {
        userWantsPlayback = true;
        boolean target = !serviceIsPlaying();

        // ---- optimistic paint, this frame ------------------------------------
        // Both surfaces at once: the transport button on Now Playing and the
        // docked mini player. Whatever page is on top, they agree.
        setPlayGlyph(target);
        renderMiniPlayGlyph(target);
        if (adapter != null && service != null) {
            Track cur = service.current();
            adapter.setCurrent(cur == null ? null : cur.key(), target);
        }

        // ---- then the command -----------------------------------------------
        // Starting from nothing is the slow path: with no queue the service
        // does not exist yet, so ask for a scan or a source and let the normal
        // connect path start playback.
        if (service == null || !service.hasQueue()) { ensureMusicThenPlay(); return; }
        if (target) service.play(); else service.pause();
        Track curNow = service.current();
        if (curNow != null && (curNow.isOnline
                || (curNow.videoId != null && !curNow.videoId.isEmpty()))) {
            boolean realPlaying = service.isPlaying();
            setPlayGlyph(realPlaying);
            renderMiniPlayGlyph(realPlaying);
        }
    }

    /**
     * What the transport button currently shows, which is what the user is
     * about to invert. Reading the glyph rather than the service means the
     * optimistic path inverts the thing on screen, so a fast double tap cannot
     * cancel out to nothing while the service is still catching up.
     */
    private boolean serviceIsPlaying() {
        return glyphShowingPause;
    }

    /** Mirrors the transport glyph onto the mini player's button. */
    private void renderMiniPlayGlyph(boolean playing) {
        miniGlyphShowingPause = playing;
        ImageView miniPlay = findViewById(R.id.miniPlay);
        if (miniPlay != null) {
            miniPlay.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        }
    }

    private void toggleLike() {
        if (service == null || service.current() == null) { toast("Nothing playing"); return; }
        Track cur = service.current();
        if (cur.isOnline || (cur.videoId != null && !cur.videoId.isEmpty())) {
            Playlists.toggleOnlineLike(this, cur);
            if (Playlists.isOnlineLiked(this, cur)) {
                new Prefs(this).recordOnlineTrackAffinity(cur, Prefs.LANG_LIKE_WEIGHT);
            }
            renderLike();
            refreshPlaylistCounts();
            if (service != null) service.onTrackLikeUpdated();
            return;
        }
        java.util.HashSet<String> set = likedSet(this);
        String key = cur.key();
        if (!set.remove(key)) set.add(key);
        StringBuilder b = new StringBuilder();
        for (String k : set) { if (b.length() > 0) b.append('\n'); b.append(k); }
        getSharedPreferences("pulset", MODE_PRIVATE).edit()
                .putString(PREFS_LIKES, b.toString()).apply();
        renderLike();
        if (service != null) service.onTrackLikeUpdated();
    }

    /**
     * Takes a track out of the liked set, from outside this activity.
     *
     * <h3>Why a static helper rather than reaching into toggleLike()</h3>
     * The Remove row is built by BrowsePage, which holds an {@code Activity}
     * host rather than a MainActivity reference and therefore cannot call a
     * private instance method. The persistence format is the same one
     * {@link #toggleLike()} and {@link #likedSet(Context)} already agree on —
     * one key per line in the {@code pulset} preferences — so the three must
     * stay in one place or the heart on Now Playing will disagree with the
     * Liked Songs list.
     */
    static void unlike(Context ctx, Track t) {
        if (ctx == null || t == null) return;
        if (t.isOnline || (t.videoId != null && !t.videoId.isEmpty())) {
            Playlists.removeOnlineTrack(ctx, Playlists.ONLINE_LIKED_NAME, t.key());
            return;
        }
        java.util.HashSet<String> set = likedSet(ctx);
        if (!set.remove(t.key())) return;          // already gone; nothing to write
        StringBuilder b = new StringBuilder();
        for (String k : set) { if (b.length() > 0) b.append('\n'); b.append(k); }
        ctx.getSharedPreferences("pulset", Context.MODE_PRIVATE).edit()
                .putString(PREFS_LIKES, b.toString()).apply();
    }

    private String currentSourceLabel() {
        if (service == null) return "Library";
        String s = service.sourceName();
        return s == null || s.isEmpty() ? "Library" : s;
    }

    /**
     * The list behind the Library tab. The scan index carries album, artist and
     * artwork; a queue rebuilt from saved URIs may not, so the index wins when
     * it has the same number of tracks.
     */
    private ArrayList<Track> libraryList() {
        ArrayList<Track> indexed = Database.all(this);
        ArrayList<Track> queued = service != null
                ? service.queueSnapshot() : new ArrayList<Track>();
        if (indexed.isEmpty()) return queued;
        if (queued.isEmpty() || queued.size() != indexed.size()) return indexed;
        // same size: prefer the index but keep the queue's playing metadata
        return indexed;
    }

    private void applyFilter() {
        ArrayList<Track> base = allTracks;
        if (base.isEmpty()) base = libraryList();
        ArrayList<Track> shown = new ArrayList<>();
        for (Track t : base) {
            if (filter.isEmpty()
                    || t.title.toLowerCase().contains(filter)
                    || t.artist.toLowerCase().contains(filter)
                    || t.album.toLowerCase().contains(filter)) {
                shown.add(t);
            }
        }
        sortList(shown);
        Track playing = service == null ? null : service.current();
        adapter.setData(shown, playing == null ? null : playing.key(),
                service != null && service.isPlaying());
    }

    private void sortList(ArrayList<Track> list) {
        switch (sortMode) {
            case "artist":
                Collections.sort(list, (a, b) -> {
                    int c = a.artist.compareToIgnoreCase(b.artist);
                    return c != 0 ? c : a.title.compareToIgnoreCase(b.title);
                });
                break;
            case "duration":
                Collections.sort(list, (a, b) -> Long.compare(a.durationMs, b.durationMs));
                break;
            case "recent":
                Collections.reverse(list);
                break;
            default:
                Collections.sort(list, (a, b) -> a.title.compareToIgnoreCase(b.title));
                break;
        }
    }

    // ------------------------------------------------------------------ sheets

    private String formatSpeed(float s) {
        return (s == Math.round(s) ? String.valueOf((int) s)
                : String.format(Locale.US, "%.1f", s)) + "\u00D7";
    }

    private void showSpeedSheet() {
        showSpeedSheet(null);
    }

    /**
     * The speed picker.
     *
     * <p>Stays open on a tap. It used to {@code dismissSheet(); showSpeedSheet();}
     * after every selection, which meant the chips rebuilt from scratch and the
     * chosen one never actually showed its pressed or selected state — the sheet
     * was gone before it could. Keeping it open lets the chip paint its new
     * selected state, lets a second tap correct the first, and lets the caller
     * pass in the row from the Track Options card so its gauge and pill update
     * while the user is still looking at the list.
     *
     * @param liveRow the Track Options speed row to refresh on every tap, or
     *                null when the picker was opened some other way
     */
    private void showSpeedSheet(final SheetRow liveRow) {
        if (service == null) return;
        final LinearLayout col = sheet();
        col.addView(sheetTitle("Playback speed"));
        float[] speeds = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f};
        final java.util.ArrayList<TextView> chips = new java.util.ArrayList<>();
        LinearLayout row = null;
        for (int i = 0; i < speeds.length; i++) {
            final float s = speeds[i];
            if (i % 4 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                col.addView(row);
            }
            final TextView chip = sheetChip(formatSpeed(s),
                    Math.abs(s - service.speed()) < 0.01f, null);
            chips.add(chip);
            chip.setOnClickListener(v -> {
                service.setSpeed(s);
                new Prefs(this).setSpeed(s);
                // repaint the whole set, not just the tapped chip: the previous
                // selection has to go back to unselected in the same frame
                for (int k = 0; k < chips.size(); k++) {
                    paintChip(chips.get(k), speeds[k], s);
                }
                if (liveRow != null) {
                    liveRow.setValue(formatSpeed(s));
                    liveRow.setGaugeSpeed(s);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            row.addView(chip, lp);
        }
        showSheet(col, 0.55f);
    }

    private void showSleepSheet() {
        if (service == null) return;
        LinearLayout col = SleepTimerManager.buildSheetContent(
                this,
                service,
                accent,
                () -> renderSleep(service.sleepEndAt()),
                this::dismissSheet);
        showSheet(col, 0.58f);
    }


    // ------------------------------------------------------------------ track menu / stats

    /**
     * The ••• sheet: one track's options.
     *
     * <h3>Shape</h3>
     * A centred 36x4 handle, an identity card, two action tiles side by side,
     * then four rows in a single grouped card. The previous version was six
     * identical full-width rows with icons, which is the shape every Android app
     * used in 2014: each row was its own rounded box, so a six-item menu read as
     * a stack of six unrelated buttons rather than as one menu.
     *
     * <h3>Why two of the rows became tiles</h3>
     * Queue and Add to Playlist are verbs that happen to the track; speed, info,
     * album and artist are places to go. Giving the two verbs a tile each puts
     * the split in the layout instead of in a header that said "actions" — and
     * tiles can carry a label under the icon, which reads at a glance.
     *
     * <h3>Why the remaining four are one card</h3>
     * They are a list. A list with a shared background and hairline dividers is
     * legible as one control; four separate 18dp-radius boxes are four controls
     * that happen to be stacked. The dividers here are 7% white — present enough
     * to separate, faint enough not to cut the card in half.
     */
    private void showTrackMenu() {
        final Track t = service == null ? null : service.current();

        // The surface and the handle both come from SheetKit. This builder used
        // to assemble its own copy of each — the same 24dp corners, the same
        // #16161B, the same 36x4 pill — which is how the ••• sheet managed to
        // have a slightly different rim from every other sheet for two rounds.
        LinearLayout col = SheetKit.panel(this);
        col.setPadding(dp(14), 0, dp(14), dp(10));
        col.addView(SheetKit.header(this));

        // ── header card ─────────────────────────────────────────────────────
        if (t != null) col.addView(trackSheetHeader(t));

        // ── two action tiles ────────────────────────────────────────────────
        LinearLayout tiles = new LinearLayout(this);
        tiles.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(14);
        tiles.setLayoutParams(tlp);

        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, dp(78), 1f);
        LinearLayout tileQueue = sheetTile(R.drawable.ic_queue_list, "Queue", () -> {
            dismissSheet();
            showQueue();
        });
        LinearLayout tilePlay = sheetTile(R.drawable.ic_playlist, "Add to Playlist", () -> {
            dismissSheet();
            showAddToPlaylist(t);
        });
        half.rightMargin = dp(5);
        tiles.addView(tileQueue, half);
        half = new LinearLayout.LayoutParams(0, dp(78), 1f);
        half.leftMargin = dp(5);
        tiles.addView(tilePlay, half);
        col.addView(tiles);

        // ── the grouped list ────────────────────────────────────────────────
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable gg = new GradientDrawable();
        gg.setCornerRadius(dp(16));
        gg.setColor(0xFF1C1C22);
        group.setBackground(gg);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.topMargin = dp(14);
        group.setLayoutParams(glp);

        String speed = formatSpeed(service == null ? 1f : service.speed());
        final SheetRow speedRow = sheetRow(R.drawable.ic_speed, "Playback speed", speed, null);
        speedRow.setOnClickListener(v -> showSpeedSheet(speedRow));
        group.addView(speedRow);
        group.addView(sheetDivider());
        group.addView(sheetRow(R.drawable.ic_info_stats, "Song info & stats", null, () -> {
            dismissSheet();
            showStatsDialog();
        }));
        group.addView(sheetDivider());
        group.addView(sheetRow(R.drawable.ic_album_show, "Show album",
                t == null ? null : (t.album.isEmpty() ? "Unknown album" : t.album), () -> {
            dismissSheet();
            openAlbumOf(t);
        }));
        group.addView(sheetDivider());
        group.addView(sheetRow(R.drawable.ic_artist, "Show artist",
                t == null ? null : (t.artist.isEmpty() ? "Unknown artist" : t.artist), () -> {
            dismissSheet();
            openArtistOf(t);
        }));
        col.addView(group);

        showTrackSheet(col);
    }

    /**
     * Identity: cover, title, artist, and the file's format in a small pill.
     *
     * The pill exists because the codec is the one piece of metadata a listener
     * checks before deciding whether to keep a file, and it was previously only
     * visible on Now Playing. It is a pill and not a second subtitle because it
     * is a property, not prose.
     */
    private View trackSheetHeader(Track t) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(6);
        head.setLayoutParams(hlp);

        ImageView art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (artBitmap != null) art.setImageBitmap(artBitmap);
        GradientDrawable ab = new GradientDrawable();
        ab.setCornerRadius(dp(12));
        ab.setColor(0xFF1E1E24);
        art.setBackground(ab);
        art.setClipToOutline(true);
        head.addView(art, new LinearLayout.LayoutParams(dp(52), dp(52)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = dp(12);
        col.setLayoutParams(clp);

        TextView title = new TextView(this);
        title.setText(t.title);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(15.5f);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(title);

        TextView sub = new TextView(this);
        sub.setText(t.artist.isEmpty() ? "Unknown artist" : t.artist);
        sub.setTextColor(0x99FFFFFF);
        sub.setTextSize(12.5f);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(3);
        sub.setLayoutParams(slp);
        col.addView(sub);

        // format pill — only when the codec is actually known
        AudioInfo info = AudioInfo.cached(t);
        String codec = info == null ? null : info.formatLabel();
        if (codec != null && !codec.isEmpty()) {
            TextView pill = new TextView(this);
            pill.setText(codec);
            pill.setTextSize(9.5f);
            pill.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            // The badge is the track's FORMAT, so it follows the track: under
            // Dynamic artwork it is the cover's colour, the same one the title
            // row and the playing bars use. It was a fixed amber pair
            // (#FFC978 ink on a 12% #F5A623 wash) which stayed amber on a
            // violet cover — the one element in the sheet that did not move.
            pill.setTextColor(accent);
            pill.setLetterSpacing(0.08f);
            pill.setGravity(android.view.Gravity.CENTER);
            pill.setIncludeFontPadding(false);
            pill.setPadding(dp(7), dp(3), dp(7), dp(3));
            GradientDrawable pg = new GradientDrawable();
            pg.setCornerRadius(dp(5));
            pg.setColor(ThemeManager.alpha(accent, 0x1F));
            pill.setBackground(pg);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            plp.topMargin = dp(5);
            pill.setLayoutParams(plp);
            col.addView(pill);
        }

        head.addView(col);
        return head;
    }

    /** One of the two action tiles: centred icon over a bold label. */
    private LinearLayout sheetTile(int iconRes, String label, Runnable onClick) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(android.view.Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(0xFF1E1E24);
        tile.setBackground(g);
        tile.setClickable(true);

        ImageView ic = new ImageView(this);
        ic.setImageResource(iconRes);
        ic.setColorFilter(0xFFFFFFFF);
        tile.addView(ic, new LinearLayout.LayoutParams(dp(20), dp(20)));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFFFFFFF);
        tv.setTextSize(12.5f);
        tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        tv.setGravity(android.view.Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(8);
        tile.addView(tv, tlp);

        tile.setOnClickListener(v -> onClick.run());
        return tile;
    }

    /** Row height for every grouped-sheet option. One number, four rows. */
    private static final int SHEET_ROW_H = 52;
    /** The icon column. Fixed, so four different glyphs share one edge. */
    private static final int SHEET_ICON_BOX = 22;
    /**
     * The glyph inside that column.
     *
     * Smaller than the box on purpose: the drawables have different intrinsic
     * aspect ratios, so letting each one fill the column makes a wide icon read
     * as larger than a tall one even when both boxes are identical. A uniform
     * 15dp glyph in a 22dp box keeps the optical weight even and leaves the
     * box as pure alignment space.
     */
    private static final int SHEET_ICON_GLYPH = 15;
    /** Gap between the icon column and the label. */
    private static final int SHEET_ICON_GAP = 14;

    /**
     * One row of the grouped card: icon, label, right-aligned value, chevron.
     *
     * The value is drawn as a pill rather than plain text so it reads as a
     * current setting and not as part of the label — "Playback speed 1.0x" as
     * one run of text looks like a sentence, and the eye cannot tell the
     * settable part from the fixed one.
     *
     * <h3>Why the icon is in a BoxLayout-style container</h3>
     * The four rows are Playback speed, Song info &amp; stats, Show album and
     * Show artist. Their icons are drawn at 12–15dp by their own viewBoxes, so
     * giving each ImageView a fixed 18dp and letting the glyph fill it made the
     * column ragged: speed and the person glyph rendered ~13dp and sat 8dp
     * inside the row's left padding while the two 14.6dp glyphs started flush.
     * A fixed 22dp container with a uniform 15dp glyph inside it pins every
     * icon to the same left edge and the same optical size, and the label text
     * then starts at one x for all four rows.
     */
    /**
     * A grouped-card row that can be repainted in place.
     *
     * <p>The speed row is the reason this exists. Tapping a speed chip used to
     * dismiss the whole sheet and reopen it, which is why the row "lost" the new
     * value for a frame and why the eye had to re-find it. Holding the pill, the
     * icon and the gauge means the sheet can stay open, the chip can animate to
     * its new state, and the row already reads the new value before the chip's
     * ripple has finished. It also makes the speed sheet a two-tap surface
     * (0.75 → 1.5) instead of a two-visit one.
     */
    static final class SheetRow extends LinearLayout {
        TextView pill;
        ImageView icon;
        SpeedGaugeView gauge;

        SheetRow(Context c) { super(c); }

        /** Repaints the right-hand value pill, creating it if the row began with none. */
        void setValue(String v) {
            if (pill != null) {
                pill.setText(v);
                return;
            }
            // rows built without a value have no pill to update; nothing to do
        }

        void setGaugeSpeed(float s) {
            if (gauge != null) gauge.setSpeed(s);
        }
    }

    private SheetRow sheetRow(int iconRes, String label, String value, Runnable onClick) {
        SheetRow row = new SheetRow(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), 0, dp(12), 0);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(SHEET_ROW_H)));
        row.setClickable(true);

        if (iconRes != 0) {
            // Container: fixed 22dp column, glyph centred in it.
            android.widget.FrameLayout box = new android.widget.FrameLayout(this);
            box.setLayoutParams(new LinearLayout.LayoutParams(
                    dp(SHEET_ICON_BOX), dp(SHEET_ICON_BOX)));
            ImageView ic = new ImageView(this);
            ic.setImageResource(iconRes);
            ic.setColorFilter(0xB3FFFFFF);
            ic.setVisibility(iconRes == R.drawable.ic_speed ? View.GONE : View.VISIBLE);
            android.widget.FrameLayout.LayoutParams ilp =
                    new android.widget.FrameLayout.LayoutParams(
                            dp(SHEET_ICON_GLYPH), dp(SHEET_ICON_GLYPH));
            ilp.gravity = android.view.Gravity.CENTER;
            box.addView(ic, ilp);
            row.addView(box);
            row.icon = ic;
            if (iconRes == R.drawable.ic_speed) {
                // The gauge sits in the exact same 22dp box the static glyph
                // used, and is inset to the same 15dp optical size, so swapping
                // it in moves nothing else in the row.
                SpeedGaugeView g = new SpeedGaugeView(this);
                g.setAccent(accent);
                g.setSpeed(service == null ? 1f : service.speed());
                android.widget.FrameLayout.LayoutParams glp2 =
                        new android.widget.FrameLayout.LayoutParams(
                                dp(SHEET_ICON_GLYPH), dp(SHEET_ICON_GLYPH));
                glp2.gravity = android.view.Gravity.CENTER;
                box.addView(g, glp2);
                row.gauge = g;
            }
            // The gap lives on the container, so the label column starts at
            // 14 + 22 + 14 = 50dp in every row.
            LinearLayout.LayoutParams blp =
                    (LinearLayout.LayoutParams) box.getLayoutParams();
            blp.rightMargin = dp(SHEET_ICON_GAP);
        }

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFF5F5F7);
        tv.setTextSize(14);
        tv.setSingleLine(true);
        tv.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.addView(tv, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        if (value != null && !value.isEmpty()) {
            TextView pill = new TextView(this);
            pill.setText(value);
            pill.setTextSize(11.5f);
            pill.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            pill.setTextColor(0xCCFFFFFF);
            pill.setSingleLine(true);
            pill.setGravity(android.view.Gravity.CENTER);
            pill.setIncludeFontPadding(false);
            pill.setPadding(dp(8), dp(4), dp(8), dp(4));
            // long values (an album name) get a cap and an ellipsis rather than
            // pushing the chevron off the row
            pill.setMaxWidth(dp(132));
            pill.setEllipsize(android.text.TextUtils.TruncateAt.END);
            GradientDrawable pg = new GradientDrawable();
            pg.setCornerRadius(dp(7));
            pg.setColor(0x14FFFFFF);
            pill.setBackground(pg);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            plp.rightMargin = dp(8);
            row.addView(pill, plp);
            row.pill = pill;
        }

        TextView chevron = new TextView(this);
        chevron.setText("\u203A");
        chevron.setTextSize(17);
        chevron.setTextColor(0x59FFFFFF);
        chevron.setIncludeFontPadding(false);
        chevron.setGravity(android.view.Gravity.CENTER_VERTICAL);
        // Fixed width: the glyph's advance width differs from its ink width, so
        // an unconstrained chevron sits a pixel or two off between rows. A 12dp
        // box with centred gravity puts every one on the same x.
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(
                dp(12), ViewGroup.LayoutParams.MATCH_PARENT);
        row.addView(chevron, chlp);

        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    /** 1dp of 7% white between two rows of the grouped card. */
    private View sheetDivider() {
        View d = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        // 14 (row padding) + 22 (icon box) + 14 (gap) — the label column.
        lp.leftMargin = dp(14 + SHEET_ICON_BOX + SHEET_ICON_GAP);
        d.setLayoutParams(lp);
        d.setBackgroundColor(0x12FFFFFF);
        return d;
    }

    /**
     * Presents a sheet built by hand rather than by {@link #sheet()}.
     *
     * showSheet() takes a LinearLayout and wraps it in a ScrollView, which is
     * what the older single-stack sheets want. This one already owns its height
     * (78dp tiles, 52dp rows) and its background, and the ScrollView would fight
     * the panel's own corner radii by clipping them at the top.
     */
        private void showTrackSheet(LinearLayout panel) {
        // The ••• sheet owns its own height and background, so it goes through
        // SheetKit whole: same flush padding, same handle, same dismiss gesture.
        dismissSheet();
        final int token = ++sheetToken;
        sheetDialog = SheetKit.show(this, panel, null, null, 0.88f,
                () -> { if (sheetToken == token) sheetDialog = null; });
    }

    /** A rounded rect in one colour — the pill backgrounds, built in code. */
    private GradientDrawable rounded(int radiusPx, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(radiusPx);
        g.setColor(color);
        return g;
    }

    /** A colour with an explicit alpha, keeping its RGB. */
    private static int tint(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    // ------------------------------------------------------------ add songs sheet

    /** The picker's adapter while its sheet is open. */
    private SongPickerAdapter pickerAdapter;
    private TextView pickerConfirm;
    private String pickerPlaylist;
    private Runnable pickerOnDone;

    /**
     * Opens the multi-select Add songs picker for one playlist.
     *
     * @param playlist the playlist name the picks land in
     * @param onDone   run after a successful add, so the caller can rebuild its
     *                 list (and, for BrowsePage, its cover and count) immediately
     */
    void showAddSongsSheet(String playlist, Runnable onDone) {
        if (playlist == null || playlist.isEmpty()) return;
        pickerPlaylist = playlist;
        pickerOnDone = onDone;

        final ArrayList<Track> library = Database.all(this);
        if (library.isEmpty()) {
            // Failure path, and the one place a toast is right: the sheet would
            // open empty with no explanation, which reads as a bug rather than
            // as "your library has not been scanned".
            toast("No audio indexed yet");
            return;
        }

        LinearLayout panel = SheetKit.panel(this);
        panel.setPadding(dp(16), 0, dp(16), 0);
        View head = SheetKit.header(this);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        // --- title
        TextView title = new TextView(this);
        title.setText("Add songs");
        title.setTextColor(ThemeManager.text(this));
        title.setTextSize(15f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(2), 0, dp(2), dp(8));
        body.addView(title);

        // --- live search
        EditText search = new EditText(this);
        search.setId(R.id.apSearch);
        search.setSingleLine(true);
        search.setHint("Search songs");
        search.setBackgroundResource(R.drawable.bg_search);
        search.setTextColor(ThemeManager.text(this));
        search.setHintTextColor(ThemeManager.text3(this));
        search.setTextSize(13f);
        search.setPadding(dp(14), 0, dp(14), 0);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        slp.bottomMargin = dp(8);
        body.addView(search, slp);

        // --- the list
        final ListView list = new ListView(this);
        list.setId(R.id.apList);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, dp(4));

        pickerPlaylist = playlist;
        pickerAdapter = new SongPickerAdapter(this, selectedCount -> updatePickerConfirm());
        // What is already in the playlist is read once, from storage: it is the
        // set the dimmed ticks show, and it cannot change while this sheet is up
        // because the sheet is the only editor of that playlist.
        pickerAdapter.setLibrary(library, alreadyInPlaylist(playlist));
        // seeded from the live accent, which is also what updatePickerConfirm()
        // re-reads on every selection change — one source, two consumers
        pickerAdapter.setAccent(AccentManager.getAccentColor(this));
        list.setAdapter(pickerAdapter);
        list.setOnItemClickListener((av, v, position, id) -> pickerAdapter.toggle(position));
        body.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // --- empty state for the filter, not for the library
        TextView empty = new TextView(this);
        empty.setId(R.id.apEmpty);
        empty.setText("No songs match that search");
        empty.setTextColor(ThemeManager.text3(this));
        empty.setTextSize(12.5f);
        empty.setGravity(android.view.Gravity.CENTER);
        empty.setPadding(0, dp(24), 0, dp(24));
        empty.setVisibility(View.GONE);
        body.addView(empty);

        // --- the accent pill
        pickerConfirm = new TextView(this);
        pickerConfirm.setId(R.id.apConfirm);
        pickerConfirm.setGravity(android.view.Gravity.CENTER);
        pickerConfirm.setTextSize(14f);
        pickerConfirm.setTypeface(Typeface.DEFAULT_BOLD);
        pickerConfirm.setPadding(0, dp(14), 0, dp(14));
        pickerConfirm.setOnClickListener(v -> commitPicks());
        AnimHelper.attachPressScale(pickerConfirm);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(8);
        body.addView(pickerConfirm, clp);

        // the filter drives both the adapter and the empty line
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void afterTextChanged(Editable e) {
                pickerAdapter.setFilter(e.toString());
                boolean none = pickerAdapter.getCount() == 0;
                empty.setVisibility(none ? View.VISIBLE : View.GONE);
                list.setVisibility(none ? View.GONE : View.VISIBLE);
            }
        });

        updatePickerConfirm();

        dismissSheet();
        final int token = ++sheetToken;
        sheetDialog = SheetKit.show(this, panel, head, body, 0.88f, () -> {
            if (sheetToken == token) {
                sheetDialog = null;
                pickerAdapter = null;
                pickerConfirm = null;
            }
        });
    }

    /** The keys already in a playlist, as the picker's dimmed set. */
    private java.util.Set<String> alreadyInPlaylist(String name) {
        for (Playlists.Playlist p : Playlists.load(this)) {
            if (p.name.equalsIgnoreCase(name)) {
                return new java.util.HashSet<>(p.keys);
            }
        }
        return new java.util.HashSet<>();
    }

    /**
     * Repaints the confirm pill from the selection count.
     *
     * <p>The label is singular only at one, which is the difference between
     * "Add 1 song" and "Add 1 songs" — the count is the whole point of the
     * control, so it cannot be off by a plural.
     */
    private void updatePickerConfirm() {
        if (pickerConfirm == null || pickerAdapter == null) return;
        int n = pickerAdapter.selectedCount();
        pickerConfirm.setText(n == 0 ? "Add songs"
                : "Add " + n + (n == 1 ? " song" : " songs"));

        if (n == 0) {
            pickerConfirm.setBackgroundResource(R.drawable.bg_pill_disabled);
            pickerConfirm.setTextColor(ThemeManager.text3(this));
            pickerConfirm.setAlpha(0.6f);
            pickerConfirm.setEnabled(false);
            return;
        }

        // The fill is built here from the LIVE accent, not from a drawable.
        //
        // bg_pill_accent is a shape whose solid is @color/accent — the XML
        // constant, which is the DEFAULT amber and never anything else. Nothing
        // re-colours it at runtime: the radio circles in this very sheet come
        // from SongPickerAdapter's `accent` field, which is set from
        // AccentManager on construction and on setAccent(). So with Dynamic
        // Album Art on, the CTA was amber and the ticks beside it were the
        // cover's colour, in the same sheet, at the same time.
        //
        // Building the pill means the two agree on every frame the selection
        // changes, including the frame the sheet opens on.
        int live = AccentManager.getAccentColor(this);
        pickerConfirm.setBackground(rounded(dp(32), live));
        pickerConfirm.setTextColor(ThemeManager.onAccentFor(this, live));
        pickerConfirm.setAlpha(1f);
        pickerConfirm.setEnabled(true);
        // the adapter holds its own copy for the ticks; keep the two in step
        if (pickerAdapter != null) pickerAdapter.setAccent(live);
    }

    /**
     * Writes the picks into the playlist and closes.
     *
     * <h3>Failure only speaks</h3>
     * A successful add is visible: the sheet closes and the playlist behind it
     * immediately shows the new rows, the new cover and the new count. A toast
     * announcing "Added 7 songs" would cover the list it was describing.
     */
    private void commitPicks() {
        if (pickerAdapter == null || pickerPlaylist == null) return;
        ArrayList<Track> picks = pickerAdapter.selection();
        if (picks.isEmpty()) return;
        int added = Playlists.addAll(this, pickerPlaylist, picks);
        Runnable done = pickerOnDone;
        dismissSheet();
        pickerAdapter = null;
        pickerConfirm = null;
        // Rebuild even when added == 0: the sheet was the only thing on screen
        // that knew the playlist's state, and the caller's list is the authority.
        if (done != null) done.run();
    }

    // --------------------------------------------------------- playing next sheet

    /** The adapter behind the Playing Next list while its sheet is open. */
    private QueueAdapter queueAdapter;
    /** Last shuffle flag pushed to the UI, so a flip can trigger a real rebuild. */
    private boolean lastShuffleSeen;
    /** The live rows of that list, so a footer can be re-titled without a rebuild. */
    private LinearLayout queueListBody;
    private TextView queueHeaderTitle, queueHeaderSub;
    private ImageView queueHeaderArt, queueHeaderFallback;
    private View queueShufflePill, queueRepeatPill, queueSleepPill;
    private TextView queueClearBtn;

    /**
     * Opens Playing Next.
     *
     * <h3>The shape</h3>
     * Apple Music's queue sheet is three bands: a compact header for what is
     * playing now, a one-line section header with a destructive-looking action on
     * the right, and the list. The header is pinned and the list scrolls under
     * it, which is what {@link #showSheetWithPinnedHeader} exists for.
     *
     * <h3>What is deliberately absent</h3>
     * The playing track is NOT the first row of the list. It is the header. A
     * list that repeats the current track and then starts reordering would have
     * two places to look for the same song, and a "clear" that has to remember
     * not to clear the top row.
     */
    void showQueueSheet() {
        if (service == null || !service.hasQueue()) {
            // Silent: with nothing queued there is no sheet to show, and the
            // queue button is not the surface to explain that on.
            return;
        }
        LinearLayout panel = SheetKit.panel(this);
        panel.setPadding(dp(16), 0, dp(16), 0);

        // the kit's handle, pinned like every other sheet's
        View head = SheetKit.header(this);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(buildQueueNowPlaying(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(buildQueueSection());
        body.addView(buildQueueList());

        showSheetWithPinnedHeaderKeepingInset(panel, head, body, 0.82f);
        refreshQueueSheet();
    }

    /**
     * The compact "what is playing" band: 44dp cover, title, artist, and the two
     * toggle pills.
     *
     * <p>44dp, not the Now Playing cover and not a list row's 40dp: it has to read
     * as a header for the list below it — one size up, so the eye lands there
     * first — without becoming a second Now Playing screen inside a sheet.
     */
    private View buildQueueNowPlaying() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), dp(6), dp(2), dp(14));

        FrameLayout cover = new FrameLayout(this);
        // 48dp, up from 44: the header card is the one thing on this sheet that
        // should read a size larger than the rows below it. At 44 it matched them
        // exactly and the header stopped being a header.
        cover.setBackgroundResource(R.drawable.bg_thumb_card);
        cover.setClipToOutline(true);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(48), dp(48));
        row.addView(cover, clp);

        ImageView art = new ImageView(this);
        art.setId(R.id.qpArt);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        queueHeaderArt = art;
        cover.addView(art, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView note = new ImageView(this);
        note.setImageResource(R.drawable.ic_note);
        note.setColorFilter(0xFF6E6A76);
        note.setId(R.id.qpFallback);
        queueHeaderFallback = note;
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(dp(18), dp(18));
        nlp.gravity = android.view.Gravity.CENTER;
        cover.addView(note, nlp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(12);
        row.addView(col, tlp);

        queueHeaderTitle = new TextView(this);
        queueHeaderTitle.setId(R.id.qpTitle);
        queueHeaderTitle.setTextColor(ThemeManager.text(this));
        queueHeaderTitle.setTextSize(14.5f);
        queueHeaderTitle.setTypeface(Typeface.DEFAULT_BOLD);
        queueHeaderTitle.setMaxLines(1);
        queueHeaderTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(queueHeaderTitle);

        queueHeaderSub = new TextView(this);
        queueHeaderSub.setId(R.id.qpSub);
        queueHeaderSub.setTextColor(ThemeManager.text2(this));
        queueHeaderSub.setTextSize(11.5f);
        queueHeaderSub.setMaxLines(1);
        queueHeaderSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(2);
        col.addView(queueHeaderSub, slp);

        queueShufflePill = buildFlagPill(R.drawable.ic_shuffle, v -> toggleQueueShuffle());
        LinearLayout.LayoutParams shp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shp.leftMargin = dp(8);
        row.addView(queueShufflePill, shp);

        queueRepeatPill = buildFlagPill(R.drawable.ic_repeat, v -> cycleQueueRepeat());
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.leftMargin = dp(6);
        row.addView(queueRepeatPill, rlp);

        // Sleep timer is the third flag, and it belongs here rather than in the
        // transport row: shuffle, repeat and "stop after this" are the same kind
        // of question — what does the queue do next — and the transport row is now
        // the five playback verbs, symmetric about Play. The pill opens the same
        // sheet the transport button used to.
        queueSleepPill = buildFlagPill(R.drawable.ic_timer, v -> showSleepSheet());
        LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp2.leftMargin = dp(6);
        row.addView(queueSleepPill, slp2);

        return row;
    }

    /**
     * A 34dp square toggle, accent-filled when its flag is on.
     *
     * <p>The same control for both flags: at this size a labelled pill would eat
     * the header, and an icon that merely changes colour is the idiom this sheet
     * is modelled on. Repeat shows the "1" glyph in repeat-one so the pill's state
     * is readable without a caption.
     */
    private View buildFlagPill(int iconRes, View.OnClickListener click) {
        FrameLayout pill = new FrameLayout(this);
        // Built at runtime because the tint has to follow the live accent, so the
        // neutral state is a round rect rather than a drawable.
        pill.setBackground(rounded(dp(10), 0xFF201F24));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(34), dp(34));
        pill.setLayoutParams(lp);
        pill.setClickable(true);
        pill.setFocusable(true);
        pill.setOnClickListener(click);
        AnimHelper.attachPressScale(pill);

        ImageView icon = new ImageView(this);
        // Ids declared in values/ids.xml — an id made up from a drawable's own id
        // would collide with the drawable's resource entry.
        icon.setId(iconRes == R.drawable.ic_shuffle ? R.id.qpShuffleIcon
                : iconRes == R.drawable.ic_timer ? R.id.qpSleepIcon
                : R.id.qpRepeatIcon);
        icon.setImageResource(iconRes);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(16), dp(16));
        ilp.gravity = android.view.Gravity.CENTER;
        pill.addView(icon, ilp);
        return pill;
    }

    /** "Playing Next" on the left, "Clear" on the right. */
    private View buildQueueSection() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), 0, dp(2), dp(4));

        TextView title = new TextView(this);
        title.setText("Playing Next");
        title.setTextColor(ThemeManager.text(this));
        title.setTextSize(15f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(title, tlp);

        queueClearBtn = new TextView(this);
        queueClearBtn.setText("Clear");
        queueClearBtn.setTextColor(ThemeManager.text2(this));
        queueClearBtn.setTextSize(12.5f);
        queueClearBtn.setPadding(dp(10), dp(6), dp(2), dp(6));
        queueClearBtn.setOnClickListener(v -> clearQueueUpcoming());
        AnimHelper.attachPressScale(queueClearBtn);
        row.addView(queueClearBtn);
        return row;
    }

    /**
     * The list itself.
     *
     * <p>Its own ListView, not a stack of rows inside the sheet's ScrollView: a
     * 400-track queue would otherwise inflate 400 rows to show eight.
     */
    private View buildQueueList() {
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setPadding(0, 0, 0, dp(4));
        list.setClipToPadding(false);
        list.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(true);

        queueAdapter = new QueueAdapter(this, new QueueAdapter.Host() {
            @Override public void onQueueRowTap(int queueIndex) {
                jumpToQueueRow(queueIndex);
            }
            @Override public void onQueueRemove(int queueIndex) {
                removeQueueRow(queueIndex);
            }
        });

        // No offset arithmetic: the adapter is HANDED absolute queue indices in
        // its Row objects (see indicesOf), so a section header cannot shift a row
        // by one. The old base + position scheme was correct only while the list
        // was flat and started at the playhead.
        list.setAdapter(queueAdapter);
        // No OnItemClickListener: QueueAdapter binds the row's own click and that
        // listener consumes it, so a list-level listener here would be dead code
        // that looks alive. One path, in the adapter, where the position is
        // already captured at bind time.
        return list;
    }

    /** Re-reads the service into the open sheet. Called on every queue change. */
    void refreshQueueSheet() {
        if (queueAdapter == null || service == null) return;
        queueAdapter.setAccent(accent);

        ArrayList<Track> queued = service.queuedSnapshot();
        ArrayList<Track> cont = service.continueSnapshot();
        queueAdapter.setSections(queued, indicesOf(queued), cont, indicesOf(cont));

        renderQueueHeader();
        renderQueueFlags();

        if (queueClearBtn != null) {
            // "Clear" clears the QUEUED section only — Continue Playing is the
            // source carrying on, and clearing it would amount to editing the
            // album.
            //
            // It is GONE when there is nothing hand-queued, not dimmed. A dimmed
            // button is still a button: it takes a tap, it gains focus, and it
            // says "there is an action here that is temporarily unavailable".
            // When the Queued section does not exist, there is no action at all,
            // so there is nothing to disable — and a header with a dead control
            // in the corner reads as a bug rather than as a state.
            boolean canClear = !queued.isEmpty();
            queueClearBtn.setVisibility(canClear ? View.VISIBLE : View.GONE);
            queueClearBtn.setEnabled(canClear);
            queueClearBtn.setAlpha(1f);   // superseded: no half-lit state remains
        }
    }

    /**
     * Absolute queue indices for a list of tracks, resolved against the live
     * queue.
     *
     * <p>The adapters work in queue indices, not section offsets, so that a
     * reorder or a removal addresses the right entry no matter how many section
     * headers sit above it. Duplicates are resolved last-occurrence-first so two
     * copies of one song map to two different indices instead of both pointing at
     * the first.
     */
    private ArrayList<Integer> indicesOf(ArrayList<Track> tracks) {
        ArrayList<Integer> out = new ArrayList<>();
        if (service == null || tracks == null || tracks.isEmpty()) return out;
        ArrayList<Track> q = service.queueSnapshot();
        boolean[] used = new boolean[q.size()];
        for (Track t : tracks) {
            int found = -1;
            for (int i = q.size() - 1; i >= 0; i--) {
                if (!used[i] && q.get(i).key().equals(t.key())) { found = i; break; }
            }
            if (found < 0) {
                // fall back to a forward scan, so a track that vanished from the
                // queue between the snapshot and this call still resolves
                for (int i = 0; i < q.size(); i++) {
                    if (!used[i] && q.get(i).key().equals(t.key())) { found = i; break; }
                }
            }
            if (found >= 0) used[found] = true;
            out.add(found);
        }
        return out;
    }

    /** Writes the now-playing band from the live track. */
    private void renderQueueHeader() {
        if (queueHeaderTitle == null || service == null) return;
        final Track t = service.current();
        if (t == null) return;
        queueHeaderTitle.setText(t.title);
        queueHeaderSub.setText(t.artist.isEmpty() ? "Unknown artist" : t.artist);
        if (queueHeaderSub != null) {
            queueHeaderSub.setTextColor(accent);
        }
        final ImageView art = queueHeaderArt != null ? queueHeaderArt : findViewById(R.id.qpArt);
        final ImageView fallback = queueHeaderFallback != null ? queueHeaderFallback : findViewById(R.id.qpFallback);
        if (art == null) return;

        // The REAL cover, not the note glyph. thumb() walks the same chain Now
        // Playing uses — embedded picture, then sidecar cover, then provider — so
        // the header shows the same artwork the big card does. 144px for a 48dp
        // box leaves headroom for a 3x density screen without decoding a full
        // cover for a thumbnail.
        //
        // The TAG is what makes it correct rather than merely working: a skip
        // while the decode is in flight would otherwise let the OLD track's
        // bitmap land on the NEW track's header. The tag is the key this load was
        // started for, and the post-ing lambda drops anything that no longer
        // matches what the header is showing now.
        //
        // The header NEVER blanks the art while it re-decodes.
        //
        // It used to set the ImageView INVISIBLE and reveal the note glyph on
        // every call. renderQueueHeader() runs on every queue change, every flag
        // change and every track change — so removing one row from the sheet made
        // the cover vanish and the grey ♫ reappear for as long as the decode took,
        // on a track whose artwork was already in memory. The visible track did
        // not change, so the pixels should not either.
        //
        // Now the swap is a straight replacement: the tag is updated first, so any
        // decode still in flight for the PREVIOUS track is dropped when it lands,
        // and the old bitmap stays on screen until the new one arrives.
        final String key = t.key();
        art.setTag(key);

        // ---------------------------------------------------------------------
        // Two separate facts, and they were being confused.
        //
        // "The cover for this track is already DECODED" is a question about the
        // cache. "The cover is already ON SCREEN" is a question about this
        // ImageView — and it is the one that decides whether anything needs
        // doing, because THUMBS is an LruCache with a 256px ceiling keyed by
        // (size, track). The rows ask for 96, this header for 144, the album
        // grid at its own size: all three hold SEPARATE bitmaps for the same
        // track, and any of them can be evicted on its own. So a header that is
        // already showing the right cover can still miss at 144, and the old
        // code would hide the visible art and re-decode — the grey ♫ flash the
        // brief describes, on a track whose cover never left the screen.
        //
        // Identity settles it in one comparison. If the bitmap already in the
        // ImageView is the bitmap thumb() would return, there is nothing to do,
        // and asking the cache is unnecessary. The drawable's identity is a
        // reliable proxy for the track because loadArtwork() and this method are
        // the only writers, both tag-guarded by track key.
        // ---------------------------------------------------------------------
        Bitmap onScreen = art.getDrawable() instanceof android.graphics.drawable.BitmapDrawable
                ? ((android.graphics.drawable.BitmapDrawable) art.getDrawable()).getBitmap()
                : null;

        // A warm cache is the common case and is answered without a decode. This
        // is still ASYNC-or-nothing: thumb() is what reads the file, so the cache
        // hit is taken on the spot and a miss is handed to the worker pool, never
        // decoded here.
        Bitmap cached = AlbumArtHelper.cachedThumb(this, t, HEADER_ART_PX);
        if (cached == null) cached = AlbumArtHelper.cachedAnySize(t);
        if (cached == null && artBitmap != null && !artBitmap.isRecycled() && key.equals(artBitmapKey)) {
            cached = artBitmap;
        }
        if (onScreen != null && onScreen == cached) {
            // already correct: leave the pixels exactly as they are
            art.setVisibility(View.VISIBLE);
            if (fallback != null) fallback.setVisibility(View.GONE);
            return;
        }
        if (cached != null) {
            art.setImageBitmap(cached);
            art.setVisibility(View.VISIBLE);
            if (fallback != null) fallback.setVisibility(View.GONE);
            return;
        }

        // Nothing decoded yet. The glyph is honest only when the header has never
        // shown this track — after a queue edit on the same track the old cover
        // stays up while the worker runs.
        if (onScreen == null) {
            art.setVisibility(View.INVISIBLE);
            if (fallback != null) fallback.setVisibility(View.VISIBLE);
        }

        AlbumArtHelper.submit(() -> {
            // Ask for the header's size first, then fall back to ANY cover this
            // track already has decoded at another size.
            //
            // thumb() is cache-first but falls through to a file read, and on a
            // MediaStore-only library that read can legitimately fail: the
            // embedded picture is absent, there is no sidecar in the folder, and
            // the provider open returns nothing usable — while the ROWS, which
            // asked at 96px through the album grid's own path, have a perfectly
            // good bitmap sitting in THUMBS. Returning null there left the grey
            // ♫ on screen above a list of rows all showing real covers.
            //
            // widestAnySize() is a cache walk, not a second decoder: it returns
            // the largest already-decoded bitmap for this track and lets the
            // ImageView scale it, which for one header at 48dp is exactly right.
            Bitmap exact = AlbumArtHelper.thumb(this, t, HEADER_ART_PX);
            final Bitmap b = exact != null ? exact : AlbumArtHelper.cachedAnySize(t);
            if (b == null) return;                 // genuinely no artwork anywhere
            art.post(() -> {
                if (!key.equals(art.getTag())) return;   // superseded by a skip
                art.setImageBitmap(b);
                art.setVisibility(View.VISIBLE);
                if (fallback != null) fallback.setVisibility(View.GONE);
            });
        });
    }


    /** Paints both pills from the service's flags. */
    private void renderQueueFlags() {
        if (queueShufflePill == null || queueRepeatPill == null || service == null) return;
        boolean shuf = service.isShuffle();
        int rep = service.repeatMode();

        // Accent at 12% over the sheet, with the glyph in the accent itself. A
        // flat accent fill was the first draft and it fails legibility: the
        // default accent is Amber, and white-on-amber at 16dp is a smudge. This
        // keeps the "tinted with the album-art accent when active" reading while
        // the glyph stays the brightest thing in the pill.
        queueShufflePill.setBackground(shuf ? rounded(dp(10), tint(accent, 0x22))
                : rounded(dp(10), 0xFF201F24));
        ImageView sh = queueShufflePill.findViewById(R.id.qpShuffleIcon);
        if (sh != null) sh.setColorFilter(shuf ? accent : ThemeManager.text2(this));

        boolean on = rep != 0;
        queueRepeatPill.setBackground(on ? rounded(dp(10), tint(accent, 0x22))
                : rounded(dp(10), 0xFF201F24));

        // Sleep is lit while a timer is actually armed, so the pill reports state
        // rather than being a plain button that happens to sit among toggles.
        if (queueSleepPill != null) {
            boolean sleeping = service.sleepEndAt() != 0;
            queueSleepPill.setBackground(sleeping ? rounded(dp(10), tint(accent, 0x22))
                    : rounded(dp(10), 0xFF201F24));
            ImageView sl = queueSleepPill.findViewById(R.id.qpSleepIcon);
            if (sl != null) sl.setColorFilter(sleeping ? accent : ThemeManager.text2(this));
        }
        ImageView rp = queueRepeatPill.findViewById(R.id.qpRepeatIcon);
        if (rp != null) {
            rp.setImageResource(rep == 2 ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
            rp.setColorFilter(on ? accent : ThemeManager.text2(this));
        }
    }

    private void toggleQueueShuffle() {
        if (service == null) return;
        service.shuffleRemaining(!service.isShuffle());
        renderQueueFlags();
        refreshQueueSheet();
    }

    private void cycleQueueRepeat() {
        if (service == null) return;
        service.setRepeat((service.repeatMode() + 1) % 3);
        renderQueueFlags();
    }

    /**
     * Row tap: play that track now, from the top.
     *
     * <p>Takes an ABSOLUTE queue index. The adapter resolves it from the row it
     * bound, so no offset arithmetic happens here any more — with two sections and
     * their headers, a "base + position" would have been wrong by one per header.
     */
    private void jumpToQueueRow(int queueIndex) {
        if (service == null) return;
        if (queueIndex < 0 || queueIndex >= service.queueSnapshot().size()) return;
        service.playAt(queueIndex, 0);
        refreshQueueSheet();
    }


    private void removeQueueRow(int queueIndex) {
        if (service == null) return;
        service.removeFromQueue(queueIndex);
        // Removing the track that was playing moved the playhead, and the header
        // band has to follow it; refreshQueueSheet() re-reads the service.
        if (!service.hasQueue()) { dismissSheet(); queueAdapter = null; return; }
        refreshQueueSheet();
    }

    /** Clear: drops the hand-queued entries, leaves the source context alone. */
    private void clearQueueUpcoming() {
        if (service == null) return;
        service.clearQueued();
        refreshQueueSheet();
    }

    /**
     * The pinned-header presenter, with the panel's own side padding preserved.
     *
     * <p>{@link #showSheetWithPinnedHeader} is the general one and takes a panel
     * whose sides are unpadded. These two sheets pad 16dp so their lists line up
     * with the rest of the app, and the kit's {@code show()} writes only the
     * BOTTOM padding when it adds the nav inset — so nothing here needs adjusting.
     * Kept as a named method rather than a bare call so the next reader does not
     * "fix" the padding.
     */
    private void showSheetWithPinnedHeaderKeepingInset(LinearLayout panel, View header,
                                                       LinearLayout body, float heightPct) {
        // The body holds a ListView, so the kit must not wrap it in a ScrollView.
        // containBody() decides that from the tree; this comment is the "why".
        dismissSheet();
        final int token = ++sheetToken;
        sheetDialog = SheetKit.show(this, panel, header, body, heightPct, () -> {
            if (sheetToken == token) {
                sheetDialog = null;
                queueAdapter = null;
                queueHeaderArt = null;
                queueHeaderFallback = null;
            }
        });
    }

    // ------------------------------------------------------ track options sheet

    /**
     * The panel the shared {@link TrackOptions} builder fills in.
     *
     * Exposed only because that builder is static — it has to work when the
     * row was tapped inside a BrowsePage, which has no access to this class's
     * private sheet plumbing. The sheet itself is still this activity's.
     */
    LinearLayout trackOptionsPanel() {
        return SheetKit.panel(this);
    }

    /**
     * Shows a panel TrackOptions already assembled.
     *
     * The header is the FIRST child (TrackOptions adds it), so it is pulled out
     * by index and pinned — adding a second one here put two handles in the
     * same sheet, which is what the sheet-shape guard caught.
     */
    void showTrackOptionsSheet(LinearLayout panel) {
        if (panel.getChildCount() < 2) return;
        View header = panel.getChildAt(0);
        panel.removeViewAt(0);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        while (panel.getChildCount() > 0) {
            View child = panel.getChildAt(0);
            panel.removeViewAt(0);
            body.addView(child);
        }
        showSheetWithPinnedHeader(panel, header, body, 0.72f);
    }

    void dismissTrackOptions() {
        dismissSheet();
    }

    /**
     * "Play next": put the track directly after the one playing.
     *
     * Refuses politely when nothing is playing, because there is no "next" to
     * be next to. Starting the track instead would silently do something other
     * than what the row says.
     */
    void trackOptionsPlayNext(Track t) {
        if (service == null || !service.hasQueue()) {
            toast("Play something first");
            return;
        }
        int at = service.insertNext(t);
        toast(at >= 0 ? "Playing next" : "Play something first");
    }

    void trackOptionsAppend(Track t) {
        if (service == null || !service.hasQueue()) {
            toast("Play something first");
            return;
        }
        service.appendToQueue(t);
        toast("Added to queue");
    }

    void trackOptionsAddToPlaylist(Track t) {
        showAddToPlaylist(t);
    }

    void trackOptionsShowArtist(Track t) {
        openArtistOf(t);
    }

    void trackOptionsGoToAlbum(Track t) {
        openAlbumOf(t);
    }

    /** Song info for THIS track, not for whatever is currently playing. */
    void trackOptionsSongInfo(Track t) {
        showStatsFor(t);
    }

    private void openAlbumOf(Track t) {
        if (t == null) return;
        if (t.isOnline || (t.videoId != null && !t.videoId.isEmpty())) {
            pushPage(new AlbumPage(t));
            return;
        }
        pushBrowse(BrowsePage.MODE_TRACKS, "al:" + t.album + "|" + t.artist,
                t.album.isEmpty() ? "Unknown album" : t.album);
    }

    // ------------------------------------------------------------------ playlists

    /**
     * The Add-to-Playlist flow: pick from existing lists, or make a new one.
     *
     * Deliberately modal and two-tap: one tap picks (or names) the playlist, and
     * the track lands in it immediately. No "done" button, because the only
     * thing there is to do is that one thing.
     */
    /**
     * Re-reads playlist membership into whatever is on screen.
     *
     * <h3>One call, three surfaces</h3>
     * A playlist's contents can change from four places — this sheet, the Add
     * songs picker, the Track Options Remove row, and the detail screen's own
     * list — and three surfaces display the consequence: the Playlists grid's
     * counts, the detail screen of that playlist if it is open, and the sheet's
     * own row labels. Rather than each writer remembering which readers to poke,
     * every writer calls this and this tells the readers.
     *
     * <p>The grid rebuilds itself in {@code onShow()}, so the only case that needs
     * help is "the grid is the page you are CURRENTLY on" — push/pop never fires
     * onShow for a page that was never covered.
     */
    void refreshPlaylistCounts() {
        renderLike();
        if (libraryOnlineHub != null) libraryOnlineHub.refreshOnlinePlaylists();
        for (int i = overlay.size() - 1; i >= 0; i--) {
            Page p = overlay.get(i);
            if (p instanceof BrowsePage) {
                ((BrowsePage) p).refreshIfPlaylists();
                ((BrowsePage) p).syncOnlinePlaylists();
                // only the topmost visible one needs repainting
                break;
            }
        }
        // The Playlists tab itself, when no overlay is covering it.
        if (overlay.isEmpty() && currentTab >= 0 && pages[currentTab] instanceof BrowsePage) {
            ((BrowsePage) pages[currentTab]).refreshIfPlaylists();
            ((BrowsePage) pages[currentTab]).syncOnlinePlaylists();
        }
    }

    private void showAddToPlaylist(Track t) {
        if (t == null) { toast("Nothing playing"); return; }
        final boolean online = t.isOnline || (t.videoId != null && !t.videoId.isEmpty());
        final java.util.ArrayList<Playlists.Playlist> lists =
                online ? Playlists.loadOnline(this) : Playlists.load(this);
        final String[] names = new String[lists.size() + 1];
        for (int i = 0; i < lists.size(); i++) {
            names[i] = lists.get(i).name + "  \u00B7  " + countLabel(lists.get(i).size());
        }
        names[lists.size()] = "+ New playlist";

        // Custom dark sheet, not AlertDialog.setItems(). The system list dialog
        // draws a light-grey rounded rect that matches nothing else in the app;
        // this one is the same #16161B sheet with the same pill rows as the
        // ••• track menu it is opened from.
        // Header pinned, list scrolls: someone with a dozen playlists used to
        // scroll the title "Add to Playlist" clean out of the rounded top edge.
        final LinearLayout panel = sheet();
        final LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        // Same missing grabber as the Show artist sheet: this host builds its own
        // pinned header, so SheetKit never inserts one on its behalf. Adding the
        // kit's header block here is what puts the 36x4dp #484852 pill at the top
        // of THIS sheet too.
        head.addView(SheetKit.header(this));
        head.addView(sheetTitle("Add to Playlist"));
        head.addView(sheetCaption(t.title));

        final LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < lists.size(); i++) {
            final String name = lists.get(i).name;
            rows.addView(sheetOption(R.drawable.ic_playlist,
                    name + "   \u00B7   " + countLabel(lists.get(i).size()), false,
                    () -> {
                        // Write first, then close, then let the count refresh
                        // land on the real screen.
                        //
                        // The write is what the tap MEANT, so it happens
                        // immediately and cannot be lost to a dismissal that
                        // animates for 180ms behind a closing window. The panel
                        // then slides down — the same motion as a swipe-to-
                        // dismiss, instead of blinking out — and the rebuild
                        // runs when the window is actually gone.
                        //
                        // The "Added to <playlist>" toast is deleted (round 12).
                        // It was the last action toast in the app, kept on the
                        // argument that the change happens off-screen; the
                        // counter-argument is that the person just tapped the
                        // playlist they wanted, the row they tapped carried its
                        // count, and a toast that repeats the name they read a
                        // third of a second ago is noise over the sheet's own
                        // exit animation. The count is the confirmation.
                        Playlists.addTrack(this, name, t);
                        refreshPlaylistCounts();
                        closeSheet();
                    }));
        }
        // "New playlist" rides at the end of the list, not pinned: it is the
        // last option, and pinning it would put it above the playlists it
        // creates.
        rows.addView(sheetOption(R.drawable.ic_add, "New playlist", false, () -> {
            dismissSheet();
            promptNewPlaylist(t, null);
        }));
        showSheetWithPinnedHeader(panel, head, rows, 0.6f);
    }

    /** Opens the playlists grid. */
    private void openPlaylists() {
        pushBrowse(BrowsePage.MODE_PLAYLISTS, null, null);
    }

    /** Asks for a name, then creates an online playlist inside {@code online_playlists}. */
    void promptCreateOnlinePlaylist(Runnable after) {
        promptNewPlaylist(null, true, after);
    }

    private void promptNewPlaylist(Track trackToAdd, boolean online, Runnable after) {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("Playlist name");
        input.setTextColor(ThemeManager.text(this));
        input.setHintTextColor(ThemeManager.text3(this));
        input.setPadding(dp(20), dp(12), dp(20), dp(12));

        final LinearLayout col = sheet();
        col.addView(sheetTitle(online ? "New online playlist" : "New playlist"));
        col.addView(sheetCaption(trackToAdd == null
                ? "Give it a name and it is ready to fill."
                : "It will be created with \u201C" + trackToAdd.title + "\u201D in it."));
        input.setHintTextColor(ThemeManager.text3(this));
        input.setBackground(ThemeManager.inputBg(this));
        input.setPadding(dp(16), dp(11), dp(16), dp(11));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(6);
        ilp.bottomMargin = dp(10);
        col.addView(input, ilp);
        col.addView(sheetOption(R.drawable.ic_add, "Create playlist", true, () -> {
            dismissSheet();
            String name = input.getText().toString().trim();
            if (name.isEmpty()) name = online ? "Online Playlist" : "New playlist";
            if (online) Playlists.createOnline(this, name);
            else Playlists.create(this, name);
            if (trackToAdd != null) {
                // No "Added to <name>" toast: this path just asked the person to
                // TYPE the name, so repeating it back to them a second later
                // tells them nothing they do not already know.
                Playlists.addTrack(this, name, trackToAdd);
            }
            refreshPlaylistCounts();
            if (after != null) after.run();
        }));
        col.addView(sheetOption("Cancel", false, this::dismissSheet));
        showSheet(col, 0.5f);
    }

    /** Asks for a name, then creates it and (optionally) drops a track in. */
    private void promptNewPlaylist(Track trackToAdd, Runnable after) {
        boolean online = trackToAdd != null
                && (trackToAdd.isOnline || (trackToAdd.videoId != null && !trackToAdd.videoId.isEmpty()));
        promptNewPlaylist(trackToAdd, online, after);
    }

    private static String countLabel(int n) {
        return n + (n == 1 ? " track" : " tracks");
    }

    /**
     * Opens the artist detail screen — or asks which artist first.
     *
     * A credit like "Vishal & Shekhar & Mika Singh" names three people who each
     * have their own card in the Artists grid. Passing the raw string through
     * matched nothing and landed on an empty page. The credit is split with the
     * same matcher the grid uses, so every name offered here exists as a card.
     */
    private void openArtistOf(Track t) {
        if (t == null) return;
        artistTargetOnline = t.isOnline || (t.videoId != null && !t.videoId.isEmpty());
        final java.util.List<String> names = Library.splitArtists(t.artist);
        if (names.isEmpty()) {
            if (artistTargetOnline && t.artist != null && !t.artist.trim().isEmpty()) {
                goToArtist(t.artist.trim());
                return;
            }
            toast("No artist tagged");
            return;
        }
        if (names.size() == 1) {
            goToArtist(names.get(0));
            return;
        }
        // Header pinned, list scrolls. A five-name credit ("Vishal & Shekhar &
        // Mika Singh" splits into three, A. R. Rahman tracks often into five)
        // made the title scroll up into the panel's rounded top edge.
        final LinearLayout panel = sheet();
        // The kit's header, which carries the 36x4dp #484852 grabber.
        //
        // This sheet used to build its own bare LinearLayout as the pinned header,
        // and showSheetWithPinnedHeader() passes that straight to SheetKit.show()
        // as the header argument — which means the kit never inserted one of its
        // own, because one was already supplied. Every other sheet in the app got
        // the pill; this one silently did not, so it looked like a panel that had
        // been dragged up from nowhere. The kit's header() is the same block Song
        // info and Track Options use, so the three are now identical by
        // construction rather than by three matching copies.
        final LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.addView(SheetKit.header(this));
        head.addView(sheetTitle("Show artist"));
        head.addView(sheetCaption("This track credits " + names.size() + " artists."));

        final LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (String name : names) {
            rows.addView(sheetOption(R.drawable.ic_artist, name, false, () -> {
                // The sheet SLIDES DOWN, and the artist page opens when it has.
                //
                // A hop of the main loop was the previous attempt, and it was not
                // enough: the panel was still travelling (or, worse, was removed
                // mid-frame) while pushBrowse() faded the artist page in
                // underneath it. Handing the navigation to SheetKit.close() means
                // it runs from the dialog's own end-action — after the 180ms
                // slide, when the window is genuinely gone — so the two motions
                // are sequenced instead of racing.
                closeSheetThen(() -> goToArtist(name));
            }));
        }
        showSheetWithPinnedHeader(panel, head, rows, 0.5f);
    }

    private void goToArtist(String artist) {
        if (artistTargetOnline) {
            artistTargetOnline = false;
            pushPage(new ArtistPage(artist));
            return;
        }
        pushBrowse(BrowsePage.MODE_TRACKS, "ar:" + artist, artist);
    }

    /** Detailed readout — now a Settings entry, opened from the track menu when needed. */
    private void showStatsDialog() {
        showStatsFor(service != null ? service.current() : null);
    }

    /**
     * Song info for a SPECIFIC track.
     *
     * <h3>Why this exists</h3>
     * The sheet used to take its subject from {@code service.current()} — the
     * track that happens to be playing. Opened from a row in a list, that is
     * the wrong track: the user asked about the row they pressed, which is very
     * often not the one coming out of the speaker. Every identity field here
     * now comes from the track that was asked about, and the live codec / rate
     * fields still describe the PLAYER, because that is what they measure.
     */
    /**
     * Song info for one specific track.
     *
     * <h3>Whose numbers are these?</h3>
     * They used to be the PLAYER's. The sheet was hardwired to {@code currentInfo},
     * which is the live {@link AudioInfo} of whatever the service has loaded, so
     * opening "Song info" on a track in All songs that was not playing described
     * the track that WAS playing — right duration, wrong everything else. That is
     * the failure mode this method exists to remove: identity comes from the
     * subject, and the stream facts are probed from the subject's own URI.
     *
     * <p>The probe is {@link AudioInfo#readCached}, which reads the container
     * header and falls back to {@code MediaExtractor}: it walks the same chain
     * the player uses, against the file the row points at. It does file and
     * extractor I/O, so it runs on a worker and the sheet is painted when it
     * returns — a tap on a 200-row list must not block the main thread on a
     * seek into a 60 MB FLAC.
     *
     * <p>The LIVE rows (output route, speed, crossfade, EQ, shuffle) stay
     * statements about the player, because that is what they are. They are
     * labelled as such rather than being silently mixed in.
     */
    private void showStatsFor(final Track subject) {
        final Track t = subject != null ? subject
                : (service != null ? service.current() : null);
        if (t == null) {
            final LinearLayout col = sheet();
            col.addView(sheetTitle("Song info"));
            col.addView(sheetCaption("Nothing playing"));
            showSheet(col, 0.7f);
            return;
        }

        // Identity is known immediately, so the sheet can open without a delay
        // and show the facts it already has while the probe runs.
        final LinearLayout col = sheet();
        col.addView(sheetTitle("Song info"));
        final TextView body = sheetCaption(identityLines(t, null));
        body.setTextSize(12.5f);
        body.setTypeface(Typeface.MONOSPACE);
        body.setGravity(android.view.Gravity.LEFT);
        col.addView(body);
        showSheet(col, 0.7f);

        final boolean isPlaying = service != null && service.current() != null
                && service.current().key().equals(t.key());

        new Thread(() -> {
            if (t.isOnline) {
                if (t.streamCodec == null || t.streamCodec.isEmpty()) {
                    Track cur = service != null ? service.current() : null;
                    Track known = Track.cachedByKey(t.key());
                    if (cur != null && cur.key().equals(t.key())
                            && cur.streamCodec != null && !cur.streamCodec.isEmpty()) {
                        t.applyResolvedStream("", cur.streamCodec,
                                cur.streamSampleRateHz, cur.streamBitrateKbps, cur.durationMs);
                    } else if (cur != null && cur.key().equals(t.key())
                            && WebAudioEngine.isActive()
                            && !WebAudioEngine.detectedCodec().isEmpty()) {
                        t.applyResolvedStream("", WebAudioEngine.detectedCodec(),
                                WebAudioEngine.detectedSampleRateHz(),
                                WebAudioEngine.detectedBitrateKbps(), cur.durationMs);
                    } else if (known != null && known.streamCodec != null
                            && !known.streamCodec.isEmpty()) {
                        t.applyResolvedStream("", known.streamCodec,
                                known.streamSampleRateHz, known.streamBitrateKbps, known.durationMs);
                    } else {
                        t.applyResolvedStream("", "AAC", 44100, 130, t.durationMs);
                    }
                }
                if (t.streamChannels == null || t.streamChannels.isEmpty()) {
                    t.streamChannels = "stereo";
                }
            }
            final AudioInfo info = AudioInfo.readCached(getApplicationContext(), t);
            final long probedMs = probeDurationMs(getApplicationContext(), t);
            runOnUiThread(() -> {
                // The sheet may have been dismissed, or replaced by another
                // track's stats, while the probe was running. Updating a detached
                // TextView is harmless, but a stale probe writing over a newer
                // one is not — so compare identity before painting.
                if (body.getTag() != null && !body.getTag().equals(t.key())) return;
                body.setText(identityLines(t, info));
                body.append(streamLines(t, info, probedMs, isPlaying));
            });
        }).start();
        body.setTag(t.key());
    }

    /**
     * Title, artist, album — everything that comes from the Track itself.
     *
     * @param info null on the first paint, before the probe has answered
     */
    private String identityLines(Track t, AudioInfo info) {
        StringBuilder sb = new StringBuilder();
        sb.append("Title      ").append(t.title).append('\n');
        sb.append("Artist     ").append(t.artist.isEmpty() ? "\u2014" : t.artist).append('\n');
        sb.append("Album      ").append(t.album.isEmpty() ? "\u2014" : t.album).append('\n');
        if (info != null) {
            sb.append("Codec      ").append(info.formatLabel().isEmpty()
                    ? "\u2014" : info.formatLabel()).append('\n');
            sb.append("Sample     ").append(info.sampleRateLabel().isEmpty()
                    ? "device default" : info.sampleRateLabel()).append('\n');
            sb.append("Depth      ").append(info.hasRealDepth()
                    ? info.bitDepthLabel() : "n/a (lossy)").append('\n');
            sb.append("Bitrate    ").append(info.bitrateLabel().isEmpty()
                    ? "\u2014" : info.bitrateLabel()).append('\n');
            sb.append("Channels   ").append(info.channelsLabel().isEmpty()
                    ? "\u2014" : info.channelsLabel()).append('\n');
        }
        return sb.toString();
    }

    /**
     * The probed rows, then the live player rows.
     *
     * @param probedMs duration read from the subject's own file
     * @param isPlaying whether the subject IS the loaded track; the player-only
     *                  rows are marked so they cannot be read as facts about a
     *                  track that is not playing
     */
    private String streamLines(Track t, AudioInfo info, long probedMs, boolean isPlaying) {
        StringBuilder sb = new StringBuilder();
        long dur = probedMs > 0 ? probedMs : t.durationMs;
        sb.append("Duration   ").append(dur > 0
                ? Utils.fmtDuration(dur) : "\u2014").append('\n');
        if (!t.isOnline) {
            sb.append("Path       ").append(readablePath(t)).append('\n');
        }
        sb.append("Output     ").append(output == null ? "\u2014" : output.name).append('\n');

        // The Bluetooth row. Renamed "BT codec" because that is what the value is:
        // the codec the link negotiated, or an explicit statement that this device
        // will not report one. "BT link" promised more than the probe delivers.
        //
        // This is a fact about the CURRENT ROUTE, not about a file, so it is shown
        // only when the subject is the loaded track — printing the live headset's
        // codec under a song in the library would attach a link fact to a track
        // that has nothing to do with it.
        if (output != null && output.kind == OutputDevices.BLUETOOTH && bluetooth != null) {
            if (isPlaying) {
                BluetoothTelemetry.Probe probe = bluetooth.probeNow();
                sb.append("BT codec   ").append(probe == null
                        ? "not supported by device"
                        : probe.codec + "  (" + probe.label() + ")").append('\n');
            } else {
                sb.append("BT codec     \u2014 (not this track)").append('\n');
            }
        }

        if (isPlaying) {
            sb.append("Speed      ").append(formatSpeed(service.speed())).append('\n');
            sb.append("Crossfade  ").append(new Prefs(this).crossfadeSec()).append(" s\n");
            sb.append("EQ         ").append(new Prefs(this).eqEnabled()
                    ? new Prefs(this).eqPreset() : "off").append('\n');
            sb.append("Shuffle    ").append(service.isShuffle() ? "on" : "off");
        } else {
            // No player block at all. These rows describe the loaded track, and
            // this is a different one; showing them would be the original bug in
            // a new place.
            sb.append("Playing      no \u2014 this is not the loaded track");
        }
        return sb.toString();
    }

    /** Last two path segments of a content URI or file path, for the Path row. */
    /**
     * A readable path for the Song info sheet.
     *
     * <h3>Why the raw URI was unreadable</h3>
     * A SAF document URI looks like
     * {@code content://com.android.externalstorage.documents/document/primary%3AFlac%20Lossless%20Music%2FSita%27s%20Aspiration%20-%20A.%20R.%20Rahman....flac}
     * — percent-encoded, with the volume name glued to the first folder by a
     * {@code %3A} that is really a colon. Printed as-is it reads as machine
     * noise, and the {@code %20}s are the reason it wraps.
     *
     * <p>Three steps, in order:
     * <ol>
     *   <li>Strip everything up to and including the last {@code /document/} or
     *       {@code /tree/…/document/} marker, keeping only the document id.</li>
     *   <li>{@link Uri#decode} it — that is what turns {@code %3A} into {@code :}
     *       and {@code %20} into a space, and also what unescapes a name with a
     *       literal {@code '} in it.</li>
     *   <li>Turn the volume prefix ({@code primary:}) into a path separator, and
     *       the remaining separators into a spaced {@code " / "} so a long path
     *       wraps at folder boundaries instead of mid-word.</li>
     * </ol>
     *
     * <p>MediaStore ids ({@code content://media/external/audio/media/1234}) have no
     * document segment and no file name in the URI, so they fall through to a
     * plain {@code "MediaStore · 1234"} — honest about the fact that the id is all
     * the URI carries. A {@code file://} path needs none of this and is only
     * decoded.
     */
    static String readablePath(Track t) {
        if (t == null) return "\u2014";
        if (t.isOnline) {
            return t.videoId.isEmpty() ? "Online Stream" : "stream://" + t.videoId;
        }
        if (t.uri == null) return "\u2014";
        String raw = t.uri.toString();

        // 1. keep only the document id
        String s = raw;
        int q = s.indexOf('?');
        if (q > 0) s = s.substring(0, q);

        int doc = s.lastIndexOf("/document/");
        if (doc >= 0) {
            s = s.substring(doc + "/document/".length());
        } else if (s.startsWith("content://media/")) {
            // MediaStore: the trailing number is a database id, not a name
            String[] seg = s.split("/");
            return "MediaStore \u00B7 " + seg[seg.length - 1];
        } else {
            int slash = s.lastIndexOf('/');
            s = slash >= 0 ? s.substring(slash + 1) : s;
        }

        // 2. percent-decode (this is the %3A / %20 fix)
        try {
            s = android.net.Uri.decode(s);
        } catch (Exception ignored) { }

        // a trailing slash on a tree uri leaves an empty segment
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);

        // 3. volume prefix -> separator, then spaced separators
        int colon = s.indexOf(':');
        if (colon == 0) {
            s = s.substring(1);
        } else if (colon > 0 && s.indexOf('/') != 0 && (colon < 12)) {
            // "primary:Folder/file.flac" — drop the volume, keep the rest
            s = s.substring(colon + 1);
        }
        s = s.replaceAll("^/+", "");
        s = s.replace("/", " / ");

        return s.isEmpty() ? "\u2014" : s;
    }

    /**
     * Reads a track's duration from its own file.
     *
     * <p>{@link Track#durationMs} usually comes from the scanner's
     * MediaMetadataRetriever pass and is right, but a queue rebuilt from saved
     * URIs or an index written by an older build can carry 0. This is the second
     * opinion, and it is only consulted when the stored value is missing.
     *
     * @return milliseconds, or 0 when the file will not report one
     */
    private static long probeDurationMs(android.content.Context ctx, Track t) {
        if (t == null) return 0;
        if (t.durationMs > 0 || t.isOnline) return t.durationMs;
        android.media.MediaMetadataRetriever mmr = new android.media.MediaMetadataRetriever();
        try {
            mmr.setDataSource(ctx, t.uri);
            String d = mmr.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? 0 : Long.parseLong(d);
        } catch (Exception e) {
            return 0;
        } finally {
            try { mmr.release(); } catch (Exception ignored) { }
        }
    }

    private void showOutputSheet() {
        final LinearLayout col = sheet();
        col.addView(sheetTitle("Playing through"));
        col.addView(sheetBig(output == null ? "\u2014" : output.name));
        // kept on a field so the volume observer can rewrite it while it is open
        outputSheetCaption = sheetCaption(liveOutputDetail());
        col.addView(outputSheetCaption);
        String hint;
        switch (output == null ? OutputDevices.NONE : output.kind) {
            case OutputDevices.USB:
                hint = "A USB DAC is connected. PulseT sends the decoded audio straight to it; "
                        + "the DAC performs the digital-to-analogue conversion.";
                break;
            case OutputDevices.BLUETOOTH: {
                // Now that the link can be read, name the codec instead of
                // listing the ones it might be. Falls back to the general
                // sentence when the platform will not report it.
                BluetoothTelemetry.Reading r = OutputDevices.bluetoothReading();
                String codec = r == null ? null : r.codec;
                if (codec != null) {
                    hint = "The link negotiated " + codec + ". PulseT decodes the file and "
                            + "hands the samples to Android; the codec is chosen by Android "
                            + "and the receiving device, not by this app.";
                } else {
                    hint = "Bluetooth is active. Codec (AAC / LDAC / aptX) and sample rate are "
                            + "chosen by Android and the receiving device.";
                }
                break;
            }
            case OutputDevices.WIRED:
                hint = "A wired headset is connected through the analogue jack.";
                break;
            case OutputDevices.HDMI:
                hint = "Audio is routed to HDMI.";
                break;
            default:
                hint = "No headset is connected, so audio plays from the phone speaker.";
                break;
        }
        TextView note = sheetCaption(hint);
        note.setGravity(android.view.Gravity.LEFT);
        note.setPadding(dp(10), dp(8), dp(10), dp(8));
        col.addView(note);
        col.addView(sheetOption("Refresh", false, () -> {
            output = OutputDevices.current(this);
            renderOutput();
            dismissSheet();
        }));
        showSheet(col, 0.55f);
    }

    // ---------- sheet helpers ----------

    private AlertDialog sheetDialog;
    private int sheetToken;

    /** Caption inside the "Playing through" sheet, if it is open. */
    private TextView outputSheetCaption;

    /**
     * The panel every hand-built sheet starts from.
     *
     * Delegates to {@link SheetKit} so the fill, the 24dp top corners and the
     * 1dp rim are the SAME values the track sheet and the Settings sheets use.
     * The old version hard-coded a 26dp top radius and 6dp bottom radius here,
     * which is why the ••• sheet's corners never matched the others.
     */
    /**
     * A sheet panel with the 16dp inner gutter these sheets are laid out on.
     *
     * The gutter has to be HorizontalScrollView-safe: SheetKit.show() sets the
     * bottom padding itself (nav inset + 16dp) and preserves the sides, which is
     * the only reason a call site can pre-pad here without losing it again.
     */
    private LinearLayout sheet() {
        LinearLayout col = SheetKit.panel(this);
        col.setPadding(dp(16), 0, dp(16), 0);
        return col;
    }

    private TextView sheetTitle(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(ThemeManager.text(this));
        t.setTextSize(18);
        t.setTypeface(Utils.font(this, Utils.JOST_MEDIUM));
        t.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        t.setPadding(0, dp(6), 0, dp(10));
        return t;
    }

    private TextView sheetBig(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(accent);
        t.setTextSize(21);
        t.setTypeface(Utils.font(this, Utils.JOST_MEDIUM));
        t.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        t.setPadding(0, 0, 0, dp(6));
        return t;
    }

    private TextView sheetCaption(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(ThemeManager.text2(this));
        t.setTextSize(12.5f);
        t.setGravity(android.view.Gravity.CENTER);
        t.setPadding(dp(8), dp(4), dp(8), dp(6));
        return t;
    }

    /** Kept for the labels that have no icon of their own. */
    private LinearLayout sheetOption(String label, boolean active, Runnable onClick) {
        return sheetOption(0, label, active, onClick);
    }

    /**
     * One action pill: a native vector icon, then the label, in a fixed-height
     * row so the sheet stays compact and every pill lines up.
     *
     * The pill is a real LinearLayout rather than a TextView with compound
     * drawables, because a compound drawable cannot be held at a fixed size
     * independent of the text on all API levels — the icon drifted with the
     * label length.
     */
    private LinearLayout sheetOption(int iconRes, String label, boolean active, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), 0, dp(18), 0);

        // 46dp tall, 8dp apart: the compact pitch the sheet was specified at
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        lp.setMargins(dp(2), dp(4), dp(2), dp(4));
        row.setLayoutParams(lp);

        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(18));
        g.setColor(active
                ? ThemeManager.accentFill(this, AccentManager.getAccentColor(this))
                : ThemeManager.card2(this));
        if (!active) g.setStroke(dp(1), ThemeManager.stroke(this));
        row.setBackground(g);

        if (iconRes != 0) {
            ImageView ic = new ImageView(this);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(18), dp(18));
            ilp.rightMargin = dp(12);
            ic.setLayoutParams(ilp);
            ic.setImageResource(iconRes);
            ic.setColorFilter(active ? ThemeManager.onAccent(this) : ThemeManager.text(this));
            row.addView(ic);
        }

        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(14.5f);
        t.setTextColor(active ? ThemeManager.onAccent(this) : ThemeManager.text(this));
        t.setGravity(android.view.Gravity.CENTER_VERTICAL);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    private TextView sheetChip(String label, boolean active, Runnable onClick) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(12.5f);
        t.setTypeface(Utils.font(this, Utils.JOST_MEDIUM));
        t.setTextColor(active ? ThemeManager.onAccent(this) : ThemeManager.text(this));
        t.setGravity(android.view.Gravity.CENTER);
        t.setPadding(dp(6), dp(10), dp(6), dp(10));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(active
                ? ThemeManager.accentFill(this, AccentManager.getAccentColor(this))
                : ThemeManager.card2(this));
        if (!active) g.setStroke(dp(1), ThemeManager.stroke(this));
        t.setBackground(g);
        if (onClick != null) t.setOnClickListener(v -> onClick.run());
        return t;
    }

    /**
     * Repaints a speed chip in place.
     *
     * <p>Split out of {@link #sheetChip} because the picker now stays open and
     * changes selection many times in one lifetime. Rebuilding the TextView each
     * time would drop the ripple, re-run layout, and visibly flicker; swapping
     * only the colours and the background keeps it to a single invalidate.
     */
    private void paintChip(TextView t, float chipSpeed, float selectedSpeed) {
        boolean on = Math.abs(chipSpeed - selectedSpeed) < 0.01f;
        t.setTextColor(on ? ThemeManager.onAccent(this) : ThemeManager.text(this));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(on
                ? ThemeManager.accentFill(this, AccentManager.getAccentColor(this))
                : ThemeManager.card2(this));
        if (!on) g.setStroke(dp(1), ThemeManager.stroke(this));
        t.setBackground(g);
    }

    /**
     * Presents a hand-built sheet at the bottom of the screen.
     *
     * <h3>Flush vs. clear of the dock</h3>
     * On Now Playing the mini dock is GONE, so there is nothing between the
     * sheet and the navigation bar — and a sheet that stopped short of the edge
     * there would float above a strip of page for no reason. On Library and the
     * browse pages the capsule dock is on screen, so the sheet has to clear it.
     *
     * The clearance is added as BOTTOM PADDING inside the panel, not as a window
     * margin. A window margin shortens the dialog window, which means the system
     * dim scrim also stops short and you can see the undimmed page below the
     * sheet; padding keeps the window full-height to the edge and pads the
     * content, which is what showTrackSheet() already did.
     *
     * @param heightPct fraction of screen height the panel may occupy
     */
        private void showSheet(LinearLayout col, float heightPct) {
        // One implementation. SheetKit adds the drag handle, the flush bottom
        // padding and the swipe-to-dismiss gesture, so this presenter does not
        // add a handle of its own — doing both is how a sheet ends up with two.
        // header(activity) is the kit's handle block; passing it (rather than
        // null) is what routes the panel through the one handle path.
        // The panel already opens with the kit's handle block at index 0; pass
        // null here so show() does not try to insert a second one.
        col.addView(SheetKit.header(this), 0);
        dismissSheet();
        final int token = ++sheetToken;
        sheetDialog = SheetKit.show(this, col, null, null, heightPct,
                () -> { if (sheetToken == token) sheetDialog = null; });
    }

    /**
     * A sheet whose title and caption stay put while only the list scrolls.
     *
     * <h3>Why this exists</h3>
     * {@link #showSheet(LinearLayout, float)} wraps the WHOLE panel in a
     * ScrollView. That is right for a stack of short options, and wrong the
     * moment the content is taller than the sheet: the title scrolls up with
     * the list and, at the top edge, is clipped by the panel's own 24dp corner
     * radius — "Show artist" loses its first letter against the rounded edge.
     *
     * Here the panel is a vertical LinearLayout of exactly two parts: a header
     * that is never inside a scroll container, and a ScrollView holding the
     * rows. The header therefore cannot be clipped or scrolled away, and the
     * list gets the remaining height with its own scrollbar.
     *
     * @param heightPct fraction of screen height the panel may occupy
     */
        private void showSheetWithPinnedHeader(LinearLayout panel, View header,
                                           LinearLayout rows, float heightPct) {
        // Header outside the ScrollView: a long list scrolls under a title that
        // cannot move, so the title is never clipped by the rounded top edge.
        dismissSheet();
        final int token = ++sheetToken;
        sheetDialog = SheetKit.show(this, panel, header, rows, heightPct,
                () -> { if (sheetToken == token) sheetDialog = null; });
    }

    // The flush arithmetic used to live in this class — one helper read the
    // dialog's bottom inset, another applied it as padding. SheetKit now owns
    // both, so every sheet, this class's and Settings', gets its clearance from
    // the one presenter rather than from a local copy that could drift to a
    // different bottom padding.

    /**
     * Closes whatever sheet is open, immediately.
     *
     * <h3>Why the field is cleared BEFORE the call</h3>
     * {@code Dialog.dismiss()} posts its teardown to the window manager — it
     * returns before the window is gone. Every sheet the kit presents also sets
     * its own {@code onClose} callback that nulls {@code sheetDialog}, and that
     * callback runs from the dismiss listener, i.e. a frame or two later.
     *
     * <p>That gap is the "Show artist sheet lingers" bug: the row handler called
     * {@code dismissSheet()} and then {@code goToArtist()}, which pushes a
     * BrowsePage onto the page stack in the same turn. The dialog's window is not
     * a child of the page, so it stayed on screen over the artist page until the
     * post finally landed — and if the page transition cancelled the pending
     * dismiss, it stayed for good. Clearing the field first means a second tap on
     * any artist row can never address an already-dismissed dialog, and the
     * window's teardown is the only thing left in flight.
     */
    private void dismissSheet() {
        outputSheetCaption = null;
        final AlertDialog d = sheetDialog;
        sheetDialog = null;
        if (d != null && d.isShowing()) d.dismiss();
    }

    /**
     * Slides the open sheet off the bottom edge, then runs {@code after}.
     *
     * <p>For the taps that MEAN something — pick this playlist, go to this
     * artist — where {@link #dismissSheet()}'s window-removal is too abrupt and,
     * worse, is not ordered against what comes next. The navigation is handed to
     * {@link SheetKit#close} so it runs when the window is genuinely gone; the
     * field is cleared first so a queued tap cannot address a dead dialog.
     *
     * <p>{@code after} runs on every path, including a sheet that had already
     * closed itself, so a tap can never be swallowed.
     */
    /** Slides the open sheet away with nothing to do afterwards. */
    private void closeSheet() {
        closeSheetThen(null);
    }

    private void closeSheetThen(Runnable after) {
        outputSheetCaption = null;
        final AlertDialog d = sheetDialog;
        sheetDialog = null;
        SheetKit.close(d, after);
    }

    // ------------------------------------------------------------------ pickers

    private void showSourceDialog() {
        final LinearLayout col = sheet();
        col.addView(sheetTitle("Music source"));
        col.addView(sheetCaption("Where should PulseT look for audio?"));
        col.addView(sheetOption(R.drawable.ic_library_round, "Scan music library", true, () -> {
            dismissSheet();
            if (hasAudioPermission()) scanLibraryAsync(userWantsPlayback);
            else requestAudioPermission();
        }));
        col.addView(sheetOption(R.drawable.ic_st_folder, "Choose folder\u2026", false, () -> {
            dismissSheet();
            launchFolderPicker();
        }));
        showSheet(col, 0.5f);
    }

    private void launchFolderPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        if (Build.VERSION.SDK_INT >= 26) {
            i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                    Uri.parse("content://com.android.externalstorage.documents/root/primary"));
        }
        try { startActivityForResult(i, REQ_TREE); }
        catch (Exception e) { toast("No file manager found on this device"); }
    }

    void launchExportBackupPicker() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, BackupManager.BACKUP_FILENAME);
        try { startActivityForResult(i, REQ_EXPORT_BACKUP); }
        catch (Exception e) { toast("No file manager found on this device"); }
    }

    void launchImportBackupPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*" + "/" + "*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain"});
        try { startActivityForResult(i, REQ_IMPORT_BACKUP); }
        catch (Exception e) { toast("No file manager found on this device"); }
    }

    void launchSaveDebugLogsPicker() {
        toast("Collecting debug logs...");
        new Thread(() -> {
            final String report = SettingsPage.collectDebugLogReport(getApplicationContext(), service);
            pendingDebugLogReport = report;
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TITLE, "PulseT_debug_log.txt");
                try { startActivityForResult(i, REQ_SAVE_DEBUG_LOGS); }
                catch (Exception e) { toast("No file manager found on this device"); }
            });
        }).start();
    }

    @Override protected void onActivityResult(int rc, int resultCode, Intent data) {
        super.onActivityResult(rc, resultCode, data);
        if (isFinishing() || isDestroyed()) return;
        if (data != null && data.getExtras() != null) {
            data.getExtras().size();
        }
        if (resultCode != RESULT_OK || data == null) return;
        final Uri uri = data.getData();
        if (uri == null) return;
        if (rc == REQ_SAVE_DEBUG_LOGS) {
            final String report = pendingDebugLogReport;
            new Thread(() -> {
                boolean ok = false;
                try (java.io.OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out != null) {
                        byte[] bytes = (report == null ? "" : report)
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                        out.write(bytes);
                        out.flush();
                        ok = true;
                    }
                } catch (Exception ignored) { }
                final boolean saved = ok;
                runOnUiThread(() -> toast(saved ? "Debug logs saved" : "Failed to save debug logs"));
            }).start();
            return;
        }
        if (rc == REQ_EXPORT_BACKUP) {
            new Thread(() -> {
                BackupManager.Result res = BackupManager.exportToUri(getApplicationContext(), uri);
                runOnUiThread(() -> toast(res.message));
            }).start();
            return;
        }
        if (rc == REQ_IMPORT_BACKUP) {
            new Thread(() -> {
                BackupManager.Result res = BackupManager.importFromUri(getApplicationContext(), uri);
                runOnUiThread(() -> {
                    toast(res.message);
                    if (res.ok) repaintAll();
                });
            }).start();
            return;
        }
        if (rc == REQ_TREE && resultCode == RESULT_OK && data != null) {
            final Uri tree = uri;
            try {
                getContentResolver().takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) { }
            final String name = treeName(tree);
            new Prefs(this).setFolder(tree.toString(), name);
            // No "Scanning <folder>" toast. The picker closes, the Library page
            // repaints with the new subtree and its count, and the scan is
            // sub-second for a normal folder — a popup announcing a wait that is
            // already over is worse than no popup at all. The failure path below
            // still reports, because an empty folder is not visible state.
            new Thread(() -> {
                final ArrayList<Track> tracks = Scanner.scanTree(getApplicationContext(), tree);
                Database.set(getApplicationContext(), tracks);
                runOnUiThread(() -> {
                    if (tracks.isEmpty()) { toast("No audio files found in that folder"); return; }
                    publishQueue(tracks, name, userWantsPlayback);
                    // Same: the folder page's subtitle carries the count.
                });
            }).start();
        }
    }

    private String treeName(Uri tree) {
        try {
            String id = DocumentsContract.getTreeDocumentId(tree);
            int colon = id.indexOf(':');
            String tail = colon >= 0 ? id.substring(colon + 1) : id;
            if (tail.isEmpty()) return "Primary storage";
            int slash = tail.lastIndexOf('/');
            return slash >= 0 ? tail.substring(slash + 1) : tail;
        } catch (Exception e) { return "Music folder"; }
    }

    private void ensureMusicThenPlay() {
        userWantsPlayback = true;
        if (service != null && service.hasQueue()) { service.play(); return; }
        if (hasAudioPermission()) scanLibraryAsync(true);
        else showSourceDialog();
    }

    /**
     * Back, in the order the stack actually reads:
     *
     *  1. an overlay screen (albums, artists, playlists, a detail list, the
     *     profile) pops, one level at a time
     *  2. the current page gets a chance to consume it — Library clears an
     *     active search before it leaves the tab
     *  3. any tab other than Now Playing returns to Now Playing
     *  4. playing music means the app goes to the background rather than
     *     stopping the service
     */
    @Override public void onBackPressed() {
        if (!overlay.isEmpty()) { popPage(); return; }
        Page cur = pages[currentTab];
        if (cur != null && cur.onBackPressed()) return;
        if (currentTab != TAB_NOW_PLAYING) { selectTab(TAB_NOW_PLAYING); return; }
        if (service != null && service.isPlaying()) { moveTaskToBack(true); return; }
        super.onBackPressed();
    }

    private void toast(String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }
}

// ======================================================================== pages

/**
 * Now Playing.
 *
 * Unlike the other three pages this one has no view of its own: its content is
 * the {@code pageCover} subtree that has lived in activity_main.xml since the
 * first version, and rebuilding it as a separate layout would duplicate a
 * thousand lines of player chrome. The page therefore *adopts* the existing
 * view — it is moved out of the XML parent and into pageSlot on first use, and
 * from then on behaves like any other page.
 *
 * Adopting rather than duplicating is also what keeps {@link MainActivity}'s
 * player field wiring untouched: every id it already looked up still resolves.
 */
final class NowPlayingPage extends Page {

    NowPlayingPage() {
        super(MainActivity.TAB_NOW_PLAYING);
    }

    @Override void onCreate(Activity host) {
        this.host = host;
        view = ((MainActivity) host).adoptCoverPage();
    }

    @Override void onShow() {
        super.onShow();
        MainActivity m = (MainActivity) host;
        // the centralized rule, not a local showMini(false): one place decides
        m.updateMiniDockVisibility();
        m.startNowPlayingLoops();
    }

    /**
     * Round V item 2: the ProgressRunnable and the WaveView repaint stop the
     * moment this page is covered.
     *
     * The ticker used to run for the life of the activity, waking the main
     * thread four times a second to move a playhead nobody could see while
     * Library or Equalizer was on top — and every one of those ticks repainted
     * the wave. Nothing about the audio changes: the service keeps its own
     * clock and the position is re-read on show.
     */
    @Override void onHide() {
        ((MainActivity) host).stopNowPlayingLoops();
        super.onHide();
    }
}

/**
 * Library.
 *
 * The page body is still the {@code pageQueue} subtree from activity_main.xml,
 * adopted the same way Now Playing is. It keeps the filter pills, the search
 * field and the track list, and borrows the host's service connection.
 */
final class LibraryPage extends Page {

    LibraryPage() {
        super(MainActivity.TAB_LIBRARY);
    }

    @Override void onCreate(Activity host) {
        this.host = host;
        view = ((MainActivity) host).adoptLibraryPage();
    }

    /**
     * The status-bar inset goes on the "Library" title.
     *
     * Not on the whole page: everything under the title is inside a weighted
     * list, and padding the page root would steal the status bar's height from
     * the scroll area for the entire life of the tab.
     */
    @Override void applyTopInset(int px) {
        super.applyTopInset(px);
        if (view == null) return;
        View title = view.findViewById(R.id.libraryTitle);
        if (title == null) return;
        title.setPadding(title.getPaddingLeft(), px,
                title.getPaddingRight(), title.getPaddingBottom());
    }

    @Override void onShow() {
        super.onShow();
        MainActivity m = (MainActivity) host;
        m.updateMiniDockVisibility();
        m.refreshLibrary();
    }

    @Override boolean onBackPressed() {
        // an active search is cleared before the back key leaves the tab
        MainActivity m = (MainActivity) host;
        if (m.hasLibraryFilter()) {
            m.clearLibraryFilter();
            return true;
        }
        return false;
    }
}
