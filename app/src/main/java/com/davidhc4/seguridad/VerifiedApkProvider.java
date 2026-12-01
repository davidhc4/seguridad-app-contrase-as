package com.davidhc4.seguridad;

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
import java.util.regex.Pattern;

/** Read-only URI access for the one APK just verified by ReleaseUpdater. */
public final class VerifiedApkProvider extends ContentProvider {
    public static final String AUTHORITY_SUFFIX = ".updates";
    private static final String PREFS = "verified_release_apk";
    private static final String PREF_NAME = "approved_basename";
    private static final Pattern VERIFIED_NAME = Pattern.compile("seguridad-v[0-9]+\\.[0-9]+\\.[0-9]+\\.apk");
    private static volatile String approvedName;

    public static Uri approveAndGetUri(Context context, File apk) throws IOException {
        File updates = new File(context.getCacheDir(), "updates").getCanonicalFile();
        File candidate = apk.getCanonicalFile();
        if (!candidate.isFile() || !candidate.canRead() || !updates.equals(candidate.getParentFile()) ||
                !VERIFIED_NAME.matcher(candidate.getName()).matches()) {
            throw new SecurityException("Only a verified APK in the private updates folder can be shared");
        }
        approvedName = candidate.getName();
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(PREF_NAME, approvedName).apply();
        return new Uri.Builder().scheme("content")
                .authority(context.getPackageName() + AUTHORITY_SUFFIX)
                .appendPath("verified").appendPath(candidate.getName()).build();
    }

    @Override public boolean onCreate() { return true; }

    private File resolve(Uri uri) throws FileNotFoundException {
        if (uri == null || uri.getPathSegments().size() != 2 ||
                !"verified".equals(uri.getPathSegments().get(0))) throw new FileNotFoundException();
        String name = uri.getPathSegments().get(1);
        if (approvedName == null) approvedName = getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PREF_NAME, null);
        if (approvedName == null || !approvedName.equals(name) || name.contains("/") ||
                !VERIFIED_NAME.matcher(name).matches())
            throw new FileNotFoundException();
        File updates = new File(getContext().getCacheDir(), "updates");
        File file = new File(updates, name);
        try {
            if (!file.getCanonicalFile().getParentFile().equals(updates.getCanonicalFile()) || !file.isFile())
                throw new FileNotFoundException();
        } catch (IOException e) { throw new FileNotFoundException(); }
        return file;
    }

    @Override public String getType(Uri uri) {
        try { resolve(uri); return "application/vnd.android.package-archive"; }
        catch (FileNotFoundException e) { return null; }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        try {
            File file = resolve(uri);
            MatrixCursor cursor = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            cursor.addRow(new Object[]{file.getName(), file.length()});
            return cursor;
        } catch (FileNotFoundException e) { return null; }
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("Read only");
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
