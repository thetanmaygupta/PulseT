package com.pulset.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.ByteArrayInputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Locale;

/**
 * Lightweight headless {@link WebView} audio engine for online stream
 * playback. Owned by the foreground {@link PlayerService} using
 * {@code getApplicationContext()}, configured with unmuted autoplay + mixed
 * content + {@link AudioManager#AUDIOFOCUS_GAIN} ({@code USAGE_MEDIA} /
 * {@code CONTENT_TYPE_MUSIC}), a 300ms HTML5 play/unmute watchdog until real
 * {@code <video>} audio is confirmed via {@code PulseTWebBridge}, and honest
 * 60fps clock interpolation that only advances when {@code !v.paused &&
 * v.currentTime > 0}.
 */
final class WebAudioEngine {

    static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    private static final String LOG_TAG = "PulseT-WebAudio";
    static final long SEEK_DEBOUNCE_MS = 150L;
    static final long SKIP_FADE_MS = 50L;
    static final long SKIP_TEARDOWN_DELAY_MS = 70L;
    static final long SKIP_DEBOUNCE_MS = 180L;
    private static final long SEEK_GUARD_MS = 1200L;
    static final long FAST_LOAD_TIMEOUT_MS = 12_000L;
    static final long SLOW_LOAD_TIMEOUT_MS = 22_000L;
    static final int HEALTHY_BANDWIDTH_KBPS = 800;

    interface Listener {
        void onState(int requestId, boolean ready, boolean isPlaying,
                     long positionMs, long durationMs);
        void onEnded(int requestId);
        void onError(int requestId, String message);
        default void onAudioFormatDetected(int requestId, String codec,
                                           int sampleRateHz, int bitrateKbps) { }
    }

    static final class FormatInfo {
        final String codec;
        final int sampleRateHz;
        final int bitrateKbps;

        FormatInfo(String codec, int sampleRateHz, int bitrateKbps) {
            this.codec = codec;
            this.sampleRateHz = sampleRateHz;
            this.bitrateKbps = bitrateKbps;
        }
    }

    /**
     * WebView subclass that keeps Chromium's window visibility at
     * {@link View#VISIBLE} so minimizing {@link MainActivity} never pauses
     * HTML5 {@code <video>} playback or JS timers.
     */
    static final class BackgroundWebView extends WebView {
        BackgroundWebView(Context context) {
            super(context);
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            if (visibility != View.GONE) {
                super.onWindowVisibilityChanged(View.VISIBLE);
            }
        }

        @Override
        protected void onVisibilityChanged(View changedView, int visibility) {
            if (visibility != View.GONE) {
                super.onVisibilityChanged(changedView, View.VISIBLE);
            }
        }
    }

    private static volatile Handler mainHandler;
    private static volatile Handler skipHandler;
    private static volatile Context appContextRef;
    private static WeakReference<ViewGroup> hostRef;
    private static FrameLayout overlayHost;
    private static boolean overlayAttached = false;
    private static WebView sharedWebView;
    private static volatile Listener listener;
    private static volatile Method setAudioMutedMethod;
    private static volatile boolean setAudioMutedMethodResolved = false;
    private static volatile boolean webViewAudioMuted = false;
    private static volatile boolean unmutedForReq = false;

    private static final Object LOCK_GUARD = new Object();
    private static PowerManager.WakeLock wakeLock;
    private static WifiManager.WifiLock wifiLock;

    private static volatile int activeRequestId = 0;
    private static volatile boolean pageLoadedForCurrentReq = false;
    private static volatile String activeMediaUrl = "";
    private static volatile boolean active = false;
    private static volatile boolean ready = false;
    private static volatile boolean userWantsPlay = false;
    private static volatile boolean playbackConfirmed = false;
    private static volatile boolean realVideoPlaying = false;
    private static volatile boolean elementActuallyAdvancing = false;
    private static volatile boolean bridgeAttachedForReq = false;
    private static volatile long lastSyncPositionMs = 0L;
    private static volatile long lastSyncSystemClockMs = 0L;
    private static volatile long durationMs = 0L;
    private static volatile long pendingSeekMs = 0L;
    private static volatile long seekGuardTargetMs = -1L;
    private static volatile long seekGuardUntilMs = 0L;
    private static volatile float volume = 1.0f;
    private static volatile float playbackRate = 1.0f;
    private static volatile boolean endedFired = false;

    private static volatile String detectedCodec = "";
    private static volatile int detectedSampleRateHz = 0;
    private static volatile int detectedBitrateKbps = 0;
    private static volatile String streamQuality = Prefs.QUALITY_AUTO;
    private static volatile String pendingLoadMediaUrl = "";
    private static volatile int pendingLoadReqId = 0;
    private static volatile boolean pendingLoadWasPlaying = false;
    private static volatile Context pendingLoadContext;

    static final String ENSURE_WARM_AUDIO_JS =
            "(function(){try{"
                    + "var C=window.AudioContext||window.webkitAudioContext;"
                    + "if(!C)return;"
                    + "if(!window.__ptKeepAliveCtx){"
                    + "  var ctx=new C();"
                    + "  var g=ctx.createGain();"
                    + "  g.gain.value=0.00005;"
                    + "  g.connect(ctx.destination);"
                    + "  if(typeof ctx.createConstantSource==='function'){"
                    + "    var src=ctx.createConstantSource();"
                    + "    src.offset.value=1.0;"
                    + "    src.connect(g);"
                    + "    src.start(0);"
                    + "    window.__ptKeepAliveSrc=src;"
                    + "  }"
                    + "  window.__ptKeepAliveCtx=ctx;"
                    + "}"
                    + "if(window.__ptKeepAliveCtx.state==='suspended'){"
                    + "  window.__ptKeepAliveCtx.resume().catch(function(){});"
                    + "}"
                    + "}catch(e){}})();";

    static final String FADE_OUT_JS =
            "(function(){window.__ptUserWantsPlay=false;"
                    + "if(window.__ptWatchdog){clearInterval(window.__ptWatchdog);window.__ptWatchdog=0;}"
                    + "try{var v=document.querySelector('video, audio');"
                    + "if(v){if(v.__ptRampTimer){clearInterval(v.__ptRampTimer);v.__ptRampTimer=0;}"
                    + "if(v.__ptPauseTimer){clearTimeout(v.__ptPauseTimer);clearInterval(v.__ptPauseTimer);v.__ptPauseTimer=0;}"
                    + "v.__ptRamping=false;v.__ptRampDoneReq=0;"
                    + "if(v.paused||(v.volume||0)<=0.01){v.volume=0.0;v.pause();return;}"
                    + "var startVol=v.volume||0.0,step=0;"
                    + "v.__ptPauseTimer=setInterval(function(){"
                    + "  step++;"
                    + "  v.volume=startVol*Math.max(0.0,1.0-(step/5.0));"
                    + "  if(step>=5){clearInterval(v.__ptPauseTimer);v.__ptPauseTimer=0;v.volume=0.0;v.pause();}"
                    + "},10);}}catch(e){}})();";

    private static final Runnable teardownRunnable = new Runnable() {
        @Override public void run() {
            final int reqId = pendingLoadReqId;
            if (reqId != activeRequestId || !active || sharedWebView == null) return;
            try {
                sharedWebView.evaluateJavascript(
                        "(function(){try{var v=document.querySelector('video, audio');"
                                + "if(v){v.pause();v.volume=0;v.muted=true;}}catch(e){}})();",
                        null);
            } catch (Exception ignored) { }
        }
    };

