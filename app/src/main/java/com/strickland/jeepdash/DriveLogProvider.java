package com.strickland.jeepdash;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.ParcelFileDescriptor;

import com.strickland.jeepdash.core.CenterLogs;

import java.io.FileNotFoundException;
import java.util.List;

/**
 * Shares the drive logs and tune logs with Jeep Tune, read only: {@code content://com.strickland.jeepdash.logs/logs} lists them
 * (newest first) and {@code .../log/<id>} opens one. Only the Jeep Tune package may ask (checked on every call), so no other app
 * sees them. It cannot write or delete anything and sends nothing to the engine computer.
 */
public class DriveLogProvider extends ContentProvider {
    static final String AUTHORITY = "com.strickland.jeepdash.logs";
    private static final String TUNE_PACKAGE = "com.strickland.jeeptune";
    private static final String[] COLS = {"_id", "name", "size", "modified", "kind"};

    private void allow() {
        if (!TUNE_PACKAGE.equals(getCallingPackage())) throw new SecurityException("Only Jeep Tune may read the drive logs");
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        allow();
        MatrixCursor out = new MatrixCursor(COLS);
        long id = Binder.clearCallingIdentity();
        try {
            for (CenterLogs.Entry e : DriveLogStore.listAll(getContext())) {
                if (!e.name.toLowerCase(java.util.Locale.US).endsWith(".csv")) continue;
                if (e.kind != CenterLogs.Kind.DRIVE && e.kind != CenterLogs.Kind.TUNE) continue;
                String seg = Uri.parse(e.where).getLastPathSegment();
                out.addRow(new Object[]{seg, e.name, e.size, e.timeMs, e.kind.label});
            }
        } finally {
            Binder.restoreCallingIdentity(id);
        }
        return out;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        allow();
        if (!"r".equals(mode)) throw new SecurityException("Read only");
        List<String> p = uri.getPathSegments();
        if (p.size() != 2 || !"log".equals(p.get(0))) throw new FileNotFoundException("No such log");
        long id = Binder.clearCallingIdentity();
        try {
            for (CenterLogs.Entry e : DriveLogStore.listAll(getContext())) {          // only files in Downloads/JeepDash can be opened
                if (!p.get(1).equals(Uri.parse(e.where).getLastPathSegment())) continue;
                if (!e.name.toLowerCase(java.util.Locale.US).endsWith(".csv")) break;
                ParcelFileDescriptor fd = getContext().getContentResolver().openFileDescriptor(Uri.parse(e.where), "r");
                if (fd != null) return fd;
            }
        } finally {
            Binder.restoreCallingIdentity(id);
        }
        throw new FileNotFoundException("No such log");
    }

    @Override public String getType(Uri uri) { return "text/csv"; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }
}
