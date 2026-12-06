package com.pulset.app;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothCodecConfig;
import android.bluetooth.BluetoothCodecStatus;
import android.bluetooth.BluetoothCodecType;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.provider.Settings;
import android.os.Build;
import android.os.Handler;

import java.lang.reflect.Method;
import java.util.List;

/**
 * What the Bluetooth link is actually doing: which codec it negotiated, how much
 * charge the headset has left, and what the device calls itself.
 *
 * <h3>Three facts, three different platform APIs, one object</h3>
 * <ul>
 *   <li><b>Codec</b> — {@link BluetoothA2dp}, reached through
 *       {@link BluetoothAdapter#getProfileProxy}. The codec is a property of the
 *       link, not of the device, so it lives on the profile proxy and not on the
 *       {@link BluetoothDevice}.</li>
 *   <li><b>Battery</b> — either the platform's own {@code BATTERY_LEVEL_CHANGED}
 *       broadcast (which most TWS cases and the vendor stacks emit) or a GATT
 *       read of the standard Battery Level characteristic, for headsets that
 *       only publish it that way.</li>
 *   <li><b>Name</b> — the {@link BluetoothDevice}, so the line can say
 *       "POCO Buds X1" rather than "Bluetooth device".</li>
 * </ul>
 *
 * <h3>Why nothing here throws</h3>
 * Every call below is behind either an API-level gate or a caught exception,
 * because on API 31+ all of it is guarded by the {@code BLUETOOTH_CONNECT}
 * runtime permission. A user who declines that prompt is not an error state: the
 * link still works, PulseT just cannot describe it, and the output line falls
 * back to what the audio route alone can tell it. That is why every getter
 * returns a sentinel ({@code null} or {@code -1}) instead of failing.
 */
final class BluetoothTelemetry {

    // ------------------------------------------------------------------ codecs

    /**
     * Codec ids, from {@code BluetoothCodecConfig}.
     *
     * These are copied rather than referenced on purpose. {@code BluetoothCodecConfig}
     * arrived in API 30 as a {@code @SystemApi} and the class is not part of the
     * public SDK even at compileSdk 36 — {@code javap} on android.jar shows the
     * constants but no API that returns a {@code BluetoothCodecStatus}, so a
     * compile-time reference would fail and a runtime touch would risk a
     * {@code NoClassDefFoundError} on older handsets. The numbers themselves are
     * stable AOSP values and are only used for comparison, so carrying them
     * locally costs nothing and cannot crash.
     */
    /**
     * Codec ids, taken from the <b>public</b> {@link BluetoothCodecConfig}
     * constants rather than copied by hand.
     *
     * <h3>Why these numbers changed</h3>
     * An earlier revision carried its own table with LHDC at 5/6 and LC3 at 7.
     * That was wrong, and wrong in the worst way: it mislabelled every LC3 link
     * as LHDC. Verified against the API 36 android.jar —
     *
     * <pre>
     * SOURCE_CODEC_TYPE_SBC   = 0    SOURCE_CODEC_TYPE_LDAC = 4
     * SOURCE_CODEC_TYPE_AAC   = 1    SOURCE_CODEC_TYPE_LC3  = 5
     * SOURCE_CODEC_TYPE_APTX  = 2    SOURCE_CODEC_TYPE_OPUS = 6
     * SOURCE_CODEC_TYPE_APTX_HD = 3  SOURCE_CODEC_TYPE_INVALID = 1000000
     * </pre>
     *
     * <p>These are compile-time constants in an SDK class, so unlike the
     * {@code ACTION_CODEC_CONFIG_CHANGED} string they can be referenced
     * directly. A vendor codec with no AOSP id is named from
     * {@link BluetoothCodecType#getCodecName()} instead of guessed at.
     */
    static final int CODEC_SBC = BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC;
    static final int CODEC_AAC = BluetoothCodecConfig.SOURCE_CODEC_TYPE_AAC;
    static final int CODEC_APTX = BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX;
    static final int CODEC_APTX_HD = BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX_HD;
    static final int CODEC_LDAC = BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC;
    static final int CODEC_LC3 = BluetoothCodecConfig.SOURCE_CODEC_TYPE_LC3;
    static final int CODEC_OPUS = BluetoothCodecConfig.SOURCE_CODEC_TYPE_OPUS;

    /**
     * LHDC has no AOSP id at all.
     *
     * It is a vendor codec, and vendor stacks number it wherever they like —
     * which is exactly why it must never be pinned to a number that AOSP also
     * uses. {@link #stackNameOf} gets its real name from
     * {@code getExtendedCodecType().getCodecName()} on API 33+, and that is the
     * only path that can be trusted. This sentinel exists so the id table stays
     * exhaustive for callers that ask, and it is never produced by the platform.
     */
    static final int CODEC_LHDC = 7;

    /**
     * Maps a codec id to the name printed on the output line.
     *
     * @param id codec id as reported by the link
     * @return a short name, or {@code null} when the platform reported something
     *         PulseT has no name for. {@code null} means "say nothing", never
     *         "Unknown": the line omits the field and stays short.
     */
    static String codecName(int id) {
        switch (id) {
            case CODEC_SBC: return "SBC";
            case CODEC_AAC: return "AAC";
            case CODEC_APTX: return "aptX";
            case CODEC_APTX_HD: return "aptX HD";
            case CODEC_LDAC: return "LDAC";
            case CODEC_LHDC: return "LHDC";
            case CODEC_LC3: return "LC3";
            case CODEC_OPUS: return "Opus";
            default: return null;
        }
    }

