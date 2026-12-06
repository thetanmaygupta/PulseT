package com.pulset.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;

/**
 * Custom playlists, stored in two separate {@link SharedPreferences} JSON keys:
 * <ul>
 *   <li>{@code local_playlists} — local device audio files ({@code isOnline == false})</li>
 *   <li>{@code online_playlists} — Online stream entries ({@code isOnline == true}),
 *       including a default {@link #ONLINE_LIKED_NAME} ("Online Liked Songs") playlist</li>
 * </ul>
 *
 * Legacy {@code playlists.json} (if present from earlier builds) is migrated
 * once on first read so local and online tracks never mix.
 */
final class Playlists {

    private static final String PREFS = "pulset";
    private static final String KEY_LOCAL = "local_playlists";
    static final String KEY_ONLINE = "online_playlists";
    static final String KEY_ONLINE_LIKED = "online_liked_songs";
    static final String KEY_SAVED_ONLINE_ALBUMS = "saved_online_albums";
    private static final String LEGACY_FILE = "playlists.json";

    static final String ONLINE_LIKED_NAME = "Online Liked Songs";

    static final class SavedAlbum {
        final String browseId;
        final String params;
        final String title;
        final String artist;
        final String year;
        final String artworkUrl;

        SavedAlbum(String browseId, String params, String title,
                   String artist, String year, String artworkUrl) {
            this.browseId = browseId == null ? "" : browseId.trim();
            this.params = params == null ? "" : params.trim();
            this.title = title == null ? "" : title.trim();
            this.artist = artist == null ? "" : artist.trim();
            this.year = year == null ? "" : year.trim();
            this.artworkUrl = OnlineCatalogClient.upgradeArtworkUrl(artworkUrl);
        }

        OnlineCatalogClient.AlbumCard toAlbumCard() {
            return new OnlineCatalogClient.AlbumCard(
                    browseId, title, artist, year, artworkUrl, params);
        }
    }

    static final class Playlist {
        String name;
        final boolean isOnline;
        final LinkedHashSet<String> keys = new LinkedHashSet<>();
        final LinkedHashMap<String, Track> onlineTracks = new LinkedHashMap<>();

        Playlist(String name) {
            this(name, false);
        }

        Playlist(String name, boolean isOnline) {
            this.name = name;
            this.isOnline = isOnline;
        }

        int size() { return keys.size(); }
    }

    private Playlists() { }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static void migrateLegacyIfNeeded(Context ctx) {
        SharedPreferences p = prefs(ctx);
        if (p.contains(KEY_LOCAL) || p.contains(KEY_ONLINE)) return;
        File f = new File(ctx.getApplicationContext().getFilesDir(), LEGACY_FILE);
        if (!f.exists()) return;
        try (FileInputStream in = new FileInputStream(f);
             InputStreamReader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int n;
            while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
            ArrayList<Playlist> legacy = fromJson(sb.toString(), false);
            ArrayList<Playlist> locals = new ArrayList<>();
            ArrayList<Playlist> onlines = new ArrayList<>();
            for (Playlist lp : legacy) {
                Playlist loc = new Playlist(lp.name, false);
                Playlist onl = new Playlist(lp.name, true);
                for (String k : lp.keys) {
                    if (k != null && k.startsWith("yt:")) {
                        onl.keys.add(k);
                        Track t = lp.onlineTracks.get(k);
                        if (t != null) onl.onlineTracks.put(k, t);
                    } else {
                        loc.keys.add(k);
                    }
                }
                if (!loc.keys.isEmpty() || onl.keys.isEmpty()) locals.add(loc);
                if (!onl.keys.isEmpty()) onlines.add(onl);
            }
            ensureOnlineLiked(onlines);
            String likedJson = onlineTracksToJson(orderedOnlineTracks(onlines.get(0)));
            p.edit()
                    .putString(KEY_LOCAL, toJson(locals))
                    .putString(KEY_ONLINE, toJson(onlines))
                    .putString(KEY_ONLINE_LIKED, likedJson)
                    .commit();
        } catch (Exception ignored) { }
    }

    private static void ensureOnlineLiked(ArrayList<Playlist> lists) {
        for (int i = 0; i < lists.size(); i++) {
            if (ONLINE_LIKED_NAME.equalsIgnoreCase(lists.get(i).name)) {
                if (i != 0) {
                    Playlist liked = lists.remove(i);
                    lists.add(0, liked);
                }
                return;
            }
        }
        lists.add(0, new Playlist(ONLINE_LIKED_NAME, true));
    }

