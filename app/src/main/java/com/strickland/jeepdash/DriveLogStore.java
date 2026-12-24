package com.strickland.jeepdash;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.DriveLogWriter;
import com.strickland.jeepdash.core.LogNames;
import com.strickland.jeepdash.core.Vehicle;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Drive logs live in the tablet's Downloads/JeepDash folder so any file app can see them. */
final class DriveLogStore {
    private DriveLogStore() { }

    static final String FOLDER = Environment.DIRECTORY_DOWNLOADS + "/JeepDash";

    private static volatile String openName;
    private static volatile Uri openUri;

    /** The drive log being written now (not finished, so not for sharing yet); null when none. */
    static String openName() { return openName; }

    /** False on Android 9 and older while the storage permission is not granted (logs then go to the app's own folder). */
    static boolean storageOk(Context c) {
        return Build.VERSION.SDK_INT >= 29 || Build.VERSION.SDK_INT < 23
                || c.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** Where saved files are, for screen text. */
    static String whereText(Context c) {
        return Build.VERSION.SDK_INT < 29 ? LegacyLogs.where(c) : "Downloads/JeepDash";
    }

    static void setOpen(String n, Uri u) { openName = n; openUri = u; }

    static void closed() { openName = null; openUri = null; }

    /** The drive log being written, or null. */
    static Uri openUri() { return openUri; }

    /** Gives a saved file a new display name; false when Android refuses (the old name stays). */
    static boolean rename(Context c, Uri uri, String newName) {
        if (uri == null) return false;
        if (Build.VERSION.SDK_INT < 29) return LegacyLogs.rename(c, uri, newName);
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, newName);
            return c.getContentResolver().update(uri, cv, null, null) > 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Display name of a saved file; null when it cannot be read. */
    static String nameOf(Context c, Uri uri) {
        try (Cursor cur = c.getContentResolver().query(uri, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (RuntimeException ignored) { }
        return null;
    }

    /** Starts a new CSV named "Jeep drive-YYYYMMDD-HHMM.csv" (vehicle first; renamed to a readable name when the drive ends); on Android 9 and older a plain file in Downloads/JeepDash. */
    static DriveLogWriter open(Context c, List<String> ids) throws IOException {
        String name = LogNames.named(Catalog.vehicle(), "drive-" + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date()) + ".csv");
        if (Build.VERSION.SDK_INT < 29) return LegacyLogs.open(c, name, ids);
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        cv.put(MediaStore.MediaColumns.MIME_TYPE, "text/comma-separated-values");
        cv.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
        ContentResolver r = c.getContentResolver();
        Uri uri;
        try {
            uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
        } catch (RuntimeException e) {
            throw new IOException("could not create the drive log: " + e);
        }
        if (uri == null) throw new IOException("could not create the drive log");
        OutputStream os = r.openOutputStream(uri, "w");
        if (os == null) throw new IOException("could not open the drive log");
        openName = name;
        openUri = uri;
        return new DriveLogWriter(new BufferedWriter(new OutputStreamWriter(os, StandardCharsets.UTF_8)), ids);
    }

    /** Creates an empty CSV with this exact name next to the drive logs; null on Android 9 and older. */
    static Uri createCsv(Context c, String name) throws IOException {
        if (Build.VERSION.SDK_INT < 29) return LegacyLogs.create(c, name);
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        cv.put(MediaStore.MediaColumns.MIME_TYPE, "text/csv");
        cv.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
        try {
            return c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
        } catch (RuntimeException e) {
            throw new IOException("could not create " + name + ": " + e);
        }
    }

    static java.io.Writer writer(Context c, Uri uri) throws IOException {
        OutputStream os = c.getContentResolver().openOutputStream(uri, "w");
        if (os == null) throw new IOException("could not open " + uri);
        return new BufferedWriter(new OutputStreamWriter(os, StandardCharsets.UTF_8));
    }

    /** This app's drive logs, newest first. */
    static List<Uri> list(Context c) {
        List<Uri> out = new ArrayList<>();
        if (Build.VERSION.SDK_INT < 29) return LegacyLogs.list(c, "drive-%", "%, %.csv", "% drive-%");
        String[] cols = {MediaStore.MediaColumns._ID};
        String where = MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND " + "(" + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? OR "
                + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? OR " + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?)";
        String[] args = {FOLDER + "%", "drive-%", "%, %.csv", "% drive-%"};     // old names, the readable ones (see LogNames), and a drive still being written (vehicle first)
        try (Cursor cur = c.getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cols, where, args,
                MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
            if (cur == null) return out;
            while (cur.moveToNext())
                out.add(Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, String.valueOf(cur.getLong(0))));
        } catch (RuntimeException ignored) {
            // no access or no storage: show an empty list rather than crash
        }
        return out;
    }

    /** Every file in Downloads/JeepDash (what the Jeep Center's Logs tab lists), with its size and time; the handle is the content address. */
    static List<com.strickland.jeepdash.core.CenterLogs.Entry> listAll(Context c) {
        List<com.strickland.jeepdash.core.CenterLogs.Entry> out = new ArrayList<>();
        if (Build.VERSION.SDK_INT < 29) return LegacyLogs.listAll(c);
        String[] cols = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DATE_MODIFIED};
        try (Cursor cur = c.getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cols,
                MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?", new String[]{FOLDER + "%"}, MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
            if (cur == null) return out;
            while (cur.moveToNext()) {
                String name = cur.getString(1);
                if (name == null) continue;
                long t = Math.max(cur.getLong(3), cur.getLong(4)) * 1000L;
                out.add(new com.strickland.jeepdash.core.CenterLogs.Entry(name,
                        Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, String.valueOf(cur.getLong(0))).toString(), cur.getLong(2), t));
            }
        } catch (RuntimeException ignored) {
            // no access or no storage: an empty list
        }
        return out;
    }