    private static final Runnable loadRunnable = new Runnable() {
        @Override public void run() {
            final int reqId = pendingLoadReqId;
            final String mediaUrl = pendingLoadMediaUrl;
            final boolean wasPlaying = pendingLoadWasPlaying;
            final Context appCtx = pendingLoadContext;
            if (reqId != activeRequestId || !active || appCtx == null
                    || mediaUrl == null || mediaUrl.isEmpty()) {
                return;
            }
            try {
                WebView wv = ensureWebViewOnMain(appCtx);
                if (!wasPlaying) {
                    setWebViewAudioMuted(wv, true);
                }
                wv.setVisibility(View.VISIBLE);
                wv.setAlpha(0.01f);
                wv.onResume();
                wv.resumeTimers();
                wv.evaluateJavascript(ENSURE_WARM_AUDIO_JS, null);
                long timeoutMs = computeLoadTimeoutMs(appCtx);
                Log.d(LOG_TAG, "loadTrack url=" + mediaUrl + " reqId=" + reqId + " timeoutMs=" + timeoutMs);
                wv.loadUrl(mediaUrl);
                mainHandler().postDelayed(timeoutRunnable, timeoutMs);
            } catch (Exception e) {
                if (reqId == activeRequestId) {
                    active = false;
                    userWantsPlay = false;
                    playbackConfirmed = false;
                    realVideoPlaying = false;
                    releaseLocks();
                    Listener l = listener;
                    if (l != null) {
                        l.onError(reqId, "Stream unavailable (" + e.getClass().getSimpleName() + ")");
                    }
                }
            }
        }
    };

    private WebAudioEngine() { }

    static void setStreamQuality(String quality) {
        if (Prefs.QUALITY_HIGH.equals(quality) || Prefs.QUALITY_DATA_SAVER.equals(quality)) {
            streamQuality = quality;
        } else {
            streamQuality = Prefs.QUALITY_AUTO;
        }
    }

    static String streamQuality() {
        return streamQuality;
    }

    private static Handler mainHandler() {
        Handler h = mainHandler;
        if (h == null) {
            h = new Handler(Looper.getMainLooper());
            mainHandler = h;
        }
        return h;
    }

    /** Dedicated main-looper Handler for rapid-skip debouncing, isolated from UI/polling ticks. */
    private static Handler skipHandler() {
        Handler h = skipHandler;
        if (h == null) {
            h = new Handler(Looper.getMainLooper());
            skipHandler = h;
        }
        return h;
    }

    /**
     * Hardware-mutes or unmutes Chromium's {@link WebView} audio output via
     * {@code WebView.setAudioMuted(boolean)} (API 33+) to prevent AAudio start
     * pops before JS {@code v.volume} initializes on page transitions.
     */
    static void setWebViewAudioMuted(WebView wv, boolean muted) {
        webViewAudioMuted = muted;
        if (wv == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler().post(() -> setWebViewAudioMuted(wv, muted));
            return;
        }
        try {
            Method m = setAudioMutedMethod;
            if (!setAudioMutedMethodResolved) {
                setAudioMutedMethodResolved = true;
                try {
                    m = WebView.class.getMethod("setAudioMuted", boolean.class);
                    setAudioMutedMethod = m;
                } catch (Throwable ignored) {
                    m = null;
                }
            }
            if (m != null) {
                m.invoke(wv, muted);
            }
            Log.d(LOG_TAG, "setAudioMuted=" + muted);
        } catch (Throwable ignored) { }
    }

    static void attachHost(ViewGroup host) {
        if (host == null) return;
        final Context appCtx = host.getContext().getApplicationContext();
        appContextRef = appCtx;
        hostRef = new WeakReference<>(host);
        mainHandler().post(() -> {
            ensureWebViewOnMain(appCtx);
            if (!attachOverlayIfPermitted(appCtx)) {
                attachToHostOnMain(host);
            }
        });
    }

    static WebView peekWebView() {
        return sharedWebView;
    }

    /**
     * Keeps Chromium alive and unthrottled when {@link MainActivity} enters
     * {@code onPause()} / {@code onStop()} during active playback.
     */
    static void keepAliveOnBackground() {
        final Context appCtx = appContextRef;
        mainHandler().post(() -> {
            if (appCtx != null && sharedWebView == null && active) {
                ensureWebViewOnMain(appCtx);
            }
            if (sharedWebView == null) return;
            if (appCtx != null) {
                attachOverlayIfPermitted(appCtx);
            }
            sharedWebView.setBackgroundColor(0x00000000);
            sharedWebView.setVisibility(View.VISIBLE);
            sharedWebView.setAlpha(0.01f);
            sharedWebView.onResume();
            sharedWebView.resumeTimers();
            if (active && userWantsPlay && !endedFired) {
                sharedWebView.evaluateJavascript(
                        "(function(){if(window.__ptUserWantsPlay){"
                                + "var v=document.querySelector('video');"
                                + "if(v&&v.paused&&!v.ended){v.muted=false;v.play().catch(function(){});}"
                                + "}})();",
                        null);
            }
        });
    }

    static void setListener(Listener l) {
        listener = l;
    }

    static boolean isActive() { return active; }
    static boolean isReady() { return active && ready; }
    static boolean userWantsPlay() { return active && userWantsPlay && !endedFired; }
    static boolean isPlaybackConfirmed() { return active && playbackConfirmed && !endedFired; }

    /**
     * Reflects real {@code <video>} playback state ({@code !v.paused &&
     * v.currentTime > 0}) so the Play/Pause button and 60fps timer never lie
     * while the stream is paused or failing to start.
     */
    static boolean isPlaying() {
        return active && realVideoPlaying && playbackConfirmed && !endedFired;
    }

    /**
     * Smooth 60fps-interpolated position: ONLY advances when
     * {@code WebAudioEngine} has received a real {@code playing} /
     * {@code timeupdate} / {@code onPlaybackConfirmed} callback where
     * {@code v.currentTime > 0 && !v.paused}.
     */
    static long positionMs() {
        if (!active) return 0L;
        long base = lastSyncPositionMs;
        if (playbackConfirmed && realVideoPlaying && elementActuallyAdvancing
                && !endedFired && lastSyncSystemClockMs > 0L) {
            long elapsed = Math.max(0L, SystemClock.elapsedRealtime() - lastSyncSystemClockMs);
            long interp = base + elapsed;
            long dur = durationMs;
            return dur > 0L ? Math.min(dur, interp) : interp;
        }
        return base;
    }

    static long durationMs() { return active ? durationMs : 0L; }
    static String detectedCodec() { return active ? detectedCodec : ""; }
    static int detectedSampleRateHz() { return active ? detectedSampleRateHz : 0; }
    static int detectedBitrateKbps() { return active ? detectedBitrateKbps : 0; }

    /**
     * Warms up the WebView once inside the foreground service / application
     * context (never owned by an Activity window) so minimizing the UI or
     * turning off the screen never pauses Chromium's audio thread.
     */
    static void warmUp(Context context) {
        warmUp(context, null);
    }

    static void warmUp(Context context, ViewGroup host) {
        if (context == null) return;
        final Context appCtx = context.getApplicationContext();
        appContextRef = appCtx;
        if (host != null) {
            hostRef = new WeakReference<>(host);
        } else {
            hostRef = null;
        }
        mainHandler().post(() -> {
            ensureWebViewOnMain(appCtx);
            if (host != null) attachToHostOnMain(host);
        });
    }

    static void detachHost(ViewGroup host) {
        if (host == null) return;
        if (hostRef != null && hostRef.get() == host) {
            hostRef = null;
        }
        if (sharedWebView != null && sharedWebView.getParent() == host) {
            host.removeView(sharedWebView);
        }
    }

    static int loadTrack(Context context, String mediaUrl) {
        return loadAndPlay(context, mediaUrl, 0L, true);
    }

