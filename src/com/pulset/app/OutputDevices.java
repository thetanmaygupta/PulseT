package com.pulset.app;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;

import java.util.List;

/**
 * Reports what the music is actually coming out of: wired headset, USB DAC,
 * Bluetooth TWS/headset/speaker, the phone speaker, or the TV/Cast sink.
 * Uses AudioManager.getDevices() on API 23+, with fallbacks for older devices.
 */
final class OutputDevices {

    static final int NONE = 0;
    static final int SPEAKER = 1;
    static final int WIRED = 2;
    static final int USB = 3;
    static final int BLUETOOTH = 4;
    static final int HDMI = 5;

    /**
     * The Bluetooth reading attached by MainActivity, or null.
     *
     * The route object is built by {@link #current(Context)} from AudioManager
     * alone, which cannot see codec or headset charge. Rather than have this
     * class hold a proxy it does not own, the host — which does own the watcher
     * — attaches the latest reading here and every caller of
     * {@link #liveDetail} picks it up. Static because the object is cached and
     * compared by identity in places; a per-instance field would go stale on the
     * next rebuild.
     */
    private static volatile BluetoothTelemetry.Reading bluetoothReading =
            BluetoothTelemetry.Reading.NONE;

    static void setBluetoothReading(BluetoothTelemetry.Reading r) {
        bluetoothReading = r == null ? BluetoothTelemetry.Reading.NONE : r;
    }

    static BluetoothTelemetry.Reading bluetoothReading() {
        return bluetoothReading;
    }

    final int kind;
    final String name;      // "WH-1000XM4", "USB DAC · 24-bit/96 kHz", "Phone speaker"
    final String detail;    // "Bluetooth · AAC", "Wired · 3.5 mm", ""
    final int sampleRate;   // device native rate when the platform reports it

    private OutputDevices(int kind, String name, String detail, int sampleRate) {
        this.kind = kind;
        this.name = name;
        this.detail = detail;
        this.sampleRate = sampleRate;
    }

    static final OutputDevices UNKNOWN = new OutputDevices(NONE, "No output", "", 0);

    /** A mutable watcher: keeps the listener plumbing, not a fixed reading. */
    static OutputDevices watch() { return new OutputDevices(NONE, "", "", 0); }

    boolean isExternal() { return kind == WIRED || kind == USB || kind == BLUETOOTH; }

    // ------------------------------------------------------------------ current

