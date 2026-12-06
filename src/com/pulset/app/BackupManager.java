package com.pulset.app;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/**
 * Exports and imports PulseT playlists, EQ presets, and settings as JSON
 * to/from {@code Downloads/PulseT_backup.json}.
 */
final class BackupManager {

    static final String BACKUP_FILENAME = "PulseT_backup.json";
    private static final String PREFS_NAME = "pulset";

    static final class Result {
        final boolean ok;
        final String message;

        Result(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    private BackupManager() { }

    static String exportJson(Context ctx) {
        SharedPreferences sp = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        JSONObject root = new JSONObject();
        try {
            root.put("app", "PulseT");
            root.put("version", "1.2");
            root.put("codename", "Brownie");
            root.put("exportedAt", System.currentTimeMillis());

            root.put("local_playlists", new JSONArray(
                    Playlists.toJson(Playlists.load(ctx))));
            ArrayList<Playlists.Playlist> onlineLists = Playlists.loadOnline(ctx);
            root.put("online_playlists", new JSONArray(
                    Playlists.toJson(onlineLists)));

            String likedJson = sp.getString(Playlists.KEY_ONLINE_LIKED, "[]");
            if (likedJson == null || likedJson.trim().isEmpty()) likedJson = "[]";
            root.put("online_liked_songs", new JSONArray(likedJson));
            root.put("local_liked", sp.getString("liked", ""));

            JSONObject eq = new JSONObject();
            eq.put("eq_enabled", sp.getBoolean("eq_enabled", false));
            eq.put("eq_preset", sp.getString("eq_preset", "Off"));
            eq.put("eq_levels", sp.getString("eq_levels", "0,0,0,0,0"));
            eq.put("eq_preamp", (double) sp.getFloat("eq_preamp", 0f));
            eq.put("eq_bass", sp.getInt("eq_bass", 0));
            eq.put("eq_treble", sp.getInt("eq_treble", 0));
            eq.put("eq_limit", sp.getBoolean("eq_limit", false));
            eq.put("eq_mode", sp.getString("eq_mode", "graphic"));
            eq.put("bass_boost", sp.getInt("bass_boost", 0));
            root.put("eq", eq);

            JSONObject settings = new JSONObject();
            settings.put("accent_mode", sp.getInt("accent_mode", AccentManager.MODE_ALBUM_ART));
            settings.put("accent_color", sp.getInt("accent_color", AccentManager.DEFAULT));
            settings.put("accent_name", sp.getString("accent_name", "Dynamic (Album Art)"));
            settings.put("dynamic_theme", sp.getBoolean("dynamic_theme", true));
            settings.put("speed", (double) sp.getFloat("speed", 1f));
            settings.put("crossfade", sp.getInt("crossfade", 0));
            settings.put("skip_silence", sp.getBoolean("skip_silence", false));
            settings.put("audio_canvas", sp.getBoolean("audio_canvas", false));
            settings.put("sort", sp.getString("sort", "title"));
            settings.put("hide_short", sp.getBoolean("hide_short", true));
            settings.put("min_clip_sec", sp.getInt("min_clip_sec", 45));
            settings.put("hide_voice", sp.getBoolean("hide_voice", true));
            settings.put("marquee", sp.getBoolean("marquee", true));
            settings.put("resume_launch", sp.getBoolean("resume_launch", false));
            settings.put("pause_unplug", sp.getBoolean("pause_unplug", true));
            settings.put("gapless", sp.getBoolean("gapless", true));
            settings.put("replay_gain", sp.getString("replay_gain", Prefs.RG_OFF));
            settings.put("resume_bt_dac", sp.getBoolean("resume_bt_dac", false));
            settings.put("stream_quality", sp.getString("stream_quality", Prefs.QUALITY_AUTO));
            settings.put("external_stream_source", sp.getString("external_stream_source", ""));
            root.put("settings", settings);

            return root.toString(2);
        } catch (Exception e) {
            return root.toString();
        }
    }

    static boolean importJson(Context ctx, String rawJson) {
        if (ctx == null || rawJson == null || rawJson.trim().isEmpty()) return false;
        try {
            JSONObject root = new JSONObject(rawJson);
            SharedPreferences sp = ctx.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            SharedPreferences.Editor ed = sp.edit();

            JSONArray localArr = root.optJSONArray("local_playlists");
            if (localArr != null) {
                ArrayList<Playlists.Playlist> locals =
                        Playlists.fromJson(localArr.toString(), false);
                ed.putString("local_playlists", Playlists.toJson(locals));
            }

            JSONArray onlineArr = root.optJSONArray("online_playlists");
            if (onlineArr != null) {
                ArrayList<Playlists.Playlist> onlines =
                        Playlists.fromJson(onlineArr.toString(), true);
                Playlists.saveOnline(ctx, onlines);
            }

            JSONArray likedArr = root.optJSONArray("online_liked_songs");
            if (likedArr != null) {
                ArrayList<Track> likedTracks =
                        Playlists.onlineTracksFromJson(likedArr.toString());
                ArrayList<Playlists.Playlist> curOnline = Playlists.loadOnline(ctx);
                Playlists.Playlist likedPl = curOnline.get(0);
                for (Track t : likedTracks) {
                    if (t == null) continue;
                    String k = t.key();
                    if (!k.isEmpty()) {
                        likedPl.keys.add(k);
                        likedPl.onlineTracks.put(k, t);
                    }
                }
                Playlists.saveOnline(ctx, curOnline);
            }

            if (root.has("local_liked")) {
                ed.putString("liked", root.optString("local_liked", ""));
            }

            JSONObject eq = root.optJSONObject("eq");
            if (eq != null) {
                if (eq.has("eq_enabled")) ed.putBoolean("eq_enabled", eq.optBoolean("eq_enabled"));
                if (eq.has("eq_preset")) ed.putString("eq_preset", eq.optString("eq_preset", "Off"));
                if (eq.has("eq_levels")) ed.putString("eq_levels", eq.optString("eq_levels", "0,0,0,0,0"));
                if (eq.has("eq_preamp")) ed.putFloat("eq_preamp", (float) eq.optDouble("eq_preamp", 0.0));
                if (eq.has("eq_bass")) ed.putInt("eq_bass", eq.optInt("eq_bass", 0));
                if (eq.has("eq_treble")) ed.putInt("eq_treble", eq.optInt("eq_treble", 0));
                if (eq.has("eq_limit")) ed.putBoolean("eq_limit", eq.optBoolean("eq_limit", false));
                if (eq.has("eq_mode")) ed.putString("eq_mode", eq.optString("eq_mode", "graphic"));
                if (eq.has("bass_boost")) ed.putInt("bass_boost", eq.optInt("bass_boost", 0));
            }

            JSONObject s = root.optJSONObject("settings");
            if (s != null) {
                if (s.has("accent_mode")) ed.putInt("accent_mode", s.optInt("accent_mode", AccentManager.MODE_ALBUM_ART));
                if (s.has("accent_color")) ed.putInt("accent_color", s.optInt("accent_color", AccentManager.DEFAULT));
                if (s.has("accent_name")) ed.putString("accent_name", s.optString("accent_name", "Dynamic (Album Art)"));
                if (s.has("dynamic_theme")) ed.putBoolean("dynamic_theme", s.optBoolean("dynamic_theme", true));
                if (s.has("speed")) ed.putFloat("speed", (float) s.optDouble("speed", 1.0));
                if (s.has("crossfade")) ed.putInt("crossfade", s.optInt("crossfade", 0));
                if (s.has("skip_silence")) ed.putBoolean("skip_silence", s.optBoolean("skip_silence", false));
                if (s.has("audio_canvas")) ed.putBoolean("audio_canvas", s.optBoolean("audio_canvas", false));
                if (s.has("sort")) ed.putString("sort", s.optString("sort", "title"));
                if (s.has("hide_short")) ed.putBoolean("hide_short", s.optBoolean("hide_short", true));
                if (s.has("min_clip_sec")) ed.putInt("min_clip_sec", s.optInt("min_clip_sec", 45));
                if (s.has("hide_voice")) ed.putBoolean("hide_voice", s.optBoolean("hide_voice", true));
                if (s.has("marquee")) ed.putBoolean("marquee", s.optBoolean("marquee", true));
                if (s.has("resume_launch")) ed.putBoolean("resume_launch", s.optBoolean("resume_launch", false));
                if (s.has("pause_unplug")) ed.putBoolean("pause_unplug", s.optBoolean("pause_unplug", true));
                if (s.has("gapless")) ed.putBoolean("gapless", s.optBoolean("gapless", true));
                if (s.has("replay_gain")) ed.putString("replay_gain", s.optString("replay_gain", Prefs.RG_OFF));
                if (s.has("resume_bt_dac")) ed.putBoolean("resume_bt_dac", s.optBoolean("resume_bt_dac", false));
                if (s.has("stream_quality")) ed.putString("stream_quality", s.optString("stream_quality", Prefs.QUALITY_AUTO));
                if (s.has("external_stream_source")) ed.putString("external_stream_source", s.optString("external_stream_source", ""));
            }

            boolean committed = ed.commit();
            if (committed) {
                AccentManager.notifyAccentChanged(AccentManager.getAccentColor(ctx));
            }
            return committed;
        } catch (Exception ignored) {
            return false;
        }
    }

    static Result exportToUri(Context ctx, Uri uri) {
        if (ctx == null || uri == null) {
            return new Result(false, "Unable to export backup");
        }
        String json = exportJson(ctx);
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        try {
            ContentResolver cr = ctx.getContentResolver();
            OutputStream out = null;
            try {
                out = cr.openOutputStream(uri, "wt");
            } catch (Throwable ignored) { }
            if (out == null) {
                out = cr.openOutputStream(uri);
            }
            if (out != null) {
                try (OutputStream os = out) {
                    os.write(bytes);
                    os.flush();
                }
                return new Result(true, "Backup exported successfully");
            }
        } catch (Throwable ignored) { }
        return new Result(false, "Unable to export backup");
    }

    static Result importFromUri(Context ctx, Uri uri) {
        if (ctx == null || uri == null) {
            return new Result(false, "Unable to read backup file");
        }
        try {
            ContentResolver cr = ctx.getContentResolver();
            String raw;
            try (InputStream in = cr.openInputStream(uri)) {
                raw = readAll(in);
            }
            if (raw == null || raw.trim().isEmpty()) {
                return new Result(false, "Selected backup file is empty");
            }
            return importJson(ctx, raw)
                    ? new Result(true, "Backup restored successfully")
                    : new Result(false, "Invalid PulseT backup file");
        } catch (Throwable ignored) {
            return new Result(false, "Unable to read backup file");
        }
    }

    static Result exportToDownloads(Context ctx) {
        String json = exportJson(ctx);
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ContentResolver cr = ctx.getContentResolver();
                Uri existing = findDownloadsUri(cr);
                if (existing != null) {
                    try { cr.delete(existing, null, null); } catch (Exception ignored) { }
                }
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, BACKUP_FILENAME);
                cv.put(MediaStore.Downloads.MIME_TYPE, "application/json");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (OutputStream out = cr.openOutputStream(uri, "wt")) {
                        if (out != null) {
                            out.write(bytes);
                            out.flush();
                            return new Result(true, "Saved to Downloads/" + BACKUP_FILENAME);
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }

        try {
            File dir = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS);
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, BACKUP_FILENAME);
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(bytes);
                out.flush();
            }
            return new Result(true, "Saved to Downloads/" + BACKUP_FILENAME);
        } catch (Throwable ignored) { }

