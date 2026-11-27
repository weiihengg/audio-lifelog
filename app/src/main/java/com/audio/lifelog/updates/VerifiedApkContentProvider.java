package com.audio.lifelog.updates;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.Objects;

/**
 * A FileProvider-equivalent, dependency-free content provider for the one verified APK. The
 * installer receives a read-only URI grant; nothing else is exposed and no other path is served.
 * The grant is emitted only after ApkInstallHandoff has matched the file to a verified result.
 */
public final class VerifiedApkContentProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        Context context = Objects.requireNonNull(getContext(), "provider has no context");
        if (!InstallUris.VERIFIED_APK_URI.equals(uri.toString()) || !"r".equals(mode)) {
            throw new FileNotFoundException("not a readable verified APK URI: " + uri);
        }
        File apk = new File(context.getCacheDir(),
                FileSystemVerifiedApkStore.DIRECTORY + File.separator
                        + FileSystemVerifiedApkStore.APK_FILE);
        if (!apk.isFile() || apk.length() == 0) {
            throw new FileNotFoundException("no verified APK is cached");
        }
        return ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return InstallUris.VERIFIED_APK_URI.equals(uri.toString())
                ? "application/vnd.android.package-archive" : null;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
            String sortOrder) {
        throw new UnsupportedOperationException("the verified APK is read-only by URI grant");
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("the verified APK is read-only by URI grant");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("the verified APK is read-only by URI grant");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("the verified APK is read-only by URI grant");
    }
}
