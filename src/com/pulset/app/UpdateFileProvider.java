package com.pulset.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Pure-Java {@link ContentProvider} exposing the downloaded OTA update APK
 * ({@code getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)/PulseT-update.apk})
 * to Android's package installer without AndroidX dependencies.
 */
public final class UpdateFileProvider extends ContentProvider {

    static final String UPDATE_APK_NAME = "PulseT-update.apk";
    private static final String APK_MIME = "application/vnd.android.package-archive";

    static Uri uriForUpdateApk(Context ctx) {
        return new Uri.Builder()
                .scheme("content")
                .authority(ctx.getPackageName() + ".fileprovider")
                .appendPath(UPDATE_APK_NAME)
                .build();
    }

    static File updateApkFile(Context ctx) {
        File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) dir = ctx.getCacheDir();
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, UPDATE_APK_NAME);
    }

    private File resolveFile(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) throw new FileNotFoundException("Missing context or uri");
        File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) dir = ctx.getCacheDir();
        String seg = uri.getLastPathSegment();
        if (seg == null || !UPDATE_APK_NAME.equals(seg)) {
            throw new FileNotFoundException("Unsupported path: " + uri);
        }
        File target = new File(dir, seg);
        try {
            String dirCanon = dir.getCanonicalPath();
            String fileCanon = target.getCanonicalPath();
            if (!fileCanon.startsWith(dirCanon + File.separator) && !fileCanon.equals(dirCanon)) {
                throw new SecurityException("Path escapes update directory");
            }
        } catch (IOException e) {
            throw new FileNotFoundException("Unable to resolve update file");
        }
        if (!target.isFile()) {
            throw new FileNotFoundException("Update APK not found: " + target.getAbsolutePath());
        }
        return target;
    }

    @Override public boolean onCreate() {
        return true;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        File f;
        try {
            f = resolveFile(uri);
        } catch (FileNotFoundException e) {
            f = null;
        }
        String[] cols = projection != null && projection.length > 0
                ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                row[i] = UPDATE_APK_NAME;
            } else if (OpenableColumns.SIZE.equals(cols[i])) {
                row[i] = f == null ? 0L : f.length();
            } else {
                row[i] = null;
            }
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override public String getType(Uri uri) {
        return APK_MIME;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = resolveFile(uri);
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }

    @Override public int update(Uri uri, ContentValues values, String selection,
                                String[] selectionArgs) { return 0; }
}
