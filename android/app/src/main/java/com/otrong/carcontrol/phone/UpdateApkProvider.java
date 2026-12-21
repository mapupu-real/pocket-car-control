package com.otrong.carcontrol.phone;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Minimal read-only ContentProvider that exposes only the verified downloaded APK
 * under {@code cacheDir/updates/pocket-car-control.apk} to the Android package installer.
 */
public final class UpdateApkProvider extends ContentProvider {
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final String CACHE_DIR_NAME = "updates";

    static File apkFile(Context context) {
        return new File(new File(context.getCacheDir(), CACHE_DIR_NAME), AppUpdater.PHONE_ASSET_NAME);
    }

    static Uri apkUri() {
        return Uri.parse("content://" + AppUpdater.APK_PROVIDER_AUTHORITY + "/" + AppUpdater.PHONE_ASSET_NAME);
    }

    @Override public boolean onCreate() {
        return true;
    }

    @Override public String getType(Uri uri) {
        return matchesApk(uri) ? APK_MIME : null;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        if (!matchesApk(uri) || getContext() == null) return null;
        File file = resolveVerifiedFile(getContext());
        if (file == null || !file.isFile()) return null;
        String[] cols = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(cols, 1);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String col : cols) {
            if (OpenableColumns.DISPLAY_NAME.equals(col)) row.add(file.getName());
            else if (OpenableColumns.SIZE.equals(col)) row.add(file.length());
            else row.add(null);
        }
        return cursor;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("Only read-only access is permitted");
        if (!matchesApk(uri) || getContext() == null) throw new FileNotFoundException("Unknown update URI");
        File file = resolveVerifiedFile(getContext());
        if (file == null || !file.isFile()) throw new FileNotFoundException("Verified APK not found");
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    private static boolean matchesApk(Uri uri) {
        return uri != null
                && AppUpdater.APK_PROVIDER_AUTHORITY.equals(uri.getAuthority())
                && ("/" + AppUpdater.PHONE_ASSET_NAME).equals(uri.getPath());
    }

    private static File resolveVerifiedFile(Context context) {
        try {
            File baseDir = new File(context.getCacheDir(), CACHE_DIR_NAME).getCanonicalFile();
            File target = new File(baseDir, AppUpdater.PHONE_ASSET_NAME).getCanonicalFile();
            if (!baseDir.equals(target.getParentFile())) return null;
            return target;
        } catch (IOException ignored) {
            return null;
        }
    }
}
