package com.pulset.app;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;

/** Discovers audio tracks from MediaStore (permission path) or a SAF folder tree. */
final class Scanner {
    private Scanner() {}

    /** Folder names that only ever hold voice notes, call recordings or chat audio. */
    private static final String[] VOICE_DIRS = {
            "/recordings/", "/call recordings/", "/call/", "/call_rec/", "/callrecorder/",
            "/whatsapp audio/", "/whatsapp voice notes/", "/voice recordings/",
            "/voice notes/", "/voicenotes/", "/voice recorder/", "/sound recordings/",
            // Xiaomi / POCO: the system recorder writes to MIUI/sound_recorder
            "/miui/sound_recorder/", "/sound_recorder/", "/sound recorder/"};

    /**
     * Voice-note containers, by extension only.
     *
     * Kept deliberately tiny: AAC, Ogg Vorbis and Opus are all real music
     * formats, so .aac / .ogg / .opus / .oga are NOT here. Voice notes in those
     * containers are caught by the folder blacklist and the short-clip length
     * filter instead, which is far less likely to hide a legitimate album.
     * Only the three formats that are essentially never music are skipped.
     */
    private static final String[] VOICE_EXT = {".amr", ".awb", ".3gp"};

    /**
     * Voice-note and video filtering is now unconditional.
     *
     * These used to be two Settings switches reading two preference keys. A
     * music library that can be configured to list voice memos and MP4s is
     * offering a worse library, and the switches only ever confused the
     * GENERAL section. The behaviour is unchanged from the defaults that shipped
     * (both keys defaulted to true); what is gone is the ability to turn it off.
     *
     * Kept as named constants rather than inlined `true` so the intent stays
     * greppable and a future change has one place to land.
     */
    private static final boolean SKIP_VOICE_FORMATS = true;
    private static final boolean HIDE_VIDEO = true;

    static boolean looksLikeVoicePath(String path) {
        if (path == null) return false;
        String p = path.toLowerCase();
        for (String d : VOICE_DIRS) if (p.contains(d)) return true;
        return false;
    }

    static boolean looksLikeVoiceFormat(String name) {
        if (name == null) return false;
        String n = name.toLowerCase();
        for (String e : VOICE_EXT) if (n.endsWith(e)) return true;
        return false;
    }

    /**
     * MediaStore scan.
     *
     * This used to be followed by a second pass that opened every file with a
     * MediaMetadataRetriever to read its genre tag. That pass existed solely to
     * feed the Genres screen; with genres gone it was one native decoder open
     * per track for a value nothing read, so it is gone too. Removing it takes
     * a visible bite out of scan time on a large library.
     */
    static ArrayList<Track> scanMediaStore(Context ctx) {
        return scanMediaStoreRaw(ctx);
    }



    private static ArrayList<Track> scanMediaStoreRaw(Context ctx) {
        ArrayList<Track> out = new ArrayList<>();
        ContentResolver cr = ctx.getContentResolver();
        Prefs prefs = new Prefs(ctx);
        long minMs = prefs.hideShortClips() ? prefs.minClipSeconds() * 1000L : 0;

        String[] proj = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATA,
        };

        String sel = MediaStore.Audio.Media.DURATION + ">=" + Math.max(1000, minMs) + " AND "
                + MediaStore.Audio.Media.IS_MUSIC + "!=0";
        if (HIDE_VIDEO) {
            sel += " AND (" + MediaStore.Audio.Media.MIME_TYPE + " NOT LIKE 'video/%'"
                    + " OR " + MediaStore.Audio.Media.MIME_TYPE + " IS NULL)";
        }

        Cursor c = null;
        try {
            c = cr.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj, sel, null,
                    MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC");
        } catch (Exception ignored) { }

        if (c != null) {
            int idI = c.getColumnIndex(MediaStore.Audio.Media._ID);
            int tI = c.getColumnIndex(MediaStore.Audio.Media.TITLE);
            int aI = c.getColumnIndex(MediaStore.Audio.Media.ARTIST);
            int alI = c.getColumnIndex(MediaStore.Audio.Media.ALBUM);
            int alidI = c.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID);
            int dI = c.getColumnIndex(MediaStore.Audio.Media.DURATION);
            int dataI = c.getColumnIndex(MediaStore.Audio.Media.DATA);