    /** Every local user playlist, in creation order (strictly local tracks). */
    static ArrayList<Playlist> load(Context ctx) {
        migrateLegacyIfNeeded(ctx);
        String json = prefs(ctx).getString(KEY_LOCAL, "");
        ArrayList<Playlist> all = fromJson(json, false);
        ArrayList<Playlist> cleaned = new ArrayList<>(all.size());
        for (Playlist p : all) {
            Playlist loc = new Playlist(p.name, false);
            for (String k : p.keys) {
                if (k != null && !k.isEmpty() && !k.startsWith("yt:")) {
                    loc.keys.add(k);
                }
            }
            cleaned.add(loc);
        }
        return cleaned;
    }

    /** Every online playlist, always starting with {@link #ONLINE_LIKED_NAME}. */
    static ArrayList<Playlist> loadOnline(Context ctx) {
        migrateLegacyIfNeeded(ctx);
        SharedPreferences p = prefs(ctx);
        String json = p.getString(KEY_ONLINE, "");
        ArrayList<Playlist> all = fromJson(json, true);
        ensureOnlineLiked(all);
        String likedJson = p.getString(KEY_ONLINE_LIKED, "");
        if (likedJson != null && !likedJson.trim().isEmpty()) {
            ArrayList<Track> likedTracks = onlineTracksFromJson(likedJson);
            Playlist liked = all.get(0);
            for (Track t : likedTracks) {
                if (t == null) continue;
                String k = t.key();
                if (!k.isEmpty()) {
                    liked.keys.add(k);
                    liked.onlineTracks.put(k, t);
                }
            }
        }
        return all;
    }

    /** Reconstructs saved online tracks from SharedPreferences on app startup. */
    static void warmOnlineCache(Context ctx) {
        if (ctx == null) return;
        loadOnline(ctx);
    }

    static JSONObject onlineTrackToJson(Track t) {
        if (t == null) return null;
        String vid = t.videoId == null ? "" : t.videoId.trim();
        if (vid.isEmpty()) return null;
        JSONObject to = new JSONObject();
        try {
            to.put("isOnline", true);
            to.put("videoId", vid);
            to.put("title", t.title == null ? "" : t.title);
            to.put("artist", t.artist == null ? "" : t.artist);
            to.put("album", t.album == null ? "" : t.album);
            to.put("durationMs", t.durationMs);
            to.put("artworkUrl", OnlineCatalogClient.upgradeArtworkUrl(t.artworkUrl));
            to.put("albumBrowseId", t.albumBrowseId == null ? "" : t.albumBrowseId);
            if (t.albumBrowseParams != null && !t.albumBrowseParams.isEmpty()) {
                to.put("albumBrowseParams", t.albumBrowseParams);
            }
        } catch (Exception ignored) {
            return null;
        }
        return to;
    }

    static Track onlineTrackFromJson(JSONObject to) {
        if (to == null) return null;
        String vid = to.optString("videoId", "").trim();
        if (vid.isEmpty()) return null;
        Track t = Track.online(
                vid,
                to.optString("title", ""),
                to.optString("artist", ""),
                to.optString("album", ""),
                to.optLong("durationMs", 0L),
                OnlineCatalogClient.upgradeArtworkUrl(to.optString("artworkUrl", "")),
                to.optString("albumBrowseId", ""));
        t.albumBrowseParams = to.optString("albumBrowseParams", "");
        return t;
    }

    /**
     * Resolves high-res ({@code =w544-h544-l90-rj}) artwork URLs for an online playlist,
     * prioritizing the most recently added/liked tracks. Returns up to 4 URLs for a
     * 2x2 collage when 4+ tracks have distinct artwork (or 1 URL for a single cover).
     */
    static ArrayList<String> resolvePlaylistCoverArtUrls(java.util.List<Track> tracks) {
        ArrayList<String> out = new ArrayList<>();
        if (tracks == null || tracks.isEmpty()) return out;
        ArrayList<String> allArt = new ArrayList<>();
        LinkedHashSet<String> distinct = new LinkedHashSet<>();
        for (int i = tracks.size() - 1; i >= 0; i--) {
            Track t = tracks.get(i);
            if (t == null || t.artworkUrl == null || t.artworkUrl.trim().isEmpty()) continue;
            String upgraded = OnlineCatalogClient.upgradeArtworkUrl(t.artworkUrl);
            if (upgraded.isEmpty()) continue;
            allArt.add(upgraded);
            distinct.add(upgraded);
        }
        if (allArt.isEmpty()) return out;
        if (distinct.size() >= 4) {
            for (String u : distinct) {
                out.add(u);
                if (out.size() >= 4) break;
            }
            return out;
        }
        if (allArt.size() >= 4 && distinct.size() >= 2) {
            for (int i = 0; i < 4; i++) {
                out.add(allArt.get(i));
            }
            return out;
        }
        out.add(allArt.get(0));
        return out;
    }

