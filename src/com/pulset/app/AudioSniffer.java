package com.pulset.app;

import java.util.Locale;

/**
 * Identifies what a file really is by reading its first bytes.
 *
 * MediaExtractor is not reliable across devices: on several Xiaomi/MediaTek builds
 * a FLAC stream is reported as {@code audio/raw}, which made the UI claim "PCM".
 * The container signature at offset 0 cannot lie, so the codec is decided here
 * first and the extractor is only used for data it genuinely knows (bitrate).
 *
 * FLAC also carries its exact sample rate, channel count and bit depth in the
 * STREAMINFO block, so those are parsed rather than guessed.
 */
final class AudioSniffer {

    static final int UNKNOWN = 0;
    static final int FLAC = 1;
    static final int WAVE = 2;
    static final int AIFF = 3;
    static final int MP3 = 4;
    static final int OGG = 5;
    static final int MP4 = 6;

    static final class Header {
        int type = UNKNOWN;
        String codec = "";      // display label: FLAC, PCM, MP3, OPUS ...
        int sampleRate;         // 0 = not stated in the header
        int channels;
        int bits;

        boolean found() { return type != UNKNOWN; }
    }

    private AudioSniffer() { }

    /** Never returns null. */
    static Header parse(byte[] b) {
        Header h = new Header();
        if (b == null || b.length < 3) return h;
        boolean atLeast12 = b.length >= 12;

        // ---- FLAC: "fLaC" + STREAMINFO ----
        if (b[0] == 'f' && b[1] == 'L' && b[2] == 'a' && b[3] == 'C') {
            h.type = FLAC;
            h.codec = "FLAC";
            parseFlacStreamInfo(b, h);
            return h;
        }

        // ---- WAVE: "RIFF" .... "WAVE" ----
        if (atLeast12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'A' && b[10] == 'V' && b[11] == 'E') {
            h.type = WAVE;
            h.codec = "PCM";        // the codec inside; the container is never shown
            parseWaveFmt(b, h);
            return h;
        }

        // ---- AIFF: "FORM" .... "AIFF" / "AIFC" ----
        if (atLeast12 && b[0] == 'F' && b[1] == 'O' && b[2] == 'R' && b[3] == 'M'
                && b[8] == 'A' && b[9] == 'I' && b[10] == 'F') {
            h.type = AIFF;
            h.codec = "PCM";
            return h;
        }

        // ---- Ogg: "OggS" ---- (Opus and Vorbis share the container)
        if (b[0] == 'O' && b[1] == 'g' && b[2] == 'g' && b[3] == 'S') {
            h.type = OGG;
            h.codec = contains(b, "OpusHead") ? "OPUS" : "OGG";
            return h;
        }

        // ---- ISO base media: ....ftyp ----
        if (atLeast12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') {
            h.type = MP4;
            if (contains(b, "alac")) h.codec = "ALAC";
            else h.codec = "AAC";   // m4a is overwhelmingly AAC
            return h;
        }

        // ---- MP3: ID3 tag or MPEG frame sync ----
        if (b[0] == 'I' && b[1] == 'D' && b[2] == '3') {
            h.type = MP3;
            h.codec = "MP3";
            return h;
        }
        int c0 = b[0] & 0xFF, c1 = b[1] & 0xFF;
        if (c0 == 0xFF && (c1 & 0xE0) == 0xE0) {
            h.type = MP3;
            h.codec = "MP3";
            return h;
        }

        // ---- DSD ----
        if (b[0] == 'F' && b[1] == 'R' && b[2] == 'M' && b[3] == '8') {
            h.type = UNKNOWN;
            h.codec = "DSD";
            h.type = -1;
            return h;
        }
        return h;
    }

    /**
     * STREAMINFO layout after the 4-byte "fLaC" marker and the 4-byte block header:
     *   offset  8 : min block size (16) max block size (16)
     *   offset 12 : min frame (24) max frame (24)
     *   offset 18 : 20-bit sample rate | 3-bit channels-1 | 5-bit bits-1 | 36-bit samples
     */
    private static void parseFlacStreamInfo(byte[] b, Header h) {
        if (b.length < 26) return;
        if ((b[4] & 0x7F) != 0) return;     // first metadata block must be STREAMINFO (type 0)
        long bits = 0;
        for (int i = 18; i < 26; i++) bits = (bits << 8) | (b[i] & 0xFFL);
        int sampleRate = (int) ((bits >>> 44) & 0xFFFFF);          // 20 bits
        int channels = (int) (((bits >>> 41) & 0x7)) + 1;          // 3 bits
        int depth = (int) (((bits >>> 36) & 0x1F)) + 1;            // 5 bits
        if (sampleRate > 0 && sampleRate <= 768000) h.sampleRate = sampleRate;
        if (channels >= 1 && channels <= 8) h.channels = channels;
        if (depth >= 4 && depth <= 32) h.bits = depth;
    }

    /** RIFF chunk walk until the "fmt " chunk, which holds the real audio format. */
    private static void parseWaveFmt(byte[] b, Header h) {
        int pos = 12;
        while (pos + 8 <= b.length) {
            String id = new String(b, pos, 4, java.nio.charset.StandardCharsets.US_ASCII);
            int size = (b[pos + 4] & 0xFF) | (b[pos + 5] & 0xFF) << 8
                    | (b[pos + 6] & 0xFF) << 16 | (b[pos + 7] & 0xFF) << 24;
            if (size < 0) return;
            int body = pos + 8;
            if (id.equals("fmt ") && body + 16 <= b.length) {
                int channels = (b[body + 2] & 0xFF) | (b[body + 3] & 0xFF) << 8;
                int rate = (b[body + 4] & 0xFF) | (b[body + 5] & 0xFF) << 8
                        | (b[body + 6] & 0xFF) << 16 | (b[body + 7] & 0xFF) << 24;
                int bitsPerSample = (b[body + 14] & 0xFF) | (b[body + 15] & 0xFF) << 8;
                if (channels >= 1 && channels <= 8) h.channels = channels;
                if (rate > 0) h.sampleRate = rate;
                if (bitsPerSample >= 4 && bitsPerSample <= 32) h.bits = bitsPerSample;
                return;
            }
            pos = body + size + (size & 1);     // chunks are word aligned
        }
    }

    /** Reads up to 16 KB of the file and sniffs it. Blocking. */
    static Header sniff(android.content.Context ctx, android.net.Uri uri) {
        Header h = new Header();
        if (uri == null) return h;
        java.io.InputStream in = null;
        try {
            in = ctx.getContentResolver().openInputStream(uri);
            if (in == null) return h;
            byte[] buf = new byte[16384];
            int read = 0;
            while (read < buf.length) {
                int n = in.read(buf, read, buf.length - read);
                if (n <= 0) break;
                read += n;
            }
            if (read <= 0) return h;
            byte[] exact = new byte[read];
            System.arraycopy(buf, 0, exact, 0, read);
            return parse(exact);
        } catch (Exception e) {
            return h;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) { }
        }
    }

    private static boolean contains(byte[] haystack, String needle) {
        byte[] n = needle.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        outer:
        for (int i = 0; i + n.length <= haystack.length; i++) {
            for (int j = 0; j < n.length; j++) {
                if (haystack[i + j] != n[j]) continue outer;
            }
            return true;
        }
        return false;
    }

    static String describe(Header h) {
        return String.format(Locale.US, "%s %dHz %dch %dbit",
                h.codec, h.sampleRate, h.channels, h.bits);
    }
}