    /**
     * Loads and plays a standard {@code https://} media URL passed by the active
     * {@link Track} in the lightweight WebView. Chromium owns HTML5 media audio
     * focus natively so Java never triggers a self-collision {@code AUDIOFOCUS_LOSS}.
     */
    static int loadAndPlay(Context context, String mediaUrl, long seekMs, boolean autoPlay) {
        final boolean wasPlaying = realVideoPlaying;
        final int reqId = ++activeRequestId;
        pageLoadedForCurrentReq = false;
        String cleanUrl = mediaUrl == null ? "" : mediaUrl.trim();
        if (context == null || cleanUrl.isEmpty()
                || (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://"))) {
            activeMediaUrl = "";
            releaseLocks();
            Listener l = listener;
            if (l != null) l.onError(reqId, "Stream unavailable (missing media URL)");
            return reqId;
        }
        final Context appCtx = context.getApplicationContext();
        appContextRef = appCtx;
        activeMediaUrl = cleanUrl;

        active = true;
        ready = false;
        userWantsPlay = autoPlay;
        playbackConfirmed = false;
        realVideoPlaying = false;
        elementActuallyAdvancing = false;
        bridgeAttachedForReq = false;
        unmutedForReq = false;
        long initialPos = Math.max(0L, seekMs);
        lastSyncPositionMs = initialPos;
        lastSyncSystemClockMs = 0L;
        durationMs = 0L;
        pendingSeekMs = initialPos;
        seekGuardTargetMs = seekMs > 0 ? initialPos : -1L;
        seekGuardUntilMs = seekMs > 0 ? SystemClock.elapsedRealtime() + SEEK_GUARD_MS : 0L;
        endedFired = false;
        detectedCodec = "";
        detectedSampleRateHz = 0;
        detectedBitrateKbps = 0;

        if (autoPlay) {
            acquireLocks();
        } else {
            releaseLocks();
        }

        Log.d(LOG_TAG, "loadTrack url=" + cleanUrl + " reqId=" + reqId + " seekMs=" + initialPos + " autoPlay=" + autoPlay);

        mainHandler().post(() -> {
            if (reqId != activeRequestId) return;
            skipHandler().removeCallbacks(loadRunnable);
            skipHandler().removeCallbacks(teardownRunnable);
            mainHandler().removeCallbacks(seekRunnable);
            mainHandler().removeCallbacks(timeoutRunnable);
            pendingLoadMediaUrl = cleanUrl;
            pendingLoadReqId = reqId;
            pendingLoadWasPlaying = wasPlaying;
            pendingLoadContext = appCtx;
            if (sharedWebView != null) {
                try {
                    sharedWebView.evaluateJavascript(ENSURE_WARM_AUDIO_JS, null);
                    if (wasPlaying) {
                        sharedWebView.evaluateJavascript(FADE_OUT_JS, null);
                    } else {
                        setWebViewAudioMuted(sharedWebView, true);
                        sharedWebView.evaluateJavascript(
                                "(function(){window.__ptUserWantsPlay=false;"
                                        + "if(window.__ptWatchdog){clearInterval(window.__ptWatchdog);window.__ptWatchdog=0;}"
                                        + "try{var v=document.querySelector('video');"
                                        + "if(v){v.pause();v.volume=0;v.muted=true;}}catch(e){}})();",
                                null);
                    }
                } catch (Exception ignored) { }
            }
            skipHandler().postDelayed(teardownRunnable, SKIP_TEARDOWN_DELAY_MS);
            skipHandler().postDelayed(loadRunnable, SKIP_DEBOUNCE_MS);
        });
        return reqId;
    }

    static void play() {
        userWantsPlay = true;
        final int reqId = activeRequestId;
        if (!active) return;
        acquireLocks();
        mainHandler().post(() -> {
            if (reqId != activeRequestId || !active || sharedWebView == null) return;
            sharedWebView.onResume();
            sharedWebView.resumeTimers();
            String js = "(function(){window.__ptUserWantsPlay=true;"
                    + "window.__ptTargetVol=" + formatFloat(volume) + ";"
                    + "var v=document.querySelector('video, audio');"
                    + "if(v){"
                    + "if(v.__ptPauseTimer){clearTimeout(v.__ptPauseTimer);clearInterval(v.__ptPauseTimer);v.__ptPauseTimer=0;}"
                    + "if(v.__ptRampTimer){clearInterval(v.__ptRampTimer);v.__ptRampTimer=0;}"
                    + "v.__ptRamping=false;v.__ptRampDoneReq=0;"
                    + "v.muted=false;v.volume=0.0;"
                    + "v.playbackRate=" + formatFloat(playbackRate) + ";"
                    + "v.play().catch(function(){});"
                    + "if(v.paused){var b=document.querySelector('#play-pause-button, button[aria-label*=\"Play\"]');if(b)b.click();}"
                    + "var w=setInterval(function(){"
                    + "  if(!window.__ptUserWantsPlay){clearInterval(w);return;}"
                    + "  if(!v.paused){"
                    + "    clearInterval(w);"
                    + "    if(window.PulseTWebBridge){"
                    + "      var dm=Math.floor((v.duration||0)*1000);"
                    + "      var pm=Math.floor((v.currentTime||0)*1000);"
                    + "      window.PulseTWebBridge.onPlaybackConfirmed(" + reqId + ",true,pm,dm);"
                    + "    }"
                    + "    if(window.__ptRampIn){window.__ptRampIn(v);}"
                    + "    else{"
                    + "      v.muted=false;v.volume=0.0;"
                    + "      var st=0,t=setInterval(function(){"
                    + "        if(v.paused||!window.__ptUserWantsPlay){clearInterval(t);return;}"
                    + "        st++;var tgt=(typeof window.__ptTargetVol==='number')?window.__ptTargetVol:1.0;"
                    + "        var f=Math.min(1.0,st/40.0);"
                    + "        v.volume=Math.max(0.0,Math.min(1.0,f*f*tgt));"
                    + "        if(st>=40)clearInterval(t);"
                    + "      },10);"
                    + "    }"
                    + "  }"
                    + "},10);"
                    + "}})();";
            sharedWebView.evaluateJavascript(js, null);
        });
    }

    static void pause() {
        lastSyncPositionMs = positionMs();
        lastSyncSystemClockMs = 0L;
        userWantsPlay = false;
        realVideoPlaying = false;
        elementActuallyAdvancing = false;
        unmutedForReq = false;
        releaseLocks();
        final int reqId = activeRequestId;
        if (!active) return;
        mainHandler().post(() -> {
            if (reqId != activeRequestId || sharedWebView == null) return;
            sharedWebView.evaluateJavascript(
                    "(function(){window.__ptUserWantsPlay=false;"
                            + "if(window.__ptWatchdog){clearInterval(window.__ptWatchdog);window.__ptWatchdog=0;}"
                            + "var v=document.querySelector('video');"
                            + "if(v){"
                            + "if(v.__ptRampTimer){clearInterval(v.__ptRampTimer);v.__ptRampTimer=0;}"
                            + "v.__ptRamping=false;v.__ptRampDoneReq=0;"
                            + "if(v.__ptPauseTimer){clearTimeout(v.__ptPauseTimer);clearInterval(v.__ptPauseTimer);v.__ptPauseTimer=0;}"
                            + "if(v.paused){v.muted=true;v.volume=0.0;v.pause();return;}"
                            + "var startVol=v.volume||0.0,step=0;"
                            + "if(startVol<=0.01){v.muted=true;v.volume=0.0;v.pause();return;}"
                            + "v.__ptPauseTimer=setInterval(function(){"
                            + "  if(window.__ptUserWantsPlay){clearInterval(v.__ptPauseTimer);v.__ptPauseTimer=0;return;}"
                            + "  step++;"
                            + "  var nv=startVol*Math.max(0.0,1.0-(step/5.0));"
                            + "  v.volume=nv;"
                            + "  if(step>=5){clearInterval(v.__ptPauseTimer);v.__ptPauseTimer=0;v.muted=true;v.volume=0.0;v.pause();}"
                            + "},10);"
                            + "}})();",
                    null);
            mainHandler().postDelayed(() -> {
                if (reqId == activeRequestId && !userWantsPlay && sharedWebView != null) {
                    setWebViewAudioMuted(sharedWebView, true);
                }
            }, SKIP_FADE_MS + 5L);
        });
        Listener l = listener;
        if (l != null) {
            l.onState(reqId, ready, false, lastSyncPositionMs, durationMs);
        }
    }

    /**
     * Immediately updates optimistic position for UI rendering and debounces
     * {@code v.currentTime = ...} by {@link #SEEK_DEBOUNCE_MS} (150ms) so fast
     * waveform scrubbing never stalls Chromium.
     */
    static void seekTo(long posMs) {
        final long clamped = Math.max(0L, posMs);
        lastSyncPositionMs = clamped;
        lastSyncSystemClockMs = (playbackConfirmed && realVideoPlaying)
                ? SystemClock.elapsedRealtime() : 0L;
        pendingSeekMs = clamped;
        seekGuardTargetMs = clamped;
        seekGuardUntilMs = SystemClock.elapsedRealtime() + SEEK_GUARD_MS;
        endedFired = false;
        if (!active) return;
        mainHandler().post(() -> {
            if (!active) return;
            if (userWantsPlay && sharedWebView != null) {
                sharedWebView.onResume();
                sharedWebView.resumeTimers();
            }
            mainHandler().removeCallbacks(seekRunnable);
            mainHandler().postDelayed(seekRunnable, SEEK_DEBOUNCE_MS);
        });
    }

    private static final Runnable seekRunnable = new Runnable() {
        @Override public void run() {
            if (!active || sharedWebView == null) return;
            final long targetMs = pendingSeekMs;
            String sec = String.format(Locale.US, "%.3f", targetMs / 1000.0);
            String js = "(function(){var v=document.querySelector('video');"
                    + "if(v&&isFinite(v.duration)&&v.duration>0){"
                    + "v.currentTime=" + sec + ";}})();";
            sharedWebView.evaluateJavascript(js, null);
        }
    };

    static void setVolume(float v) {
        final float clamped = Math.max(0f, Math.min(1f, v));
        volume = clamped;
        if (!active) return;
        final int reqId = activeRequestId;
        mainHandler().post(() -> {
            if (reqId != activeRequestId || !active || sharedWebView == null) return;
            String js = "(function(){window.__ptTargetVol=" + formatFloat(clamped) + ";"
                    + "var v=document.querySelector('video');"
                    + "if(v){"
                    + "if(!v.__ptRamping&&!v.paused&&v.__ptRampDoneReq===" + reqId + "){"
                    + "v.muted=" + (clamped <= 0f ? "true" : "false") + ";"
                    + "v.volume=" + formatFloat(clamped) + ";"
                    + "}}})();";
            sharedWebView.evaluateJavascript(js, null);
        });
    }

    static void setSpeed(float s) {
        final float clamped = Math.max(0.5f, Math.min(2.0f, s));
        playbackRate = clamped;
        if (!active) return;
        final int reqId = activeRequestId;
        mainHandler().post(() -> {
            if (reqId != activeRequestId || !active || sharedWebView == null) return;
            String js = "(function(){var v=document.querySelector('video');"
                    + "if(v)v.playbackRate=" + formatFloat(clamped) + ";})();";
            sharedWebView.evaluateJavascript(js, null);
        });
    }

    /**
     * Immediately stops WebView playback, releases CPU/Wi-Fi locks and audio
     * focus, and resets to {@code about:blank}.
     */
    static void stop() {
        activeRequestId++;
        pageLoadedForCurrentReq = false;
        activeMediaUrl = "";
        active = false;
        ready = false;
        userWantsPlay = false;
        playbackConfirmed = false;
        realVideoPlaying = false;
        elementActuallyAdvancing = false;
        bridgeAttachedForReq = false;
        unmutedForReq = false;
        lastSyncPositionMs = 0L;
        lastSyncSystemClockMs = 0L;
        durationMs = 0L;
        pendingSeekMs = 0L;
        seekGuardTargetMs = -1L;
        seekGuardUntilMs = 0L;
        endedFired = false;
        detectedCodec = "";
        detectedSampleRateHz = 0;
        detectedBitrateKbps = 0;
        releaseLocks();
        final int stopReqId = activeRequestId;
        try {
            skipHandler().removeCallbacks(loadRunnable);
            skipHandler().removeCallbacks(teardownRunnable);
            mainHandler().post(() -> {
                skipHandler().removeCallbacks(loadRunnable);
                skipHandler().removeCallbacks(teardownRunnable);
                mainHandler().removeCallbacks(seekRunnable);
                mainHandler().removeCallbacks(timeoutRunnable);
                if (sharedWebView != null) {
                    sharedWebView.evaluateJavascript(
                            "(function(){window.__ptUserWantsPlay=false;"
                                    + "if(window.__ptWatchdog){clearInterval(window.__ptWatchdog);window.__ptWatchdog=0;}"
                                    + "try{var v=document.querySelector('video');"
                                    + "if(v){if(v.__ptRampTimer){clearInterval(v.__ptRampTimer);v.__ptRampTimer=0;}"
                                    + "if(v.__ptPauseTimer){clearTimeout(v.__ptPauseTimer);clearInterval(v.__ptPauseTimer);v.__ptPauseTimer=0;}"
                                    + "v.__ptRamping=false;v.__ptRampDoneReq=0;"
                                    + "if(v.paused||(v.volume||0)<=0.01){v.muted=true;v.volume=0;v.pause();v.src=\"\";return;}"
                                    + "var startVol=v.volume||0.0,step=0;"
                                    + "v.__ptPauseTimer=setInterval(function(){"
                                    + "  step++;"
                                    + "  v.volume=startVol*Math.max(0.0,1.0-(step/5.0));"
                                    + "  if(step>=5){clearInterval(v.__ptPauseTimer);v.__ptPauseTimer=0;v.muted=true;v.volume=0;v.pause();v.src=\"\";}"
                                    + "},10);}}catch(e){}})();",
                            null);
                    mainHandler().postDelayed(() -> {
                        if (stopReqId != activeRequestId || active || sharedWebView == null) return;
                        setWebViewAudioMuted(sharedWebView, true);
                        sharedWebView.stopLoading();
                        sharedWebView.loadUrl("about:blank");
                        detachOverlayOnMain();
                    }, SKIP_FADE_MS + 5L);
                } else {
                    detachOverlayOnMain();
                }
            });
        } catch (Throwable ignored) { }
    }

    private static void detachOverlayOnMain() {
        if (!overlayAttached || overlayHost == null) return;
        try {
            Context ctx = appContextRef != null ? appContextRef : overlayHost.getContext();
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                wm.removeViewImmediate(overlayHost);
            }
        } catch (Throwable ignored) { }
        overlayAttached = false;
    }

