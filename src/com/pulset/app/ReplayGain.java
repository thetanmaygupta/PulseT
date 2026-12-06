package com.pulset.app;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java ReplayGain metadata reader and perceptual loudness leveling.
 *
 * <p>Reads {@code REPLAYGAIN_TRACK_GAIN} and {@code REPLAYGAIN_ALBUM_GAIN}
 * tags from ID3v2 ({@code TXXX}), Vorbis comments (FLAC / OGG / OPUS), and
 * MP4/M4A freeform atoms when available, and falls back to gentle perceptual
 * loudness leveling when tags are absent (including online streams).
 */
final class ReplayGain {

    static final float DEFAULT_TRACK_LEVEL_DB = -2.0f;
    static final float DEFAULT_ALBUM_LEVEL_DB = -1.5f;
    private static final float MIN_DB = -12.0f;
    private static final float MAX_DB = 6.0f;
    private static final int HEADER_READ_LIMIT = 256 * 1024;

    static final class GainTags {
        static final GainTags NONE = new GainTags(false, 0f, false, 0f);

        final boolean hasTrack;
        final float trackGainDb;
        final boolean hasAlbum;
        final float albumGainDb;

        GainTags(boolean hasTrack, float trackGainDb, boolean hasAlbum, float albumGainDb) {
            this.hasTrack = hasTrack;
            this.trackGainDb = trackGainDb;
            this.hasAlbum = hasAlbum;
            this.albumGainDb = albumGainDb;
        }
    }