    /** Saves a binary file (the debug bundle's zip) next to the drive logs; null on Android 9 and older or on failure. */
    static Uri saveBytes(Context c, String name, byte[] data, String mime) {
        if (Build.VERSION.SDK_INT < 29) return LegacyLogs.save(c, name, data);
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
            ContentResolver r = c.getContentResolver();
            Uri uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return null;
            try (OutputStream os = r.openOutputStream(uri, "w")) {
                if (os == null) return null;
                os.write(data);
            }
            return uri;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Saved text files (graphics and performance logs) whose names match, e.g. "jeepdash-%". */
    static List<Uri> listNamed(Context c, String like) {
        List<Uri> out = new ArrayList<>();
        if (Build.VERSION.SDK_INT < 29) return LegacyLogs.list(c, like);
        String where = MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND " + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?";
        try (Cursor cur = c.getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.MediaColumns._ID}, where, new String[]{FOLDER + "%", like},
                MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
            if (cur == null) return out;
            while (cur.moveToNext())
                out.add(Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, String.valueOf(cur.getLong(0))));
        } catch (RuntimeException ignored) { }
        return out;
    }

    /**
     * Every saved file that starts with a vehicle's name ("Jeep ...", "Cayenne ...", "Silverado ..."): drive logs, captures,
     * engine tests, scans, probes, power runs, brake tests and trail files. What auto-share sends besides the drive logs.
     */
    static List<Uri> listVehicleFiles(Context c) {
        List<Uri> out = new ArrayList<>();
        for (Vehicle v : Vehicle.values()) out.addAll(listNamed(c, LogNames.tag(v) + "%"));
        return out;
    }

    /** File name and size for the logs screen, e.g. "drive-20261121-0815.csv  (42 KB)". */
    static String label(Context c, Uri uri) {
        String[] cols = {MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE};
        try (Cursor cur = c.getContentResolver().query(uri, cols, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                long kb = Math.max(1, cur.getLong(1) / 1024);
                return cur.getString(0) + "  (" + kb + " KB)";
            }
        } catch (RuntimeException ignored) { }
        return "drive log";
    }

    /** Saves a text file next to the drive logs; null on Android 9 and older or on failure. */
    static Uri saveText(Context c, String name, String text) { return saveText(c, name, text, "text/plain"); }

    /** The same with its own type ("text/comma-separated-values" for a CSV, as the drive logs have). */
    static Uri saveText(Context c, String name, String text, String mime) {
        if (Build.VERSION.SDK_INT < 29) return LegacyLogs.saveText(c, name, text);
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
            ContentResolver r = c.getContentResolver();
            Uri uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return null;
            try (OutputStream os = r.openOutputStream(uri, "w")) {
                if (os == null) return null;
                os.write(text.getBytes(StandardCharsets.UTF_8));
            }
            return uri;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static void shareText(Activity a, Uri uri, String title) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_STREAM, uri);
        i.putExtra(Intent.EXTRA_SUBJECT, title);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.startActivity(Intent.createChooser(i, title));
    }

    static void share(Activity a, Uri uri) { share(a, uri, "Share drive log"); }

    /** Shares a CSV saved here (a drive log or a value scan). */
    static void share(Activity a, Uri uri, String title) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/csv");
        i.putExtra(Intent.EXTRA_STREAM, uri);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.startActivity(Intent.createChooser(i, title));
    }
}
