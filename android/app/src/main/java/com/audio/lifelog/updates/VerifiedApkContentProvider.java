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
    private VerifiedApkStore store;

    @Override
    public boolean onCreate() {
        return true;
    }

    /**
     * Test seam at the cached-file boundary: the provider asks this store for its APK instead of
     * reconstructing the store's cache layout. Production uses the app-private cache store.
     */
    public void setVerifiedApkStoreForTests(VerifiedApkStore store) {
        this.store = store;
    }

    /** Pairs with the test seam so an injected store cannot leak into another test. */
    public void resetForTests() {
        store = null;
    }

    private VerifiedApkStore store() {
        if (store == null) {
            Context context = Objects.requireNonNull(getContext(), "provider has no context");
            store = new FileSystemVerifiedApkStore(context.getCacheDir());
        }
        return store;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!InstallUris.VERIFIED_APK_URI.equals(uri.toString()) || !"r".equals(mode)) {
            throw new FileNotFoundException("not a readable verified APK URI: " + uri);
        }
        File apk = store().cachedApkFile();
        if (apk == null) {
            throw new FileNotFoundException("no verified APK is cached");
        }
        return ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return InstallUris.VERIFIED_APK_URI.equals(uri.toString()) ? InstallUris.APK_MIME : null;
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