        try {
            File appDir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (appDir != null) {
                if (!appDir.exists()) appDir.mkdirs();
                File f = new File(appDir, BACKUP_FILENAME);
                try (FileOutputStream out = new FileOutputStream(f)) {
                    out.write(bytes);
                    out.flush();
                }
                return new Result(true, "Saved to " + f.getAbsolutePath());
            }
        } catch (Throwable ignored) { }

        return new Result(false, "Unable to export backup");
    }

    static Result importFromDownloads(Context ctx) {
        String raw = null;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ContentResolver cr = ctx.getContentResolver();
                Uri existing = findDownloadsUri(cr);
                if (existing != null) {
                    try (InputStream in = cr.openInputStream(existing)) {
                        raw = readAll(in);
                    }
                }
            } catch (Throwable ignored) { }
        }

        if (raw == null || raw.trim().isEmpty()) {
            try {
                File f = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), BACKUP_FILENAME);
                if (f.isFile() && f.canRead()) {
                    try (FileInputStream in = new FileInputStream(f)) {
                        raw = readAll(in);
                    }
                }
            } catch (Throwable ignored) { }
        }

        if (raw == null || raw.trim().isEmpty()) {
            try {
                File appDir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (appDir != null) {
                    File f = new File(appDir, BACKUP_FILENAME);
                    if (f.isFile() && f.canRead()) {
                        try (FileInputStream in = new FileInputStream(f)) {
                            raw = readAll(in);
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }

        if (raw == null || raw.trim().isEmpty()) {
            return new Result(false, "No Downloads/" + BACKUP_FILENAME + " found");
        }
        return importJson(ctx, raw)
                ? new Result(true, "Backup restored from Downloads/" + BACKUP_FILENAME)
                : new Result(false, "Invalid backup file");
    }

    private static Uri findDownloadsUri(ContentResolver cr) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null;
        Cursor c = null;
        try {
            c = cr.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Downloads._ID},
                    MediaStore.Downloads.DISPLAY_NAME + "=?",
                    new String[]{BACKUP_FILENAME},
                    null);
            if (c != null && c.moveToFirst()) {
                long id = c.getLong(0);
                return Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        String.valueOf(id));
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