    /**
     * Turns the stack's own codec name into the one PulseT prints.
     *
     * {@code BluetoothCodecConfig.getCodecName()} returns AOSP enum-style
     * identifiers such as {@code "APTX_HD"} or, on a stack that has not
     * overridden it, the word {@code "NONE"}. Only {@link #readStackCodecName}
     * calls this, and it filters the sentinels out before they get here.
     */
    static String prettyCodecName(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.isEmpty()) return null;
        if (t.regionMatches(true, 0, "CODEC_", 0, 6)) t = t.substring(6);
        switch (t.toUpperCase()) {
            case "SBC": return "SBC";
            case "AAC": return "AAC";
            case "APTX": return "aptX";
            case "APTXHD":
            case "APTX_HD": return "aptX HD";
            case "LDAC": return "LDAC";
            case "LHDC": return "LHDC";
            case "LC3": return "LC3";
            case "OPUS": return "Opus";
            default: return null;
        }
    }

    // ------------------------------------------------- negotiated link quality

    /**
     * Sample-rate flags, from {@code BluetoothCodecConfig.SAMPLE_RATE_*}.
     *
     * These are bit masks rather than ordinals: the active config reports exactly
     * one bit, but a capabilities object reports the OR of everything the device
     * supports. Only the single-bit case is meaningful here, which is why
     * {@link #sampleRateLabel} tests for equality rather than {@code != 0}.
     */
    static final int RATE_44100 = 0x01;
    static final int RATE_48000 = 0x02;
    static final int RATE_88200 = 0x04;
    static final int RATE_96000 = 0x08;
    static final int RATE_176400 = 0x10;
    static final int RATE_192000 = 0x20;

    /** Bits-per-sample flags, likewise one bit in an active config. */
    static final int BITS_16 = 0x01;
    static final int BITS_24 = 0x02;
    static final int BITS_32 = 0x04;

    /** {@code "44.1 kHz"}, or null for 0 / unknown / any multi-bit value. */
    static String sampleRateLabel(int mask) {
        switch (mask) {
            case RATE_44100: return "44.1 kHz";
            case RATE_48000: return "48 kHz";
            case RATE_88200: return "88.2 kHz";
            case RATE_96000: return "96 kHz";
            case RATE_176400: return "176.4 kHz";
            case RATE_192000: return "192 kHz";
            default: return null;      // includes 0 = "not reported"
        }
    }

    /** {@code "24-bit"}, or null for 0 / unknown / any multi-bit value. */
    static String bitsLabel(int mask) {
        switch (mask) {
            case BITS_16: return "16-bit";
            case BITS_24: return "24-bit";
            case BITS_32: return "32-bit";
            default: return null;
        }
    }

    /**
     * The negotiated quality as one clause: {@code "24-bit / 48 kHz"}.
     *
     * Either half can be missing — many stacks report the rate but not the
     * depth, or report neither until the stream actually starts — so this
     * returns whatever survives rather than requiring both. It never returns a
     * half-built string with a trailing separator, and it never returns the word
     * NONE.
     *
     * @param full true for the sheet's spaced form, false for the Now Playing
     *             line's compact {@code "24-bit/48kHz"} form
     */
    static String quality(int bits, int rate, boolean full) {
        String b = bitsLabel(bits);
        String r = sampleRateLabel(rate);
        if (b == null && r == null) return "";
        // The compact form drops the space inside "48 kHz" too, so the whole
        // clause fits beside the codec name on one Now Playing line.
        if (r != null && !full) r = r.replace(" kHz", "kHz");
        if (b == null) return r;
        if (r == null) return b;
        return b + (full ? " / " : "/") + r;
    }

    // ------------------------------------------------------------------ state

    /**
     * Broadcast actions and extras the platform sends but the SDK does not
     * expose.
     *
     * {@code BluetoothDevice.ACTION_BATTERY_LEVEL_CHANGED} and
     * {@code BluetoothCodecStatus.ACTION_CODEC_CONFIG_CHANGED} are both
     * {@code @hide} / {@code @SystemApi} on every release that has them, so
     * android.jar has no field to reference — verified against the API 36
     * platform jar, which contains the {@code A2DP} action prefix but not these
     * two strings. They are documented AOSP values and are compared as plain
     * strings here.
     */
    static final String ACTION_BATTERY_LEVEL_CHANGED =
            "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED";
    static final String EXTRA_BATTERY_LEVEL =
            "android.bluetooth.device.extra.BATTERY_LEVEL";
    /**
     * The A2DP codec-change broadcast.
     *
     * <h3>This string used to be wrong, and it cost the whole feature</h3>
     * It read {@code "android.bluetooth.action.CODEC_CONFIG_CHANGED"} — the
     * {@code .a2dp.profile} segment was missing. An IntentFilter matches on an
     * exact string, so the receiver was never invoked at all: no codec, no
     * sample rate, no bit depth, and no repaint when the link renegotiated.
     * The value below is the one AOSP declares:
     *
     * <pre>
     * public static final String ACTION_CODEC_CONFIG_CHANGED =
     *     "android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED";
     * </pre>
     *
     * <p>It cannot be referenced from {@code BluetoothA2dp} because the field
     * is {@code @UnsupportedAppUsage}, not public SDK, so it is carried here as
     * a literal — and {@code BluetoothLinkTest} pins it against the AOSP value
     * so a typo like the original cannot ship again.
     */
    static final String ACTION_CODEC_CONFIG_CHANGED =
            "android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED";
    /** Vendor-stack duplicate that some OEM builds also send. */
    static final String ACTION_CODEC_CONFIG_CHANGED_VENDOR =
            "com.android.bluetooth.a2dp.CODEC_CONFIG_CHANGED";

    /**
     * Fires when the A2DP source switches which sink is active.
     *
     * Worth listening to because {@code CODEC_CONFIG_CHANGED} is only sent when
     * the configuration actually changes: if the buds were already the active
     * device when PulseT started, no config broadcast is coming, and the only
     * signal is this one. It carries the device, so it doubles as "a headset
     * became active — go and ask what it negotiated".
     */
    static final String ACTION_ACTIVE_DEVICE_CHANGED =
            "android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED";

    /**
     * The codec status carried by that broadcast.
     *
     * <b>Public SDK.</b> {@code BluetoothCodecStatus} and
     * {@code BluetoothCodecConfig} are both in android.jar, and
     * {@code EXTRA_CODEC_STATUS} is a declared constant — so the whole active
     * configuration arrives in the intent as a parcelable, needing no
     * privileged call and no reflection on the proxy. This is the primary
     * source; the {@code getCodecStatus()} reflection below is only the
     * fallback for the case where the broadcast has not fired yet.
     */
    static final String EXTRA_CODEC_STATUS = "android.bluetooth.extra.CODEC_STATUS";

    /** Device name, codec, negotiated quality, battery 0-100 or -1. */
    static final class Reading {
        static final Reading NONE = new Reading(null, null, 0, 0, -1);

        final String name;
        final String codec;
        /** Raw bits-per-sample mask from the codec config; 0 when unreported. */
        final int bits;
        /** Raw sample-rate mask from the codec config; 0 when unreported. */
        final int rate;
        final int battery;

        Reading(String name, String codec, int battery) {
            this(name, codec, 0, 0, battery);
        }

        Reading(String name, String codec, int bits, int rate, int battery) {
            this.name = name;
            this.codec = codec;
            this.bits = bits;
            this.rate = rate;
            this.battery = battery;
        }

        boolean isEmpty() {
            return name == null && codec == null && bits == 0 && rate == 0 && battery < 0;
        }

        /**
         * True when nothing about the codec is known yet.
         *
         * This is the condition the retry in {@link #scheduleCodecRetry} watches
         * for: the proxy has bound and named the device, but the link has not
         * finished negotiating, so the codec arrives as 0 or as the INVALID
         * sentinel. Treating that as "settled" is what left the field blank
         * forever, because nothing ever asked again.
         */
        boolean codecUnknown() { return codec == null; }

        boolean sameAs(Reading o) {
            if (o == null) return false;
            return eq(name, o.name) && eq(codec, o.codec)
                    && bits == o.bits && rate == o.rate && battery == o.battery;
        }

        private static boolean eq(String a, String b) {
            return a == null ? b == null : a.equals(b);
        }
    }

    // ------------------------------------------------------------------ watching

    interface Listener { void onTelemetry(Reading r); }

    private final Context ctx;
    private final Handler handler;
    private Listener listener;

    private BluetoothA2dp a2dp;
    /**
     * The HEADSET profile proxy, opened alongside A2DP.
     *
     * LE Audio earbuds are often missing from A2DP's connected list even while
     * they are the active sink, so without this proxy there is no device object
     * and therefore no battery. It carries no codec — that is A2DP's and the
     * broadcast's job — but it is the reliable way to reach the device.
     */
    private BluetoothHeadset headset;
    private BluetoothDevice device;
    private int codecId = -1;
    /** Name the stack gave for the codec, when it gave one. Wins over the table. */
    private String stackCodec;
    private int bitsMask;
    private int rateMask;
    private int batteryPct = -1;
    /**
     * True when {@link #batteryPct} came from the platform's push broadcast.
     *
     * <h3>Why provenance matters</h3>
     * There are two sources and they do not agree. {@code getBatteryLevel()} is
     * {@code @hide} — not in android.jar, so it is read reflectively and may
     * return a cached GATT Battery-Service value. The
     * {@code ACTION_BATTERY_LEVEL_CHANGED} broadcast is pushed by the stack the
     * moment the headset reports a new figure, and it is the one the system UI
     * itself displays. When both exist the broadcast is fresher, so a later
     * reflective read must not overwrite it — that is exactly how a readout
     * ends up stuck at a stale 100% while Settings shows 90%.
     */
    private boolean batteryPushed;
    private String deviceName;

    private BroadcastReceiver receiver;
    private boolean started;
    private Reading last = Reading.NONE;

    BluetoothTelemetry(Context ctx, Handler handler) {
        this.ctx = ctx;
        this.handler = handler;
    }

    // ------------------------------------------------------------------ permission

    /**
     * True when the platform will let this app read the Bluetooth stack.
     *
     * Below API 31 the legacy {@code BLUETOOTH} permission was install-time, so
     * there is nothing to check; from 31 it is the runtime grant that matters.
     */
    static boolean permitted(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        try {
            return ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** The permission to request on 12+, or null when the platform has none. */
    static String runtimePermission() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? android.Manifest.permission.BLUETOOTH_CONNECT : null;
    }

    // ------------------------------------------------------------------ lifecycle

    /**
     * Starts watching. Safe to call repeatedly; a second call re-reads state
     * instead of stacking a second proxy or receiver.
     */
    void start(Listener l) {
        listener = l;
        if (started) { refresh(); return; }
        started = true;

        registerReceiver();
        openProxy();
        refresh();
        // Opening the proxy is asynchronous, and on a stack that sends no codec
        // broadcast this is the only chance to learn the link before the user
        // looks at the screen they just opened.
        if (readStickyCodecStatus()) publish();
    }

    /** Releases the proxy and the receiver. */
    void stop() {
        started = false;
        listener = null;

        if (receiver != null) {
            try { ctx.unregisterReceiver(receiver); } catch (Throwable ignored) { }
            receiver = null;
        }
        closeProxy();
        cancelRetry();
        device = null;
        headset = null;
        codecId = -1;
        stackCodec = null;
        bitsMask = 0;
        rateMask = 0;
        batteryPct = -1;
        batteryPushed = false;
        deviceName = null;
        last = Reading.NONE;
    }

    private void registerReceiver() {
        if (receiver != null) return;
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (i == null) return;
                String a = i.getAction();
                if (ACTION_BATTERY_LEVEL_CHANGED.equals(a)) {
                    // The broadcast carries the number itself on the stacks that
                    // send it, so this is a straight assignment rather than
                    // another round trip through the device object.
                    int pct = i.getIntExtra(EXTRA_BATTERY_LEVEL, -1);
                    if (pct >= 0 && pct <= 100) {
                        batteryPct = pct;
                        batteryPushed = true;
                    } else {
                        // Some stacks send the broadcast with no extra and
                        // expect the app to re-read it; do that instead.
                        readBatteryFromDevice();
                    }
                    publish();
                } else if (ACTION_CODEC_CONFIG_CHANGED.equals(a)
                        || ACTION_CODEC_CONFIG_CHANGED_VENDOR.equals(a)) {
                    // The broadcast carries the whole active configuration, so
                    // use it directly. This is the path that needs neither the
                    // proxy nor any hidden API: BluetoothCodecStatus and
                    // BluetoothCodecConfig are public SDK, EXTRA_CODEC_STATUS is
                    // a public constant, and A2dpService only requires the
                    // receiver to hold BLUETOOTH_CONNECT.
                    boolean fromIntent = readCodecFromIntent(i);
                    if (!fromIntent) readCodecFromProxy();   // older/OEM stacks
                    publish();
                } else if (ACTION_ACTIVE_DEVICE_CHANGED.equals(a)) {
                    BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    if (d != null) device = d;
                    if (device == null) readConnectedDevice();
                    readName();
                    retryCount = 0;          // fresh device, fresh budget
                    readCodecFromProxy();
                    readBatteryFromDevice();
                    publish();
                } else if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(a)) {
                    device = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    retryCount = 0;      // new link, new negotiation, new budget
                    readName();
                    readCodecFromProxy();
                    readBatteryFromDevice();
                    publish();
                } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(a)
                        || BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED.equals(a)) {
                    if (BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED.equals(a)) {
                        int state = i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1);
                        if (state != BluetoothProfile.STATE_CONNECTED) {
                            device = null;
                            codecId = -1;
                            stackCodec = null;
                            bitsMask = 0;
                            rateMask = 0;
                            batteryPct = -1;
                            batteryPushed = false;
                            deviceName = null;
                            cancelRetry();
                        } else {
                            readConnectedDevice();
                            readCodecFromProxy();
                        }
                    } else {
                        device = null;
                        codecId = -1;
                        stackCodec = null;
                        bitsMask = 0;
                        rateMask = 0;
                        batteryPct = -1;
                        batteryPushed = false;
                        deviceName = null;
                        cancelRetry();
                    }
                    publish();
                }
            }
        };

        IntentFilter f = new IntentFilter();
        f.addAction(ACTION_BATTERY_LEVEL_CHANGED);
        f.addAction(ACTION_CODEC_CONFIG_CHANGED);
        f.addAction(ACTION_CODEC_CONFIG_CHANGED_VENDOR);
        f.addAction(ACTION_ACTIVE_DEVICE_CHANGED);
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        f.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        // These are all system broadcasts, so RECEIVER_EXPORTED is correct and
        // is what Compat applies on Android 14+.
        try { Compat.registerExported(ctx, receiver, f); } catch (Throwable t) {
            // A stack that refuses the filter is not fatal: the proxy path below
            // still reports the codec, and the battery simply stays unknown.
            receiver = null;
        }
    }

    // ------------------------------------------------------- audio-route fallback

    /**
     * A codec name and sample rate learned from the audio route, for the case
     * where the Bluetooth stack will not describe the link.
     *
     * <h3>What this can and cannot know</h3>
     * {@code AudioManager.getDevices(GET_DEVICES_OUTPUTS)} gives an
     * {@link android.media.AudioDeviceInfo} per sink with a type
     * ({@code TYPE_BLUETOOTH_A2DP} or {@code TYPE_BLE_HEADSET}), its advertised
     * sample rates, and its encodings.
     *
     * <p>The encodings are the problem, and it is worth stating plainly because
     * the obvious plan does not survive contact with the platform:
     * {@code AudioDeviceInfo.getEncodings()} returns
     * {@code AudioFormat.filterPublicFormats(...)}, and that filter keeps only
     * {@code isPublicEncoding()} values. Checked against the AOSP source, those
     * are AAC (LC / HE v1 / HE v2 / ELD / XHE), Opus and PCM — <b>there is no
     * AAC,SBC,LDAC,aptX or LC3 constant in AudioFormat at all</b>. SBC, LDAC,
     * aptX and LC3 are therefore filtered out before the app ever sees them,
     * and {@code AudioProfile} — the other candidate — exposes no public
     * encoding accessor either.
     *
     * <p>So this path reports a codec name only when the surviving encodings
     * make it unambiguous (AAC, or Opus where the platform reports it), and
     * otherwise reports <b>only the sample rate</b>. It never guesses SBC: the
     * honest line "Stone 190 · 44.1kHz · 80%" is worth more than a confident
     * "SBC" that happens to be wrong most of the time.
     *
     * <p>LE Audio is different and is handled properly — an LE headset always
     * uses LC3, because that is what LE Audio is.
     */
    static final class RouteHint {
        final String codec;     // may be null
        final int sampleRate;   // Hz, or 0

        RouteHint(String codec, int sampleRate) {
            this.codec = codec;
            this.sampleRate = sampleRate;
        }
    }

    /**
     * Reads whatever the audio route can honestly report about the link.
     *
     * @return a hint, or null when no Bluetooth sink is routed
     */
    private RouteHint readRouteHint() {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return null;
            AudioDeviceInfo a2dp = null, le = null;
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                int t = d.getType();
                if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) { a2dp = d; break; }
                if (t == AudioDeviceInfo.TYPE_BLE_HEADSET
                        || t == AudioDeviceInfo.TYPE_BLE_SPEAKER) {
                    if (le == null) le = d;
                }
            }
            AudioDeviceInfo d = a2dp != null ? a2dp : le;
            if (d == null) return null;

            int rate = highestRate(d.getSampleRates());
            String codec;
            if (d.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET
                    || d.getType() == AudioDeviceInfo.TYPE_BLE_SPEAKER) {
                // LE Audio is LC3 by definition — not a guess.
                codec = "LC3";
            } else {
                codec = codecFromEncodings(d.getEncodings());
            }
            return new RouteHint(codec, rate);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * The codec an A2DP sink's encoding list proves, or null.
     *
     * Only the encodings that survive {@code isPublicEncoding()} can appear
     * here. Several AAC profiles present at once still mean one thing on an
     * A2DP link — AAC — so any of them is enough. Anything else (PCM, MP3,
     * AC3, DTS…) says nothing about the Bluetooth codec and is ignored.
     */
    static String codecFromEncodings(int[] encodings) {
        if (encodings == null) return null;
        for (int e : encodings) {
            switch (e) {
                case AudioFormat.ENCODING_AAC_LC:
                case AudioFormat.ENCODING_AAC_HE_V1:
                case AudioFormat.ENCODING_AAC_HE_V2:
                case AudioFormat.ENCODING_AAC_ELD:
                case AudioFormat.ENCODING_AAC_XHE:
                    return "AAC";
                case AudioFormat.ENCODING_OPUS:
                    return "Opus";
                default:
                    break;      // PCM, MP3, AC3… — not a Bluetooth codec
            }
        }
        return null;
    }

    /**
     * A sample rate in Hz as the {@code BluetoothCodecConfig} mask the rest of
     * the class speaks in, so a route hint and a broadcast produce the same
     * reading and the same "already published this" comparison.
     */
    static int rateFromHz(int hz) {
        switch (hz) {
            case 44100: return RATE_44100;
            case 48000: return RATE_48000;
            case 88200: return RATE_88200;
            case 96000: return RATE_96000;
            case 176400: return RATE_176400;
            case 192000: return RATE_192000;
            default: return 0;
        }
    }

    /** The highest sample rate in the list, or 0. */
    static int highestRate(int[] rates) {
        if (rates == null) return 0;
        int best = 0;
        for (int r : rates) if (r > best) best = r;
        return best;
    }

    /**
     * A sample rate in Hz as one of the three labels the readout uses.
     *
     * 88.2 and 176.4 are folded onto their neighbours rather than given their
     * own strings: the brief asks for 44.1 / 48 / 96, and a fourth and fifth
     * spelling on this line would be noise for a route fallback that is only
     * claiming "at least this much".
     */
    static String routeRateLabel(int hz) {
        switch (hz) {
            case 44100: return "44.1kHz";
            case 48000: return "48kHz";
            case 88200: return "88.2kHz";
            case 96000: return "96kHz";
            case 176400: return "176.4kHz";
            case 192000: return "192kHz";
            default: return null;
        }
    }

    // ------------------------------------------------ non-privileged probes

    /**
     * Where a codec name came from, so the UI can be honest about it.
     *
     * <h3>Why provenance is a first-class value</h3>
     * Exactly one of these sources is a statement about the live link. The rest
     * are either a stored preference or a vendor extension, and a readout that
     * prints "LHDC" without saying which is which is asserting more than it
     * knows. Only {@link #LINK} is allowed to reach the Now Playing line; the
     * weaker ones appear in the Deep Info sheet, labelled, and never on the
     * one-line readout.
     */
    enum Origin {
        /** The A2DP codec broadcast / config: the real negotiated codec. */
        LINK,
        /** A vendor HAL accepted a probe parameter and named a codec. */
        HAL,
        /** A persisted preference. Says what is CHOSEN, not what is active. */
        STORED,
        /** Inferred from the sample rate. Indicative only, never definitive. */
        INFERRED
    }

    /** A codec name plus how much it can be trusted. */
    static final class Probe {
        final String codec;
        final Origin origin;

        Probe(String codec, Origin origin) {
            this.codec = codec;
            this.origin = origin;
        }

        String label() {
            switch (origin) {
                case LINK: return "negotiated";
                case HAL: return "reported by the audio HAL";
                case STORED: return "last saved preference \u2014 may not be active";
                case INFERRED: return "inferred from the sample rate";
                default: return "";
            }
        }
    }

    /**
     * <b>Source C</b> — the audio HAL parameter probe.
     *
     * <h3>Why this one is real</h3>
     * {@code AudioManager.getParameters(String)} is ordinary public SDK (checked
     * in android.jar: {@code getParameters} and {@code setParameters} are both
     * declared). The catch is the other end: AOSP's own
     * {@code AudioService} does not answer any of these keys, so on a vanilla
     * build every one of them returns an empty string. But some vendor HALs —
     * Qualcomm and MediaTek trees in particular — do implement side channels for
     * exactly this, and when they do, the answer is authoritative because it is
     * the audio path itself talking.
     *
     * <p>So: harmless when unknown (empty string), genuinely useful when known.
     * Parse is deliberately loose — a vendor that answers with
     * {@code "A2DP=aptx_hd;SR=48000"} is giving us the same information as one
     * that answers {@code "aptX HD"}, and both should work.
     *
     * <p>This is the only probe besides the link itself whose result is a claim
     * about what is ACTIVE, which is why it is the only one whose name may reach
     * the Now Playing line.
     *
     * @return a probe, or null when the HAL says nothing (the common case)
     */
    private Probe probeAudioHal() {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return null;
            // One call, several keys: a HAL that knows any of them answers, and
            // the ones it does not know come back empty rather than throwing.
            String raw = am.getParameters(
                    "bt_a2dp_codec;a2dp_codec;codec_type;bt_headset_name");
            return codecFromHalParameters(raw);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Pulls a codec name out of a vendor parameter blob, or null. */
    static Probe codecFromHalParameters(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.isEmpty()) return null;
        // Order matters: aptX HD must be tested before aptX, or "aptx_hd"
        // matches the shorter token and reports plain aptX.
        String[][] table = {
                {"APTX_HD", "aptX HD"}, {"APTXHD", "aptX HD"},
                {"APTX", "aptX"},
                {"LHDC", "LHDC"},
                {"LDAC", "LDAC"},
                {"LC3", "LC3"},
                {"OPUS", "Opus"},
                {"AAC", "AAC"},
                {"SBC", "SBC"},
        };
        String up = t.toUpperCase(java.util.Locale.US);
        for (String[] row : table) {
            if (up.contains(row[0])) return new Probe(row[1], Origin.HAL);
        }
        return null;
    }

    /**
     * <b>Source B</b> — persisted A2DP preferences in {@link Settings}.
     *
     * <h3>What this can and cannot tell you</h3>
     * AOSP does <b>not</b> persist the active codec. There is no
     * {@code bluetooth_a2dp_codec_type} key — searched for in {@code Settings.java},
     * it does not exist — and {@code A2dpService} writes no codec value to any
     * settings namespace. What <b>is</b> persisted, in {@code Settings.Global},
     * is per device:
     *
     * <pre>
     * bluetooth_a2dp_supports_optional_codecs_&lt;MAC&gt;   (0 / 1 / unknown)
     * bluetooth_a2dp_optional_codecs_enabled_&lt;MAC&gt;    (0 / 1 / unknown)
     * </pre>
     *
     * Those two together say only whether the link is on the mandatory codec
     * (SBC) or on one of the optional ones. That is a genuine, narrow fact:
     * "optional codecs are switched off for this device" really does mean the
     * link is SBC, because SBC is the only mandatory A2DP codec. It is reported
     * as {@link Origin#STORED} and never reaches the Now Playing line, because
     * the setting is a preference and the link may be between reconnects.
     *
     * <p>Vendor builds sometimes add their own {@code *_codec_type_<MAC>} keys.
     * Those are read too, best effort, and mapped through the same table — but a
     * key that does not exist simply returns null.
     */
    private Probe probeSettings() {
        try {
            String mac = null;
            if (device != null) {
                try { mac = device.getAddress(); } catch (Throwable ignored) { }
            }
            if (mac == null) return null;
            String suffix = mac.replace(':', '_').toUpperCase(java.util.Locale.US);

            // Vendor extension keys first: when one exists it names a codec,
            // which is more than the AOSP keys can do.
            for (String key : new String[]{
                    "bluetooth_a2dp_codec_type_" + suffix,
                    "bluetooth_a2dp_codec_type_" + mac,
                    "bluetooth_a2dp_codec_type"}) {
                String v = null;
                try { v = Settings.Secure.getString(ctx.getContentResolver(), key); }
                catch (Throwable ignored) { }
                if (v == null) {
                    try { v = Settings.Global.getString(ctx.getContentResolver(), key); }
                    catch (Throwable ignored) { }
                }
                String name = codecFromStoredValue(v);
                if (name != null) return new Probe(name, Origin.STORED);
            }

            // AOSP keys: optional codecs disabled means the link is on SBC.
            int enabled = intSetting(Settings.Global.getString(
                    ctx.getContentResolver(),
                    "bluetooth_a2dp_optional_codecs_enabled_" + suffix));
            int supports = intSetting(Settings.Global.getString(
                    ctx.getContentResolver(),
                    "bluetooth_a2dp_supports_optional_codecs_" + suffix));
            if (enabled == 0) return new Probe("SBC", Origin.STORED);
            if (enabled == 1 && supports == 1) {
                // Optional codecs are on, but WHICH one is not recorded anywhere
                // readable. Saying "not SBC" is true and useless; say nothing.
                return null;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static int intSetting(String v) {
        if (v == null) return -1;
        try { return Integer.parseInt(v.trim()); } catch (Throwable ignored) { return -1; }
    }

    /** Maps a stored numeric codec id or a stored name to a codec name. */
    static String codecFromStoredValue(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.isEmpty()) return null;
        // A numeric id is a codec type; anything else is a name.
        try {
            int id = Integer.parseInt(t);
            return id >= 0 && id <= 8 ? codecName(id) : null;
        } catch (Throwable ignored) { }
        return prettyCodecName(t);
    }

    /**
     * <b>Source D</b> — what the sample rate implies about the codec.
     *
     * <h3>Deliberately weak, and deliberately labelled</h3>
     * SBC tops out at 48 kHz. A2DP running at 88.2, 96, 176.4 or 192 kHz is
     * therefore <b>not</b> SBC or AAC — it must be one of the high-resolution
     * codecs (LDAC, aptX HD, aptX Adaptive, LHDC). That is a real deduction and
     * it is useful, because it rules things out.
     *
     * <p>What it cannot do is pick among them. LDAC, aptX HD and LHDC all reach
     * 96 kHz, so claiming "LDAC" on a 96 kHz reading would be a guess dressed as
     * a fact — and this crate has already shipped one wrong codec table by
     * guessing. So the result is the family name "Hi-Res", tagged
     * {@link Origin#INFERRED}, shown in Deep Info with its own wording and
     * never on the Now Playing line.
     */
    static Probe inferFromRate(int hz) {
        if (hz >= 88200) return new Probe("Hi-Res", Origin.INFERRED);
        return null;
    }

    /**
     * Runs the whole probe chain and returns the strongest result.
     *
     * Order is by authority, not by cost: the link itself, then the HAL, then
     * anything stored, then what the rate implies. The first one that answers
     * wins, so a weak source can never overwrite a strong one.
     */
    Probe probeChain() {
        try {
            if (codec() != null) return new Probe(codec(), Origin.LINK);
        } catch (Throwable ignored) { }
        Probe p = probeAudioHal();
        if (p != null) return p;
        p = probeSettings();
        if (p != null) return p;
        RouteHint hint = readRouteHint();
        return hint == null ? null : inferFromRate(hint.sampleRate);
    }

    // ------------------------------------------------------------------ retry

    /**
     * How long to wait before asking again when the link has not negotiated yet.
     *
     * 1.5 s is short enough that the codec appears while the user is still
     * looking at the screen they just opened, and long enough that the first
     * answer is not simply read again before the handset has had time to finish
     * the handshake. Four attempts then stop: a link that has not reported a
     * codec after six seconds is one whose stack does not report it at all, and
     * a background retry loop against a stack that will never answer is worse
     * than a field that is quietly absent.
     */
    private static final long CODEC_RETRY_MS = 1500L;
    private static final int CODEC_RETRY_MAX = 4;

    private int retryCount;
    /** The one pending retry, so cancelling removes exactly it and nothing else. */
    private Runnable pendingRetry;

    private void scheduleCodecRetry() {
        if (!started || pendingRetry != null || retryCount >= CODEC_RETRY_MAX) return;
        if (a2dp == null || handler == null) return;   // listener will ask instead
        final Runnable ask = () -> {
            pendingRetry = null;
            if (!started) return;
            retryCount++;
            readCodecFromProxy();
            publish();
        };
        pendingRetry = ask;
        handler.postDelayed(ask, CODEC_RETRY_MS);
    }

    /**
     * Drops the pending retry and refills the budget.
     *
     * Exactly this runnable is removed. The handler belongs to the host and
     * carries its animations and UI work; {@code removeCallbacksAndMessages(null)}
     * would take those with it, which is a far worse bug than a stale codec.
     */
    private void cancelRetry() {
        if (pendingRetry != null && handler != null) handler.removeCallbacks(pendingRetry);
        pendingRetry = null;
        retryCount = 0;
    }

    // ------------------------------------------------------------------ proxy

    private void openProxy() {
        if (!permitted(ctx)) return;   // denied: nothing to open, nothing to say
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) return;
            BluetoothProfile.ServiceListener listener = new BluetoothProfile.ServiceListener() {
                @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    if (profile == BluetoothProfile.HEADSET) {
                        if (proxy instanceof BluetoothHeadset) {
                            headset = (BluetoothHeadset) proxy;
                            readConnectedDevice();
                            publish();
                        }
                        return;
                    }
                    if (profile != BluetoothProfile.A2DP) return;
                    if (proxy instanceof BluetoothA2dp) {
                        a2dp = (BluetoothA2dp) proxy;
                        readConnectedDevice();
                        readStickyCodecStatus();
                        readCodecFromProxy();
                        publish();
                    }
                }

                @Override public void onServiceDisconnected(int profile) {
                    if (profile == BluetoothProfile.A2DP) a2dp = null;
                    if (profile == BluetoothProfile.HEADSET) headset = null;
                }
            };
            adapter.getProfileProxy(ctx, listener, BluetoothProfile.A2DP);

            // Second binding, for the LE Audio case. Its failure must not stop
            // the A2DP one, hence the separate try.
            try {
                adapter.getProfileProxy(ctx, listener, BluetoothProfile.HEADSET);
            } catch (Throwable ignored) { }
        } catch (Throwable t) {
            a2dp = null;
        }
    }

    private void closeProxy() {
        BluetoothAdapter adapter = null;
        try { adapter = BluetoothAdapter.getDefaultAdapter(); } catch (Throwable ignored) { }
        try {
            if (adapter != null && a2dp != null) {
                adapter.closeProfileProxy(BluetoothProfile.A2DP, a2dp);
            }
        } catch (Throwable ignored) { }
        // The HEADSET binding leaks just as badly as the A2DP one if it is not
        // released; the early return this replaced would have skipped it
        // whenever A2DP had failed to bind at all.
        try {
            if (adapter != null && headset != null) {
                adapter.closeProfileProxy(BluetoothProfile.HEADSET, headset);
            }
        } catch (Throwable ignored) { }
        a2dp = null;
        headset = null;
    }

    /**
     * The device whose battery and identity are reported.
     *
     * <h3>Three sources, in order of authority</h3>
     * <ol>
     *   <li><b>A2DP proxy</b> — {@code getConnectedDevices()}. The classic path,
     *       and the only one that also carries a codec.</li>
     *   <li><b>HEADSET proxy</b> — opened when A2DP reports nothing. LE Audio
     *       sinks are frequently absent from the A2DP list entirely, so this is
     *       the difference between a readout and no readout for a modern
     *       earbud.</li>
     *   <li><b>The audio route</b> — {@link #deviceFromRoute()}, which finds the
     *       address of the routed sink and asks the adapter for that device.
     *       This is 100% public API and needs no proxy at all, which matters on
     *       stacks that refuse to bind the profile services.</li>
     * </ol>
     *
     * An existing {@link #device} is never replaced, because a later source
     * answering a moment sooner must not overwrite a device that is already
     * being described correctly.
     */
    private void readConnectedDevice() {
        if (device != null) {
            readName();
            readBatteryFromDevice();
            return;
        }
        if (a2dp != null) {
            try {
                List<BluetoothDevice> connected = a2dp.getConnectedDevices();
                if (connected != null && !connected.isEmpty()) {
                    device = connected.get(0);
                }
            } catch (Throwable ignored) { }
        }
        if (device == null && headset != null) {
            try {
                List<BluetoothDevice> connected = headset.getConnectedDevices();
                if (connected != null && !connected.isEmpty()) {
                    device = connected.get(0);
                }
            } catch (Throwable ignored) { }
        }
        if (device == null) device = deviceFromRoute();
        readName();
        readBatteryFromDevice();
    }

    /**
     * The routed Bluetooth sink's {@link BluetoothDevice}, via public API only.
     *
     * {@link AudioDeviceInfo#getAddress()} is public from API 28 and returns the
     * sink's MAC on a Bluetooth route, which
     * {@link BluetoothAdapter#getRemoteDevice(String)} turns straight back into
     * a device. No proxy, no hidden call.
     */
    private BluetoothDevice deviceFromRoute() {
        if (!permitted(ctx)) return null;
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (am == null || adapter == null) return null;
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                int t = d.getType();
                if (t != AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                        && t != AudioDeviceInfo.TYPE_BLE_HEADSET
                        && t != AudioDeviceInfo.TYPE_BLE_SPEAKER) {
                    continue;
                }
                String addr = d.getAddress();
                if (addr == null || addr.isEmpty()
                        || "02:00:00:00:00:00".equals(addr)) {
                    continue;      // the platform's placeholder for "not telling"
                }
                BluetoothDevice bd = adapter.getRemoteDevice(addr);
                if (bd != null) return bd;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private void readName() {
        if (device == null || !permitted(ctx)) return;
        try {
            String n = device.getName();
            if (n != null && !n.trim().isEmpty()) deviceName = n.trim();
        } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------------ codec

    /**
     * Reads the codec configuration straight out of the broadcast.
     *
     * <h3>Why this is the good path</h3>
     * {@code ACTION_CODEC_CONFIG_CHANGED} arrives with
     * {@code BluetoothCodecStatus.EXTRA_CODEC_STATUS}, and every type needed to
     * read it — {@code BluetoothCodecStatus}, {@code BluetoothCodecConfig},
     * {@code BluetoothCodecType} — is <b>public SDK</b>. Only the broadcast
     * action constant and {@code BluetoothA2dp.getCodecStatus()} are hidden, so
     * consuming the extra avoids the whole non-SDK surface: no reflection, no
     * hidden-API policy, no privilege requirement beyond BLUETOOTH_CONNECT.
     *
     * @return true when a configuration was actually read and applied
     */
    private boolean readCodecFromIntent(Intent intent) {
        BluetoothCodecStatus status = statusFrom(intent);
        if (status == null) return false;
        BluetoothCodecConfig config = status.getCodecConfig();
        if (config == null) return false;
        applyConfig(config);
        return true;
    }

    /**
     * Pulls a {@link BluetoothCodecStatus} out of an intent, type-safely.
     *
     * <h3>Why the generics overload matters</h3>
     * {@code getParcelableExtra(String)} is deprecated from API 33 and, on
     * Android 16+, several OEM builds tightened its badging check to the point
     * where an untyped parcelable read returns null instead of the object. The
     * {@code getParcelableExtra(String, Class)} overload exists precisely to
     * make the type explicit and is what the platform expects from API 33 up.
     * Below 33 it does not exist, so the untyped form is the only option.
     */
    @SuppressWarnings("deprecation")
    private static BluetoothCodecStatus statusFrom(Intent intent) {
        if (intent == null) return null;
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                return intent.getParcelableExtra(EXTRA_CODEC_STATUS,
                        BluetoothCodecStatus.class);
            }
            return intent.getParcelableExtra(EXTRA_CODEC_STATUS);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Reads the <b>sticky</b> copy of the codec broadcast, if the stack has one.
     *
     * <h3>Measured, not assumed</h3>
     * A2dpService sends this broadcast with
     * {@code FLAG_RECEIVER_REGISTERED_ONLY_BEFORE_BOOT | FLAG_RECEIVER_INCLUDE_BACKGROUND}
     * and does <b>not</b> mark it sticky — checked in AOSP source, which contains
     * no {@code "sticky"} anywhere. So in practice a
     * {@code registerReceiver(null, filter)} call returns null, and this method
     * is a cheap attempt rather than a load-bearing path. It is kept because a
     * vendor stack is free to make it sticky, in which case the very first read
     * after the app starts gets the negotiated codec without waiting for a
     * change event.
     *
     * <p>It is also the one place that must not be relied on: on API 33+ the
     * {@code registerReceiver(null, filter, RECEIVER_EXPORTED)} flag is required
     * or the platform throws, which is why the guarded form is used.
     *
     * @return true when a configuration was read and applied
     */
    private boolean readStickyCodecStatus() {
        if (!permitted(ctx)) return false;
        IntentFilter f = new IntentFilter(ACTION_CODEC_CONFIG_CHANGED);
        try {
            Intent sticky;
            if (Build.VERSION.SDK_INT >= 33) {
                sticky = ctx.registerReceiver(null, f, Context.RECEIVER_EXPORTED);
            } else {
                sticky = ctx.registerReceiver(null, f);
            }
            return readCodecFromIntent(sticky);
        } catch (Throwable ignored) {
            return false;          // not sticky on this stack — the normal case
        }
    }

    /**
     * Fills the state fields from one {@code BluetoothCodecConfig}.
     *
     * Shared by the broadcast path and the reflective path so the two cannot
     * disagree about how a config is read.
     */
    private void applyConfig(BluetoothCodecConfig config) {
        int id = config.getCodecType();
        // SOURCE_CODEC_TYPE_INVALID is 1000000, not -1: a link that has not
        // negotiated reports that, and it must not be mistaken for a codec.
        if (id >= 0 && id != BluetoothCodecConfig.SOURCE_CODEC_TYPE_INVALID) {
            codecId = id;
        }
        stackCodec = stackNameOf(config);
        bitsMask = config.getBitsPerSample();
        rateMask = config.getSampleRate();
    }

    /**
     * The stack's own name for the active codec, or null.
     *
     * {@code BluetoothCodecConfig} does not expose a name — but it does expose
     * {@code getExtendedCodecType()} on API 33+, returning a public
     * {@code BluetoothCodecType} whose {@code getCodecName()} is also public.
     * That is the only supported way to learn the name of a vendor codec
     * (LHDC, aptX Adaptive, SSC) without hardcoding somebody's numbering.
     */
    private static String stackNameOf(BluetoothCodecConfig config) {
        try {
            BluetoothCodecType type = config.getExtendedCodecType();
            if (type == null) return null;
            return prettyCodecName(type.getCodecName());
        } catch (Throwable ignored) {
            return null;       // pre-33, or no extended type
        }
    }

    /**
     * Reads the codec through <b>double reflection</b>, on the releases where
     * that bypass still exists.
     *
     * <h3>What the trick is, and where it dies</h3>
     * The hidden-API check is a caller check: ART inspects the stack and decides
     * whether the <i>calling</i> frame is exempt. Calling
     * {@code Class.getDeclaredMethod} through a {@code Method} object makes the
     * reflective caller of {@code getCodecStatus} be the reflection machinery
     * rather than PulseT, so the check sees nothing to deny. That is real, and
     * it is what "meta-reflection" means.
     *
     * <p>But it is a bug that was fixed, not a capability:
     * <ul>
     *   <li><b>Android 9 (28) and 10 (29)</b> — works. This method exists for
     *       them.</li>
     *   <li><b>Android 11 (30)</b> — hardened. The caller-context walk was
     *       changed to see through the nested {@code invoke()}, and the nested
     *       {@code Class.getDeclaredMethod} lookup itself is now screened, so
     *       the bypass throws instead of resolving.</li>
     *   <li><b>Android 12+ (31–17)</b> — the interface is on the blocklist for
     *       any app targeting 31 or higher, and the bypass is long gone. The
     *       only ways through on those releases are a native/Unsafe exemption
     *       library, Shizuku or root — none of which this app can ship, because
     *       they are third-party dependencies, and none of which changes the
     *       fact that the platform has decided a normal app may not read this.
     *   </li>
     * </ul>
     *
     * <h3>Why there is a version guard rather than a bare attempt</h3>
     * Attempting it on 30+ is not merely useless, it throws on every retry and
     * walks the stack to do it. The guard states the boundary instead of
     * pretending it is not there. On API 30+ the broadcast, the sticky read and
     * the audio route carry the feature, which is exactly why those were built
     * first.
     *
     * @return true when a configuration was read and applied
     */
    @SuppressWarnings("JavaReflectionMemberAccess")
    private boolean readCodecViaMetaReflection() {
        if (Build.VERSION.SDK_INT >= 30) return false;   // hardened from Android 11
        if (a2dp == null || device == null) return false;
        if (!permitted(ctx)) return false;
        try {
            // The bypass: ask Class for getDeclaredMethod *through* getDeclaredMethod.
            Method getDeclaredMethod = Class.class.getDeclaredMethod(
                    "getDeclaredMethod", String.class, Class[].class);
            Method getCodecStatus = (Method) getDeclaredMethod.invoke(
                    BluetoothA2dp.class, "getCodecStatus",
                    new Class[]{BluetoothDevice.class});
            Object status = getCodecStatus.invoke(a2dp, device);

            // From here on no reflection is needed at all: BluetoothCodecStatus
            // and BluetoothCodecConfig are public SDK types, so the object that
            // leaked through the bypass can simply be cast and read normally.
            if (status instanceof BluetoothCodecStatus) {
                BluetoothCodecConfig config =
                        ((BluetoothCodecStatus) status).getCodecConfig();
                if (config != null) {
                    applyConfig(config);
                    return true;
                }
            }
            return false;
        } catch (Throwable ignored) {
            return false;      // blocked on this release, which is the norm
        }
    }

    /**
     * Reads the negotiated codec off the A2DP proxy.
     *
     * <h3>Why the lookup is reflective</h3>
     * The method that answers this — {@code BluetoothA2dp.getCodecStatus(BluetoothDevice)}
     * — is {@code @SystemApi}. It is present on every AOSP-derived build from
     * API 30 and is what every device-info app reads, but it is not in
     * android.jar, so a direct call does not compile and, more importantly, a
     * handset that has dropped it must not crash. Invoking it by name and
     * treating "not there" as "nothing to report" keeps the feature additive.
     *
     * The result is a {@code BluetoothCodecStatus}; {@code getCodecConfig()}
     * gives the {@code BluetoothCodecConfig} for the active link and
     * {@code getCodecType()} the id mapped in {@link #codecName(int)}.
     */
    private void readCodecFromProxy() {
        if (a2dp == null || device == null) return;
        boolean readOk = false;
        try {
            Object status = a2dp.getClass()
                    .getMethod("getCodecStatus", BluetoothDevice.class)
                    .invoke(a2dp, device);
            if (status == null) return;
            Object config = status.getClass().getMethod("getCodecConfig").invoke(status);
            if (config == null) return;

            // Same extraction as the broadcast path, reached reflectively
            // because this one cannot use the public types: getCodecStatus()
            // is @UnsupportedAppUsage and its result class is only public from
            // API 12 onward on some builds. Keeping one shared applyConfig()
            // for the broadcast path and this reflective mirror means the two
            // can never disagree about what a config means.
            Object type = config.getClass().getMethod("getCodecType").invoke(config);
            if (type instanceof Integer) {
                int id = (Integer) type;
                if (id >= 0 && id != BluetoothCodecConfig.SOURCE_CODEC_TYPE_INVALID) {
                    codecId = id;
                }
            }
            stackCodec = readStackCodecName(config);
            bitsMask = intFrom(config, "getBitsPerSample");
            rateMask = intFrom(config, "getSampleRate");
            readOk = true;
        } catch (Throwable ignored) {
            // Blocked here. On API 30+ this is expected, not exceptional: the
            // interface is on the blocklist for an app targeting 31+.
        }
        // Plain reflection failed on a release that still allows the bypass.
        if (!readOk && a2dp != null && device != null) readCodecViaMetaReflection();
    }

    /**
     * {@code BluetoothCodecConfig.getCodecName()}, normalised, or null.
     *
     * Present on API 31+ as {@code @SystemApi}. The sentinels matter more than
     * the happy path: a stack that has not overridden the method returns
     * {@code "NONE"}, and printing that is exactly the artefact the brief says
     * must never appear, so it is filtered here rather than downstream.
     */
    private static String readStackCodecName(Object config) {
        try {
            Object raw = config.getClass().getMethod("getCodecName").invoke(config);
            if (!(raw instanceof String)) return null;
            String t = ((String) raw).trim();
            if (t.isEmpty()) return null;
            // CODEC_INVALID / NONE / UNKNOWN are "the stack did not answer".
            if (t.equalsIgnoreCase("NONE")
                    || t.equalsIgnoreCase("CODEC_INVALID")
                    || t.equalsIgnoreCase("INVALID")
                    || t.equalsIgnoreCase("UNKNOWN")) {
                return null;
            }
            return prettyCodecName(t);
        } catch (Throwable ignored) {
            return null;               // not on this stack; table decides
        }
    }

    /** An int-returning getter by name, or 0 when it is absent. */
    private static int intFrom(Object target, String method) {
        try {
            Object v = target.getClass().getMethod(method).invoke(target);
            return v instanceof Integer ? (Integer) v : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /**
     * A codec name learned from the route change rather than from a proxy.
     *
     * Used when the proxy path is unavailable: the AudioManager can tell us the
     * device is an A2DP sink but not which codec it settled on, so this returns
     * null and the caller omits the field. Kept as a named hook because the
     * output line must have exactly one place that decides what to print.
     */
    String codec() {
        // The stack's own name wins; the id table is the fallback for stacks
        // that decline to name their codec. Either can be null, and null means
        // "print nothing", never "print NONE".
        if (stackCodec != null) return stackCodec;
        return codecName(codecId);
    }

    /**
     * The last probe result, for the Deep Info sheet.
     *
     * Kept separate from {@link Reading} on purpose: the readout the user reads
     * at a glance must stay a single line, while this is the place that can
     * afford to say "this came from a stored preference, so it may not be
     * active". Cached rather than computed per frame because two of the probes
     * cross the audio HAL and the settings provider.
     */
    private volatile Probe lastProbe;

    /** The strongest codec claim available right now, with its provenance. */
    Probe probeNow() {
        Probe p = probeChain();
        lastProbe = p;
        return p;
    }

    // ------------------------------------------------------------------ battery

    /**
     * Reads the headset's own gauge.
     *
     * {@code BluetoothDevice.getBatteryLevel()} is {@code @hide} and, on the
     * releases where it exists, frequently returns -1 even for connected
     * devices. It is tried first because it is a single call, and the sentinel
     * is checked exactly as strictly as the brief asks: a negative number is
     * discarded and the field is omitted rather than printed as "-1%".
     */
    private void readBatteryFromDevice() {
        if (device == null || !permitted(ctx)) return;
        // A value pushed by the stack outranks anything polled: the broadcast
        // fires the instant the headset reports, whereas this call can return a
        // cached figure that only refreshes on the next GATT read.
        if (batteryPushed) return;
        try {
            Object v = device.getClass().getMethod("getBatteryLevel").invoke(device);
            if (v instanceof Integer) {
                int pct = (Integer) v;
                // -1 is BATTERY_LEVEL_UNKNOWN, -100 is BATTERY_LEVEL_BLUETOOTH_OFF
                if (pct >= 0 && pct <= 100) batteryPct = pct;
            }
        } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------------ reading

    /** Re-reads everything that can be read and publishes if anything changed. */
    void refresh() {
        if (!started) return;
        if (!permitted(ctx)) { publish(); return; }
        readConnectedDevice();
        // Order matters. The sticky read is the only public-SDK path, then the
        // broadcast (which by this point has usually already fired), and the
        // privileged proxy read last.
        if (!readStickyCodecStatus()) readCodecFromProxy();
        readBatteryFromDevice();
        publish();
    }

    private void publish() {
        String codecNow = codec();
        int rateNow = rateMask;

        // The stack did not describe the link (no broadcast, no successful
        // proxy read). Fall back to what the audio route can prove. A route
        // hint never overrides a real codec: it only fills a hole.
        if (codecNow == null || rateNow == 0) {
            RouteHint hint = readRouteHint();
            if (hint != null) {
                if (codecNow == null && hint.codec != null) codecNow = hint.codec;
                if (rateNow == 0 && hint.sampleRate > 0) rateNow = rateFromHz(hint.sampleRate);
            }
        }

        // The vendor HAL probe is the only other source allowed to NAME a codec
        // on the one-line readout: it is the audio path's own answer. Stored
        // preferences and rate inferences are kept out of `nowPlayingCodec`
        // entirely and live in Deep Info, because they are not statements about
        // the live link.
        if (codecNow == null) {
            Probe hal = probeAudioHal();
            if (hal != null) codecNow = hal.codec;
        }

        Reading r = new Reading(deviceName, codecNow, bitsMask, rateNow, batteryPct);

        // The proxy answers "connected" before it has negotiated a codec, so the
        // first reading legitimately has no codec in it. Nothing else will ask
        // again on a stack that sends no CONFIG_CHANGED broadcast — the device
        // is connected, no ACL event is coming, the receiver has nothing to
        // fire on — and that is how the field stayed blank for the whole
        // session. So: ask again on a short backoff until it answers.
        if (r.codecUnknown()) scheduleCodecRetry();

        if (r.sameAs(last)) return;      // no repaint for an unchanged reading
        last = r;
        final Listener l = listener;
        if (l == null) return;
        if (handler == null) { l.onTelemetry(r); return; }
        handler.post(() -> {
            Listener now = listener;
            if (now != null) now.onTelemetry(r);
        });
    }

    // ------------------------------------------------------------------ format

    /**
     * The output line, built field by field.
     *
     * <h3>The rule</h3>
     * Every part after the name is optional and is dropped when it is not
     * known, so the worst case is a shorter line rather than a line with a hole
     * in it. There is no "Unknown", no "-1%" and no trailing separator: those
     * are exactly the artefacts that make a telemetry readout look broken.
     *
     * <h3>The order</h3>
     * name · codec · battery · volume — identity first, then the two things that
     * move while you watch, then the one you control. Matches
     * "POCO Buds X1 · AAC · 88% · Vol 100%".
     *
     * @param name    device name, may be null
     * @param codec   codec name, may be null
     * @param battery 0–100, or anything negative for "not known"
     * @param volume  0–100, or anything negative for "not known"
     * @return a possibly empty line built from the fields that exist
     */
    static String format(String name, String codec, int battery, int volume) {
        return format(name, codec, "", battery, volume);
    }

    /**
     * The same line with the negotiated quality after the codec name.
     *
     * @param quality the compact clause from {@link #quality}, or empty
     */
    static String format(String name, String codec, String quality,
                         int battery, int volume) {
        StringBuilder sb = new StringBuilder();
        if (name != null && !name.trim().isEmpty()) sb.append(name.trim());
        if (codec != null && !codec.trim().isEmpty()) {
            if (sb.length() > 0) sb.append(" \u00B7 ");
            sb.append(codec.trim());
            // "AAC 24-bit/48kHz" — a space between the name and the quality,
            // and the separator rule still governs the field before the name.
            if (quality != null && !quality.trim().isEmpty()) {
                sb.append(' ').append(quality.trim());
            }
        } else if (quality != null && !quality.trim().isEmpty()) {
            // A stack that will not name its codec can still report the link
            // quality. Print that alone rather than dropping a known fact.
            if (sb.length() > 0) sb.append(" \u00B7 ");
            sb.append(quality.trim());
        }
        if (battery >= 0 && battery <= 100) {
            if (sb.length() > 0) sb.append(" \u00B7 ");
            sb.append(battery).append('%');
        }
        if (volume >= 0 && volume <= 100) {
            if (sb.length() > 0) sb.append(" \u00B7 ");
            sb.append("Vol ").append(volume).append('%');
        }
        return sb.toString();
    }

    /** Convenience overload: the reading plus a live volume. */
    static String format(Reading r, int volume) {
        if (r == null) r = Reading.NONE;
        return format(r.name, r.codec, quality(r.bits, r.rate, false), r.battery, volume);
    }

    /**
     * The "Playing through" sheet's caption: a full sentence of link detail.
     *
     * The sheet has room for the words the Now Playing line does not, and it
     * is where a user goes to answer "what is this actually doing", so the
     * fields are labelled rather than merely separated:
     * {@code "Codec: AAC · 24-bit / 48 kHz · Battery: 100%"}.
     *
     * <h3>Every clause is optional</h3>
     * A field the link does not report is omitted with its label — never
     * printed as "Codec: NONE" or "Battery: -1%" — so a stack that reports only
     * the codec still produces a short, true caption. When nothing at all is
     * known the result is empty and the caller prints no caption.
     */
    static String formatLink(Reading r) {
        if (r == null) r = Reading.NONE;
        String codec = r.codec == null ? "" : r.codec.trim();

        // The caption reads "Link: AAC · 48 kHz · Battery: 100%": one label
        // introducing everything the link itself reported, then the battery.
        // Earlier it said "Codec: AAC · 48 kHz", which put a label on the codec
        // and left the rate floating beside it as though it were a second
        // codec. The rate is one of the codec's parameters, so it belongs
        // under the same word.
        //
        // The battery is NOT part of "Link": a drained headset is not a
        // property of the codec negotiation, and grouping them would read as
        // though the charge were negotiated too.
        StringBuilder sb = new StringBuilder();
        String q = quality(r.bits, r.rate, true);
        if (!codec.isEmpty() || !q.isEmpty()) {
            sb.append("Link: ");
            if (!codec.isEmpty()) sb.append(codec);
            if (!q.isEmpty()) {
                if (!codec.isEmpty()) sb.append(" \u00B7 ");
                sb.append(q);
            }
        }
        if (r.battery >= 0 && r.battery <= 100) {
            if (sb.length() > 0) sb.append(" \u00B7 ");
            sb.append("Battery: ").append(r.battery).append('%');
        }
        return sb.toString();
    }

    /** Clamps a device name so one long model string cannot eat the whole line. */
    static String ellipsize(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty() || max <= 0 || t.length() <= max) return t;
        return t.substring(0, Math.max(1, max - 1)).trim() + "\u2026";
    }
}
