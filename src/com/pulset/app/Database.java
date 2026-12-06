package com.pulset.app;

import android.content.Context;
import android.net.Uri;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;

/**
 * The scanned library, kept in memory and mirrored to a small TSV so the
 * browser screens can open instantly (and after the process was killed)
 * without re-reading the media store.
 */
final class Database {

    private static final String FILE = "library.tsv";
    private static final String SEP = "\u0001";

    private static ArrayList<Track> memory = new ArrayList<>();

    private Database() { }

    static synchronized void set(Context ctx, ArrayList<Track> tracks) {
        memory = new ArrayList<>(tracks);
        save(ctx);
    }

    static synchronized ArrayList<Track> all(Context ctx) {
        if (!memory.isEmpty()) return new ArrayList<>(memory);
        load(ctx);
        return new ArrayList<>(memory);
    }

    /** Direct lookup by URI, used when rebuilding a queue from bare URIs. */
    static synchronized Track find(Context ctx, String uriKey) {
        if (uriKey == null || uriKey.isEmpty()) return null;
        if (memory.isEmpty()) load(ctx);
        for (Track t : memory) if (uriKey.equals(t.key())) return t;
        return null;
    }

    static synchronized boolean isEmpty() { return memory.isEmpty(); }

    static synchronized void clear() {
        memory = new ArrayList<>();
    }

    // ------------------------------------------------------------------ persistence

    private static void save(Context ctx) {
        try {
            File f = new File(ctx.getFilesDir(), FILE);
            FileOutputStream fos = new FileOutputStream(f);
            OutputStreamWriter w = new OutputStreamWriter(fos, "UTF-8");
            for (Track t : memory) {
                w.write(esc(t.uri == null ? "" : t.uri.toString()));
                w.write(SEP);
                w.write(esc(t.title));
                w.write(SEP);
                w.write(esc(t.artist));
                w.write(SEP);
                w.write(esc(t.album));
                w.write(SEP);
                w.write(String.valueOf(t.durationMs));
                w.write(SEP);
                w.write(esc(t.artworkUri == null ? "" : t.artworkUri.toString()));
                w.write(SEP);
                w.write(esc(t.folder));
                w.write(SEP);
                w.write(String.valueOf(t.albumId));
                w.write(SEP);
                // field 9 is newer than the rest: a library.tsv written by an
                // older build simply has no 9th field, which load() tolerates
                w.write(esc(t.genre));
                w.write("\n");
            }
            w.close();
            fos.close();
        } catch (Exception ignored) { }
    }

    private static void load(Context ctx) {
        memory = new ArrayList<>();
        try {
            File f = new File(ctx.getFilesDir(), FILE);
            if (!f.exists()) return;
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String line;
            int minMs = new Prefs(ctx).hideShortClips()
                    ? new Prefs(ctx).minClipSeconds() * 1000 : 0;
            while ((line = r.readLine()) != null) {
                String[] p = line.split(SEP, -1);
                if (p.length < 8) continue;
                long dur = parseLong(p[4]);
                if (minMs > 0 && dur > 0 && dur < minMs) continue;
                String art = p[5].isEmpty() ? null : p[5];
                long albumId = parseLong(p[7]);
                Uri artUri = art == null ? Utils.artworkUri(albumId) : Uri.parse(art);
                // an older index stops at 8 fields: genre stays "" and the
                // next scan fills it in
                String genre = p.length >= 9 ? unesc(p[8]) : "";
                memory.add(new Track(Uri.parse(p[0]), unesc(p[1]), unesc(p[2]), unesc(p[3]),
                        dur, artUri, unesc(p[6]), albumId, genre));
            }
            r.close();
        } catch (Exception ignored) { }
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s); } catch (Exception e) { return 0; }
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String unesc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                b.append(n == 'n' ? '\n' : n == 'r' ? '\r' : n);
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }
}