    // ------------------------------------------------------------------ saved / liked online albums

    static String savedAlbumsToJson(java.util.List<SavedAlbum> albums) {
        JSONArray arr = new JSONArray();
        if (albums != null) {
            for (SavedAlbum a : albums) {
                if (a == null || a.browseId.isEmpty()) continue;
                try {
                    JSONObject o = new JSONObject();
                    o.put("browseId", a.browseId);
                    o.put("params", a.params);
                    o.put("title", a.title);
                    o.put("artist", a.artist);
                    o.put("year", a.year);
                    o.put("artworkUrl", OnlineCatalogClient.upgradeArtworkUrl(a.artworkUrl));
                    arr.put(o);
                } catch (Exception ignored) { }
            }
        }
        return arr.toString();
    }

    static ArrayList<SavedAlbum> savedAlbumsFromJson(String json) {
        ArrayList<SavedAlbum> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            LinkedHashSet<String> seen = new LinkedHashSet<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("browseId", "").trim();
                if (id.isEmpty() || !seen.add(id)) continue;
                out.add(new SavedAlbum(
                        id,
                        o.optString("params", ""),
                        o.optString("title", ""),
                        o.optString("artist", ""),
                        o.optString("year", ""),
                        o.optString("artworkUrl", "")));
            }
        } catch (Exception ignored) { }
        return out;
    }

    static ArrayList<SavedAlbum> loadSavedOnlineAlbums(Context ctx) {
        if (ctx == null) return new ArrayList<>();
        String json = prefs(ctx).getString(KEY_SAVED_ONLINE_ALBUMS, "");
        return savedAlbumsFromJson(json);
    }

    static void saveSavedOnlineAlbums(Context ctx, java.util.List<SavedAlbum> albums) {
        if (ctx == null) return;
        prefs(ctx).edit().putString(KEY_SAVED_ONLINE_ALBUMS, savedAlbumsToJson(albums)).commit();
    }

    static boolean isOnlineAlbumSaved(Context ctx, String browseId) {
        if (ctx == null || browseId == null || browseId.trim().isEmpty()) return false;
        String target = browseId.trim();
        for (SavedAlbum a : loadSavedOnlineAlbums(ctx)) {
            if (target.equals(a.browseId)) return true;
        }
        return false;
    }

    static void saveOnlineAlbum(Context ctx, OnlineCatalogClient.AlbumCard card) {
        if (ctx == null || card == null || card.browseId.trim().isEmpty()) return;
        ArrayList<SavedAlbum> all = loadSavedOnlineAlbums(ctx);
        ArrayList<SavedAlbum> next = new ArrayList<>();
        next.add(new SavedAlbum(card.browseId, card.params, card.title,
                card.artist, card.year, card.artworkUrl));
        for (SavedAlbum a : all) {
            if (!card.browseId.trim().equals(a.browseId)) {
                next.add(a);
            }
        }
        saveSavedOnlineAlbums(ctx, next);
    }

    static void removeSavedOnlineAlbum(Context ctx, String browseId) {
        if (ctx == null || browseId == null || browseId.trim().isEmpty()) return;
        String target = browseId.trim();
        ArrayList<SavedAlbum> kept = new ArrayList<>();
        for (SavedAlbum a : loadSavedOnlineAlbums(ctx)) {
            if (!target.equals(a.browseId)) kept.add(a);
        }
        saveSavedOnlineAlbums(ctx, kept);
    }

    static boolean toggleSavedOnlineAlbum(Context ctx, OnlineCatalogClient.AlbumCard card) {
        if (ctx == null || card == null || card.browseId.trim().isEmpty()) return false;
        if (isOnlineAlbumSaved(ctx, card.browseId)) {
            removeSavedOnlineAlbum(ctx, card.browseId);
            return false;
        }
        saveOnlineAlbum(ctx, card);
        return true;
    }

    static String onlineTracksToJson(java.util.Collection<Track> tracks) {
        JSONArray arr = new JSONArray();
        if (tracks != null) {
            for (Track t : tracks) {
                JSONObject to = onlineTrackToJson(t);
                if (to != null) arr.put(to);
            }
        }
        return arr.toString();
    }

    static ArrayList<Track> onlineTracksFromJson(String json) {
        ArrayList<Track> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                Track t = onlineTrackFromJson(arr.optJSONObject(i));
                if (t != null) out.add(t);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static ArrayList<Track> orderedOnlineTracks(Playlist p) {
        ArrayList<Track> out = new ArrayList<>();
        if (p == null) return out;
        for (String k : p.keys) {
            Track t = p.onlineTracks.get(k);
            if (t == null && k != null && k.startsWith("yt:")) {
                t = Track.cachedByKey(k);
            }
            if (t != null) out.add(t);
        }
        return out;
    }

    static ArrayList<Playlist> fromJson(String json) {
        return fromJson(json, false);
    }

    static ArrayList<Playlist> fromJson(String json, boolean onlineDefault) {
        ArrayList<Playlist> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                boolean isOnline = o.optBoolean("isOnline", onlineDefault);
                Playlist p = new Playlist(o.optString("name", "Playlist"), isOnline);
                JSONArray keys = o.optJSONArray("keys");
                if (keys != null) {
                    for (int k = 0; k < keys.length(); k++) {
                        String key = keys.optString(k, "");
                        if (!key.isEmpty()) p.keys.add(key);
                    }
                }
                JSONArray online = o.optJSONArray("online");
                if (online != null) {
                    for (int k = 0; k < online.length(); k++) {
                        Track t = onlineTrackFromJson(online.optJSONObject(k));
                        if (t == null) continue;
                        p.onlineTracks.put(t.key(), t);
                        p.keys.add(t.key());
                    }
                }
                out.add(p);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static String toJson(ArrayList<Playlist> lists) {
        JSONArray arr = new JSONArray();
        try {
            for (Playlist p : lists) {
                JSONObject o = new JSONObject();
                o.put("name", p.name);
                o.put("isOnline", p.isOnline);
                JSONArray keys = new JSONArray();
                for (String k : p.keys) keys.put(k);
                o.put("keys", keys);
                if (!p.onlineTracks.isEmpty() || p.isOnline) {
                    JSONArray online = new JSONArray();
                    for (String k : p.keys) {
                        Track t = p.onlineTracks.get(k);
                        if (t == null && k != null && k.startsWith("yt:")) {
                            t = Track.cachedByKey(k);
                        }
                        JSONObject to = onlineTrackToJson(t);
                        if (to != null) online.put(to);
                    }
                    if (online.length() > 0) o.put("online", online);
                }
                arr.put(o);
            }
        } catch (Exception ignored) { }
        return arr.toString();
    }

    static void save(Context ctx, ArrayList<Playlist> lists) {
        prefs(ctx).edit().putString(KEY_LOCAL, toJson(lists)).commit();
    }

    static void saveOnline(Context ctx, ArrayList<Playlist> lists) {
        ensureOnlineLiked(lists);
        String playlistsJson = toJson(lists);
        String likedJson = onlineTracksToJson(orderedOnlineTracks(lists.get(0)));
        prefs(ctx).edit()
                .putString(KEY_ONLINE, playlistsJson)
                .putString(KEY_ONLINE_LIKED, likedJson)
                .commit();
    }

    /** Creates a local playlist, or returns the existing one with that name. */
    static Playlist create(Context ctx, String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) clean = "New playlist";
        ArrayList<Playlist> all = load(ctx);
        for (Playlist p : all) {
            if (p.name.equalsIgnoreCase(clean)) return p;
        }
        Playlist p = new Playlist(clean, false);
        all.add(p);
        save(ctx, all);
        return p;
    }

    /** Creates an online playlist in {@code online_playlists}. */
    static Playlist createOnline(Context ctx, String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) clean = "Online Playlist";
        ArrayList<Playlist> all = loadOnline(ctx);
        for (Playlist p : all) {
            if (p.name.equalsIgnoreCase(clean)) return p;
        }
        Playlist p = new Playlist(clean, true);
        all.add(p);
        saveOnline(ctx, all);
        return p;
    }

    static void addTrack(Context ctx, String playlistName, String trackKey) {
        if (playlistName == null || trackKey == null) return;
        if (trackKey.startsWith("yt:")) {
            Track known = Track.cachedByKey(trackKey);
            if (known != null) addOnlineTrack(ctx, playlistName, known);
            return;
        }
        ArrayList<Playlist> all = load(ctx);
        for (Playlist p : all) {
            if (p.name.equalsIgnoreCase(playlistName)) {
                p.keys.add(trackKey);
                save(ctx, all);
                return;
            }
        }
        Playlist p = new Playlist(playlistName, false);
        p.keys.add(trackKey);
        all.add(p);
        save(ctx, all);
    }

    static void addTrack(Context ctx, String playlistName, Track track) {
        if (playlistName == null || track == null) return;
        boolean online = track.isOnline || (track.videoId != null && !track.videoId.isEmpty());
        if (online) {
            addOnlineTrack(ctx, playlistName, track);
        } else {
            addTrack(ctx, playlistName, track.key());
        }
    }

    static void addOnlineTrack(Context ctx, String playlistName, Track track) {
        if (playlistName == null || track == null) return;
        String key = track.key();
        if (key.isEmpty()) return;
        ArrayList<Playlist> all = loadOnline(ctx);
        for (Playlist p : all) {
            if (p.name.equalsIgnoreCase(playlistName)) {
                p.keys.add(key);
                p.onlineTracks.put(key, track);
                saveOnline(ctx, all);
                return;
            }
        }
        Playlist p = new Playlist(playlistName, true);
        p.keys.add(key);
        p.onlineTracks.put(key, track);
        all.add(p);
        saveOnline(ctx, all);
    }

    static void removeOnlineTrack(Context ctx, String playlistName, String trackKey) {
        if (playlistName == null || trackKey == null) return;
        ArrayList<Playlist> all = loadOnline(ctx);
        for (Playlist p : all) {
            if (p.name.equalsIgnoreCase(playlistName)) {
                p.keys.remove(trackKey);
                p.onlineTracks.remove(trackKey);
                saveOnline(ctx, all);
                return;
            }
        }
    }

    static boolean renameOnline(Context ctx, String from, String to) {
        if (ctx == null || from == null || to == null) return false;
        if (ONLINE_LIKED_NAME.equalsIgnoreCase(from.trim())) return false;
        String next = to.trim();
        if (next.isEmpty() || next.equalsIgnoreCase(from.trim())) return false;
        if (ONLINE_LIKED_NAME.equalsIgnoreCase(next)) return false;
        ArrayList<Playlist> all = loadOnline(ctx);
        for (Playlist p : all) {
            if (p.name.equalsIgnoreCase(next)) return false;
        }
        for (Playlist p : all) {
            if (p.name.equalsIgnoreCase(from.trim())) {
                p.name = next;
                saveOnline(ctx, all);
                return true;
            }
        }
        return false;
    }

    static void clearOnlineLiked(Context ctx) {
        if (ctx == null) return;
        ArrayList<Playlist> all = loadOnline(ctx);
        if (!all.isEmpty() && ONLINE_LIKED_NAME.equalsIgnoreCase(all.get(0).name)) {
            all.get(0).keys.clear();
            all.get(0).onlineTracks.clear();
        }
        saveOnline(ctx, all);
    }

    static void deleteOnline(Context ctx, String playlistName) {
        if (playlistName == null || ONLINE_LIKED_NAME.equalsIgnoreCase(playlistName)) return;
        ArrayList<Playlist> all = loadOnline(ctx);
        ArrayList<Playlist> kept = new ArrayList<>();
        for (Playlist p : all) {
            if (!p.name.equalsIgnoreCase(playlistName)) kept.add(p);
        }
        saveOnline(ctx, kept);
    }

    static boolean isOnlineLiked(Context ctx, Track t) {
        if (ctx == null || t == null) return false;
        String key = t.key();
        for (Playlist p : loadOnline(ctx)) {
            if (ONLINE_LIKED_NAME.equalsIgnoreCase(p.name)) {
                return p.keys.contains(key);
            }
        }
        return false;
    }

    static boolean toggleOnlineLike(Context ctx, Track t) {
        if (ctx == null || t == null) return false;
        String key = t.key();
        ArrayList<Playlist> all = loadOnline(ctx);
        Playlist liked = all.get(0);
        boolean nowLiked;
        if (liked.keys.remove(key)) {
            liked.onlineTracks.remove(key);
            nowLiked = false;
        } else {
            liked.keys.add(key);
            liked.onlineTracks.put(key, t);
            nowLiked = true;
        }
        saveOnline(ctx, all);
        return nowLiked;
    }

    /**
     * Adds several local tracks in the order given, skipping ones already present.
     *
     * @return how many were actually added (0 when everything was already there)
     */
    static int addAll(Context ctx, String playlistName, java.util.List<Track> picks) {
        if (playlistName == null || picks == null || picks.isEmpty()) return 0;
        ArrayList<Playlist> all = load(ctx);
        Playlist target = null;
        for (Playlist p : all) {
            if (p.name.equalsIgnoreCase(playlistName)) { target = p; break; }
        }
        if (target == null) {
            target = new Playlist(playlistName, false);
            all.add(target);
        }
        int added = 0;
        for (Track t : picks) {
            if (t == null || t.isOnline) continue;
            if (target.keys.add(t.key())) added++;
        }
        if (added > 0) save(ctx, all);
        return added;
    }

    static void removeTrack(Context ctx, String playlistName, String trackKey) {
        if (trackKey != null && trackKey.startsWith("yt:")) {
            removeOnlineTrack(ctx, playlistName, trackKey);
            return;
        }
        ArrayList<Playlist> all = load(ctx);
        for (Playlist p : all) {
            if (p.name.equalsIgnoreCase(playlistName)) {
                p.keys.remove(trackKey);
                save(ctx, all);
                return;
            }
        }
    }

    /**
     * Renames a local playlist in place, keeping its track order.
     *
     * @return true when renamed, false when the name was blank, unchanged or taken
     */
    static boolean rename(Context ctx, String from, String to) {
        if (from == null || to == null) return false;
        String next = to.trim();
        if (next.isEmpty() || next.equalsIgnoreCase(from)) return false;
        ArrayList<Playlist> all = load(ctx);
        for (Playlist p : all) {
            if (p.name.equalsIgnoreCase(next)) return false;
        }
        for (Playlist p : all) {
            if (p.name.equalsIgnoreCase(from)) {
                p.name = next;
                save(ctx, all);
                return true;
            }
        }
        return false;
    }

    /** Deletes a local playlist outright. */
    static void delete(Context ctx, String playlistName) {
        ArrayList<Playlist> all = load(ctx);
        ArrayList<Playlist> kept = new ArrayList<>();
        for (Playlist p : all) {
            if (!p.name.equalsIgnoreCase(playlistName)) kept.add(p);
        }
        save(ctx, kept);
    }

    /** Resolves stored keys back to tracks (strictly local for local playlists, strictly online for online playlists). */
    static ArrayList<Track> tracks(Context ctx, Playlist p) {
        ArrayList<Track> out = new ArrayList<>();
        if (p == null || p.keys.isEmpty()) return out;
        if (p.isOnline) {
            for (String k : p.keys) {
                Track t = p.onlineTracks.get(k);
                if (t == null && k != null && k.startsWith("yt:")) {
                    t = Track.cachedByKey(k);
                }
                if (t != null) out.add(t);
            }
            return out;
        }
        HashMap<String, Track> localByKey = new HashMap<>();
        for (Track t : Database.all(ctx)) {
            localByKey.put(t.key(), t);
        }
        for (String k : p.keys) {
            if (k != null && k.startsWith("yt:")) continue;
            Track local = localByKey.get(k);
            if (local != null) out.add(local);
        }
        return out;
    }

    /** Resolves local Liked Songs keys strictly against local device tracks. */
    static ArrayList<Track> tracksForKeySet(Context ctx, java.util.Set<String> keys) {
        ArrayList<Track> out = new ArrayList<>();
        if (keys == null || keys.isEmpty()) return out;
        HashMap<String, Track> localByKey = new HashMap<>();
        for (Track t : Database.all(ctx)) {
            localByKey.put(t.key(), t);
        }
        for (String k : keys) {
            if (k != null && k.startsWith("yt:")) continue;
            Track t = localByKey.get(k);
            if (t != null) out.add(t);
        }
        return out;
    }
}