    private static final Map<String, GainTags> CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, GainTags>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, GainTags> e) {
                    return size() > 256;
                }
            });

    private ReplayGain() { }

    static GainTags cached(Track t) {
        if (t == null) return null;
        return CACHE.get(t.key());
    }

    static GainTags readTags(Context ctx, Track t) {
        if (t == null) return GainTags.NONE;
        String key = t.key();
        GainTags hit = CACHE.get(key);
        if (hit != null) return hit;

        GainTags parsed = GainTags.NONE;
        if (!t.isOnline) {
            parsed = readLocalTags(ctx, t);
        }
        CACHE.put(key, parsed);
        return parsed;
    }

    static float gainDbFor(Context ctx, Track t, String mode) {
        if (t == null || Prefs.RG_OFF.equals(mode)) return 0f;
        GainTags tags = readTags(ctx, t);
        if (Prefs.RG_ALBUM.equals(mode)) {
            if (tags.hasAlbum) return clampDb(tags.albumGainDb);
            if (tags.hasTrack) return clampDb(tags.trackGainDb);
            return DEFAULT_ALBUM_LEVEL_DB;
        }
        if (Prefs.RG_TRACK.equals(mode)) {
            if (tags.hasTrack) return clampDb(tags.trackGainDb);
            if (tags.hasAlbum) return clampDb(tags.albumGainDb);
            return DEFAULT_TRACK_LEVEL_DB;
        }
        return 0f;
    }

    static float cachedLinearScale(Track t, String mode) {
        if (t == null || Prefs.RG_OFF.equals(mode)) return 1.0f;
        GainTags tags = CACHE.get(t.key());
        if (tags == null) {
            if (t.isOnline) {
                return linearScale(Prefs.RG_ALBUM.equals(mode)
                        ? DEFAULT_ALBUM_LEVEL_DB : DEFAULT_TRACK_LEVEL_DB);
            }
            return 1.0f;
        }
        float db;
        if (Prefs.RG_ALBUM.equals(mode)) {
            db = tags.hasAlbum ? tags.albumGainDb
                    : (tags.hasTrack ? tags.trackGainDb : DEFAULT_ALBUM_LEVEL_DB);
        } else {
            db = tags.hasTrack ? tags.trackGainDb
                    : (tags.hasAlbum ? tags.albumGainDb : DEFAULT_TRACK_LEVEL_DB);
        }
        return linearScale(clampDb(db));
    }

    static float linearScale(float db) {
        float clamped = clampDb(db);
        // MediaPlayer.setVolume / WebAudioEngine.setVolume take [0..1];
        // positive gain cannot exceed 1.0 via setVolume alone, so clamp safely.
        double lin = Math.pow(10.0, clamped / 20.0);
        if (lin > 1.0) lin = 1.0;
        if (lin < 0.20) lin = 0.20;
        return (float) lin;
    }

    private static float clampDb(float db) {
        if (Float.isNaN(db) || Float.isInfinite(db)) return 0f;
        return Math.max(MIN_DB, Math.min(MAX_DB, db));
    }

    static float parseDb(String raw) {
        if (raw == null) return Float.NaN;
        String s = raw.trim().toLowerCase(Locale.US)
                .replace("db", "")
                .replace(",", ".")
                .trim();
        if (s.isEmpty()) return Float.NaN;
        try {
            return Float.parseFloat(s);
        } catch (NumberFormatException ignored) {
            return Float.NaN;
        }
    }

    private static GainTags readLocalTags(Context ctx, Track t) {
        byte[] header = readHeaderBytes(ctx, t);
        if (header == null || header.length == 0) return GainTags.NONE;
        return parseFromHeaderBytes(header);
    }

    static GainTags parseFromHeaderBytes(byte[] data) {
        if (data == null || data.length == 0) return GainTags.NONE;
        String latin = new String(data, StandardCharsets.ISO_8859_1);
        String lower = latin.toLowerCase(Locale.US);

        Float trackDb = extractTagDb(latin, lower, "replaygain_track_gain");
        Float albumDb = extractTagDb(latin, lower, "replaygain_album_gain");
        if (trackDb == null && albumDb == null) return GainTags.NONE;
        return new GainTags(
                trackDb != null, trackDb == null ? 0f : trackDb,
                albumDb != null, albumDb == null ? 0f : albumDb);
    }

    private static Float extractTagDb(String raw, String lower, String tagName) {
        int idx = 0;
        while ((idx = lower.indexOf(tagName, idx)) >= 0) {
            int start = idx + tagName.length();
            int end = Math.min(raw.length(), start + 32);
            String window = raw.substring(start, end);
            // Vorbis uses '=', ID3 TXXX uses '\0' separator, MP4 uses 'data' atom header
            Float found = scanFirstSignedNumber(window);
            if (found != null) return found;
            idx = start;
        }
        return null;
    }

    private static Float scanFirstSignedNumber(String s) {
        int n = s.length();
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c == '-' || c == '+' || (c >= '0' && c <= '9')) {
                int j = i + 1;
                boolean seenDigit = (c >= '0' && c <= '9');
                boolean seenDot = false;
                while (j < n) {
                    char cj = s.charAt(j);
                    if (cj >= '0' && cj <= '9') {
                        seenDigit = true;
                        j++;
                    } else if ((cj == '.' || cj == ',') && !seenDot) {
                        seenDot = true;
                        j++;
                    } else {
                        break;
                    }
                }
                if (seenDigit) {
                    float val = parseDb(s.substring(i, j));
                    if (!Float.isNaN(val)) return val;
                }
            }
        }
        return null;
    }

    private static byte[] readHeaderBytes(Context ctx, Track t) {
        InputStream in = null;
        try {
            if (ctx != null && t.uri != null) {
                String path = AlbumArtHelper.filePath(ctx, t.uri);
                if (path != null && !path.isEmpty()) {
                    File f = new File(path);
                    if (f.isFile() && f.canRead()) {
                        in = new FileInputStream(f);
                    }
                }
                if (in == null) {
                    in = ctx.getContentResolver().openInputStream(t.uri);
                }
            }
            if (in == null) return null;
            byte[] buf = new byte[HEADER_READ_LIMIT];
            int total = 0;
            while (total < buf.length) {
                int n = in.read(buf, total, buf.length - total);
                if (n <= 0) break;
                total += n;
            }
            if (total == buf.length) return buf;
            byte[] trimmed = new byte[total];
            System.arraycopy(buf, 0, trimmed, 0, total);
            return trimmed;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Exception ignored) { }
            }
        }
    }
}
