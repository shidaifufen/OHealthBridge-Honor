package dev.ohealth.watchlocal;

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

/** Grants the system installer temporary read access to one explicitly selected APK. */
public final class ReceivedApkProvider extends ContentProvider {
    static final String AUTHORITY = "dev.ohealth.watchlocal.received.apk";
    private static final String FILE_NAME = "[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\\.apk";

    static File directory(Context context) { return new File(context.getCacheDir(), "received-apks"); }
    static boolean receivedName(String name) { return name != null && name.matches(FILE_NAME); }
    static Uri uri(File file) { return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(file.getName()).build(); }

    private File file(Uri uri) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (!AUTHORITY.equals(uri.getAuthority()) || uri.getPathSegments().size() != 1 || !receivedName(name))
            throw new FileNotFoundException();
        File result = new File(directory(getContext()), name);
        if (!result.isFile()) throw new FileNotFoundException();
        return result;
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "application/vnd.android.package-archive"; }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri, String[] columns, String selection, String[] arguments, String order) {
        try {
            File file = file(uri);
            String[] fields = columns == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : columns;
            MatrixCursor result = new MatrixCursor(fields, 1);
            Object[] values = new Object[fields.length];
            for (int i = 0; i < fields.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(fields[i])) values[i] = file.getName();
                else if (OpenableColumns.SIZE.equals(fields[i])) values[i] = file.length();
            }
            result.addRow(values);
            return result;
        } catch (FileNotFoundException notFound) { return null; }
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