            while (c.moveToNext()) {
                long id = c.getLong(idI);
                String data = dataI >= 0 ? c.getString(dataI) : "";
                if (data != null) {
                    String lower = data.toLowerCase();
                    if (lower.contains("/ringtones/") || lower.contains("/notifications/")
                            || lower.contains("/alarms/") || lower.contains("/ui/")) {
                        continue;
                    }
                    if (prefs.hideVoiceRecordings() && looksLikeVoicePath(lower)) continue;
                    if (SKIP_VOICE_FORMATS && looksLikeVoiceFormat(lower)) continue;
                }
                Uri uri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
                String folder = "";
                if (data != null) {
                    int slash = data.lastIndexOf('/');
                    if (slash > 0) folder = data.substring(0, slash);
                }
                long alid = alidI >= 0 ? c.getLong(alidI) : 0;
                out.add(new Track(uri, c.getString(tI), c.getString(aI), c.getString(alI),
                        c.getLong(dI), Utils.artworkUri(alid), folder, alid));
            }
            c.close();
        }

        if (out.isEmpty()) {
            try (Cursor c2 = cr.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    new String[]{
                            MediaStore.Audio.Media._ID,
                            MediaStore.Audio.Media.TITLE,
                            MediaStore.Audio.Media.ARTIST,
                            MediaStore.Audio.Media.ALBUM,
                            MediaStore.Audio.Media.ALBUM_ID,
                            MediaStore.Audio.Media.DURATION},
                    MediaStore.Audio.Media.DURATION + ">=" + Math.max(1000, minMs), null,
                    MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC")) {
                if (c2 != null) {
                    int idI = c2.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
                    int tI = c2.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE);
                    int aI = c2.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST);
                    int alI = c2.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM);
                    int alidI = c2.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID);
                    int dI = c2.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION);
                    while (c2.moveToNext()) {
                        long id = c2.getLong(idI);
                        long alid = c2.getLong(alidI);
                        out.add(new Track(
                                ContentUris.withAppendedId(
                                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id),
                                c2.getString(tI), c2.getString(aI), c2.getString(alI),
                                c2.getLong(dI), Utils.artworkUri(alid), "", alid));
                    }
                }
            } catch (Exception ignored) { }
        }
        return out;
    }

    /** Recursively scans a user-picked folder tree. */
    static ArrayList<Track> scanTree(Context ctx, Uri treeUri) {
        return scanTreeRaw(ctx, treeUri);
    }

    private static ArrayList<Track> scanTreeRaw(Context ctx, Uri treeUri) {
        ArrayList<Track> out = new ArrayList<>();
        if (treeUri == null) return out;
        String rootId;
        try {
            rootId = DocumentsContract.getTreeDocumentId(treeUri);
        } catch (Exception e) {
            try { rootId = DocumentsContract.getDocumentId(treeUri); }
            catch (Exception e2) { return out; }
        }
        walk(ctx, treeUri, rootId, out, new HashSet<>(), 0);
        Prefs prefs = new Prefs(ctx);
        if (prefs.hideShortClips()) {
            long minMs = prefs.minClipSeconds() * 1000L;
            ArrayList<Track> filtered = new ArrayList<>();
            for (Track t : out) if (t.durationMs >= minMs) filtered.add(t);
            out = filtered;
        }
        Collections.sort(out, Comparator.comparing(t -> t.title.toLowerCase()));
        return out;
    }

    private static void walk(Context ctx, Uri treeUri, String docId,
                             ArrayList<Track> out, HashSet<String> seen, int depth) {
        if (depth > 12 || out.size() > 8000 || !seen.add(docId)) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
        String[] proj = {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
        };
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(children, proj, null, null, null);
            if (c == null) return;
            while (c.moveToNext()) {
                String id = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    walk(ctx, treeUri, id, out, seen, depth + 1);
                } else if (mime != null && (mime.startsWith("audio/")
                        || mime.equals("application/ogg") || mime.equals("application/x-ogg"))) {
                    Prefs p = new Prefs(ctx);
                    if (HIDE_VIDEO && looksLikeVideo(name)) continue;
                    if (p.hideVoiceRecordings() && looksLikeVoicePath(leafPath(id))) continue;
                    if (SKIP_VOICE_FORMATS && looksLikeVoiceFormat(name)) continue;
                    Uri fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id);
                    out.add(readTags(ctx, fileUri, Utils.baseName(name), leafPath(id)));
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
    }

    private static final String[] VIDEO_EXT = {
            ".mp4", ".mkv", ".m4v", ".webm", ".avi", ".mov", ".3gp", ".flv", ".ts", ".wmv"};

    private static boolean looksLikeVideo(String name) {
        if (name == null) return false;
        String n = name.toLowerCase();
        for (String e : VIDEO_EXT) if (n.endsWith(e)) return true;
        return false;
    }

    private static String leafPath(String docId) {
        String s = docId;
        int colon = s.indexOf(':');
        if (colon >= 0) s = s.substring(colon + 1);
        int slash = s.lastIndexOf('/');
        return slash > 0 ? s.substring(0, slash) : "";
    }

    /**
     * Reads artist / album / duration straight from the file's tags.
     *
     * Folder-scanned files have no MediaStore row, so building them without
     * tags is what made the browser show "Unknown album / Unknown artist" for
     * every song picked through a folder.
     */
    static Track readTags(Context ctx, Uri uri, String fallbackTitle, String folder) {
        String title = fallbackTitle;
        String artist = "";
        String album = "";
        long duration = 0;
        android.media.MediaMetadataRetriever mmr = new android.media.MediaMetadataRetriever();
        try {
            mmr.setDataSource(ctx, uri);
            String t = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE);
            if (t != null && !t.trim().isEmpty()) title = t.trim();
            String a = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST);
            if (a == null || a.trim().isEmpty()) {
                a = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST);
            }
            if (a != null) artist = a.trim();
            String al = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM);
            if (al != null) album = al.trim();
            String d = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) duration = Long.parseLong(d);
        } catch (Exception ignored) {
        } finally {
            try { mmr.release(); } catch (Exception ignored) { }
        }
        return new Track(uri, title, artist, album, duration, null, folder, 0);
    }

    static long readDurationMs(Context ctx, Uri uri) {
        android.media.MediaMetadataRetriever mmr = new android.media.MediaMetadataRetriever();
        try {
            mmr.setDataSource(ctx, uri);
            String d = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? 0 : Long.parseLong(d);
        } catch (Exception e) {
            return 0;
        } finally {
            try { mmr.release(); } catch (Exception ignored) { }
        }
    }
}