    static OutputDevices current(Context ctx) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return UNKNOWN;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            AudioDeviceInfo[] outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            AudioDeviceInfo best = null;
            int bestRank = -1;
            for (AudioDeviceInfo d : outs) {
                int rank = rankOf(d.getType());
                if (rank > bestRank) { bestRank = rank; best = d; }
            }
            if (best != null) return describe(ctx, am, best);
        }

        // Older platforms: infer from the wired route and the Bluetooth stack.
        if (isBluetoothRouteActive(ctx)) {
            return new OutputDevices(BLUETOOTH, "Bluetooth device", "Bluetooth", 0);
        }
        try {
            if (am.isWiredHeadsetOn()) {
                return new OutputDevices(WIRED, "Wired headset", "Wired \u00B7 3.5 mm", 0);
            }
        } catch (Exception ignored) { }
        return speaker(am);
    }

    private static int rankOf(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_DEVICE: return 100;
            case AudioDeviceInfo.TYPE_USB_ACCESSORY: return 95;
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: return 90;
            // LE Audio sinks outrank classic SCO: if an LE headset is the routed
            // output it is what the user is listening on, and reporting "calls
            // (SCO)" for it would be wrong twice over.
            case AudioDeviceInfo.TYPE_BLE_HEADSET: return 88;
            case AudioDeviceInfo.TYPE_BLE_SPEAKER: return 87;
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: return 80;
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: return 70;
            case AudioDeviceInfo.TYPE_LINE_ANALOG:
            case AudioDeviceInfo.TYPE_LINE_DIGITAL: return 60;
            case AudioDeviceInfo.TYPE_HDMI:
            case AudioDeviceInfo.TYPE_HDMI_ARC:
            case AudioDeviceInfo.TYPE_HDMI_EARC: return 50;
            case AudioDeviceInfo.TYPE_DOCK: return 40;
            case AudioDeviceInfo.TYPE_REMOTE_SUBMIX: return 10;
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return 1;
            default: return 0;
        }
    }

    private static OutputDevices describe(Context ctx, AudioManager am, AudioDeviceInfo d) {
        String product = null;
        try { product = d.getProductName() == null ? null : d.getProductName().toString(); }
        catch (Exception ignored) { }
        int sr = 0;
        try { sr = d.getSampleRates() != null && d.getSampleRates().length > 0
                ? d.getSampleRates()[0] : 0; } catch (Exception ignored) { }

        switch (d.getType()) {
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_ACCESSORY:
                // The detail used to start with "USB audio ", which duplicated
                // the route: the line then read "JadeAudio JA11 · USB audio ·
                // 48 kHz · USB DAC · 48%", said USB three times, and overran
                // its one-line width — truncating the percentage off the end.
                // The name identifies the device and the glyph identifies the
                // route, so the detail only has to carry the route.
                //
                // The sample rate is gone from the string entirely. It is a
                // property of the stream rather than of the device, it changes
                // without the device changing, and it was being printed twice.
                // The readout is now exactly "JadeAudio JA11 \u00B7 USB DAC \u00B7 100%":
                // the device, the route the glyph already draws, and the one
                // number that moves while you watch it. sr stays on the object
                // for the quality caption, which is where a format belongs.
                return new OutputDevices(USB, usbProduct(product), "USB DAC", sr);

            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: {
                // The name comes from the platform's product string when it has
                // one, because that is the name the user sees in Settings.
                // bluetoothDetail() used to guess "TWS / earbuds" or
                // "Headphones" from the device CLASS, which put a category where
                // an identity belongs: two different pairs in the same room
                // reported identically. The codec, which is the fact actually
                // worth printing, comes from the A2DP link and is folded in by
                // liveDetail().
                String btName = product;
                if (blank(btName)) {
                    BluetoothTelemetry.Reading r = bluetoothReading;
                    if (r != null && !blank(r.name)) btName = r.name;
                }
                if (blank(btName)) btName = "Bluetooth device";
                return new OutputDevices(BLUETOOTH, btName, "Bluetooth", sr);
            }
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                return new OutputDevices(BLUETOOTH,
                        blank(product) ? "Bluetooth headset" : product,
                        "Bluetooth \u00B7 calls (SCO)", sr);

            // LE Audio. It was not a route at all before: an LE headset fell
            // through to `default` and the app reported the phone speaker while
            // the user was listening on their earbuds. The name comes from the
            // same place the A2DP branch takes it, so the two paths cannot
            // disagree about what the headset is called.
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_BLE_SPEAKER: {
                String leName = product;
                if (blank(leName)) {
                    BluetoothTelemetry.Reading r = bluetoothReading;
                    if (r != null && !blank(r.name)) leName = r.name;
                }
                if (blank(leName)) leName = "Bluetooth LE device";
                return new OutputDevices(BLUETOOTH, leName, "Bluetooth LE", sr);
            }

            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                return new OutputDevices(WIRED,
                        blank(product) ? "Wired headphones" : product,
                        "Wired \u00B7 3.5 mm", sr);
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                return new OutputDevices(WIRED,
                        blank(product) ? "Wired headset" : product,
                        "Wired \u00B7 headset", sr);

            case AudioDeviceInfo.TYPE_HDMI:
            case AudioDeviceInfo.TYPE_HDMI_ARC:
            case AudioDeviceInfo.TYPE_HDMI_EARC:
                return new OutputDevices(HDMI,
                        blank(product) ? "HDMI / TV" : product, "HDMI", sr);

            case AudioDeviceInfo.TYPE_LINE_ANALOG:
            case AudioDeviceInfo.TYPE_LINE_DIGITAL:
            case AudioDeviceInfo.TYPE_DOCK:
                return new OutputDevices(WIRED,
                        blank(product) ? "Line output" : product, "Line out", sr);

            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:
            default:
                return speaker(am);
        }
    }

    /**
     * The phone speaker.
     *
     * The volume percentage used to be formatted into the detail string here,
     * which made it a frozen sample: the object is built once and cached, so
     * "Speaker · 100%" stayed on screen no matter how far the user turned the
     * rocker down. The percentage is now computed live by {@link #liveDetail}
     * and never stored.
     */
    private static OutputDevices speaker(AudioManager am) {
        return new OutputDevices(SPEAKER, "Phone speaker", "Speaker", 0);
    }

    /**
     * The detail line with the CURRENT volume folded in.
     *
     * <h3>It used to be speaker-only, and that was wrong</h3>
     * The note here claimed external routes "have no meaningful STREAM_MUSIC
     * percentage to show". They do: on Android a USB DAC, a Bluetooth sink and
     * a 3.5 mm pair are all driven by STREAM_MUSIC, and the rocker moves that
     * stream whether the output is the phone speaker or a dongle. The practical
     * effect of excluding them was that the one screen telling you where the
     * audio is going was also the one screen that would not tell you how loud
     * it was — which is exactly when you look at it, because the device is in
     * your bag or your ears rather than in your hand.
     *
     * So every route reports it now. The percentage is last in the string and
     * the detail strings above are short enough to leave it room on one line.
     *
     * Read fresh on every call; there is no cache anywhere in this path.
     */
    String liveDetail(Context ctx) {
        int pct = volumePercent(ctx);

        // Bluetooth is the one route with more than a volume to report: the
        // codec the link negotiated and the headset's own charge both move
        // while the user watches. It is formatted field by field so a missing
        // codec or an unreported battery shortens the line instead of leaving
        // a hole (no "-1%", no "Unknown", no dangling separator).
        //
        // Everything else keeps the simple "route · volume" shape.
        if (kind == BLUETOOTH) {
            String line = outputFacts(ctx);
            if (!line.isEmpty()) return line;
            // Nothing known at all — fall through so the line is still the
            // volume, not blank.
        }

        if (pct < 0) return detail;
        if (detail == null || detail.isEmpty()) return pct + "%";
        return detail + " \u00B7 " + pct + "%";
    }

    /**
     * The detail WITHOUT the live volume, for callers that print the volume
     * themselves.
     *
     * The Now Playing output line uses {@link #formatOutputLine} instead, which
     * is the "name · codec · battery · Vol n%" shape; this exists so the sheet
     * caption and the debug dump can ask for "codec + battery" alone without
     * duplicating the field rules.
     */
    String telemetryDetail() {
        if (kind != BLUETOOTH) return detail;
        BluetoothTelemetry.Reading r = bluetoothReading;
        return BluetoothTelemetry.format(null,
                r == null ? null : r.codec, quality(r),
                r == null ? -1 : r.battery, -1);
    }

    /** True when the link reported anything worth printing at all. */
    boolean hasTelemetry() {
        return !telemetryDetail().isEmpty();
    }

    /**
     * The compact "24-bit/48kHz" clause, or "" when the link did not say.
     *
     * Kept here rather than in MainActivity so the screen and the sheet cannot
     * disagree about what the link negotiated — the same rule that made both
     * surfaces read one formatter in the first place.
     */
    private static String quality(BluetoothTelemetry.Reading r) {
        return r == null ? "" : BluetoothTelemetry.quality(r.bits, r.rate, false);
    }

    /**
     * The "Playing through" sheet's caption: labelled link detail, no name.
     *
     * The name is the sheet's heading, so it is excluded here for the same
     * reason {@link #outputFacts} excludes it.
     */
    String linkDetail() {
        if (kind != BLUETOOTH) return "";
        return BluetoothTelemetry.formatLink(bluetoothReading);
    }

    /**
     * Everything the line says AFTER the device name: codec, charge, volume.
     *
     * <h3>Why the name is excluded here</h3>
     * Both surfaces print the name themselves — Now Playing prepends it to this
     * string, and the "Playing through" sheet already uses it as the big
     * heading. Building it in once would have printed it twice in the sheet,
     * which is the sort of duplication that reads as a bug.
     *
     * Field rules live in {@link BluetoothTelemetry#format}: a field that is not
     * known is dropped together with the separator in front of it.
     */
    String outputFacts(Context ctx) {
        int pct = volumePercent(ctx);
        if (kind == BLUETOOTH) {
            BluetoothTelemetry.Reading r = bluetoothReading;
            return BluetoothTelemetry.format(null,
                    r == null ? null : r.codec,
                    quality(r),
                    r == null ? -1 : r.battery,
                    pct);
        }
        String d = detail == null ? "" : detail.trim();
        if (pct >= 0) d = d.isEmpty() ? pct + "%" : d + " \u00B7 " + pct + "%";
        return d;
    }

    /**
     * The whole Now Playing line: the device, then whatever is known about it.
     *
     * Fed the live volume on every call, because the caller is the thing that
     * repaints on a rocker press.
     */
    String formatOutputLine(Context ctx) {
        if (kind == SPEAKER) {
            int pct = volumePercent(ctx);
            if (blank(name)) return pct >= 0 ? pct + "%" : "";
            return pct >= 0 ? name + " \u00B7 " + pct + "%" : name;
        }
        String facts = outputFacts(ctx);
        if (blank(name)) return facts;
        return facts.isEmpty() ? name : name + " \u00B7 " + facts;
    }

    /**
     * STREAM_MUSIC volume as 0–100, or -1 when the platform will not say.
     *
     * Math.round rather than a cast: max is device-dependent (15 on most phones,
     * 25 on some Samsungs), so 14/15 must read 93%, not 93.33% or 93.0%.
     */
    static int volumePercent(Context ctx) {
        if (ctx == null) return -1;
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return -1;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            if (max <= 0) return -1;
            int now = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            return Math.max(0, Math.min(100, Math.round(now * 100f / max)));
        } catch (Exception e) {
            return -1;
        }
    }

    private static boolean blank(String s) { return s == null || s.trim().isEmpty(); }

    /**
     * The USB product name without the framework's channel prefix.
     *
     * AudioService builds this string as "USB-Audio - <product>" (some vendors
     * as "USB-Audio <product>"), so the raw token already contains the route
     * the glyph is drawing. Stripping the prefix spends the line's width on the
     * product name, which is the part that identifies the device.
     */
    static String usbProduct(String product) {
        if (blank(product)) return "USB DAC";
        String p = product.trim();
        for (String prefix : new String[]{"USB-Audio - ", "USB-Audio ", "USB-Audio-",
                "USB Audio - ", "USB Audio ", "USB audio "}) {
            if (p.regionMatches(true, 0, prefix, 0, prefix.length())) {
                p = p.substring(prefix.length()).trim();
                break;
            }
        }
        return p.isEmpty() ? "USB DAC" : p;
    }

    static String khz(int hz) {
        if (hz <= 0) return "";
        if (hz % 1000 == 0) return (hz / 1000) + " kHz";
        return String.format(java.util.Locale.US, "%.1f kHz", hz / 1000f);
    }

    // ------------------------------------------------------------------ bluetooth

    /** Reads the connected Bluetooth A2DP/speaker name and what we can learn about it. */
    private static String bluetoothDetail(Context ctx) {
        try {
            android.bluetooth.BluetoothManager bm =
                    (android.bluetooth.BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
            if (bm == null || bm.getAdapter() == null) return "";
            List<BluetoothDevice> connected = bm.getAdapter().getBondedDevices() == null
                    ? null : new java.util.ArrayList<>(bm.getAdapter().getBondedDevices());
            if (connected == null) return "";
            for (BluetoothDevice d : connected) {
                if (d.getBluetoothClass() == null) continue;
                int major = d.getBluetoothClass().getMajorDeviceClass();
                if (major == BluetoothClass.Device.Major.AUDIO_VIDEO) {
                    switch (d.getBluetoothClass().getDeviceClass()) {
                        case BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET:
                            return "TWS / earbuds";
                        case BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES:
                            return "Headphones";
                        case BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER:
                            return "Speaker";
                        case BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO:
                            return "Car audio";
                        default:
                            return "Audio";
                    }
                }
            }
        } catch (Throwable ignored) { }
        return "";
    }

    private static boolean isBluetoothRouteActive(Context ctx) {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            return am.isBluetoothA2dpOn() || am.isBluetoothScoOn();
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ------------------------------------------------------------------ callbacks

    interface Listener { void onOutputChanged(OutputDevices now); }

    private AudioManager am;
    private Handler handler;
    private Listener listener;
    private AudioDeviceCallback callback;   // API 23+
    private android.content.BroadcastReceiver receiver; // older platforms

    /** Watches for headphone/DAC/BT connections so the player can update live. */
    void start(Context ctx, Handler h, Listener l) {
        stop(ctx);
        handler = h;
        listener = l;
        am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            callback = new AudioDeviceCallback() {
                @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) { fire(ctx); }
                @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { fire(ctx); }
            };
            am.registerAudioDeviceCallback(callback, h);
        } else {
            receiver = new android.content.BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) { fire(c); }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            f.addAction(Intent.ACTION_HEADSET_PLUG);
            f.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);
            f.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
            try { Compat.registerExported(ctx, receiver, f); } catch (Exception ignored) { }
        }
        fire(ctx);
    }

    private void fire(final Context ctx) {
        if (handler == null || listener == null) return;
        handler.post(() -> {
            try {
                OutputDevices now = current(ctx);
                if (listener != null) listener.onOutputChanged(now);
            } catch (Exception ignored) { }
        });
    }

    void stop(Context ctx) {
        try {
            if (am != null && callback != null) am.unregisterAudioDeviceCallback(callback);
        } catch (Exception ignored) { }
        callback = null;
        try { if (receiver != null) ctx.unregisterReceiver(receiver); } catch (Exception ignored) { }
        receiver = null;
        listener = null;
    }
}
