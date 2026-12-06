package com.pulset.app;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.PresetReverb;
import android.media.audiofx.Virtualizer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * Foreground MediaPlayer service: crossfade + gapless-ish transitions, playback
 * speed, equalizer / bass boost, sleep timer, skip silence, media session and
 * notification controls.
 */
public class PlayerService extends Service {

    static final String ACTION_TOGGLE = "com.pulset.app.TOGGLE";
    static final String ACTION_PREV = "com.pulset.app.PREV";
    static final String ACTION_NEXT = "com.pulset.app.NEXT";
    static final String ACTION_STOP = "com.pulset.app.STOP";
    static final String ACTION_CLOSE = "com.pulset.app.ACTION_CLOSE";
    static final String ACTION_CLOSE_APP = "com.pulset.app.ACTION_CLOSE_APP";
    static final String ACTION_TOGGLE_LIKE = "com.pulset.app.ACTION_TOGGLE_LIKE";
    static final String ACTION_APP_CLOSE = "com.pulset.app.APP_CLOSE";
    private static final int CLOSE_FADE_MS = 30;
    private static final int CLOSE_FADE_STEPS = 3;

    private static volatile WeakReference<Activity> uiActivityRef =
            new WeakReference<>(null);

    static void registerUiActivity(Activity a) {
        uiActivityRef = new WeakReference<>(a);
    }

    static void unregisterUiActivity(Activity a) {
        Activity cur = uiActivityRef.get();
        if (cur == a) uiActivityRef = new WeakReference<>(null);
    }

    // crossfade window: fade the outgoing track during its last N seconds
    private static final int FADE_STEP_MS = 60;
    private static final int SLEEP_FADE_MS = 5000;

    interface Listener {
        void onTrackChanged(Track t, int idx, int total, boolean hasQueue);
        void onPlayStateChanged(boolean isPlaying);
        void onFlagsChanged(boolean shuffle, int repeat);
        void onQueueChanged();
        void onSleepTimerChanged(long endAtMillis); // 0 = off
        default void onResolvingChanged(boolean resolving, Track t) { }
        default void onProgressChanged() { }
        default void onStreamError(String message) { }
        default void onLikeChanged() { }
    }

    private Listener listener;
    private MediaPlayer player;
    private MediaSession session;
    private AudioManager audioManager;
    private AudioDeviceCallback btDacCallback;
    private long btDacRegisteredAtMs = 0L;
    private AudioFocusRequest focusRequest;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Bitmap art;
    private Prefs prefs;

    private final ArrayList<Track> queue = new ArrayList<>();
    private final ArrayList<Integer> shuffleOrder = new ArrayList<>();
    private int shuffleCursor = -1;
    private int index = -1;
    /**
     * Keys of tracks the person put in the queue by hand.
     *
     * <h3>Why a set of keys and not a position or a count</h3>
     * "Queued" is a fact about a track, not about a slot. A manually queued song
     * that gets reordered is still queued; one that plays is no longer upcoming;
     * a duplicate appended by "Add to queue" is queued. An index (or "everything
     * after N") breaks the moment rows move, and a count cannot say WHICH rows.
     * Keys survive reorder, shuffle and duplicates, and are cheap to clear.
     *
     * <p>Cleared wholesale whenever the queue is replaced, because a new source
     * means none of the old manual insertions are still meaningful.
     */
    private final java.util.HashSet<String> manuallyQueued = new java.util.HashSet<>();
    static final int REPEAT_OFF = 0;
    static final int REPEAT_ALL = 1;
    static final int REPEAT_ONE = 2;
    static final int MAX_CONSECUTIVE_MISMATCH_SKIPS = 3;
    static final long MISMATCH_SHORT_THRESHOLD_MS = 60_000L;
    static final long MISMATCH_EXPECTED_LONG_MIN_MS = 120_000L;

    private boolean shuffle = false;
    private int repeat = REPEAT_ALL; // 0 off, 1 all, 2 one
    private boolean playing = false;
    private boolean prepared = false;
    private volatile boolean isSoftStarting = false;
    private volatile float targetVolume = 1.0f;
    private volatile boolean resolving = false;
    private volatile boolean usingWebEngine = false;
    private volatile int activeRequestId = 0;
    private volatile int activeWebReqId = 0;
    private volatile long webPositionMs = 0L;
    private volatile long webDurationMs = 0L;
    private volatile long expectedDurationMs = 0L;
    private volatile int consecutiveMismatchSkips = 0;
    private volatile boolean mismatchHandledForReq = false;
    private volatile boolean onlineListenRecordedForReq = false;
    private volatile long onlineListenAccumMs = 0L;
    private volatile long lastOnlineTickElapsedMs = 0L;
    private long pendingSeek = 0;
    private boolean startWhenReady = true;

