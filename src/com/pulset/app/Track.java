package com.pulset.app;

import android.content.Context;
import android.net.Uri;
import android.provider.MediaStore;

import java.util.HashMap;
import java.util.Map;

/** Immutable/stream-enrichable description of one local or online audio track. */
final class Track {
    final Uri uri;
    final String title;
    final String artist;
    final String album;
    volatile long durationMs;
    final Uri artworkUri;   // may be null
    final String folder;    // parent folder path (display)
    final long albumId;
    /**
     * Genre as read from the file's own tag ("" when untagged). Fed by the scan
     * where a tag is available and round-tripped through the index.
     */
    final String genre;

    // Online stream telemetry fields
    final boolean isOnline;
    final String videoId;
    volatile String streamUrl;
    volatile String streamUserAgent;
    final String artworkUrl;
    final String albumBrowseId;
    volatile String albumBrowseParams = "";
    volatile String streamCodec;       // e.g. "OPUS" or "AAC"
    volatile int streamSampleRateHz;   // e.g. 48000 or 44100
    volatile int streamBitrateKbps;    // e.g. 160 or 130
    volatile String streamChannels;    // e.g. "stereo"
    volatile String musicVideoType = ""; // e.g. "MUSIC_VIDEO_TYPE_ATV"
    volatile boolean streamUnavailable;

    Track(Uri uri, String title, String artist, String album,
          long durationMs, Uri artworkUri, String folder, long albumId) {
        this(uri, title, artist, album, durationMs, artworkUri, folder, albumId, "");
    }

    Track(Uri uri, String title, String artist, String album,
          long durationMs, Uri artworkUri, String folder, long albumId, String genre) {
        this(uri, title, artist, album, durationMs, artworkUri, folder, albumId, genre,
                false, "", "", "", "", "", 0, 0);
    }

    Track(Uri uri, String title, String artist, String album,
          long durationMs, Uri artworkUri, String folder, long albumId, String genre,
          boolean isOnline, String videoId, String streamUrl, String artworkUrl,
          String streamCodec, int streamSampleRateHz, int streamBitrateKbps) {
        this(uri, title, artist, album, durationMs, artworkUri, folder, albumId, genre,
                isOnline, videoId, streamUrl, artworkUrl, "", streamCodec,
                streamSampleRateHz, streamBitrateKbps);
    }

    Track(Uri uri, String title, String artist, String album,
          long durationMs, Uri artworkUri, String folder, long albumId, String genre,
          boolean isOnline, String videoId, String streamUrl, String artworkUrl,
          String albumBrowseId, String streamCodec, int streamSampleRateHz,
          int streamBitrateKbps) {
        this.uri = uri;
        this.title = (title == null || title.trim().isEmpty()) ? guessName(uri) : title;
        this.artist = (artist == null || artist.trim().isEmpty()
                || "<unknown>".equalsIgnoreCase(artist)) ? "" : artist;
        this.album = album == null ? "" : album;
        this.durationMs = Math.max(0, durationMs);
        this.artworkUri = artworkUri;
        this.folder = folder == null ? "" : folder;
        this.albumId = albumId;
        this.genre = genre == null ? "" : genre;

        this.isOnline = isOnline;
        this.videoId = videoId == null ? "" : videoId;
        this.streamUrl = streamUrl == null ? "" : streamUrl;
        this.streamUserAgent = "";
        this.artworkUrl = artworkUrl == null ? "" : artworkUrl;
        this.albumBrowseId = albumBrowseId == null ? "" : albumBrowseId;
        this.streamCodec = streamCodec == null ? "" : streamCodec;
        this.streamSampleRateHz = Math.max(0, streamSampleRateHz);
        this.streamBitrateKbps = Math.max(0, streamBitrateKbps);
        this.streamChannels = isOnline ? "stereo" : "";
        remember(this);
    }

    static Track online(String videoId, String title, String artist, String album,
                        long durationMs, String artworkUrl) {
        return online(videoId, title, artist, album, durationMs, artworkUrl, "");
    }

    static Track online(String videoId, String title, String artist, String album,
                        long durationMs, String artworkUrl, String albumBrowseId) {
        String vid = videoId == null ? "" : videoId.trim();
        Uri watchUri = vid.isEmpty() ? null
                : safeParseUri((vid.startsWith("http://") || vid.startsWith("https://"))
                        ? vid : "pulset://online/" + vid);
        Uri artUri = (artworkUrl == null || artworkUrl.trim().isEmpty())
                ? null : safeParseUri(artworkUrl.trim());
        return new Track(watchUri, title, artist, album, durationMs, artUri,
                "", 0L, "", true, vid, "", artworkUrl == null ? "" : artworkUrl.trim(),
                albumBrowseId == null ? "" : albumBrowseId.trim(), "", 0, 0);
    }

