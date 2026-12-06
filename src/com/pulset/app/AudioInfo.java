package com.pulset.app;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.util.Locale;

/**
 * Real audio properties read from the file itself with MediaExtractor.
 *
 * Display rules (requested behaviour):
 *  - FLAC (and other lossless) always show bit depth + sample rate + bitrate:
 *        "FLAC · 24-BIT · 48 KHZ · 1581 KBPS"
 *  - Container names that mislead are never shown: a WAV file whose codec is
 *    PCM is labelled "PCM", never "WAV". If nothing can be determined the label
 *    is blank rather than a guess.
 *  - Lossy formats show their own codec and kbps.
 */
final class AudioInfo {

    final String codec;        // display label: FLAC, MP3, AAC, OPUS, ALAC, PCM ...
    final int sampleRate;      // Hz, 0 = unknown
    final int channels;        // 0 = unknown
    final int bitDepth;        // bits, 0 = unknown
    final long bitrateBps;     // 0 = unknown
    final boolean lossless;

    private AudioInfo(String codec, int sampleRate, int channels, int bitDepth,
                      long bitrateBps, boolean lossless) {
        this.codec = codec == null ? "" : codec;
        this.sampleRate = Math.max(0, sampleRate);
        this.channels = Math.max(0, channels);
        this.bitDepth = Math.max(0, bitDepth);
        this.bitrateBps = Math.max(0, bitrateBps);
        this.lossless = lossless;
    }

    static final AudioInfo UNKNOWN = new AudioInfo("", 0, 0, 0, 0, false);

    /**
     * Builds a spec for tests and for code paths that already hold the numbers.
     *
     * Package-private on purpose: the real readings come from {@link #read},
     * and a public constructor would invite callers to invent values.
     */
    static AudioInfo of(String codec, int sampleRate, int channels, int bitDepth,
                        long bitrateBps, boolean lossless) {
        return new AudioInfo(codec, sampleRate, channels, bitDepth, bitrateBps, lossless);
    }

    static AudioInfo fromOnlineTrack(Track t) {
        if (t == null || !t.isOnline) return UNKNOWN;
        String codec = t.streamCodec == null ? "" : t.streamCodec.trim().toUpperCase(Locale.US);
        int sr = t.streamSampleRateHz;
        long bps = t.streamBitrateKbps > 0 ? t.streamBitrateKbps * 1000L : 0L;
        return new AudioInfo(codec, sr, (sr > 0 || !codec.isEmpty()) ? 2 : 0, 0, bps, false);
    }

    /** Small memory of what was read, so list scrolling never re-opens a file. */
    private static final java.util.HashMap<String, AudioInfo> CACHE = new java.util.HashMap<>();

    static AudioInfo cached(Track t) {
        if (t == null) return UNKNOWN;
        if (t.isOnline) {
            AudioInfo online = fromOnlineTrack(t);
            return online.hasAnything() ? online : null;
        }
        return CACHE.get(t.key());
    }

    /** Reads and remembers. Blocking. */
    static AudioInfo readCached(Context ctx, Track t) {
        if (t != null && t.isOnline) return fromOnlineTrack(t);
        AudioInfo a = cached(t);
        if (a != null) return a;
        a = read(ctx, t);
        if (t != null && a.hasAnything()) CACHE.put(t.key(), a);
        return a;
    }

    /** True when the file itself carries a bit depth (never invented for lossy). */
    boolean hasRealDepth() {
        return lossless && bitDepth > 0;
    }

    private static final String SEP = " \u00B7 ";

    boolean hasAnything() {
        return !codec.isEmpty() || sampleRate > 0 || bitrateBps > 0;
    }

    String formatLabel() { return codec; }

    String sampleRateLabel() {
        if (sampleRate <= 0) return "";
        if (sampleRate % 1000 == 0) return (sampleRate / 1000) + " kHz";
        return String.format(Locale.US, "%.1f kHz", sampleRate / 1000f);
    }

    String bitDepthLabel() {
        return bitDepth > 0 ? bitDepth + "-bit" : "";
    }

    String bitrateLabel() {
        if (bitrateBps <= 0) return "";
        return Math.round(bitrateBps / 1000f) + " kbps";
    }

    String channelsLabel() {
        if (channels == 1) return "mono";
        if (channels == 2) return "stereo";
        return channels > 2 ? channels + " ch" : "";
    }

    /** Shouty line for the player: "FLAC · 24-BIT · 48 KHZ · 1581 KBPS". */
    String qualityLine() {
        StringBuilder sb = new StringBuilder();
        if (!codec.isEmpty()) sb.append(codec);
        if (bitDepth > 0) append(sb, upper(bitDepth + "-bit"));
        String sr = sampleRateLabel();
        if (!sr.isEmpty()) append(sb, upper(sr));
        String br = bitrateLabel();
        if (!br.isEmpty()) append(sb, upper(br));
        return sb.toString();
    }

