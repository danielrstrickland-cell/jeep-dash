package com.strickland.jeepdash;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import com.strickland.jeepdash.core.CenterLogs;
import com.strickland.jeepdash.core.DriveLogWriter;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Log files on Android 9 and older (no MediaStore Downloads there): plain files in the public Downloads/JeepDash folder,
 * or in the app's own external folder when the storage permission is refused. Shared through this provider's content
 * addresses ({@code content://com.strickland.jeepdash.files/f/<name>}), never as file paths.
 */
public class LegacyLogs extends ContentProvider {
    static final String AUTHORITY = "com.strickland.jeepdash.files";

    /** Folders in use, public one first; only folders that exist or can be made. */
    static List<File> dirs(Context c) {
        List<File> out = new ArrayList<>();
        File pub = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "JeepDash");
        if ((pub.isDirectory() || pub.mkdirs()) && pub.canWrite()) out.add(pub);
        File own = c.getExternalFilesDir("JeepDash");
        if (own != null && (own.isDirectory() || own.mkdirs())) out.add(own);
        return out;
    }

    /** The folder new files go to, or null when none can be written. */
    static File target(Context c) {
        List<File> d = dirs(c);
        return d.isEmpty() ? null : d.get(0);
    }

    /** Where the files are, in words for the screen. */
    static String where(Context c) {
        File t = target(c);
        return t == null ? "nowhere (storage refused)" : t.getAbsolutePath();
    }

    static Uri uri(String name) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath("f").appendPath(name).build();
    }

    static File file(Context c, Uri uri) {
        if (uri == null || !AUTHORITY.equals(uri.getAuthority())) return null;
        List<String> p = uri.getPathSegments();
        if (p.size() != 2 || !"f".equals(p.get(0))) return null;
        String n = p.get(1);
        if (n.contains("/") || n.startsWith(".")) return null;
        for (File d : dirs(c)) {
            File f = new File(d, n);
            if (f.isFile()) return f;
        }
        File t = target(c);
        return t == null ? null : new File(t, n);
    }

    static String safe(String name) { return name.replace('/', '-').replace('\\', '-'); }

    static Uri save(Context c, String name, byte[] data) {
        File t = target(c);
        if (t == null) return null;
        name = safe(name);
        try (FileOutputStream os = new FileOutputStream(new File(t, name))) {
            os.write(data);
        } catch (IOException | RuntimeException e) {
            return null;
        }
        return uri(name);
    }

    static Uri saveText(Context c, String name, String text) { return save(c, name, text.getBytes(StandardCharsets.UTF_8)); }

    static Uri create(Context c, String name) throws IOException {
        File t = target(c);
        if (t == null) throw new IOException("storage permission refused, nowhere to save " + name);
        name = safe(name);
        new FileOutputStream(new File(t, name)).close();
        return uri(name);
    }

    static DriveLogWriter open(Context c, String name, List<String> ids) throws IOException {
        File t = target(c);
        if (t == null) throw new IOException("storage permission refused, nowhere to save the drive log");
        name = safe(name);
        DriveLogStore.setOpen(name, uri(name));
        return new DriveLogWriter(new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                new FileOutputStream(new File(t, name)), StandardCharsets.UTF_8)), ids);
    }

    static boolean rename(Context c, Uri uri, String newName) {
        File f = file(c, uri);
        if (f == null || !f.isFile()) return false;
        return f.renameTo(new File(f.getParentFile(), safe(newName)));
    }

    private static Pattern like(String l) {
        StringBuilder sb = new StringBuilder();
        for (char ch : l.toCharArray()) {
            if (ch == '%') sb.append(".*");
            else sb.append(Pattern.quote(String.valueOf(ch)));
        }
        return Pattern.compile(sb.toString(), Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    }

    static List<File> files(Context c, String... likes) {
        List<File> out = new ArrayList<>();
        List<Pattern> ps = new ArrayList<>();
        for (String l : likes) ps.add(like(l));
        for (File d : dirs(c)) {
            File[] fs = d.listFiles();
            if (fs == null) continue;
            for (File f : fs) {
                if (!f.isFile()) continue;
                boolean ok = ps.isEmpty();
                for (Pattern p : ps) if (p.matcher(f.getName()).matches()) ok = true;
                if (ok) out.add(f);
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return out;
    }

    static List<Uri> list(Context c, String... likes) {
        List<Uri> out = new ArrayList<>();
        for (File f : files(c, likes)) out.add(uri(f.getName()));
        return out;
    }

    static List<CenterLogs.Entry> listAll(Context c) {
        List<CenterLogs.Entry> out = new ArrayList<>();
        for (File f : files(c)) out.add(new CenterLogs.Entry(f.getName(), uri(f.getName()).toString(), f.length(), f.lastModified()));
        return out;
    }

    // ---- provider ----

    @Override public boolean onCreate() { return true; }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f = file(getContext(), uri);
        if (f == null || !f.isFile()) return null;
        MatrixCursor m = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        m.addRow(new Object[]{f.getName(), f.length()});
        return m;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = file(getContext(), uri);
        if (f == null) throw new FileNotFoundException("No such file");
        int m = ParcelFileDescriptor.MODE_READ_ONLY;
        if (mode.contains("w")) m = ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE;
        return ParcelFileDescriptor.open(f, m);
    }

    @Override
    public String getType(Uri uri) {
        File f = file(getContext(), uri);
        String n = f == null ? "" : f.getName().toLowerCase(Locale.US);
        return n.endsWith(".csv") ? "text/csv" : n.endsWith(".zip") ? "application/zip" : "text/plain";
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }
}