    private static Uri safeParseUri(String s) {
        try {
            return Uri.parse(s);
        } catch (Throwable ignored) {
            return null;
        }
    }

    void applyResolvedStream(String url, String codec, int sampleRateHz,
                             int bitrateKbps, long resolvedDurationMs) {
        applyResolvedStream(url, codec, sampleRateHz, bitrateKbps, resolvedDurationMs, "");
    }

    void applyResolvedStream(String url, String codec, int sampleRateHz,
                             int bitrateKbps, long resolvedDurationMs, String userAgent) {
        this.streamUrl = url == null ? "" : url;
        this.streamCodec = codec == null ? "" : codec;
        this.streamSampleRateHz = Math.max(0, sampleRateHz);
        this.streamBitrateKbps = Math.max(0, bitrateKbps);
        this.streamUserAgent = userAgent == null ? "" : userAgent;
        this.streamUnavailable = false;
        if (this.durationMs <= 0 && resolvedDurationMs > 0) {
            this.durationMs = resolvedDurationMs;
        }
    }

    private static String guessName(Uri u) {
        String last = u == null ? null : u.getLastPathSegment();
        if (last == null) return "Unknown track";
        int slash = last.lastIndexOf('/');
        if (slash >= 0) last = last.substring(slash + 1);
        int dot = last.lastIndexOf('.');
        return dot > 0 ? last.substring(0, dot) : last;
    }

    String key() {
        if (isOnline && !videoId.isEmpty()) return "yt:" + videoId;
        return uri == null ? "" : uri.toString();
    }

    boolean sameAlbum(Track o) {
        if (o == null) return false;
        if (albumId > 0 && o.albumId > 0) return albumId == o.albumId;
        return !album.isEmpty() && album.equalsIgnoreCase(o.album);
    }

    /** Artwork to show for this track; falls back to the album-art endpoint. */
    Uri artwork() {
        if (artworkUri != null) return artworkUri;
        if (isOnline && !artworkUrl.isEmpty()) return Uri.parse(artworkUrl);
        return Utils.artworkUri(albumId);
    }

    // ---------------------------------------------------------------- metadata memory

    private static final Map<String, Track> MEMORY = new HashMap<>();

    private static void remember(Track t) {
        String k = t.key();
        if (!k.isEmpty()) MEMORY.put(k, t);
        if (t.uri != null) MEMORY.put(t.uri.toString(), t);
    }

    static Track cachedByKey(String key) {
        return key == null ? null : MEMORY.get(key);
    }

    /**
     * Rebuilds a fully-populated Track from just a URI. Used where only the URI
     * survived (an old queue, a system intent, a folder walk) so the browser
     * never ends up showing "Unknown album / Unknown artist" for a song that is
     * sitting right there in the library.
     */
    static Track fromUri(Context ctx, Uri uri) {
        if (uri == null) return new Track(null, null, null, null, 0, null, "", 0);

        Track known = MEMORY.get(uri.toString());
        if (known != null) return known;

        String raw = uri.toString();
        if (raw.startsWith("pulset://online/")) {
            String vid = raw.substring("pulset://online/".length());
            Track byKey = MEMORY.get("yt:" + vid);
            if (byKey != null) return byKey;
            return Track.online(vid, "Online Track", "", "", 0L, "");
        }

        if (ctx != null) {
            Track indexed = fromLibraryIndex(ctx, uri);
            if (indexed != null) return indexed;

            Track stored = fromMediaStore(ctx, uri);
            if (stored != null) return stored;
        }

        Track stub = new Track(uri, null, null, null, 0, null, "", 0);
        remember(stub);
        return stub;
    }

    /** Looks the URI up in the persisted scan (library.tsv via Database). */
    private static Track fromLibraryIndex(Context ctx, Uri uri) {
        try {
            return Database.find(ctx, uri.toString());
        } catch (Exception e) {
            return null;
        }
    }

    /** Last resort: ask MediaStore for the row behind this URI. */
    private static Track fromMediaStore(Context ctx, Uri uri) {
        android.database.Cursor c = null;
        try {
            c = ctx.getContentResolver().query(uri, new String[]{
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.ALBUM_ID,
                    MediaStore.Audio.Media.DURATION,
                    MediaStore.Audio.Media.DATA,
            }, null, null, null);
            if (c == null || !c.moveToFirst()) return null;

            String title = c.getString(0);
            String artist = c.getString(1);
            String album = c.getString(2);
            long albumId = c.getLong(3);
            long duration = c.getLong(4);
            String data = c.getString(5);

            String folder = "";
            if (data != null) {
                int slash = data.lastIndexOf('/');
                if (slash > 0) folder = data.substring(0, slash);
            }
            return new Track(uri, title, artist, album, duration,
                    Utils.artworkUri(albumId), folder, albumId);
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) try { c.close(); } catch (Exception ignored) { }
        }
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s); } catch (Exception e) { return 0; }
    }
}