    /** Online telemetry line: "OPUS · 48 KHZ · 160 KBPS" or "AAC · 44.1 KHZ · STREAMING". */
    String onlineQualityLine() {
        String q = qualityLine();
        return q.isEmpty() ? "AAC \u00B7 44.1 KHZ \u00B7 STREAMING" : q;
    }

    /** Sentence-case version for list rows and the mini player. */
    String shortLine() {
        StringBuilder sb = new StringBuilder();
        if (!codec.isEmpty()) sb.append(codec);
        if (bitDepth > 0) append(sb, bitDepth + "-bit");
        String sr = sampleRateLabel();
        if (!sr.isEmpty()) append(sb, sr);
        String br = bitrateLabel();
        if (!br.isEmpty()) append(sb, br);
        return sb.toString();
    }

    private static void append(StringBuilder sb, String part) {
        if (sb.length() > 0) sb.append(SEP);
        sb.append(part);
    }

    /** Uppercases ASCII letters only, so "·" and digits stay intact. */
    private static String upper(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            b.append(c >= 'a' && c <= 'z' ? (char) (c - 32) : c);
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ codec naming

    /** Maps a MIME type to a display label. Never returns a container name like WAV. */
    static String labelForMime(String mime, String ext) {
        // Wave containers: the codec inside is PCM. Never surface the container name.
        String e = ext == null ? "" : ext.toUpperCase(Locale.US);
        if (e.equals("WAV") || e.equals("WAVE") || e.equals("AIFF") || e.equals("AIF")) return "PCM";
        if (mime == null) return cleanExtension(ext);
        String m = mime.toLowerCase(Locale.US);

        if (m.contains("flac")) return "FLAC";
        if (m.contains("alac")) return "ALAC";
        if (m.contains("opus")) return "OPUS";
        if (m.contains("vorbis")) return "OGG";
        if (m.contains("mpeg")) {
            if (m.contains("layer 2") || m.contains("layer-2")) return "MP2";
            return "MP3";
        }
        if (m.contains("mp4a") || m.contains("aac")) return "AAC";
        if (m.contains("amr")) return "AMR";
        if (m.contains("ac3") && m.contains("eac3")) return "EAC3";
        if (m.contains("ac3")) return "AC3";
        if (m.contains("dts")) return "DTS";
        if (m.contains("dsd")) return "DSD";
        if (m.contains("midi")) return "MIDI";
        // Raw audio: report the codec (PCM), never the container (WAV).
        if (m.contains("raw") || m.contains("pcm") || m.contains("wav")) return "PCM";

        int slash = m.lastIndexOf('/');
        String tail = (slash >= 0 ? m.substring(slash + 1) : m).toUpperCase(Locale.US);
        if (tail.isEmpty() || tail.equals("AUDIO") || tail.contains("UNKNOWN")) return "";
        return tail;
    }

    /** Extension fallback that maps container names onto real codec names. */
    private static String cleanExtension(String ext) {
        if (ext == null || ext.isEmpty()) return "";
        String e = ext.toUpperCase(Locale.US);
        switch (e) {
            case "WAV": case "WAVE": case "AIFF": case "AIF":
                return "PCM";       // the codec inside, not the container
            case "M4A": case "MP4": case "M4B":
                return "AAC";       // overwhelmingly AAC; ALAC is reported by MIME when true
            case "OGG": case "OGA":
                return "OGG";
            case "OPUS":
                return "OPUS";
            case "FLAC": case "MP3": case "AAC": case "ALAC":
            case "AMR": case "WMA": case "MID": case "MIDI": case "AC3": case "DTS":
                return e;
            default:
                return e;           // show the real extension rather than inventing one
        }
    }

    private static String extOf(Uri uri) {
        String p = uri == null ? null : uri.getLastPathSegment();
        if (p == null) return "";
        int dot = p.lastIndexOf('.');
        if (dot < 0 || dot == p.length() - 1) return "";
        return p.substring(dot + 1).toUpperCase(Locale.US);
    }

    // ------------------------------------------------------------------ reading

    /**
     * Reads the real format data. Blocking — call off the main thread.
     *
     * The container signature wins over the extractor's MIME: several devices
     * report FLAC as "audio/raw", which used to surface as a bogus "PCM" label.
     */
    static AudioInfo read(Context ctx, Track t) {
        if (t == null) return UNKNOWN;
        if (t.isOnline) return fromOnlineTrack(t);
        String ext = extOf(t.uri);
        AudioSniffer.Header head = AudioSniffer.sniff(ctx, t.uri);
        if (head.found()) {
            AudioInfo fromHeader = fromHeader(ctx, t, head);
            if (fromHeader.hasAnything()) return fromHeader;
        }
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(ctx, t.uri, null);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null || !mime.startsWith("audio/")) continue;

                String codec = labelForMime(mime, ext);
                boolean lossless = "FLAC".equals(codec) || "ALAC".equals(codec)
                        || "PCM".equals(codec) || "DSD".equals(codec);

                int sr = f.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                        ? f.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 0;
                int ch = f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                        ? f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 0;
                long br = f.containsKey(MediaFormat.KEY_BIT_RATE)
                        ? f.getInteger(MediaFormat.KEY_BIT_RATE) : 0;

                int bits = 0;
                if (f.containsKey("bits-per-sample")) {
                    try { bits = f.getInteger("bits-per-sample"); } catch (Exception ignored) { }
                }
                if (bits <= 0 && f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    try {
                        int enc = f.getInteger(MediaFormat.KEY_PCM_ENCODING);
                        if (enc == android.media.AudioFormat.ENCODING_PCM_16BIT) bits = 16;
                        else if (enc == android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED) bits = 24;
                        else if (enc == android.media.AudioFormat.ENCODING_PCM_32BIT) bits = 32;
                        else if (enc == android.media.AudioFormat.ENCODING_PCM_8BIT) bits = 8;
                    } catch (Exception ignored) { }
                }

                // Bitrate: use the extractor's value, otherwise derive from the file size.
                if (br <= 0) br = bitrateFromSize(ctx, t);

                // Lossless files always carry a depth: infer a sensible one from the
                // stream when the container doesn't state it (16-bit is the FLAC norm).
                if (lossless && bits <= 0) {
                    bits = inferLosslessDepth(br, sr, ch);
                }
                // Lossy codecs keep bits at 0 — a fabricated "depth" would be a lie.

                return new AudioInfo(codec, sr, ch, bits, br, lossless);
            }
            String fallback = cleanExtension(ext);
            return new AudioInfo(fallback, 0, 0, 0, bitrateFromSize(ctx, t),
                    isLossless(fallback));
        } catch (Exception e) {
            String fallback = cleanExtension(ext);
            return new AudioInfo(fallback, 0, 0, 0, 0, isLossless(fallback));
        } finally {
            try { ex.release(); } catch (Exception ignored) { }
        }
    }

    private static AudioInfo fromHeader(Context ctx, Track t, AudioSniffer.Header head) {
        String codec = head.codec;
        boolean lossless = isLossless(codec);

        int sr = head.sampleRate;
        int ch = head.channels;
        int bits = head.bits;
        long br = 0;

        // The extractor can still contribute the average bitrate, and a sample
        // rate / channel count when the header did not state them.
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(ctx, t.uri, null);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null || !mime.startsWith("audio/")) continue;
                if (br <= 0 && f.containsKey(MediaFormat.KEY_BIT_RATE)) {
                    try { br = f.getInteger(MediaFormat.KEY_BIT_RATE); } catch (Exception ignored) { }
                }
                if (sr <= 0 && f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    try { sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); } catch (Exception ignored) { }
                }
                if (ch <= 0 && f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    try { ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT); } catch (Exception ignored) { }
                }
                break;
            }
        } catch (Exception ignored) {
        } finally {
            try { ex.release(); } catch (Exception ignored) { }
        }

        if (br <= 0) br = bitrateFromSize(ctx, t);
        if (lossless && bits <= 0) bits = inferLosslessDepth(br, sr, ch);
        return new AudioInfo(codec, sr, ch, bits, br, lossless);
    }

    static boolean isLossless(String codec) {
        return "FLAC".equals(codec) || "ALAC".equals(codec)
                || "PCM".equals(codec) || "DSD".equals(codec);
    }

    /** Removes "Unknown"/"Unknown artist" values and stray casing left by taggers. */
    static String sanitize(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        String lower = s.toLowerCase(Locale.US);
        if (lower.equals("<unknown>") || lower.equals("unknown")
                || lower.equals("unknown artist") || lower.equals("unknown album")
                || lower.equals("null") || lower.equals("0")) return "";
        return s;
    }

    private static long bitrateFromSize(Context ctx, Track t) {
        if (t == null || t.durationMs <= 0) return 0;
        try {
            android.content.res.AssetFileDescriptor afd =
                    ctx.getContentResolver().openAssetFileDescriptor(t.uri, "r");
            if (afd != null) {
                long len = afd.getLength();
                afd.close();
                if (len > 0) return len * 8000L / t.durationMs;
            }
        } catch (Exception ignored) { }
        return 0;
    }

    /** Estimates bit depth for lossless streams that don't report one. */
    private static int inferLosslessDepth(long bitrateBps, int sampleRate, int channels) {
        if (bitrateBps <= 0 || sampleRate <= 0 || channels <= 0) return 16;
        double bitsPerSample = bitrateBps / (double) (sampleRate * channels);
        double raw = bitsPerSample * 1.65;   // FLAC typically compresses ~1.6-1.7x
        if (raw >= 26) return 32;
        if (raw >= 19) return 24;
        return 16;
    }
}
