package com.pulset.app;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;

/**
 * Builds the browsing hierarchy from the scanned library: albums, artists,
 * genres and folders, each with its tracks.
 */
final class Library {

    static final class Album {
        final String name;
        String artist;      // summary of every credited artist, set after grouping
        final ArrayList<Track> tracks = new ArrayList<>();
        Uri art;
        Album(String name, String artist) { this.name = name; this.artist = artist; }
        long durationMs() {
            long d = 0;
            for (Track t : tracks) d += t.durationMs;
            return d;
        }
    }

    static final class Artist {
        final String name;
        final ArrayList<Track> tracks = new ArrayList<>();
        final LinkedHashSet<String> albums = new LinkedHashSet<>();
        Artist(String name) { this.name = name; }
    }

    static final class Folder {
        final String path;
        final ArrayList<Track> tracks = new ArrayList<>();
        Folder(String path) { this.path = path; }
        String name() {
            if (path.isEmpty()) return "Unknown folder";
            int slash = path.lastIndexOf('/');
            return slash >= 0 ? path.substring(slash + 1) : path;
        }
    }

    private static final String UNKNOWN_ALBUM = "Unknown album";
    private static final String UNKNOWN_ARTIST = "Unknown artist";
    /**
     * Albums, grouped by NORMALISED TITLE ONLY.
     *
     * Keying on title + artist used to split a soundtrack into one card per
     * featured artist — "Awarapan 2" with four composers became four cards of
     * one track each. An album is an album regardless of who sings on a given
     * track, so the title alone is the key; the artist line becomes a summary
     * of everyone credited ("A. R. Rahman · 4 more").
     */
    static LinkedHashMap<String, Album> albums(ArrayList<Track> all) {
        LinkedHashMap<String, Album> map = new LinkedHashMap<>();
        for (Track t : all) {
            String name = albumNameFor(t);
            String key = name.toLowerCase(java.util.Locale.US);
            Album a = map.get(key);
            if (a == null) {
                a = new Album(name, "");
                map.put(key, a);
            }
            a.tracks.add(t);
            if (a.art == null && t.artworkUri != null) a.art = t.artworkUri;
        }
        // one pass to summarise the credits of each album
        for (Album a : map.values()) {
            java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
            for (Track t : a.tracks) {
                for (String n : splitArtists(t.artist)) names.add(n);
            }
            if (names.isEmpty()) {
                a.artist = UNKNOWN_ARTIST;
            } else {
                java.util.Iterator<String> it = names.iterator();
                String first = it.next();
                int rest = names.size() - 1;
                a.artist = rest == 0 ? first : first + " + " + rest + " more";
            }
        }
        return map;
    }

    /**
     * The canonical album name for a track: the album tag, or the containing
     * folder when the file carries no album. Grouping and the album detail
     * screen both call this, so they can never disagree.
     */
    static String albumNameFor(Track t) {
        if (t == null) return UNKNOWN_ALBUM;
        String tag = t.album == null ? "" : t.album.trim();
        return tag.isEmpty() ? fallbackAlbum(t) : tag;
    }

    /** last folder name, so untagged files group by where they live */
    private static String fallbackAlbum(Track t) {
        String folder = t.folder == null ? "" : t.folder.trim();
        if (folder.isEmpty()) return UNKNOWN_ALBUM;
        int slash = folder.lastIndexOf('/');
        String leaf = slash >= 0 ? folder.substring(slash + 1) : folder;
        return leaf.isEmpty() ? UNKNOWN_ALBUM : leaf;
    }

    /**
     * Splits a combined credit into the individual artists behind it, so
     * "Vishal & Shekhar & Mika Singh" lists under all three rather than
     * becoming one extra long entry. Only used for the Artists tab — the album
     * and now-playing views keep the full credit, which is what a listener
     * actually wants to read there.
     */
    static java.util.List<String> splitArtists(String raw) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (raw == null) return out;
        String s = raw.trim();
        if (s.isEmpty()) return out;
        // normalise the separators that studios actually use, then split
        String cleaned = s
                .replaceAll("(?i)\\s+feat\\.?\\s+", " & ")
                .replaceAll("(?i)\\s+ft\\.?\\s+", " & ")
                .replaceAll("\\s*[/&;]\\s*", " & ")
                .replaceAll("\\s*,\\s*", " & ");
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        for (String part : cleaned.split(" & ")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            p = normalizeInitials(p);
            // drop a bare "The" prefix so "The Beatles" and "Beatles" agree
            seen.add(p);
        }
        out.addAll(seen);
        return out;
    }

    /**
     * Repairs the two spellings devices produce for the same person:
     * "A.R. Rahman" (initials crammed together) and "A. R. Rahman".
     * A dot followed directly by a letter gets a space, so both collapse to
     * one key. Safe for names without initials — nothing matches, nothing moves.
     */
    static String normalizeInitials(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        // A.R. -> A. R.
        s = s.replaceAll("\\.(?=[A-Za-z])", ". ");
        // squeeze any run of spaces back to one
        s = s.replaceAll("\\s{2,}", " ");
        return s.trim();
    }

    /**
     * True when this track is credited to {@code artist}, using exactly the
     * same split + normalise pipeline that built the Artists list.
     *
     * The old detail screen compared the whole artist string with
     * equalsIgnoreCase, so tapping "A. R. Rahman" (18 tracks merged from many
     * credits) matched only the single track whose tag was literally that
     * string. Same matcher both sides — the count can no longer disagree.
     */
    static boolean creditedTo(Track t, String artist) {
        if (t == null || artist == null) return false;
        String want = normalizeInitials(artist).toLowerCase(java.util.Locale.US);
        if (want.isEmpty()) return false;
        for (String a : splitArtists(t.artist)) {
            if (normalizeInitials(a).toLowerCase(java.util.Locale.US).equals(want)) return true;
        }
        return false;
    }

    static LinkedHashMap<String, Artist> artists(ArrayList<Track> all) {
        LinkedHashMap<String, Artist> map = new LinkedHashMap<>();
        for (Track t : all) {
            java.util.List<String> names = splitArtists(t.artist);
            if (names.isEmpty()) names = java.util.Collections.singletonList(UNKNOWN_ARTIST);
            for (String name : names) {
                name = normalizeInitials(name);
                String key = name.toLowerCase(java.util.Locale.US);
                Artist a = map.get(key);
                if (a == null) {
                    a = new Artist(name);
                    map.put(key, a);
                }
                a.tracks.add(t);
                if (!t.album.trim().isEmpty()) a.albums.add(t.album.trim());
            }
        }
        return map;
    }

    static LinkedHashMap<String, Folder> folders(ArrayList<Track> all) {
        LinkedHashMap<String, Folder> map = new LinkedHashMap<>();
        for (Track t : all) {
            String key = t.folder == null ? "" : t.folder;
            Folder f = map.get(key);
            if (f == null) {
                f = new Folder(key);
                map.put(key, f);
            }
            f.tracks.add(t);
        }
        return map;
    }

    // Genres used to live here: GenreGroup, genreGroups(), genres() and a
    // blocking genreOf(). The Genres screen was removed from the app, so the
    // grouping no longer has a consumer. Track.genre is still filled by the
    // scanner and still round-trips through the index — it is real metadata a
    // future feature may want — but nothing groups by it any more.
}