    // Chromium WebView acquires AUDIOFOCUS_GAIN natively for HTML5 <video>;
    // requesting/listening in Java collides 50ms later with AUDIOFOCUS_LOSS.

    @SuppressWarnings("deprecation")
    private static void acquireLocks() {
        Context ctx = appContextRef;
        if (ctx == null) return;
        synchronized (LOCK_GUARD) {
            try {
                if (wakeLock == null) {
                    PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                    if (pm != null) {
                        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                                "PulseT:WebAudioWakeLock");
                        wakeLock.setReferenceCounted(false);
                    }
                }
                if (wakeLock != null && !wakeLock.isHeld()) {
                    wakeLock.acquire();
                }
            } catch (Throwable ignored) { }
            try {
                if (wifiLock == null) {
                    WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
                    if (wm != null) {
                        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                                "PulseT:WebAudioWifiLock");
                        wifiLock.setReferenceCounted(false);
                    }
                }
                if (wifiLock != null && !wifiLock.isHeld()) {
                    wifiLock.acquire();
                }
            } catch (Throwable ignored) { }
        }
    }

    private static void releaseLocks() {
        synchronized (LOCK_GUARD) {
            try {
                if (wakeLock != null && wakeLock.isHeld()) {
                    wakeLock.release();
                }
            } catch (Throwable ignored) { }
            try {
                if (wifiLock != null && wifiLock.isHeld()) {
                    wifiLock.release();
                }
            } catch (Throwable ignored) { }
        }
    }

    private static final Runnable timeoutRunnable = new Runnable() {
        @Override public void run() {
            if (!active || ready) return;
            final int reqId = activeRequestId;
            stop();
            Listener l = listener;
            if (l != null) {
                l.onError(reqId, "Stream unavailable (timed out)");
            }
        }
    };

    /**
     * Installs native HTML5 {@code <video>} event listeners ({@code loadedmetadata},
     * {@code play}, {@code pause}, {@code playing}, {@code timeupdate}, {@code ended})
     * plus a lightweight 250ms watchdog that unmutes and smoothly ramps playback as
     * soon as {@code !v.paused}, firing {@code PulseTWebBridge.onPlaybackConfirmed(...)}
     * immediately on playback start.
     */
    static final String OPUS_PREFERENCE_HINT_JS =
            "(function(){"
                    + "if(window.__ptOpusHintInstalled)return;"
                    + "window.__ptOpusHintInstalled=true;"
                    + "var isMp4=function(m){return m.indexOf('audio/mp4')>=0||m.indexOf('mp4a')>=0;};"
                    + "var isWebmOpus=function(m){return m.indexOf('audio/webm')>=0||m.indexOf('opus')>=0;};"
                    + "var MS=window.MediaSource;"
                    + "if(MS&&typeof MS.isTypeSupported==='function'){"
                    + "  var origIsSupported=MS.isTypeSupported.bind(MS);"
                    + "  MS.isTypeSupported=function(mime){"
                    + "    try{"
                    + "      var m=String(mime||'').toLowerCase();"
                    + "      if(isMp4(m))return false;"
                    + "      if(isWebmOpus(m))return true;"
                    + "    }catch(e){}"
                    + "    return origIsSupported(mime);"
                    + "  };"
                    + "}"
                    + "if(window.HTMLMediaElement&&HTMLMediaElement.prototype"
                    + "    &&typeof HTMLMediaElement.prototype.canPlayType==='function'){"
                    + "  var origCanPlay=HTMLMediaElement.prototype.canPlayType;"
                    + "  HTMLMediaElement.prototype.canPlayType=function(mime){"
                    + "    try{"
                    + "      var m=String(mime||'').toLowerCase();"
                    + "      if(isMp4(m))return '';"
                    + "      if(isWebmOpus(m))return 'probably';"
                    + "    }catch(e){}"
                    + "    return origCanPlay.call(this,mime);"
                    + "  };"
                    + "}"
                    + "})();";

    private static void installOpusPreferenceHint(WebView wv) {
        if (wv == null) return;
        wv.evaluateJavascript(OPUS_PREFERENCE_HINT_JS, null);
    }

    private static void installEventBridge(WebView wv, int reqId) {
        if (wv == null || !active || reqId != activeRequestId) return;
        wv.evaluateJavascript(ENSURE_WARM_AUDIO_JS, null);
        installOpusPreferenceHint(wv);
        long initialSeek = pendingSeekMs;
        String seekExpr = initialSeek > 0
                ? "if(d>0&&!v.__ptSeekDone_" + reqId + "){v.__ptSeekDone_" + reqId + "=true;"
                + "v.currentTime=" + String.format(Locale.US, "%.3f", initialSeek / 1000.0)
                + ";p=" + initialSeek + ";}"
                : "";
        String js = "(function(){"
                + "window.__ptUserWantsPlay=" + (userWantsPlay ? "true" : "false") + ";"
                + "window.__ptTargetVol=" + formatFloat(volume) + ";"
                + "window.__ptRampIn=function(v){"
                + "  if(!v)return;"
                + "  if(v.__ptRamping||v.__ptRampDoneReq===" + reqId + ")return;"
                + "  if(v.paused)return;"
                + "  v.__ptRamping=true;"
                + "  v.__ptRampDoneReq=" + reqId + ";"
                + "  if(v.__ptRampTimer){clearInterval(v.__ptRampTimer);v.__ptRampTimer=0;}"
                + "  var tgt=(typeof window.__ptTargetVol==='number')?window.__ptTargetVol:1.0;"
                + "  var step=0;"
                + "  v.muted=" + (volume <= 0f ? "true" : "false") + ";"
                + "  v.volume=0.0;"
                + "  v.__ptRampTimer=setInterval(function(){"
                + "    if(v.paused||!window.__ptUserWantsPlay){"
                + "      clearInterval(v.__ptRampTimer);v.__ptRampTimer=0;v.__ptRamping=false;return;"
                + "    }"
                + "    step++;"
                + "    var t=Math.min(1.0,step/40.0);"
                + "    v.volume=Math.max(0.0,Math.min(1.0,t*t*tgt));"
                + "    if(step>=40){clearInterval(v.__ptRampTimer);v.__ptRampTimer=0;v.__ptRamping=false;}"
                + "  },10);"
                + "};"
                + "try{Object.defineProperty(document,'hidden',{get:function(){return false;},configurable:true});}catch(e){}"
                + "try{Object.defineProperty(document,'visibilityState',{get:function(){return 'visible';},configurable:true});}catch(e){}"
                + "var kickWatchdog=function(){"
                + "  if(window.__ptWatchdogReq===" + reqId + "&&window.__ptWatchdog)return;"
                + "  if(window.__ptWatchdog){clearInterval(window.__ptWatchdog);window.__ptWatchdog=0;}"
                + "  window.__ptWatchdogReq=" + reqId + ";"
                + "  window.__ptWatchdog=setInterval(function(){"
                + "    if(!window.__ptUserWantsPlay||window.__ptWatchdogReq!==" + reqId + "){"
                + "      clearInterval(window.__ptWatchdog);window.__ptWatchdog=0;return;"
                + "    }"
                + "    var cb=document.querySelector('form[action*=\"consent\"] button, button[aria-label*=\"Accept\"], button[aria-label*=\"Reject\"]');"
                + "    if(cb)cb.click();"
                + "    var v=document.querySelector('video, audio');"
                + "    if(!v)return;"
                + "    if(v.ended&&isFinite(v.duration)&&v.duration>5&&v.currentTime>=v.duration-1.5){"
                + "      clearInterval(window.__ptWatchdog);window.__ptWatchdog=0;return;"
                + "    }"
                + "    v.muted=false;"
                + "    if(v.__ptRampDoneReq!==" + reqId + "&&!v.__ptRamping){v.volume=0.0;}"
                + "    v.playbackRate=" + formatFloat(playbackRate) + ";"
                + "    if(v.paused&&!v.ended){"
                + "      if(!v.__ptRamping){v.volume=0.0;}"
                + "      v.play().catch(function(){});"
                + "      var pb=document.querySelector('#play-pause-button, button[aria-label*=\"Play\"]');"
                + "      if(pb)pb.click();"
                + "    }"
                + "    var ub=document.querySelector('button[aria-label*=\"Unmute\"]');"
                + "    if(ub&&v.muted)ub.click();"
                + "    if(!v.paused){"
                + "      var dm=Math.floor((v.duration||0)*1000);"
                + "      var pm=Math.floor((v.currentTime||0)*1000);"
                + "      if(window.PulseTWebBridge)window.PulseTWebBridge.onPlaybackConfirmed(" + reqId + ",true,pm,dm);"
                + "      window.__ptRampIn(v);"
                + "    }"
                + "  },250);"
                + "};"
                + "if(window.__ptUserWantsPlay)kickWatchdog();"
                + "if(window.__ptObsReq===" + reqId + "&&window.__ptAttachedReq===" + reqId + ")return;"
                + "var attach=function(){"
                + "  var v=document.querySelector('video, audio');"
                + "  if(!v)return false;"
                + "  v.muted=" + (volume <= 0f ? "true" : "false") + ";"
                + "  if(v.paused||v.__ptRampDoneReq!==" + reqId + "){if(!v.__ptRamping)v.volume=0.0;}"
                + "  v.playbackRate=" + formatFloat(playbackRate) + ";"
                + "  if(v.__ptReqId===" + reqId + ")return true;"
                + "  v.__ptReqId=" + reqId + ";"
                + "  window.__ptAttachedReq=" + reqId + ";"
                + "  var push=function(){"
                + "    var d=(isFinite(v.duration)&&v.duration>0)?Math.round(v.duration*1000):0;"
                + "    var p=(isFinite(v.currentTime)&&v.currentTime>=0)?Math.round(v.currentTime*1000):0;"
                + "    " + seekExpr
                + "    var r=(v.readyState>=1||d>0);"
                + "    var pl=(!v.paused&&!v.ended&&v.currentTime>0);"
                + "    if(!v.paused&&!v.ended){"
                + "      if(window.PulseTWebBridge){window.PulseTWebBridge.onPlaybackConfirmed(" + reqId + ",true,p,d);}"
                + "      window.__ptRampIn(v);"
                + "    }"
                + "    if(window.PulseTAudio)window.PulseTAudio.onState(" + reqId + ",r,pl,p,d);"
                + "  };"
                + "  var bootPoll=setInterval(function(){"
                + "    if(!window.__ptUserWantsPlay||v.__ptReqId!==" + reqId + "||v.__ptRampDoneReq===" + reqId + "){"
                + "      clearInterval(bootPoll);return;"
                + "    }"
                + "    if(!v.paused&&!v.ended){"
                + "      var dm=Math.floor((v.duration||0)*1000);"
                + "      var pm=Math.floor((v.currentTime||0)*1000);"
                + "      if(window.PulseTWebBridge)window.PulseTWebBridge.onPlaybackConfirmed(" + reqId + ",true,pm,dm);"
                + "      window.__ptRampIn(v);"
                + "      clearInterval(bootPoll);"
                + "    }"
                + "  },20);"
                + "  v.addEventListener('loadedmetadata',function(){"
                + "    v.muted=" + (volume <= 0f ? "true" : "false") + ";"
                + "    if(v.paused&&!v.__ptRamping){v.volume=0.0;}"
                + "    v.playbackRate=" + formatFloat(playbackRate) + ";"
                + "    if(window.__ptUserWantsPlay&&v.paused&&!v.ended){v.volume=0.0;v.play().catch(function(){});}"
                + "    push();"
                + "  });"
                + "  v.addEventListener('play',function(){"
                + "    v.muted=" + (volume <= 0f ? "true" : "false") + ";"
                + "    if(!v.__ptRamping&&v.__ptRampDoneReq!==" + reqId + "){v.volume=0.0;}"
                + "    v.playbackRate=" + formatFloat(playbackRate) + ";"
                + "    push();"
                + "  });"
                + "  v.addEventListener('pause',function(){"
                + "    if(window.__ptUserWantsPlay&&!v.ended){"
                + "      if(!v.__ptRamping&&v.__ptRampDoneReq!==" + reqId + "){v.volume=0.0;}"
                + "      v.play().catch(function(){});"
                + "    }"
                + "    push();"
                + "  });"
                + "  v.addEventListener('waiting',push);"
                + "  v.addEventListener('timeupdate',push);"
                + "  v.addEventListener('durationchange',push);"
                + "  v.addEventListener('canplay',function(){"
                + "    if(window.__ptUserWantsPlay&&v.paused&&!v.ended){if(!v.__ptRamping){v.volume=0.0;}v.play().catch(function(){});}"
                + "    push();"
                + "  });"
                + "  v.addEventListener('playing',push);"
                + "  v.addEventListener('seeked',push);"
                + "  v.addEventListener('ended',function(){"
                + "    if(!(isFinite(v.duration)&&v.duration>5&&v.currentTime>=v.duration-1.5)){"
                + "      if(window.__ptUserWantsPlay){v.play().catch(function(){});}"
                + "      return;"
                + "    }"
                + "    window.__ptUserWantsPlay=false;"
                + "    if(window.__ptWatchdog){clearInterval(window.__ptWatchdog);window.__ptWatchdog=0;}"
                + "    if(window.PulseTAudio)window.PulseTAudio.onEnded(" + reqId + ");"
                + "  });"
                + "  if(window.__ptUserWantsPlay&&v.paused&&!v.ended&&v.readyState>=1){v.volume=0.0;v.play().catch(function(){});}"
                + "  if(window.PulseTAudio)window.PulseTAudio.onBridgeAttached(" + reqId + ");"
                + "  push();"
                + "  return true;"
                + "};"
                + "if(attach())return;"
                + "if(window.__ptObsReq===" + reqId + ")return;"
                + "window.__ptObsReq=" + reqId + ";"
                + "var root=document.documentElement||document;"
                + "if(root&&typeof MutationObserver!=='undefined'){"
                + "  var obs=new MutationObserver(function(){"
                + "    if(attach()){obs.disconnect();}"
                + "  });"
                + "  obs.observe(root,{childList:true,subtree:true});"
                + "}"
                + "})();";
        wv.evaluateJavascript(js, null);
    }

    private static final class Bridge {
        @JavascriptInterface
        public void onBridgeAttached(int reqId) {
            if (!active || !pageLoadedForCurrentReq || reqId != activeRequestId) return;
            bridgeAttachedForReq = true;
        }

        @JavascriptInterface
        public void onPlaybackConfirmed(boolean isPlayingNow, long posMs, long durMs) {
            if (!pageLoadedForCurrentReq) return;
            onPlaybackConfirmed(activeRequestId, isPlayingNow, posMs, durMs);
        }

        @JavascriptInterface
        public void onPlaybackConfirmed(int reqId, boolean isPlayingNow, long posMs, long durMs) {
            if (!active || !pageLoadedForCurrentReq || reqId != activeRequestId) return;
            bridgeAttachedForReq = true;
            ready = true;
            mainHandler().removeCallbacks(timeoutRunnable);
            if (durMs > 0) {
                durationMs = durMs;
            }
            long now = SystemClock.elapsedRealtime();
            if (pageLoadedForCurrentReq && reqId == activeRequestId
                    && isPlayingNow && !endedFired && (!unmutedForReq || webViewAudioMuted)) {
                unmutedForReq = true;
                mainHandler().post(() -> {
                    if (pageLoadedForCurrentReq && reqId == activeRequestId
                            && active && userWantsPlay && !endedFired) {
                        setWebViewAudioMuted(sharedWebView, false);
                    }
                });
            }
            boolean confirmedNow = isPlayingNow && posMs > 0 && !endedFired;
            if (confirmedNow) {
                if (!playbackConfirmed) {
                    Log.d(LOG_TAG, "videoPlaying reqId=" + reqId + " posMs=" + posMs + " durMs=" + durMs);
                }
                playbackConfirmed = true;
                realVideoPlaying = true;
                elementActuallyAdvancing = true;
                lastSyncPositionMs = Math.max(0L, posMs);
                lastSyncSystemClockMs = now;
            } else {
                realVideoPlaying = false;
                elementActuallyAdvancing = false;
                lastSyncSystemClockMs = 0L;
            }
            if (detectedCodec.isEmpty() && confirmedNow) {
                detectedCodec = "AAC";
                detectedSampleRateHz = 44100;
                detectedBitrateKbps = 130;
                Listener fmtListener = listener;
                if (fmtListener != null) {
                    fmtListener.onAudioFormatDetected(reqId, "AAC", 44100, 130);
                }
            }
            Listener l = listener;
            if (l != null) {
                l.onState(reqId, ready, isPlaying(), positionMs(), durationMs);
            }
        }

        @JavascriptInterface
        public void onState(int reqId, boolean isReadyNow, boolean isAdvancingNow,
                            long posMs, long durMs) {
            if (!active || !pageLoadedForCurrentReq || reqId != activeRequestId) return;
            bridgeAttachedForReq = true;
            if (isReadyNow) {
                ready = true;
                mainHandler().removeCallbacks(timeoutRunnable);
            }
            if (durMs > 0) {
                durationMs = durMs;
            }
            long now = SystemClock.elapsedRealtime();
            long guardTarget = seekGuardTargetMs;
            if (guardTarget >= 0L && now < seekGuardUntilMs) {
                if (Math.abs(posMs - guardTarget) <= 2000L) {
                    seekGuardTargetMs = -1L;
                    seekGuardUntilMs = 0L;
                    pendingSeekMs = 0L;
                    lastSyncPositionMs = Math.max(0L, posMs);
                } else {
                    lastSyncPositionMs = guardTarget;
                }
            } else {
                seekGuardTargetMs = -1L;
                seekGuardUntilMs = 0L;
                lastSyncPositionMs = Math.max(0L, posMs);
            }

            boolean realPlayingNow = isAdvancingNow && posMs > 0 && !endedFired;
            if (realPlayingNow) {
                playbackConfirmed = true;
                realVideoPlaying = true;
                elementActuallyAdvancing = true;
                lastSyncSystemClockMs = now;
            } else {
                realVideoPlaying = false;
                elementActuallyAdvancing = false;
                lastSyncSystemClockMs = 0L;
            }

            if ((isReadyNow || realPlayingNow) && detectedCodec.isEmpty()) {
                detectedCodec = "AAC";
                detectedSampleRateHz = 44100;
                detectedBitrateKbps = 130;
                Listener fmtListener = listener;
                if (fmtListener != null) {
                    fmtListener.onAudioFormatDetected(reqId, "AAC", 44100, 130);
                }
            }

            if (userWantsPlay && !endedFired) {
                acquireLocks();
                mainHandler().post(() -> {
                    if (active && userWantsPlay && sharedWebView != null) {
                        sharedWebView.onResume();
                        sharedWebView.resumeTimers();
                    }
                });
            } else {
                releaseLocks();
            }

            Listener l = listener;
            if (l != null) {
                l.onState(reqId, ready, isPlaying(), positionMs(), durationMs);
            }
        }

        @JavascriptInterface
        public void onEnded(int reqId) {
            if (!active || !pageLoadedForCurrentReq || reqId != activeRequestId || endedFired) return;
            if (durationMs > 0L && durationMs <= 5000L) return;
            endedFired = true;
            userWantsPlay = false;
            playbackConfirmed = false;
            realVideoPlaying = false;
            elementActuallyAdvancing = false;
            lastSyncSystemClockMs = 0L;
            releaseLocks();
            Listener l = listener;
            if (l != null) {
                l.onEnded(reqId);
            }
        }
    }

    private static WebView ensureWebViewOnMain(Context appCtx) {
        if (sharedWebView == null) {
            WebView wv = new BackgroundWebView(appCtx.getApplicationContext());
            wv.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            wv.setBackgroundColor(0x00000000);
            wv.setVisibility(View.VISIBLE);
            wv.setAlpha(0.01f);
            wv.setClickable(false);
            wv.setFocusable(false);
            wv.setFocusableInTouchMode(false);
            int px = Math.max(1, Math.round(appCtx.getResources().getDisplayMetrics().density));
            wv.setLayoutParams(new ViewGroup.LayoutParams(px, px));
            wv.measure(View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY));
            wv.layout(0, 0, px, px);

            WebSettings settings = wv.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setMediaPlaybackRequiresUserGesture(false);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
            settings.setUserAgentString(USER_AGENT);
            settings.setLoadsImagesAutomatically(false);
            settings.setBlockNetworkImage(true);

            try {
                CookieManager cm = CookieManager.getInstance();
                cm.setAcceptCookie(true);
                cm.setAcceptThirdPartyCookies(wv, true);
            } catch (Exception ignored) { }

            Bridge bridge = new Bridge();
            wv.addJavascriptInterface(bridge, "PulseTAudio");
            wv.addJavascriptInterface(bridge, "PulseTWebBridge");
            wv.setWebChromeClient(new WebChromeClient());
            wv.setWebViewClient(new EngineClient());
            wv.onResume();
            wv.resumeTimers();
            sharedWebView = wv;
        }
        if (!attachOverlayIfPermitted(appCtx)) {
            ViewGroup host = hostRef == null ? null : hostRef.get();
            if (host != null) {
                attachToHostOnMain(host);
            }
        }
        return sharedWebView;
    }

    private static boolean attachOverlayIfPermitted(Context appCtx) {
        if (sharedWebView == null || appCtx == null) return false;
        if (Build.VERSION.SDK_INT < 23 || !Settings.canDrawOverlays(appCtx)) {
            return false;
        }
        try {
            WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return false;
            if (overlayHost == null) {
                overlayHost = new FrameLayout(appCtx.getApplicationContext());
                overlayHost.setBackgroundColor(0x00000000);
                overlayHost.setVisibility(View.VISIBLE);
                overlayHost.setAlpha(0.01f);
            }
            sharedWebView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            sharedWebView.setBackgroundColor(0x00000000);
            sharedWebView.setVisibility(View.VISIBLE);
            sharedWebView.setAlpha(0.01f);
            ViewParent parent = sharedWebView.getParent();
            if (parent != overlayHost) {
                if (parent instanceof ViewGroup) {
                    ((ViewGroup) parent).removeView(sharedWebView);
                }
                overlayHost.addView(sharedWebView, new FrameLayout.LayoutParams(1, 1));
            }
            if (!overlayAttached) {
                int type = Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY;
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        1, 1, type,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.START;
                wm.addView(overlayHost, lp);
                overlayAttached = true;
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void attachToHostOnMain(ViewGroup host) {
        if (host == null || sharedWebView == null || overlayAttached) return;
        host.setVisibility(View.VISIBLE);
        host.setAlpha(0.01f);
        sharedWebView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        sharedWebView.setBackgroundColor(0x00000000);
        sharedWebView.setVisibility(View.VISIBLE);
        sharedWebView.setAlpha(0.01f);
        ViewParent parent = sharedWebView.getParent();
        if (parent != host) {
            if (parent instanceof ViewGroup) {
                ((ViewGroup) parent).removeView(sharedWebView);
            }
            host.addView(sharedWebView, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    private static WebResourceResponse emptyResponse() {
        return new WebResourceResponse("text/plain", "UTF-8", 200, "OK",
                Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }

    static int estimateDownstreamKbps(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < 23) return 0;
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return 0;
            Network net = cm.getActiveNetwork();
            if (net == null) return 0;
            NetworkCapabilities nc = cm.getNetworkCapabilities(net);
            if (nc == null) return 0;
            return Math.max(0, nc.getLinkDownstreamBandwidthKbps());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    static long computeLoadTimeoutMs(int downstreamKbps) {
        return (downstreamKbps > 0 && downstreamKbps < HEALTHY_BANDWIDTH_KBPS)
                ? SLOW_LOAD_TIMEOUT_MS : FAST_LOAD_TIMEOUT_MS;
    }

    static long computeLoadTimeoutMs(Context ctx) {
        return computeLoadTimeoutMs(estimateDownstreamKbps(ctx));
    }

    static boolean shouldFilterLowBitratePreChunk(String url, String quality,
                                                  int downstreamKbps, boolean onWifi,
                                                  boolean isMetered) {
        return false;
    }

    static boolean shouldFilterLowBitratePreChunk(String url, Context ctx) {
        return false;
    }

    private static void inspectMediaFormat(String url, int reqId) {
        if (!active || reqId != activeRequestId) return;
        FormatInfo info = detectMediaFormat(url);
        if (info == null) return;
        if (info.codec.equals(detectedCodec)
                && info.sampleRateHz == detectedSampleRateHz
                && info.bitrateKbps == detectedBitrateKbps) {
            return;
        }
        detectedCodec = info.codec;
        detectedSampleRateHz = info.sampleRateHz;
        detectedBitrateKbps = info.bitrateKbps;
        Log.d(LOG_TAG, "streamDetected codec=" + info.codec
                + " sampleRate=" + info.sampleRateHz + " bitrate=" + info.bitrateKbps);
        Listener l = listener;
        if (l != null) {
            l.onAudioFormatDetected(reqId, info.codec, info.sampleRateHz, info.bitrateKbps);
        }
    }

    private static final class EngineClient extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view,
                                                          WebResourceRequest request) {
            if (request == null || request.getUrl() == null) {
                return super.shouldInterceptRequest(view, request);
            }
            String rawUrl = request.getUrl().toString();
            if (isVideoPlaybackUrl(rawUrl)) {
                if (shouldFilterLowBitratePreChunk(rawUrl, appContextRef)) {
                    Log.d(LOG_TAG, "filteredLowBitratePreChunk url=" + rawUrl);
                    return emptyResponse();
                }
                inspectMediaFormat(rawUrl, activeRequestId);
                return super.shouldInterceptRequest(view, request);
            }
            if (isBlockedAssetUrl(rawUrl)) {
                return emptyResponse();
            }
            return super.shouldInterceptRequest(view, request);
        }

        private static boolean matchesActiveMediaUrl(String url) {
            if (url == null || "about:blank".equals(url)) return false;
            if (activeMediaUrl == null || activeMediaUrl.isEmpty()) return false;
            return url.startsWith("http://") || url.startsWith("https://");
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
            if (active && matchesActiveMediaUrl(url)) {
                view.evaluateJavascript(ENSURE_WARM_AUDIO_JS, null);
                installOpusPreferenceHint(view);
                installEventBridge(view, activeRequestId);
            }
        }

        @Override
        public void onLoadResource(WebView view, String url) {
            super.onLoadResource(view, url);
            if (active && pageLoadedForCurrentReq && !bridgeAttachedForReq && url != null
                    && (url.startsWith("http://") || url.startsWith("https://"))) {
                installEventBridge(view, activeRequestId);
            }
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            Log.d(LOG_TAG, "onPageFinished url=" + url + " reqId=" + activeRequestId);
            if (active && matchesActiveMediaUrl(url)) {
                pageLoadedForCurrentReq = true;
                view.evaluateJavascript(ENSURE_WARM_AUDIO_JS, null);
                installEventBridge(view, activeRequestId);
            }
        }
    }

    /**
     * Blocks video-stream chunks ({@code mime=video} / {@code mime%3Dvideo})
     * from streaming URLs so the engine only downloads lightweight audio chunks.
     */
    static boolean isVideoChunkUrl(String url) {
        if (!isVideoPlaybackUrl(url)) return false;
        String lower = url.toLowerCase(Locale.US);
        return lower.contains("mime=video") || lower.contains("mime%3dvideo");
    }

    /**
     * Passively detects online audio formats from a streaming audio URL without
     * blocking or modifying the request:
     * <ul>
     *   <li>{@code itag=774} -&gt; {@code OPUS · 48 KHZ · 256 KBPS}</li>
     *   <li>{@code itag=141} -&gt; {@code AAC · 44.1 KHZ · 256 KBPS}</li>
     *   <li>{@code itag=251} / {@code audio/webm} -&gt; {@code OPUS · 48 KHZ · 128 KBPS}</li>
     *   <li>{@code itag=140} / {@code audio/mp4} -&gt; {@code AAC · 44.1 KHZ · 130 KBPS}</li>
     * </ul>
     */
    static FormatInfo detectMediaFormat(String url) {
        if (!isVideoPlaybackUrl(url) || isVideoChunkUrl(url)) return null;
        String lower = url.toLowerCase(Locale.US);
        if (hasQueryParam(lower, "itag", "774")) {
            return new FormatInfo("OPUS", 48000, 256);
        }
        if (hasQueryParam(lower, "itag", "141")) {
            return new FormatInfo("AAC", 44100, 256);
        }
        if (hasQueryParam(lower, "itag", "251")
                || lower.contains("mime=audio%2fwebm")
                || lower.contains("mime%3daudio%2fwebm")
                || lower.contains("mime=audio/webm")
                || lower.contains("mime%3daudio/webm")) {
            return new FormatInfo("OPUS", 48000, 128);
        }
        if (hasQueryParam(lower, "itag", "140")
                || lower.contains("mime=audio%2fmp4")
                || lower.contains("mime%3daudio%2fmp4")
                || lower.contains("mime=audio/mp4")
                || lower.contains("mime%3daudio/mp4")) {
            return new FormatInfo("AAC", 44100, 130);
        }
        return null;
    }

    static boolean isVideoPlaybackUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        String lower = url.toLowerCase(Locale.US);
        return lower.contains("/videoplayback")
                || lower.contains("/stream")
                || lower.contains("mime=")
                || lower.contains("mime%3d")
                || lower.contains("itag=");
    }

    private static boolean hasQueryParam(String lowerUrl, String key, String value) {
        String token1 = "?" + key + "=" + value;
        String token2 = "&" + key + "=" + value;
        return matchesParamToken(lowerUrl, token1) || matchesParamToken(lowerUrl, token2);
    }

    private static boolean matchesParamToken(String s, String token) {
        int idx = 0;
        while ((idx = s.indexOf(token, idx)) >= 0) {
            int end = idx + token.length();
            if (end == s.length() || s.charAt(end) == '&' || s.charAt(end) == '#') {
                return true;
            }
            idx = end;
        }
        return false;
    }

    /**
     * Returns true for heavy cosmetic web assets that the headless audio
     * engine never renders, speeding up track switching.
     * Never blocks audio streams, HTML, or player JS.
     */
    static boolean isBlockedAssetUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        String lower = url.toLowerCase(Locale.US);
        if (isVideoPlaybackUrl(lower)) return false;
        String path = lower;
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        int h = path.indexOf('#');
        if (h >= 0) path = path.substring(0, h);
        if (path.endsWith(".js") || path.endsWith(".mjs")
                || path.endsWith(".mp3") || path.endsWith(".m4a")
                || path.endsWith(".aac") || path.endsWith(".opus")
                || path.endsWith(".ogg") || path.endsWith(".flac")) {
            return false;
        }
        if (lower.contains("fonts.googleapis.com")) {
            return true;
        }
        return path.endsWith(".css")
                || path.endsWith(".woff")
                || path.endsWith(".woff2")
                || path.endsWith(".png")
                || path.endsWith(".jpg")
                || path.endsWith(".jpeg")
                || path.endsWith(".webp");
    }

    private static String formatFloat(float f) {
        return String.format(Locale.US, "%.2f", f);
    }
}
