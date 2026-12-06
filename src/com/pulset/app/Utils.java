package com.pulset.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

final class Utils {
    /**
     * Jost, resolved from res/font through the platform (no AndroidX at
     * runtime). Falls back to the platform sans on any error.
     */
    static android.graphics.Typeface font(android.content.Context c, int weight) {
        android.graphics.Typeface base = null;
        try {
            if (c != null) {
                // getFont() needs API 26; below that we simply keep the
                // theme-supplied Jost or the platform sans.
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    base = c.getResources().getFont(R.font.jost_400);
                }
            }
        } catch (Throwable ignored) { }
        if (base == null) return android.graphics.Typeface.create("sans-serif", weight);
        return android.graphics.Typeface.create(base, weight);
    }

    /** Jost weight constants, so call sites read clearly. */
    static final int JOST_REGULAR = 400, JOST_MEDIUM = 500, JOST_SEMI = 600, JOST_BOLD = 700;

    private Utils() {}

    /**
     * Turns a SAF tree URI into the real filesystem path MediaStore reports.
     *
     * The exclude list has to hold absolute paths, because the scan compares
     * them against MediaStore.DATA. A tree URI like
     * content://com.android.externalstorage.documents/tree/primary%3AMusic%2FCall
     * carries the same information in its document id: "primary:Music/Call".
     * "primary" is the internal storage root, so that becomes
     * /storage/emulated/0/Music/Call. Anything else (SD cards, cloud
     * providers) keeps its own volume id and resolves to /storage/<id>/<tail>,
     * which is where the platform mounts removable media.
     *
     * Returns "" when the id cannot be read, so callers can fall back to
     * showing the display name instead of crashing.
     */
    static String treeToPath(android.content.Context ctx, Uri tree) {
        if (tree == null) return "";
        String id = "";
        try {
            id = android.provider.DocumentsContract.getTreeDocumentId(tree);
        } catch (Throwable t) {
            try {
                id = android.provider.DocumentsContract.getDocumentId(tree);
            } catch (Throwable ignored) { }
        }
        return documentIdToPath(id);
    }

    /** Pure form of {@link #treeToPath}, so it is testable without a Context. */
    static String documentIdToPath(String id) {
        if (id == null || id.isEmpty()) return "";
        int colon = id.indexOf(':');
        if (colon < 0) return "";
        String volume = id.substring(0, colon);
        String tail = id.substring(colon + 1);
        String root;
        if ("primary".equalsIgnoreCase(volume)) {
            root = "/storage/emulated/0";
        } else if ("home".equalsIgnoreCase(volume)) {
            root = "/storage/emulated/0/Documents";
        } else {
            root = "/storage/" + volume;
        }
        if (tail.isEmpty()) return root;
        return root + "/" + tail;
    }

    /** Last segment of a directory path, for showing a folder by name. */
    static String folderName(String path) {
        if (path == null) return "";
        String p = path.trim();
        while (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
        int slash = p.lastIndexOf('/');
        return slash >= 0 ? p.substring(slash + 1) : p;
    }

    /**
     * Deliberately returns null.
     *
     * The album-art provider serves a pre-shrunk bitmap (320–640px on most
     * devices), which is why covers looked soft. All art now comes from
     * {@link AlbumArtHelper}, which reads the embedded picture out of the file
     * at native resolution. Nothing in the app should build this URI again.
     */
    static Uri artworkUri(long albumId) {
        return null;
    }

    static String fmtDuration(long ms) {
        long totalSec = Math.max(0, ms) / 1000;
        long m = totalSec / 60;
        long s = totalSec % 60;
        return m + ":" + (s < 10 ? "0" : "") + s;
    }

    static String ellipsize(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, Math.max(0, max - 1)) + "\u2026";
    }

    static String baseName(String displayName) {
        if (displayName == null) return "";
        int dot = displayName.lastIndexOf('.');
        return dot > 0 ? displayName.substring(0, dot) : displayName;
    }

    /**
     * Album art for a track: the MediaStore albumart uri first, then whatever
     * picture is embedded in the file. Returns null when there is nothing.
     */
    static Bitmap loadArtwork(Context ctx, Track t) {
        if (t == null) return null;
        Bitmap bmp = null;
        if (t.artworkUri != null) {
            try {
                java.io.InputStream in = ctx.getContentResolver().openInputStream(t.artworkUri);
                if (in != null) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = 2;
                    bmp = BitmapFactory.decodeStream(in, null, o);
                    in.close();
                }
            } catch (Exception ignored) { }
        }
        if (bmp == null && t.uri != null) {
            android.media.MediaMetadataRetriever mmr = new android.media.MediaMetadataRetriever();
            try {
                mmr.setDataSource(ctx, t.uri);
                byte[] pic = mmr.getEmbeddedPicture();
                if (pic != null) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = 2;
                    bmp = BitmapFactory.decodeByteArray(pic, 0, pic.length, o);
                }
            } catch (Exception ignored) {
            } finally {
                try { mmr.release(); } catch (Exception ignored) { }
            }
        }
        return bmp;
    }

    static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