    private final java.util.concurrent.ExecutorService resolverPool =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "pulset-stream-resolver");
                t.setPriority(Thread.NORM_PRIORITY);
                t.setDaemon(true);
                return t;
            });

    /**
     * The single thread that does everything expensive but not time-critical.
     *
     * Round V item 1: FLAC headers, MediaSession artwork and colour sampling
     * all used to run inline. A 24-bit/96 kHz file could hold the main thread
     * for a second or two while MediaMetadataRetriever walked its container —
     * exactly when the user had just tapped a track and was watching for the
     * UI to respond.
     *
     * One thread, not a pool: these three jobs are all "read the same file the
     * player is reading", and running two of them at once on a spinning platter
     * is slower than running them in sequence. Daemon, so a decode in flight
     * cannot keep a finished process alive.
     */
    private final java.util.concurrent.ExecutorService decodePool =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "pulset-decode");
                t.setPriority(Thread.MIN_PRIORITY);
                t.setDaemon(true);
                return t;
            });
    private boolean resumeAfterFocusLoss = false;
    private String sourceName = "";
    private float speed = 1f;
    private boolean skipSilence = false;

    // fx
    private Equalizer equalizer;
    private BassBoost bassBoost;
    private PresetReverb reverb;
    private Virtualizer virtualizer;
    private LoudnessEnhancer loudnessEnhancer;
    private int attachedAudioSessionId = 0;

    private static final long DSP_SETTLE_DELAY_MS = 35L;
    private static final long START_FADE_IN_MS = 60L;
    private static final int START_FADE_IN_STEPS = 4;

    // sleep timer
    private long sleepEndAt = 0;
    private final Runnable sleepTicker = new Runnable() {
        @Override public void run() {
            if (sleepEndAt <= 0) return;
            long left = sleepEndAt - System.currentTimeMillis();
            if (left <= 0) {
                sleepEndAt = 0;
                pause();
                if (listener != null) listener.onSleepTimerChanged(0);
                return;
            }
            if (left <= SLEEP_FADE_MS && playing && !scrubMuted) {
                float v = Math.max(0f, Math.min(1f, left / (float) SLEEP_FADE_MS))
                        * replayGainScale();
                if (isCurrentOnline()) {
                    WebAudioEngine.setVolume(v);
                } else if (player != null) {
                    try { player.setVolume(v, v); } catch (Exception ignored) { }
                }
                handler.postDelayed(this, 160);
                return;
            }
            handler.postDelayed(this, 400);
        }
    };

    // crossfade monitor
    private boolean fading = false;

    // skip-silence / position ticker
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (isCurrentlyPlaying()) {
                maybeStartCrossfade();
                maybeSkipSilence();
                pushSessionState();
                handler.postDelayed(this, 1000);
            }
        }
    };

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) pause();
        }
    };

    // ---------------------------------------------------------------- lifecycle

    private static PlayerService LIVE;

    /** The running instance, or null when the player has not started yet. */
    static PlayerService peek() { return LIVE; }

    @Override public void onCreate() {
        super.onCreate();
        LIVE = this;
        prefs = new Prefs(this);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        createChannel();
        IntentFilter noisyFilter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        Compat.registerExported(this, noisy, noisyFilter);

        shuffle = prefs.shuffle();
        repeat = prefs.repeat();
        speed = prefs.speed();
        skipSilence = prefs.skipSilence();
        WebAudioEngine.setStreamQuality(prefs.streamQuality());
        restoreQueue();
        registerBtDacCallback();

        session = new MediaSession(this, "PulseT");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() {
                if (isCurrentOnline()) {
                    WebAudioEngine.play();
                    setPlayingState(WebAudioEngine.isPlaying());
                    pushSessionState();
                    updateNotification();
                } else {
                    play();
                }
            }
            @Override public void onPause() {
                if (isCurrentOnline()) {
                    WebAudioEngine.pause();
                    playing = false;
                    handler.removeCallbacks(ticker);
                    pushSessionState();
                    updateNotification();
                    if (listener != null) listener.onPlayStateChanged(false);
                } else {
                    pause();
                }
            }
            @Override public void onSkipToNext() { next(); }
            @Override public void onSkipToPrevious() { prev(); }
            @Override public void onSeekTo(long pos) {
                if (isCurrentOnline()) {
                    webPositionMs = Math.max(0, pos);
                    WebAudioEngine.seekTo(webPositionMs);
                    pushSessionState();
                    updateNotification();
                } else {
                    seekRaw(pos);
                }
            }
            @Override public void onStop() { pause(); }
            @Override public void onCustomAction(String action, Bundle extras) {
                if (ACTION_TOGGLE_LIKE.equals(action)) {
                    toggleCurrentTrackLike();
                } else if (ACTION_CLOSE_APP.equals(action) || ACTION_CLOSE.equals(action)) {
                    closeAppAndStopService();
                }
            }
        });
        session.setActive(true);
        pushSessionState();
        WebAudioEngine.warmUp(getApplicationContext());
        WebAudioEngine.setListener(webListener);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (action != null) {
            switch (action) {
                case ACTION_TOGGLE:
                    if (isCurrentOnline()) {
                        if (WebAudioEngine.isPlaying() || WebAudioEngine.userWantsPlay()) {
                            WebAudioEngine.pause();
                            playing = false;
                            handler.removeCallbacks(ticker);
                            pushSessionState();
                            updateNotification();
                            if (listener != null) listener.onPlayStateChanged(false);
                        } else {
                            WebAudioEngine.play();
                            setPlayingState(WebAudioEngine.isPlaying());
                            pushSessionState();
                            updateNotification();
                        }
                    } else {
                        toggle();
                    }
                    break;
                case ACTION_PREV: prev(); break;
                case ACTION_NEXT: next(); break;
                case ACTION_TOGGLE_LIKE:
                    toggleCurrentTrackLike();
                    break;
                case ACTION_CLOSE_APP:
                case ACTION_CLOSE:
                case ACTION_STOP:
                    closeAppAndStopService();
                    break;
                default: break;
            }
        }
        return START_STICKY;
    }

    private boolean closingApp = false;

    private void closeAppAndStopService() {
        if (closingApp) return;
        closingApp = true;
        save();
        final boolean wasPlaying = isCurrentlyPlaying();
        playing = false;
        startWhenReady = false;
        handler.removeCallbacksAndMessages(null);
        if (!wasPlaying) {
            finishCloseAppAndStopService();
            return;
        }
        final long stepMs = Math.max(10L, CLOSE_FADE_MS / CLOSE_FADE_STEPS);
        setClosingVolume(0.66f);
        handler.postDelayed(() -> setClosingVolume(0.33f), stepMs);
        handler.postDelayed(() -> setClosingVolume(0f), stepMs * 2L);
        handler.postDelayed(this::finishCloseAppAndStopService, CLOSE_FADE_MS);
    }

    private void setClosingVolume(float scale) {
        float v = Math.max(0f, scale) * replayGainScale();
        if (isCurrentOnline()) {
            WebAudioEngine.setVolume(v);
        } else if (player != null && prepared) {
            try { player.setVolume(v, v); } catch (Exception ignored) { }
        }
    }

    private void finishCloseAppAndStopService() {
        try {
            if (isCurrentOnline()) {
                WebAudioEngine.pause();
            } else if (player != null && prepared) {
                player.pause();
            }
        } catch (Exception ignored) { }
        try { releaseFx(); } catch (Exception ignored) { }
        try { releasePlayer(); } catch (Exception ignored) { }
        WebAudioEngine.stop();
        abandonLocalAudioFocus();
        if (session != null) {
            try {
                session.setPlaybackState(new PlaybackState.Builder()
                        .setState(PlaybackState.STATE_STOPPED, 0L, 0f)
                        .build());
            } catch (Exception ignored) { }
            try { session.setActive(false); } catch (Exception ignored) { }
        }
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(1);
        } catch (Exception ignored) { }
        stopForeground(true);
        stopSelf();
        Activity act = uiActivityRef.get();
        if (act != null && !act.isFinishing() && !act.isDestroyed()) {
            act.runOnUiThread(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= 21) act.finishAndRemoveTask();
                    else act.finish();
                } catch (Exception ignored) { }
            });
        }
        try {
            Intent closeUi = new Intent(ACTION_APP_CLOSE);
            closeUi.setPackage(getPackageName());
            sendBroadcast(closeUi);
        } catch (Exception ignored) { }
        closingApp = false;
    }

    public static class Binder extends android.os.Binder {
        private final PlayerService service;
        Binder(PlayerService s) { this.service = s; }
        public PlayerService get() { return service; }
    }

    private final Binder binder = new Binder(this);

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public void onTaskRemoved(Intent rootIntent) {
        save();
        super.onTaskRemoved(rootIntent);
    }

    @Override public void onDestroy() {
        if (LIVE == this) LIVE = null;
        save();
        handler.removeCallbacksAndMessages(null);
        try { unregisterReceiver(noisy); } catch (Exception ignored) { }
        unregisterBtDacCallback();
        releaseFx();
        releasePlayer();
        WebAudioEngine.setListener(null);
        WebAudioEngine.stop();
        if (session != null) { session.setActive(false); session.release(); }
        if (audioManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && focusRequest != null) {
            audioManager.abandonAudioFocusRequest(focusRequest);
        }
        stopForeground(true);
        super.onDestroy();
    }

    // ---------------------------------------------------------------- public api

    void setListener(Listener l) {
        listener = l;
        if (l != null) {
            l.onFlagsChanged(shuffle, repeat);
            l.onPlayStateChanged(playing);
            l.onSleepTimerChanged(sleepEndAt);
            if (index >= 0 && index < queue.size()) {
                Track cur = queue.get(index);
                l.onTrackChanged(cur, index, queue.size(), true);
                l.onResolvingChanged(resolving, cur);
            } else {
                l.onTrackChanged(null, -1, 0, false);
                l.onResolvingChanged(false, null);
            }
        }
    }

    boolean isResolving() { return resolving; }

    boolean hasQueue() { return !queue.isEmpty(); }
    ArrayList<Track> queueSnapshot() { return new ArrayList<>(queue); }
    int index() { return index; }
    Track current() { return index >= 0 && index < queue.size() ? queue.get(index) : null; }
    private boolean isTrackOnline(Track t) {
        return t != null && (t.isOnline || (t.videoId != null && !t.videoId.isEmpty()));
    }

    private boolean isCurrentOnline() {
        return isTrackOnline(current()) && usingWebEngine;
    }

    boolean isCurrentlyPlaying() {
        return isPlaying();
    }

    boolean isPlaying() {
        if (isCurrentOnline()) {
            return WebAudioEngine.isPlaying();
        }
        try {
            if (player != null && prepared && player.isPlaying()) return true;
        } catch (Exception ignored) { }
        return playing;
    }
    boolean isShuffle() { return shuffle; }
    int repeatMode() { return repeat; }
    String sourceName() { return sourceName; }
    float speed() { return speed; }
    long sleepEndAt() { return sleepEndAt; }

    void setQueue(ArrayList<Track> tracks, int startIndex, String source, boolean autoplay,
                  long startPosition) {
        queue.clear();
        if (tracks != null) queue.addAll(tracks);
        sourceName = source == null ? "" : source;
        index = -1;
        // a new source: nothing in it was queued by hand against the old one
        manuallyQueued.clear();
        rebuildShuffleOrder();
        if (listener != null) listener.onQueueChanged();
        if (!queue.isEmpty()) {
            int target = startIndex >= 0 && startIndex < queue.size() ? startIndex : 0;
            playAt(target, startPosition, autoplay);
        } else {
            releasePlayer();
            WebAudioEngine.stop();
            playing = false;
            prepared = false;
            updateNotification();
            if (listener != null) {
                listener.onTrackChanged(null, -1, 0, false);
                listener.onPlayStateChanged(false);
            }
        }
    }

    /**
     * Inserts a track immediately after the one playing.
     *
     * <p>"Play next" is the only queue operation whose effect depends on where
     * the user is: it means "right after this", not "somewhere in the list". An
     * empty queue takes the track as its only entry rather than doing nothing,
     * because a request that appears to work and silently drops the track is
     * worse than one that starts playing it.
     *
     * <p>When the track is already in the queue it is MOVED, not duplicated. A
     * queue with the same song twice reads as a bug to the person looking at it,
     * and the shuffle order is rebuilt either way.
     *
     * @return the index the track now occupies, or -1 if there was no queue
     */
    int insertNext(Track t) {
        if (t == null) return -1;
        if (queue.isEmpty()) return -1;

        // A move is a removal plus an insert; both paths must fix up `index`
        // so the playing track does not change identity underneath the user.
        String key = t.key();
        int existing = -1;
        for (int i = 0; i < queue.size(); i++) {
            if (queue.get(i).key().equals(key)) { existing = i; break; }
        }
        int insertAt = index + 1;
        if (existing >= 0) {
            if (existing == insertAt || existing == index) return existing;
            queue.remove(existing);
            if (existing < index) index--;
            if (existing < insertAt) insertAt--;
        }
        insertAt = Math.max(0, Math.min(insertAt, queue.size()));
        queue.add(insertAt, t);
        manuallyQueued.add(t.key());
        rebuildShuffleOrder();
        if (listener != null) listener.onQueueChanged();
        return insertAt;
    }

    /**
     * Appends a track to the end of the queue.
     *
     * Duplicates ARE allowed here: "add to queue" on a track that is already
     * somewhere in the queue is a request to hear it again later, and refusing
     * would be the surprising behaviour.
     *
     * @return the index it was appended at, or -1 if the queue was empty
     */
    int appendToQueue(Track t) {
        if (t == null || queue.isEmpty()) return -1;
        queue.add(t);
        manuallyQueued.add(t.key());
        rebuildShuffleOrder();
        if (listener != null) listener.onQueueChanged();
        return queue.size() - 1;
    }

    /**
     * Where the upcoming list starts: the entry after the playing one.
     *
     * <p>The sheet says "Playing Next", and the current track has a card of its own
     * at the top of it. Repeating it as the first list row was the one thing the
     * brief called out by name — a list that starts with the song you are hearing
     * makes every row below it look like it is one further away than it is.
     */
    private int nextFrom() { return Math.min(index + 1, queue.size()); }

    /**
     * The exact order playback will visit AFTER the track playing now.
     *
     * <p>The playing track is deliberately absent: the sheet renders it in its own
     * header card, and listing it again would be the only duplicate on the screen.
     *
     * <h3>Why this is not just queueSnapshot()</h3>
     * With shuffle on, the queue is in the order the list was built and the
     * order the player will actually follow is {@code shuffleOrder}. A "Playing
     * Next" sheet that listed the queue would then be a lie: the row under the
     * playing one would not be the track that plays next. So the snapshot is
     * projected through the shuffle order, cut at the cursor, which makes row
     * N+1 exactly what will play at N+1.
     *
     * <p>Everything BEFORE the cursor is deliberately dropped. Apple Music's
     * sheet is "playing next", not "everything in the queue" — history is not
     * upcoming, and showing played tracks above the current one pushes the rows
     * that matter off the bottom of a fixed-height sheet.
     *
     * @return a fresh list, never the live queue
     */
    ArrayList<Track> upcomingSnapshot() {
        ArrayList<Track> out = new ArrayList<>();
        if (queue.isEmpty() || index < 0 || index >= queue.size()) return out;
        if (!shuffle) {
            out.addAll(queue.subList(nextFrom(), queue.size()));
            return out;
        }
        // The cursor is authoritative once syncShuffleCursor() has run, but a
        // queue edit can leave it pointing at the old position until the next
        // playAt(); recompute from live state rather than trusting the field.
        int from = shuffleOrder.indexOf(index);
        // Skip the cursor's own entry: it is the track already playing. The list
        // is the tracks AFTER this one, in the order they will actually play.
        if (from >= 0) from += 1;
        if (from < 0) {
            out.addAll(queue.subList(nextFrom(), queue.size()));
            return out;
        }
        for (int i = from; i < shuffleOrder.size(); i++) {
            int qi = shuffleOrder.get(i);
            if (qi >= 0 && qi < queue.size()) out.add(queue.get(qi));
        }
        return out;
    }

    /**
     * The upcoming tracks that were put there by hand, in playback order.
     *
     * <p>Derived from {@link #upcomingSnapshot()} and then filtered, rather than
     * walked separately, so the two sections together are always exactly the
     * upcoming list — no track can appear in both and none can go missing from
     * both.
     */
    ArrayList<Track> queuedSnapshot() {
        ArrayList<Track> out = new ArrayList<>();
        for (Track t : upcomingSnapshot()) {
            if (manuallyQueued.contains(t.key())) out.add(t);
        }
        // The playing track is never "queued": it is what everything else is
        // queued behind. It can carry the tag from an earlier position (a track
        // you queued, then jumped to) and must not be listed twice.
        if (!out.isEmpty() && index >= 0 && index < queue.size()) {
            String cur = queue.get(index).key();
            for (int i = out.size() - 1; i >= 0; i--) {
                if (out.get(i).key().equals(cur)) out.remove(i);
            }
        }
        return out;
    }

    /** The upcoming tracks that are just the source context carrying on. */
    ArrayList<Track> continueSnapshot() {
        ArrayList<Track> out = new ArrayList<>();
        ArrayList<Track> queued = queuedSnapshot();
        java.util.HashSet<String> took = new java.util.HashSet<>();
        for (Track t : queued) took.add(t.key());
        for (Track t : upcomingSnapshot()) {
            if (!took.contains(t.key())) out.add(t);
        }
        return out;
    }

    /** True when the key was added by hand since the queue was last replaced. */
    boolean isManuallyQueued(Track t) {
        return t != null && manuallyQueued.contains(t.key());
    }

    /**
     * Removes only the hand-queued entries, leaving the source context intact.
     *
     * @return how many were dropped
     */
    int clearQueued() {
        if (queue.isEmpty()) return 0;
        int before = queue.size();
        java.util.ArrayList<Track> kept = new java.util.ArrayList<>();
        String cur = index >= 0 && index < queue.size() ? queue.get(index).key() : null;
        for (Track t : queue) {
            // keep the playing track and everything not queued by hand
            boolean keep = t.key().equals(cur) || !manuallyQueued.contains(t.key());
            if (keep) kept.add(t);
        }
        if (kept.size() == before) return 0;
        queue.clear();
        queue.addAll(kept);
        // the playhead is kept, so find it again by key rather than assuming it
        // did not move: entries in front of it may have been dropped
        index = -1;
        if (cur != null) {
            for (int i = 0; i < queue.size(); i++) {
                if (queue.get(i).key().equals(cur)) { index = i; break; }
            }
        }
        manuallyQueued.clear();
        rebuildShuffleOrder();
        syncShuffleCursor();
        if (listener != null) listener.onQueueChanged();
        return before - queue.size();
    }

    /** True when playing now will move on to another track rather than stop. */
    boolean hasUpcoming() {
        // NOT `> 1` any more: the snapshot no longer includes the playing track,
        // so one entry means one song still to come.
        return !upcomingSnapshot().isEmpty();
    }

    /**
     * Moves the track at {@code from} to {@code to} in the queue.
     *
     * <p>Used by the Playing Next sheet's arrows. The playing track is tracked
     * by index rather than by object precisely so that a reorder cannot change
     * what is playing: if the move shifts the current track's position, the
     * index is corrected here in the same breath as the list edit.
     *
     * @return the index the playing track ended up at, or -1 if nothing moved
     */
    int moveInQueue(int from, int to) {
        if (from < 0 || to < 0 || from >= queue.size() || to >= queue.size()) return -1;
        if (from == to) return index;
        Track moved = queue.remove(from);
        queue.add(to, moved);
        if (index >= 0) {
            if (index == from) index = to;
            else if (from < index && to >= index) index--;
            else if (from > index && to <= index) index++;
        }
        syncShuffleCursor();
        if (listener != null) listener.onQueueChanged();
        return index;
    }

    /**
     * Drops a track from the queue without touching the file.
     *
     * <h3>Removing the track that is playing</h3>
     * Deleting the row under the playhead means the playhead has to move. The
     * honest behaviour is to keep going: the player advances to what would have
     * been next rather than leaving a gap or stopping outright. When it was the
     * last row there is nothing to advance to, so the queue empties and playback
     * stops — the same end state as finishing the final track.
     *
     * @return true when the queue changed
     */
    boolean removeFromQueue(int at) {
        if (at < 0 || at >= queue.size()) return false;
        queue.remove(at);
        if (queue.isEmpty()) {
            index = -1;
            releasePlayer();
            WebAudioEngine.stop();
            playing = false;
            prepared = false;
            updateNotification();
            syncShuffleCursor();
            if (listener != null) {
                listener.onTrackChanged(null, -1, 0, false);
                listener.onPlayStateChanged(false);
                listener.onQueueChanged();
            }
            return true;
        }
        if (at < index) {
            index--;
        } else if (at == index) {
            // play the row that slid into this slot, or the new last row
            index = Math.min(at, queue.size() - 1);
            playAt(index, 0, playing);
            // playAt already told the listener
            return true;
        }
        syncShuffleCursor();
        if (listener != null) listener.onQueueChanged();
        return true;
    }

    /**
     * Keeps the current track and drops everything queued behind it.
     *
     * <p>That is the whole meaning of "Clear" in a Playing Next sheet: the list
     * below the header is "upcoming", so clearing it empties the list without
     * interrupting the song. The playing track is not upcoming, so it stays.
     *
     * @return how many tracks were dropped
     */
    int clearUpcoming() {
        if (queue.isEmpty() || index < 0) return 0;
        int from = index + 1;
        if (from >= queue.size()) return 0;
        int removed = queue.size() - from;
        queue.subList(from, queue.size()).clear();
        rebuildShuffleOrder();
        syncShuffleCursor();
        if (listener != null) listener.onQueueChanged();
        return removed;
    }

    /**
     * Turns shuffle on for a queue that is already playing.
     *
     * <h3>Why setShuffle() is not enough</h3>
     * {@code setShuffle()} rebuilds the order list but leaves the cursor at -1,
     * which means "nothing has been drawn from the shuffle yet". For a queue
     * that is about to start that is correct; for a queue that is already
     * playing it means the very next completion replays the FIRST random draw,
     * which may well be the track that is playing now. Starting the cursor at
     * the current track's position makes "shuffle on, next" mean the track after
     * this one in a fresh order, which is what the button appears to promise.
     */
    void shuffleRemaining(boolean on) {
        shuffle = on;
        rebuildShuffleOrder();
        if (on) {
            // rebuildShuffleOrder() leaves the current track wherever the random
            // draw put it, so it can still come up later in the same pass. Move
            // it to the head of the draw instead: it is the one track that must
            // not play twice.
            if (index >= 0 && index < queue.size()) {
                int at = shuffleOrder.indexOf(index);
                if (at > 0) {
                    shuffleOrder.remove(at);
                    shuffleOrder.add(0, index);
                }
            }
            shuffleCursor = 0;
        } else {
            shuffleCursor = -1;
        }
        prefs.saveFlags(shuffle, repeat);
        if (listener != null) listener.onFlagsChanged(shuffle, repeat);
    }

    static boolean isDurationMismatch(long expectedDurMs, long actualDurMs) {
        if (actualDurMs <= 0L || expectedDurMs <= 0L) return false;
        if (expectedDurMs >= MISMATCH_EXPECTED_LONG_MIN_MS
                && actualDurMs < MISMATCH_SHORT_THRESHOLD_MS) {
            return true;
        }
        return actualDurMs < expectedDurMs * 0.5;
    }

    static boolean canAutoAdvanceOnMismatch(int consecutiveSkips, int queueSize) {
        return queueSize > 1 && consecutiveSkips < MAX_CONSECUTIVE_MISMATCH_SKIPS;
    }

    static boolean shouldRecordOnlineListenAffinity(boolean alreadyRecorded, long accumMs) {
        return !alreadyRecorded && accumMs >= Prefs.LANG_LISTEN_THRESHOLD_MS;
    }

    private void advanceNextFromMismatch() {
        if (queue.isEmpty()) return;
        int n;
        if (shuffle) {
            if (shuffleCursor + 1 < shuffleOrder.size()) {
                n = shuffleOrder.get(shuffleCursor + 1);
            } else {
                if (repeat == REPEAT_ALL) rebuildShuffleOrder();
                shuffleCursor = -1;
                n = shuffleOrder.isEmpty() ? 0 : shuffleOrder.get(0);
            }
        } else {
            n = (index + 1) % queue.size();
        }
        playAtInternal(n, 0L, true, true);
    }

    private final WebAudioEngine.Listener webListener = new WebAudioEngine.Listener() {
        @Override public void onState(int reqId, boolean isReady, boolean isPlaying,
                                      long posMs, long durMs) {
            handler.post(() -> {
                if (reqId != activeWebReqId) return;
                Track cur = current();
                if (!isTrackOnline(cur)) return;
                if (durMs > 0 && !mismatchHandledForReq
                        && isDurationMismatch(expectedDurationMs, durMs)) {
                    mismatchHandledForReq = true;
                    if (canAutoAdvanceOnMismatch(consecutiveMismatchSkips, queue.size())) {
                        consecutiveMismatchSkips++;
                        advanceNextFromMismatch();
                        return;
                    }
                } else if (durMs > 0 && expectedDurationMs > 0
                        && !isDurationMismatch(expectedDurationMs, durMs)) {
                    consecutiveMismatchSkips = 0;
                }
                webPositionMs = posMs;
                webDurationMs = durMs;
                if (durMs > 0 && cur.durationMs <= 0) {
                    cur.durationMs = durMs;
                }
                if (cur.streamCodec == null || cur.streamCodec.isEmpty()) {
                    String dc = WebAudioEngine.detectedCodec();
                    if (!dc.isEmpty()) {
                        cur.streamCodec = dc;
                        cur.streamSampleRateHz = WebAudioEngine.detectedSampleRateHz();
                        cur.streamBitrateKbps = WebAudioEngine.detectedBitrateKbps();
                    } else if (isReady || isPlaying) {
                        cur.streamCodec = "AAC";
                        cur.streamSampleRateHz = 44100;
                        cur.streamBitrateKbps = 130;
                    }
                    cur.streamChannels = "stereo";
                    if (listener != null && !cur.streamCodec.isEmpty()) {
                        listener.onResolvingChanged(resolving, cur);
                    }
                }
                if (isReady && resolving) {
                    resolving = false;
                    prepared = true;
                    cur.streamUnavailable = false;
                    syncShuffleCursor();
                    announceTrack(cur);
                    if (listener != null) {
                        listener.onResolvingChanged(false, cur);
                        listener.onProgressChanged();
                    }
                }
                boolean targetPlaying = WebAudioEngine.isPlaying();
                long nowElapsed = android.os.SystemClock.elapsedRealtime();
                if (targetPlaying) {
                    if (lastOnlineTickElapsedMs > 0L) {
                        long delta = nowElapsed - lastOnlineTickElapsedMs;
                        if (delta > 0L && delta < 5_000L) {
                            onlineListenAccumMs += delta;
                        }
                    }
                    lastOnlineTickElapsedMs = nowElapsed;
                    if (shouldRecordOnlineListenAffinity(
                            onlineListenRecordedForReq, onlineListenAccumMs)) {
                        onlineListenRecordedForReq = true;
                        if (prefs != null) {
                            prefs.recordOnlineTrackAffinity(cur, Prefs.LANG_LISTEN_WEIGHT);
                        }
                    }
                } else {
                    lastOnlineTickElapsedMs = 0L;
                }
                if (playing != targetPlaying) {
                    setPlayingState(targetPlaying);
                    pushSessionState();
                } else if (isReady && listener != null) {
                    listener.onProgressChanged();
                }
            });
        }

        @Override public void onAudioFormatDetected(int reqId, String codec,
                                                  int sampleRateHz, int bitrateKbps) {
            handler.post(() -> {
                if (reqId != activeWebReqId) return;
                Track cur = current();
                if (!isTrackOnline(cur)) return;
                cur.streamCodec = (codec == null || codec.isEmpty()) ? "AAC" : codec;
                cur.streamSampleRateHz = sampleRateHz > 0 ? sampleRateHz : 44100;
                cur.streamBitrateKbps = bitrateKbps > 0 ? bitrateKbps : 130;
                cur.streamChannels = "stereo";
                if (listener != null) {
                    listener.onResolvingChanged(resolving, cur);
                }
            });
        }

        @Override public void onEnded(int reqId) {
            handler.post(() -> {
                if (reqId != activeWebReqId) return;
                onComplete();
            });
        }

        @Override public void onError(int reqId, String message) {
            handler.post(() -> {
                if (reqId != activeWebReqId) return;
                onOnlineStreamError(current(), activeRequestId, message);
            });
        }
    };

    void playAt(int idx, long positionMs) { playAt(idx, positionMs, true); }

    void playAt(int idx, long positionMs, boolean autoPlay) {
        playAtInternal(idx, positionMs, autoPlay, false);
    }

    private void playAtInternal(int idx, long positionMs, boolean autoPlay,
                                boolean fromMismatchGuard) {
        if (idx < 0 || idx >= queue.size()) return;
        if (!fromMismatchGuard) {
            consecutiveMismatchSkips = 0;
        }
        final int requestId = ++activeRequestId;
        closingApp = false;
        index = idx;
        pendingSeek = Math.max(0, positionMs);
        startWhenReady = autoPlay;
        final Track t = queue.get(idx);
        expectedDurationMs = Math.max(0L, t.durationMs);
        mismatchHandledForReq = false;
        onlineListenRecordedForReq = false;
        onlineListenAccumMs = 0L;
        lastOnlineTickElapsedMs = 0L;
        t.streamUnavailable = false;
        art = null;

        if (isTrackOnline(t)) {
            t.streamCodec = "";
            t.streamSampleRateHz = 0;
            t.streamBitrateKbps = 0;
            t.streamChannels = "stereo";
            String extBase = prefs == null ? "" : prefs.externalStreamSource();
            if (!extBase.isEmpty()) {
                usingWebEngine = false;
                activeWebReqId = 0;
                WebAudioEngine.stop();
                webPositionMs = pendingSeek;
                webDurationMs = t.durationMs;
                resolving = true;
                playing = false;
                if (listener != null) {
                    listener.onTrackChanged(t, index, queue.size(), true);
                    listener.onResolvingChanged(true, t);
                    listener.onPlayStateChanged(false);
                }
                announceTrack(t);
                updateNotification();
                String streamQuality = prefs == null ? Prefs.QUALITY_AUTO : prefs.streamQuality();
                resolverPool.execute(() -> {
                    OnlineCatalogClient.ExternalStreamResult resolved =
                            OnlineCatalogClient.resolveExternalStream(
                                    extBase, t.title, t.artist, streamQuality);
                    handler.post(() -> {
                        if (requestId != activeRequestId || current() != t) return;
                        if (resolved != null) {
                            t.streamCodec = resolved.codec.isEmpty() ? "STREAM" : resolved.codec;
                            t.streamSampleRateHz = resolved.sampleRateHz;
                            t.streamBitrateKbps = resolved.bitrateKbps;
                            t.streamChannels = "stereo";
                            if (listener != null) listener.onResolvingChanged(true, t);
                            prepareMediaPlayer(t, requestId, resolved.url, true);
                        } else {
                            startWebEngineForTrack(t, requestId, pendingSeek, startWhenReady);
                        }
                    });
                });
                return;
            }
            startWebEngineForTrack(t, requestId, pendingSeek, autoPlay);
            return;
        }

        // Switching to a local file: stop WebAudioEngine (about:blank) immediately.
        usingWebEngine = false;
        activeWebReqId = 0;
        WebAudioEngine.stop();
        resolving = false;
        if (listener != null) listener.onResolvingChanged(false, t);
        prepareMediaPlayer(t, requestId, null, false);
    }

    private void startWebEngineForTrack(final Track t, final int requestId,
                                        final long seekPos, final boolean autoPlay) {
        if (requestId != activeRequestId || current() != t) return;
        releasePlayer();
        usingWebEngine = true;
        // Drop any prior local AudioFocusRequest so Chromium's native WebView
        // AUDIOFOCUS_GAIN does not trigger AUDIOFOCUS_LOSS in Java.
        abandonLocalAudioFocus();
        t.streamCodec = "";
        t.streamSampleRateHz = 0;
        t.streamBitrateKbps = 0;
        t.streamChannels = "stereo";
        webPositionMs = Math.max(0L, seekPos);
        webDurationMs = t.durationMs;
        expectedDurationMs = Math.max(0L, t.durationMs);
        mismatchHandledForReq = false;
        resolving = true;
        playing = false;
        if (listener != null) {
            listener.onTrackChanged(t, index, queue.size(), true);
            listener.onResolvingChanged(true, t);
            listener.onPlayStateChanged(false);
        }
        announceTrack(t);
        updateNotification();
        String streamQuality = prefs == null ? Prefs.QUALITY_AUTO : prefs.streamQuality();
        WebAudioEngine.setStreamQuality(streamQuality);
        String mediaUrl = resolvePlayableMediaUrl(t, streamQuality);
        activeWebReqId = WebAudioEngine.loadAndPlay(
                PlayerService.this, mediaUrl, webPositionMs, autoPlay);
        WebAudioEngine.setSpeed(speed);
        WebAudioEngine.setVolume(scrubMuted ? 0f : replayGainScale());
    }

    static String resolvePlayableMediaUrl(Track t) {
        return resolvePlayableMediaUrl(t, Prefs.QUALITY_AUTO);
    }

    static String resolvePlayableMediaUrl(Track t, String quality) {
        if (t == null) return "";
        if (t.streamUrl != null) {
            String s = t.streamUrl.trim();
            if (s.startsWith("https://") || s.startsWith("http://")) return s;
        }
        if (t.uri != null) {
            String u = t.uri.toString();
            if (u.startsWith("https://") || u.startsWith("http://")) return u;
        }
        return OnlineCatalogClient.buildWatchUrl(t.videoId, quality);
    }

    private void prepareMediaPlayer(final Track t, final int requestId,
                                    final String externalUrl,
                                    final boolean fallbackToWebOnError) {
        if (requestId != activeRequestId || current() != t) return;
        usingWebEngine = false;
        handler.removeCallbacks(ticker);
        playing = false;
        prepared = false;
        isSoftStarting = false;
        targetVolume = scrubMuted ? 0f : replayGainScale();
        // Reuse the existing MediaPlayer instance via reset() so its audioSessionId
        // and attached DSP chain survive across track switches without a hardware click.
        if (player == null) {
            player = new MediaPlayer();
        } else {
            try {
                try { player.setVolume(0.0f, 0.0f); } catch (Exception ignored) { }
                try { if (player.isPlaying()) player.pause(); } catch (Exception ignored) { }
                player.reset();
            } catch (Exception resetErr) {
                try { player.release(); } catch (Exception ignored) { }
                player = new MediaPlayer();
            }
        }
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
        try {
            if (requestId != activeRequestId || current() != t) {
                releasePlayer();
                return;
            }
            if (externalUrl != null && !externalUrl.isEmpty()) {
                player.setDataSource(externalUrl);
            } else {
                player.setDataSource(this, t.uri);
            }
        } catch (Exception e) {
            // If reset() reuse rejected a new source type, retry once with a fresh MediaPlayer.
            try {
                try { player.release(); } catch (Exception ignored) { }
                player = new MediaPlayer();
                player.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build());
                if (externalUrl != null && !externalUrl.isEmpty()) {
                    player.setDataSource(externalUrl);
                } else {
                    player.setDataSource(this, t.uri);
                }
            } catch (Exception e2) {
                if (fallbackToWebOnError && isTrackOnline(t)) {
                    startWebEngineForTrack(t, requestId, pendingSeek, startWhenReady);
                    return;
                }
                onTrackError();
                return;
            }
        }
        player.setOnPreparedListener(mp -> {
            if (requestId != activeRequestId || player != mp) return;
            try { mp.setVolume(0.0f, 0.0f); } catch (Exception ignored) { }
            prepared = true;
            resolving = false;
            isSoftStarting = startWhenReady;
            targetVolume = scrubMuted ? 0f : replayGainScale();
            if (t.durationMs <= 0 && mp.getDuration() > 0) {
                t.durationMs = mp.getDuration();
            }
            if (sessionListener != null) sessionListener.onPlayerReady(mp);
            if (pendingSeek > 0 && pendingSeek < mp.getDuration()) {
                mp.seekTo((int) pendingSeek);
            } else {
                pendingSeek = 0;
            }
            attachFx(mp.getAudioSessionId());
            syncShuffleCursor();
            preloadReplayGain(t);
            if (startWhenReady) {
                startWhenReady = false;
                isSoftStarting = true;
                applyPlaybackSpeedOnly(mp);
                requestFocusAnd(() -> {
                    if (player != mp || requestId != activeRequestId) {
                        isSoftStarting = false;
                        return;
                    }
                    handler.postDelayed(() -> {
                        if (player != mp || requestId != activeRequestId || !prepared) {
                            isSoftStarting = false;
                            return;
                        }
                        try { mp.setVolume(0.0f, 0.0f); } catch (Exception ignored) { }
                        try { mp.start(); } catch (Exception ignored) {
                            isSoftStarting = false;
                            return;
                        }
                        setPlayingState(true);
                        pushSessionState();
                        fadeInPlayerAfterStart(mp, requestId);
                    }, DSP_SETTLE_DELAY_MS);
                });
            } else {
                isSoftStarting = false;
                applySpeedAndVolume(1f);
                playing = false;
                updateNotification();
            }
            announceTrack(t);
            if (listener != null) {
                listener.onResolvingChanged(false, t);
                listener.onTrackChanged(t, index, queue.size(), true);
                listener.onPlayStateChanged(playing);
            }
        });
        player.setOnCompletionListener(mp -> {
            if (requestId != activeRequestId || !prepared) return;
            onComplete();
        });
        player.setOnErrorListener((mp, what, extra) -> {
            if (requestId != activeRequestId) return true;
            if (fallbackToWebOnError && isTrackOnline(t)) {
                startWebEngineForTrack(t, requestId, pendingSeek, startWhenReady || playing);
                return true;
            }
            onTrackError();
            return true;
        });
        try {
            player.prepareAsync();
        } catch (Exception e) {
            if (fallbackToWebOnError && isTrackOnline(t)) {
                startWebEngineForTrack(t, requestId, pendingSeek, startWhenReady);
                return;
            }
            onTrackError();
            return;
        }
        if (listener != null) listener.onTrackChanged(t, index, queue.size(), true);
        updateNotification();
    }

    private void onOnlineStreamError(Track t, int requestId, String message) {
        if (requestId != activeRequestId) return;
        releasePlayer();
        activeWebReqId = 0;
        WebAudioEngine.stop();
        pendingSeek = 0;
        webPositionMs = 0;
        startWhenReady = false;
        resolving = false;
        playing = false;
        if (t != null) {
            t.streamUnavailable = true;
        }
        pushSessionState();
        updateNotification();
        if (listener != null) {
            listener.onResolvingChanged(false, t);
            listener.onPlayStateChanged(false);
            listener.onTrackChanged(t, index, queue.size(), true);
            listener.onStreamError(message);
        }
    }

    private void onTrackError() {
        Track cur = current();
        if (cur != null && cur.isOnline) {
            onOnlineStreamError(cur, activeRequestId, "Stream unavailable");
            return;
        }
        if (queue.size() > 1) handler.postDelayed(this::next, 400);
        else {
            playing = false;
            if (listener != null) listener.onPlayStateChanged(false);
        }
    }

    private void onComplete() {
        if (sleepEndAt == -1) { // "stop after this track"
            sleepEndAt = 0;
            if (listener != null) listener.onSleepTimerChanged(0);
            pause();
            return;
        }
        if (repeat == 2) { playAt(index, 0); return; }
        Integer nextIdx = nextIndexForCompletion();
        int fade = prefs.crossfadeSec();
        if (nextIdx != null && fade > 0) {
            // crossfade handled ahead of time by the monitor; fall through to normal switch
        }
        if (nextIdx == null) {
            playing = false;
            seekRaw(0);
            pause();
            pushSessionState();
            if (listener != null) listener.onPlayStateChanged(false);
            return;
        }
        playAt(nextIdx, 0);
    }

    private Integer nextIndexForCompletion() {
        if (queue.isEmpty()) return null;
        if (shuffle) {
            if (shuffleCursor + 1 < shuffleOrder.size()) return shuffleOrder.get(shuffleCursor + 1);
            if (repeat == 1) {
                rebuildShuffleOrder();
                shuffleCursor = -1;
                return shuffleOrder.isEmpty() ? null : shuffleOrder.get(0);
            }
            return null;
        }
        if (index + 1 < queue.size()) return index + 1;
        return repeat == 1 ? 0 : null;
    }

    /**
     * Start playback.
     *
     * When a track is still preparing, this does not give up: it records that
     * the user wants sound and lets the prepared listener start the player.
     * The old body returned early on {@code !prepared}, which meant tapping
     * play twice while a large FLAC was opening left the UI showing "pause"
     * forever — a real dead end, not just a slow tap.
     */
    /**
     * The one place {@code playing} is set TRUE together with its side effects.
     *
     * <p>Three call sites used to set the field and then separately start the
     * ticker, refresh the notification and notify the listener — so any one of
     * them could be skipped and the flag would be right while the screen was
     * wrong. This keeps the flag, the ticker, the notification and the callback
     * in one statement of intent.
     */
    private void setPlayingState(boolean isPlaying) {
        playing = isPlaying;
        if (isPlaying) {
            handler.removeCallbacks(ticker);
            handler.post(ticker);
        } else {
            handler.removeCallbacks(ticker);
        }
        updateNotification();
        if (listener != null) listener.onPlayStateChanged(isPlaying);
    }

    void play() {
        if (isCurrentOnline()) {
            Track cur = current();
            if (!WebAudioEngine.isActive() || (cur != null && cur.streamUnavailable)) {
                if (!queue.isEmpty()) playAt(Math.max(index, 0), 0, true);
                return;
            }
            WebAudioEngine.play();
            setPlayingState(WebAudioEngine.isPlaying());
            pushSessionState();
            return;
        }
        if (player == null) {
            if (resolving) {
                startWhenReady = true;
                return;
            }
            if (!queue.isEmpty()) playAt(Math.max(index, 0), pendingSeek);
            return;
        }
        if (!prepared) {
            startWhenReady = true;
            return;
        }
        requestFocusAnd(() -> {
            if (player != null) {
                player.start();
                // one statement of intent: flag + ticker + notification + UI
                pushSessionState();
                setPlayingState(true);
            }
        });
    }

    /**
     * Stop playback.
     *
     * Also correct during preparation: clearing {@code startWhenReady} means a
     * pause tapped while the decoder is warming up is honoured when the file
     * opens, instead of being overwritten by the prepared listener.
     */
    void pause() {
        startWhenReady = false;
        if (isCurrentOnline()) {
            WebAudioEngine.pause();
        } else if (player != null && prepared) {
            try { player.pause(); } catch (Exception ignored) { }
        }
        playing = false;
        handler.removeCallbacks(ticker);
        pushSessionState();
        updateNotification();
        savePosition(current(), positionMs());
        if (listener != null) listener.onPlayStateChanged(false);
    }

    void toggle() { if (isCurrentlyPlaying()) pause(); else play(); }

    void next() {
        if (queue.isEmpty()) return;
        Integer n;
        if (shuffle) {
            if (shuffleCursor + 1 < shuffleOrder.size()) n = shuffleOrder.get(shuffleCursor + 1);
            else if (repeat == 1) { rebuildShuffleOrder(); shuffleCursor = -1; n = shuffleOrder.isEmpty() ? null : shuffleOrder.get(0); }
            else n = shuffleOrder.isEmpty() ? null : shuffleOrder.get(0);
        } else {
            n = (index + 1) % queue.size();
        }
        savePosition(current(), positionMs());
        playAt(n == null ? 0 : n, 0);
    }

    void prev() {
        if (queue.isEmpty()) return;
        if (positionMs() > 4000) { seekRaw(0); return; }
        int n;
        if (shuffle) {
            if (shuffleCursor - 1 >= 0) n = shuffleOrder.get(shuffleCursor - 1);
            else n = shuffleOrder.isEmpty() ? index : shuffleOrder.get(shuffleOrder.size() - 1);
        } else {
            n = (index - 1 + queue.size()) % queue.size();
        }
        playAt(n, 0);
    }

    /**
     * True while the transport is being held to scrub.
     *
     * <h3>Why a flag and not just setVolume(0, 0)</h3>
     * Three other paths write the player's volume: the sleep fade, the crossfade
     * out, and the speed/volume reapply. Every one of them would silently undo a
     * bare mute mid-gesture — the crossfade monitor runs on the same handler, so
     * a hold that began during the last 10 seconds of a track would go loud
     * again within a frame. A flag is checked by each writer instead, so the
     * mute survives them and only {@link #setScrubMuted(boolean)} can lift it.
     */
    private boolean scrubMuted;

    /** Silences (or restores) the player for the duration of a scrub gesture. */
    void setScrubMuted(boolean muted) {
        scrubMuted = muted;
        float rg = replayGainScale();
        targetVolume = muted ? 0f : rg;
        if (isCurrentOnline()) {
            WebAudioEngine.setVolume(muted ? 0f : rg);
            return;
        }
        if (muted) {
            try { if (player != null) player.setVolume(0f, 0f); } catch (Exception ignored) { }
        } else {
            // Restore to ReplayGain-adjusted full. A crossfade or sleep fade will
            // take it back down on its next tick if it is still running.
            if (player != null && !isSoftStarting) {
                if (prefs == null || prefs.eqBalance() == 0) {
                    try { player.setVolume(rg, rg); } catch (Exception ignored) { }
                } else {
                    applyBalancedVolume(player, rg);
                }
            }
        }
    }

    void seekTo(long pos) { seekRaw(pos); }

    void seekToAndSave(long pos) {
        seekRaw(pos);
        savePosition(current(), pos);
    }

    private void seekRaw(long pos) {
        if (isCurrentOnline()) {
            long d = durationMs();
            if (d > 0) pos = Math.min(pos, Math.max(0, d - 300));
            webPositionMs = Math.max(0, pos);
            WebAudioEngine.seekTo(webPositionMs);
            pushSessionState();
            updateNotification();
            return;
        }
        if (player == null || !prepared) { pendingSeek = pos; return; }
        try {
            long d = player.getDuration();
            if (d > 0) pos = Math.min(pos, d - 300);
            player.seekTo((int) Math.max(0, pos));
            pushSessionState();
            updateNotification();
        } catch (Exception ignored) { }
    }

    long positionMs() {
        if (isCurrentOnline()) {
            return WebAudioEngine.isReady() ? WebAudioEngine.positionMs() : webPositionMs;
        }
        try {
            return player != null && prepared ? player.getCurrentPosition() : pendingSeek;
        } catch (Exception e) { return 0; }
    }

    long durationMs() {
        if (isCurrentOnline()) {
            long d = WebAudioEngine.durationMs();
            if (d > 0) return d;
            Track cur = current();
            return cur != null ? cur.durationMs : webDurationMs;
        }
        try {
            return player != null && prepared ? player.getDuration() : 0;
        } catch (Exception e) { return 0; }
    }

    void setShuffle(boolean on) {
        shuffle = on;
        rebuildShuffleOrder();
        syncShuffleCursor();
        prefs.saveFlags(shuffle, repeat);
        if (listener != null) listener.onFlagsChanged(shuffle, repeat);
    }

    void setRepeat(int mode) {
        repeat = ((mode % 3) + 3) % 3;
        prefs.saveFlags(shuffle, repeat);
        if (listener != null) listener.onFlagsChanged(shuffle, repeat);
    }

    void cycleRepeat() { setRepeat(repeat + 1); }

    // ---------------------------------------------------------------- speed / skip silence

    void setSpeed(float s) {
        speed = Utils.clamp(s, 0.5f, 2.0f);
        prefs.setSpeed(speed);
        if (isCurrentOnline()) {
            WebAudioEngine.setSpeed(speed);
            return;
        }
        applySpeedAndVolume(1f);
    }

    void setReplayGainMode(String mode) {
        if (prefs != null) prefs.setReplayGainMode(mode);
        Track cur = current();
        preloadReplayGain(cur);
        float rg = replayGainScale();
        if (isCurrentOnline()) {
            WebAudioEngine.setVolume(scrubMuted ? 0f : rg);
        } else {
            applySpeedAndVolume(1f);
        }
    }

    private float replayGainScale() {
        String mode = prefs == null ? Prefs.RG_OFF : prefs.replayGainMode();
        return ReplayGain.cachedLinearScale(current(), mode);
    }

    private void preloadReplayGain(final Track t) {
        if (t == null || prefs == null) return;
        final String mode = prefs.replayGainMode();
        if (Prefs.RG_OFF.equals(mode)) return;
        if (ReplayGain.cached(t) != null) return;
        decodePool.execute(() -> {
            ReplayGain.readTags(PlayerService.this, t);
            handler.post(() -> {
                if (t != current() || scrubMuted) return;
                float rg = replayGainScale();
                targetVolume = rg;
                if (isCurrentOnline()) {
                    WebAudioEngine.setVolume(rg);
                } else if (player != null && prepared && !isSoftStarting) {
                    try { player.setVolume(rg, rg); } catch (Exception ignored) { }
                }
            });
        });
    }

    private void registerBtDacCallback() {
        if (audioManager == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        unregisterBtDacCallback();
        btDacRegisteredAtMs = SystemClock.elapsedRealtime();
        btDacCallback = new AudioDeviceCallback() {
            @Override public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
                if (SystemClock.elapsedRealtime() - btDacRegisteredAtMs <= 800L) return;
                if (prefs == null || !prefs.resumeOnBtDac()) return;
                if (!hasQueue() || isCurrentlyPlaying()) return;
                if (!containsBtOrDac(addedDevices)) return;
                handler.post(() -> {
                    if (prefs != null && prefs.resumeOnBtDac()
                            && hasQueue() && !isCurrentlyPlaying()) {
                        play();
                    }
                });
            }
        };
        try {
            audioManager.registerAudioDeviceCallback(btDacCallback, handler);
        } catch (Exception ignored) { }
    }

    private void unregisterBtDacCallback() {
        if (audioManager != null && btDacCallback != null
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try { audioManager.unregisterAudioDeviceCallback(btDacCallback); }
            catch (Exception ignored) { }
        }
        btDacCallback = null;
    }

    private static boolean containsBtOrDac(AudioDeviceInfo[] devices) {
        if (devices == null) return false;
        for (AudioDeviceInfo d : devices) {
            if (d == null || !d.isSink()) continue;
            int type = d.getType();
            if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                    || type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    || type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                    || type == AudioDeviceInfo.TYPE_USB_HEADSET
                    || type == AudioDeviceInfo.TYPE_USB_DEVICE
                    || type == AudioDeviceInfo.TYPE_USB_ACCESSORY) {
                return true;
            }
        }
        return false;
    }

    private void applyPlaybackSpeedOnly(MediaPlayer mp) {
        if (mp == null || !prepared) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Math.abs(speed - 1f) > 0.01f) {
            try {
                PlaybackParams p = mp.getPlaybackParams();
                p.setSpeed(speed);
                p.setPitch(speed);
                mp.setPlaybackParams(p);
                mp.setVolume(0.0f, 0.0f);
            } catch (Exception ignored) { }
        }
    }

    private void fadeInPlayerAfterStart(final MediaPlayer mp, final int requestId) {
        isSoftStarting = true;
        final long stepMs = Math.max(10L, START_FADE_IN_MS / START_FADE_IN_STEPS);
        handler.post(new Runnable() {
            int step = 0;
            @Override public void run() {
                if (player != mp || requestId != activeRequestId || !prepared || !playing) {
                    isSoftStarting = false;
                    return;
                }
                step++;
                float progress = Math.min(1f, step / (float) START_FADE_IN_STEPS);
                float master = scrubMuted ? 0f : progress * targetVolume;
                applyBalancedVolume(mp, master);
                if (step < START_FADE_IN_STEPS) {
                    handler.postDelayed(this, stepMs);
                } else {
                    isSoftStarting = false;
                }
            }
        });
    }

    private void applyBalancedVolume(MediaPlayer mp, float masterVol) {
        if (mp == null) return;
        float clamped = Math.max(0f, Math.min(1f, masterVol));
        int bal = prefs == null ? 0 : prefs.eqBalance();
        float left = clamped * (bal > 0 ? (100 - bal) / 100f : 1f);
        float right = clamped * (bal < 0 ? (100 + bal) / 100f : 1f);
        try { mp.setVolume(left, right); } catch (Exception ignored) { }
    }

    private void applySpeedAndVolume(float volume) {
        if (player == null || !prepared) return;
        // a scrub in progress owns the volume
        if (scrubMuted) volume = 0f;
        float effective = volume * replayGainScale();
        targetVolume = effective;
        if (isSoftStarting) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Math.abs(speed - 1f) > 0.01f) {
            try {
                PlaybackParams p = player.getPlaybackParams();
                p.setSpeed(speed);
                p.setPitch(speed);
                player.setPlaybackParams(p);
                applyBalancedVolume(player, effective);
            } catch (Exception ignored) { }
        } else {
            applyBalancedVolume(player, effective);
        }
    }

    void setSkipSilence(boolean on) {
        skipSilence = on;
        prefs.setSkipSilence(on);
        if (on && player != null && prepared) {
            try { attachVisualizer(player.getAudioSessionId()); } catch (Exception ignored) { }
        } else if (!on) {
            detachVisualizer();
        }
    }

    boolean skipSilence() { return skipSilence; }

    /** The underlying player, for the waveform view. May be null before prepare. */
    MediaPlayer playerForVisualizer() { return prepared ? player : null; }

    /** Notified right after a new player instance is prepared. */
    interface AudioSessionListener { void onPlayerReady(MediaPlayer p); }
    private AudioSessionListener sessionListener;
    void setAudioSessionListener(AudioSessionListener l) { sessionListener = l; }

    // ---- crossfade monitor ----
    private void maybeStartCrossfade() {
        if (fading || repeat == 2) return;
        int fade = prefs.crossfadeSec();
        if (fade <= 0 || player == null || !prepared) return;
        long d = durationMs();
        long pos = positionMs();
        if (d <= 0) return;
        long remaining = d - pos;
        if (remaining > 0 && remaining <= fade * 1000L && remaining > 400) {
            Integer ni = nextIndexForCompletion();
            if (ni != null) beginCrossfade(ni, remaining);
        }
    }

    /** Fades the current track out over the remaining time while starting the next. */
    private void beginCrossfade(final int nextIdx, final long remainingMs) {
        fading = true;
        handler.removeCallbacks(ticker);
        final MediaPlayer old = player;
        final int steps = 14;
        final long stepMs = Math.max(30, remainingMs / steps);
        handler.post(new Runnable() {
            int s = 0;
            @Override public void run() {
                if (old != player) return;
                if (s >= steps) {
                    fading = false;
                    Integer ni = nextIdx;
                    playAt(ni, 0);
                    // fade the new track in
                    handler.postDelayed(() -> fadeInCurrent(), 120);
                    return;
                }
                float v = 1f - (s + 1) / (float) steps;
                try { old.setVolume(v, v); } catch (Exception ignored) { }
                s++;
                handler.postDelayed(this, stepMs);
            }
        });
    }

    private void fadeInCurrent() {
        final MediaPlayer mp = player;
        if (mp == null) return;
        handler.post(new Runnable() {
            int s = 0;
            @Override public void run() {
                if (mp != player) return;
                if (s >= 14) {
                    float rg = scrubMuted ? 0f : replayGainScale();
                    try { mp.setVolume(rg, rg); }
                    catch (Exception ignored) { }
                    return;
                }
                float v = ((s + 1) / 14f) * replayGainScale();
                try { mp.setVolume(v, v); } catch (Exception ignored) { }
                s++;
                handler.postDelayed(this, 60);
            }
        });
    }

    /**
     * Silence skipper using the framework Visualizer peak meter when available,
     * falling back to a no-op when the device blocks it. Skips ahead in small
     * hops while output stays effectively silent for a moment.
     */
    /**
     * Waveform capture, used ONLY by the silence skipper — there is no
     * on-screen visualizer in PulseT any more (the old one went with the
     * equalizer sheet).
     *
     * That distinction matters for Round V item 2. "Pause the Visualizer when
     * the Equalizer page is hidden" would have been a regression dressed up as
     * an optimisation: this capture feeds a playback behaviour, not a drawing,
     * so silencing it while the user browses the library would quietly stop
     * skipping silent stretches. It stays attached for as long as
     * "Skip silence" is on, and the cost when it is off is already zero
     * because attachVisualizer is never called.
     */
    private android.media.audiofx.Visualizer visualizer;
    private volatile int lastWavePeak = 128;
    private int silentTicks = 0;

    /** Attaches real waveform capture used by the silence skipper. */
    private void attachVisualizer(int audioSession) {
        detachVisualizer();
        try {
            visualizer = new android.media.audiofx.Visualizer(audioSession);
            visualizer.setDataCaptureListener(new android.media.audiofx.Visualizer.OnDataCaptureListener() {
                @Override public void onWaveFormDataCapture(android.media.audiofx.Visualizer v,
                                                            byte[] waveform, int samplingRate) {
                    int peak = 0;
                    for (byte b : waveform) peak = Math.max(peak, Math.abs(b));
                    lastWavePeak = peak;
                }
                @Override public void onFftDataCapture(android.media.audiofx.Visualizer v,
                                                       byte[] fft, int samplingRate) { }
            }, android.media.audiofx.Visualizer.getMaxCaptureRate() / 2, true, false);
            visualizer.setEnabled(true);
        } catch (Throwable t) {
            visualizer = null; // device denies audio capture; skipper stays inactive
        }
    }

    private void detachVisualizer() {
        try {
            if (visualizer != null) {
                visualizer.setEnabled(false);
                visualizer.release();
            }
        } catch (Throwable ignored) { }
        visualizer = null;
        lastWavePeak = 128;
    }

    private void maybeSkipSilence() {
        if (!skipSilence || player == null || !prepared || visualizer == null) return;
        long d = durationMs();
        long pos = positionMs();
        if (d <= 0 || pos > d - 3000) return;
        if (lastWavePeak < 6) {
            silentTicks++;
            if (silentTicks >= 2) {
                try { player.seekTo((int) (pos + 800)); } catch (Exception ignored) { }
                silentTicks = 0;
            }
        } else {
            silentTicks = 0;
        }
    }

    // ---------------------------------------------------------------- crossfade

    /** Manual DJ-style crossfade into the next track. */
    void crossfadeNext() {
        if (queue.isEmpty()) return;
        if (player == null || !prepared) { next(); return; }
        Integer ni = nextIndexForCompletion();
        beginCrossfade(ni == null ? (index + 1) % queue.size() : ni, 1400);
    }

    boolean isFading() { return fading; }

    // ---------------------------------------------------------------- equalizer

    private void attachFx(int audioSession) {
        if (audioSession != 0 && audioSession == attachedAudioSessionId && equalizer != null) {
            if (prefs.skipSilence() && visualizer == null) attachVisualizer(audioSession);
            applyEqSettings();
            return;
        }
        releaseFx();
        attachedAudioSessionId = audioSession;
        try { equalizer = new Equalizer(0, audioSession); } catch (Exception ignored) { }
        try { bassBoost = new BassBoost(0, audioSession); } catch (Exception ignored) { }
        try { reverb = new PresetReverb(0, audioSession); } catch (Exception ignored) { }
        try { virtualizer = new Virtualizer(0, audioSession); } catch (Exception ignored) { }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                loudnessEnhancer = new LoudnessEnhancer(audioSession);
            }
        } catch (Exception ignored) { }
        if (prefs.skipSilence()) attachVisualizer(audioSession);
        applyEqSettings();
    }

    private void releaseFx() {
        try { if (equalizer != null) equalizer.release(); } catch (Exception ignored) { }
        try { if (bassBoost != null) bassBoost.release(); } catch (Exception ignored) { }
        try { if (reverb != null) reverb.release(); } catch (Exception ignored) { }
        try { if (virtualizer != null) virtualizer.release(); } catch (Exception ignored) { }
        try { if (loudnessEnhancer != null) loudnessEnhancer.release(); } catch (Exception ignored) { }
        detachVisualizer();
        equalizer = null;
        bassBoost = null;
        reverb = null;
        virtualizer = null;
        loudnessEnhancer = null;
        attachedAudioSessionId = 0;
    }

    void applyEqSettings() {
        try {
            if (equalizer != null) {
                equalizer.setEnabled(prefs.eqEnabled());
                String[] parts = prefs.eqLevels().split(",");
                short bands = equalizer.getNumberOfBands();
                short[] range = equalizer.getBandLevelRange(); // millibels

                // preamp lifts or cuts the whole curve, the tone knobs tilt the ends of it
                float preamp = prefs.eqPreamp();
                int bassKnob = prefs.eqBass();
                int trebleKnob = prefs.eqTreble();
                for (int i = 0; i < bands && i < parts.length; i++) {
                    float db = Float.parseFloat(parts[i].trim());
                    float tilt = 0f;
                    if (bands > 1) {
                        float pos = (float) i / (bands - 1);          // 0 = lowest band
                        tilt = (bassKnob / 100f * 6f) * (1f - pos)
                             + (trebleKnob / 100f * 6f) * pos;
                    }
                    short mb = (short) ((db + preamp + tilt) * 100);
                    mb = (short) Math.max(range[0], Math.min(range[1], mb));
                    equalizer.setBandLevel((short) i, mb);
                }
            }
            if (bassBoost != null) {
                int strength = Math.max(prefs.bassBoost(), prefs.eqBass());
                bassBoost.setEnabled(strength > 0);
                bassBoost.setStrength((short) Math.min(1000, strength * 10));
            }
            if (virtualizer != null) {
                int virt = prefs.eqVirtualizer();
                virtualizer.setEnabled(virt > 0);
                virtualizer.setStrength((short) Math.min(1000, virt * 10));
            }
            if (loudnessEnhancer != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                int loudPct = prefs.eqLoudnessGain();
                boolean limitOn = prefs.eqLimit();
                boolean active = limitOn || loudPct > 0;
                int targetMb = Math.round(loudPct * 12f);
                if (limitOn && targetMb < 250) targetMb = 250;
                loudnessEnhancer.setTargetGain(active ? targetMb : 0);
                loudnessEnhancer.setEnabled(active);
            }
            float rgNow = scrubMuted ? 0f : replayGainScale();
            targetVolume = rgNow;
            if (player != null && prepared && !fading && !scrubMuted && !closingApp && !isCurrentOnline() && !isSoftStarting) {
                applyBalancedVolume(player, rgNow);
            }
        } catch (Exception ignored) { }
    }

    /** Band count the device actually exposes (5 on nearly every phone). */
    int eqBandCount() {
        if (equalizer == null) return 5;
        try { return Math.max(1, equalizer.getNumberOfBands()); }
        catch (Exception e) { return 5; }
    }

    /** Centre frequencies in Hz for the live curve, straight from the effect. */
    int[] eqBandFreqs() {
        int n = eqBandCount();
        int[] out = new int[n];
        if (equalizer == null) {
            int[] fb = {60, 230, 910, 3600, 14000};
            for (int i = 0; i < n && i < fb.length; i++) out[i] = fb[i];
            return out;
        }
        try {
            for (int i = 0; i < n; i++) out[i] = equalizer.getCenterFreq((short) i) / 1000;
        } catch (Exception e) {
            int[] fb = {60, 230, 910, 3600, 14000};
            for (int i = 0; i < n && i < fb.length; i++) out[i] = fb[i];
        }
        return out;
    }

    /** dB range the device accepts, e.g. {-1500, 1500}. */
    int[] eqLevelRangeMb() {
        if (equalizer == null) return new int[]{-1200, 1200};
        try { return new int[]{equalizer.getBandLevelRange()[0], equalizer.getBandLevelRange()[1]}; }
        catch (Exception e) { return new int[]{-1200, 1200}; }
    }

    boolean eqAttached() { return equalizer != null; }

    int[] eqBandLevelsDb() {
        if (equalizer == null) return new int[]{0, 0, 0, 0, 0};
        try {
            short bands = equalizer.getNumberOfBands();
            int[] out = new int[Math.max(5, bands)];
            for (int i = 0; i < bands; i++) {
                out[i] = Math.round(equalizer.getBandLevel((short) i) / 100f);
            }
            return out;
        } catch (Exception e) {
            return new int[]{0, 0, 0, 0, 0};
        }
    }

    String[] eqBandLabels() {
        String[] fallback = {"60 Hz", "240 Hz", "1 kHz", "4 kHz", "16 kHz"};
        if (equalizer == null) return fallback;
        try {
            short bands = equalizer.getNumberOfBands();
            String[] out = new String[bands];
            for (int i = 0; i < bands; i++) {
                int mhz = equalizer.getCenterFreq((short) i) / 1000;
                out[i] = mhz >= 1000 ? (mhz / 1000) + " kHz" : mhz + " Hz";
            }
            return out;
        } catch (Exception e) {
            return fallback;
        }
    }

    // ---------------------------------------------------------------- sleep timer

    void setSleepTimer(long minutes) {
        handler.removeCallbacks(sleepTicker);
        if (minutes <= 0) {
            sleepEndAt = 0;
            restartVolume();
            if (listener != null) listener.onSleepTimerChanged(0);
            return;
        }
        sleepEndAt = System.currentTimeMillis() + minutes * 60_000L;
        handler.post(sleepTicker);
        restartVolume();
        if (listener != null) listener.onSleepTimerChanged(sleepEndAt);
    }

    void setSleepAfterTrack(boolean on) {
        handler.removeCallbacks(sleepTicker);
        sleepEndAt = on ? -1 : 0;
        if (on) {
            restartVolume();
            if (listener != null) listener.onSleepTimerChanged(-1);
        } else {
            if (listener != null) listener.onSleepTimerChanged(0);
        }
    }

    private void restartVolume() {
        float rg = scrubMuted ? 0f : replayGainScale();
        targetVolume = rg;
        if (isCurrentOnline()) {
            WebAudioEngine.setVolume(rg);
        } else if (player != null && prepared && !isSoftStarting) {
            try { player.setVolume(rg, rg); } catch (Exception ignored) { }
        }
    }

    // ---------------------------------------------------------------- internals

    private void rebuildShuffleOrder() {
        shuffleOrder.clear();
        for (int i = 0; i < queue.size(); i++) shuffleOrder.add(i);
        Collections.shuffle(shuffleOrder, new Random(System.nanoTime()));
        shuffleCursor = -1;
    }

    private void syncShuffleCursor() {
        if (shuffle) {
            int pos = shuffleOrder.indexOf(index);
            if (pos >= 0) shuffleCursor = pos;
        }
    }

    private void announceTrack(Track t) {
        if (session == null || t == null) return;
        pushSessionState();
        long dur = durationMs();
        MediaMetadata.Builder b = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, t.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, t.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, t.album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION,
                        Math.max(0, dur > 0 ? dur : t.durationMs));
        if (t.artworkUri != null) {
            b.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, t.artworkUri.toString());
        } else if (t.artworkUrl != null && !t.artworkUrl.isEmpty()) {
            b.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, t.artworkUrl);
        }
        if (art != null && !art.isRecycled()) {
            b.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        }
        session.setMetadata(b.build());
        loadArtForNotification(t);
    }

    private boolean isCurrentTrackLiked() {
        Track cur = current();
        if (cur == null) return false;
        if (cur.isOnline || (cur.videoId != null && !cur.videoId.isEmpty())) {
            return Playlists.isOnlineLiked(this, cur);
        }
        return MainActivity.likedSet(this).contains(cur.key());
    }

    private void toggleCurrentTrackLike() {
        Track cur = current();
        if (cur == null) return;
        if (cur.isOnline || (cur.videoId != null && !cur.videoId.isEmpty())) {
            Playlists.toggleOnlineLike(this, cur);
            if (Playlists.isOnlineLiked(this, cur) && prefs != null) {
                prefs.recordOnlineTrackAffinity(cur, Prefs.LANG_LIKE_WEIGHT);
            }
        } else {
            java.util.HashSet<String> set = MainActivity.likedSet(this);
            String key = cur.key();
            if (!set.remove(key)) set.add(key);
            StringBuilder b = new StringBuilder();
            for (String k : set) { if (b.length() > 0) b.append('\n'); b.append(k); }
            getSharedPreferences("pulset", MODE_PRIVATE).edit()
                    .putString("liked", b.toString()).apply();
        }
        pushSessionState();
        updateNotification();
        if (listener != null) listener.onLikeChanged();
    }

    void onTrackLikeUpdated() {
        pushSessionState();
        updateNotification();
    }

    private void pushSessionState() {
        if (session == null) return;
        boolean isPlay = isCurrentlyPlaying();
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO
                | PlaybackState.ACTION_STOP;
        int state = isPlay ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        PlaybackState.Builder stateBuilder = new PlaybackState.Builder()
                .setActions(actions)
                .setState(state, positionMs(), isPlay ? speed : 0f);
        boolean liked = isCurrentTrackLiked();
        PlaybackState.CustomAction likeAction = new PlaybackState.CustomAction.Builder(
                ACTION_TOGGLE_LIKE,
                "Like",
                liked ? R.drawable.ic_heart_filled : R.drawable.ic_heart_outline
        ).build();
        PlaybackState.CustomAction closeAction = new PlaybackState.CustomAction.Builder(
                ACTION_CLOSE_APP,
                "Close",
                R.drawable.ic_close
        ).build();
        // 1st slot (left of controls): Like; 2nd slot (far right next to Next): Close
        stateBuilder.addCustomAction(likeAction);
        stateBuilder.addCustomAction(closeAction);
        session.setPlaybackState(stateBuilder.build());
    }

    private void abandonLocalAudioFocus() {
        resumeAfterFocusLoss = false;
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (focusRequest != null) audioManager.abandonAudioFocusRequest(focusRequest);
            } else {
                audioManager.abandonAudioFocus(this::onFocusChange);
            }
        } catch (Exception ignored) { }
    }

    private void requestFocusAnd(Runnable run) {
        if (isCurrentOnline() || audioManager == null) { run.run(); return; }
        int res;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (focusRequest == null) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setOnAudioFocusChangeListener(this::onFocusChange)
                        .setAcceptsDelayedFocusGain(true)
                        .setWillPauseWhenDucked(false)
                        .build();
            }
            res = audioManager.requestAudioFocus(focusRequest);
        } else {
            res = audioManager.requestAudioFocus(this::onFocusChange,
                    AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        if (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            run.run();
        } else if (res == AudioManager.AUDIOFOCUS_REQUEST_DELAYED) {
            resumeAfterFocusLoss = true;
        }
    }

    private void onFocusChange(int change) {
        if (isCurrentOnline()) return;
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS:
                if (playing) { resumeAfterFocusLoss = true; pause(); }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                if (playing) { resumeAfterFocusLoss = true; pause(); }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                targetVolume = 0.25f;
                if (isCurrentOnline()) WebAudioEngine.setVolume(0.25f);
                else if (player != null && prepared && !isSoftStarting) player.setVolume(0.25f, 0.25f);
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                float rg = scrubMuted ? 0f : replayGainScale();
                targetVolume = rg;
                if (isCurrentOnline()) WebAudioEngine.setVolume(rg);
                else if (player != null && prepared && !isSoftStarting) player.setVolume(rg, rg);
                if (resumeAfterFocusLoss) { resumeAfterFocusLoss = false; play(); }
                break;
        }
    }

    private void releasePlayer() {
        handler.removeCallbacks(ticker);
        isSoftStarting = false;
        if (player != null) {
            try { player.reset(); } catch (Exception ignored) { }
            try { player.release(); } catch (Exception ignored) { }
            player = null;
        }
        playing = false;
        prepared = false;
    }

    // ---------------------------------------------------------------- notification

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                "playback", "Playback", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);
    }

    private PendingIntent actionPI(String action) {
        Intent i = new Intent(this, PlayerService.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, action.hashCode(), i, flags);
    }

    /**
     * Notification / lock-screen artwork.
     *
     * Off the main thread, on the shared decode worker, and tagged with the
     * track it belongs to: skipping tracks quickly used to let an older
     * decode finish last and overwrite the newer cover.
     */
    private void loadArtForNotification(Track t) {
        art = null;
        if (t == null) { updateNotification(); return; }
        final Track track = t;
        final String wanted = t.key();
        decodePool.execute(() -> {
            try {
                // same embedded-bytes source as the player screen, sampled to
                // a notification-sized 512px square
                Bitmap bmp = AlbumArtHelper.thumbLarge(this, track, 512);
                if (bmp != null) {
                    int s = Math.min(bmp.getWidth(), bmp.getHeight());
                    Bitmap sq = Bitmap.createBitmap(bmp,
                            (bmp.getWidth() - s) / 2, (bmp.getHeight() - s) / 2, s, s);
                    art = Bitmap.createScaledBitmap(sq, 512, 512, true);
                }
            } catch (Exception ignored) { }
            handler.post(() -> {
                // a stale decode must not paint over the cover of the track
                // that replaced it
                Track now = current();
                if (now == null || !wanted.equals(now.key())) return;
                if (session != null && art != null && !art.isRecycled()) {
                    long dur = durationMs();
                    MediaMetadata.Builder mb = new MediaMetadata.Builder()
                            .putString(MediaMetadata.METADATA_KEY_TITLE, now.title)
                            .putString(MediaMetadata.METADATA_KEY_ARTIST, now.artist)
                            .putString(MediaMetadata.METADATA_KEY_ALBUM, now.album)
                            .putLong(MediaMetadata.METADATA_KEY_DURATION,
                                    Math.max(0, dur > 0 ? dur : now.durationMs))
                            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
                    session.setMetadata(mb.build());
                }
                updateNotification();
            });
        });
    }

    private void updateNotification() {
        Track t = current();
        boolean activePlaying = isCurrentlyPlaying();
        String title = t == null ? "PulseT" : t.title;
        String text = t == null ? "Nothing playing" : t.artist;

        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) piFlags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent content = PendingIntent.getActivity(this, 0, open, piFlags);

        Notification.MediaStyle style = new Notification.MediaStyle()
                .setShowActionsInCompactView(0, 1, 2);
        if (session != null) style.setMediaSession(session.getSessionToken());

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, "playback");
        } else {
            b = new Notification.Builder(this);
        }
        b.setSmallIcon(R.drawable.ic_stat_logo)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(content)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setShowWhen(false)
                .setOnlyAlertOnce(true)
                .setOngoing(activePlaying)
                .setDeleteIntent(actionPI(ACTION_STOP))
                .setStyle(style);
        if (art != null) b.setLargeIcon(art);
        b.addAction(new Notification.Action.Builder(R.drawable.ic_stat_prev, "Previous",
                actionPI(ACTION_PREV)).build());
        b.addAction(new Notification.Action.Builder(
                activePlaying ? R.drawable.ic_stat_pause : R.drawable.ic_stat_play,
                activePlaying ? "Pause" : "Play",
                actionPI(ACTION_TOGGLE)).build());
        b.addAction(new Notification.Action.Builder(R.drawable.ic_stat_next, "Next",
                actionPI(ACTION_NEXT)).build());
        b.addAction(new Notification.Action.Builder(R.drawable.ic_close, "Close",
                actionPI(ACTION_CLOSE)).build());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(1, b.build());
        }
    }

    // ---------------------------------------------------------------- persistence

    private void savePosition(Track t, long pos) {
        if (t == null || prefs == null) return;
        prefs.savePosition(t.key(), pos);
    }

    /**
     * Rebuilds the queue from the saved URI list. Each URI goes through
     * Track.fromUri so album, artist and artwork come back with it — a queue of
     * bare URIs is what made the browser show "Unknown album / Unknown artist".
     */
    private void restoreQueue() {
        String saved = prefs.queue();
        if (saved == null || saved.isEmpty()) return;
        queue.clear();
        for (String line : saved.split("\n")) {
            if (line.trim().isEmpty()) continue;
            Uri u = Uri.parse(line.trim());
            if (u == null) continue;
            queue.add(Track.fromUri(this, u));
        }
        index = Math.max(0, Math.min(prefs.index(), queue.size() - 1));
        pendingSeek = Math.max(0, prefs.position());
    }

    private void save() {
        if (prefs == null) return;
        StringBuilder q = new StringBuilder();
        for (int i = 0; i < queue.size(); i++) {
            if (i > 0) q.append('\n');
            Track item = queue.get(i);
            if (item.uri != null) q.append(item.uri.toString());
            else if (item.streamUrl != null && !item.streamUrl.isEmpty()) q.append(item.streamUrl);
            else if (item.isOnline && !item.videoId.isEmpty()) {
                q.append("pulset://online/").append(item.videoId);
            }
        }
        prefs.saveState(q.toString(), "", Math.max(index, 0), positionMs(), shuffle, repeat);
        savePosition(current(), positionMs());
    }
}
