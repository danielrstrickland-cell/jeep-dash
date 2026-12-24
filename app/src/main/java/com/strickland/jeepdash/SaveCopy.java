package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Gets a saved file off the device: the share sheet when an app can take it, and always a "Save to USB / other" choice
 * (the system file picker, so a USB stick works) plus a message saying where the file is. A head unit often has no app
 * that takes shares, so sharing never fails silently.
 */
final class SaveCopy {
    private SaveCopy() { }

    static final int REQ_SAVE = 61;
    private static Uri pendingSrc;
    private static String pendingText;

    static void share(Activity a, Uri src, String text, String name, String title) {
        if (src == null && text == null) {
            msg(a, title, "Nothing was saved to share.");
            return;
        }
        boolean handled = false;
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            if (src != null) {
                i.setType(name != null && name.endsWith(".txt") ? "text/plain" : "text/csv");
                i.putExtra(Intent.EXTRA_STREAM, src);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else {
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, text.length() > 200_000 ? text.substring(0, 200_000) : text);
            }
            if (!a.getPackageManager().queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY).isEmpty()) {
                a.startActivity(Intent.createChooser(i, title));
                handled = true;
            }
        } catch (RuntimeException ignored) {
            handled = false;
        }
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle(title)
                .setMessage((handled ? "The share sheet is open. If it does not show, or you have no app to send with:\n\n" : "No app on this device can take a share.\n\n")
                        + "The file is saved: " + DriveLogStore.whereText(a) + "/" + name + "\n\nTap Save to USB / other to put a copy on a USB stick or another folder.")
                .setPositiveButton("Save to USB / other", (d, w) -> pick(a, src, text, name))
                .setNegativeButton("Close", null);
        b.show();
    }

    private static void pick(Activity a, Uri src, String text, String name) {
        pendingSrc = src;
        pendingText = text;
        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("text/csv");
            i.putExtra(Intent.EXTRA_TITLE, name);
            a.startActivityForResult(i, REQ_SAVE);
        } catch (RuntimeException e) {
            msg(a, "Save a copy", "This device has no file picker. The file is saved: " + DriveLogStore.whereText(a) + "/" + name
                    + "\nCopy it from there with a file manager or over USB from a computer.");
        }
    }

    /** True when the result was ours. */
    static boolean onResult(Activity a, int request, int result, Intent data) {
        if (request != REQ_SAVE) return false;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        try (OutputStream os = a.getContentResolver().openOutputStream(data.getData(), "w")) {
            if (os == null) throw new IOException("could not open the destination");
            if (pendingSrc != null) {
                try (InputStream in = a.getContentResolver().openInputStream(pendingSrc)) {
                    if (in == null) throw new IOException("could not read the saved file");
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                }
            } else if (pendingText != null) {
                os.write(pendingText.getBytes(StandardCharsets.UTF_8));
            }
            Toast.makeText(a, "Copy saved", Toast.LENGTH_LONG).show();
        } catch (IOException | RuntimeException e) {
            msg(a, "Save a copy", "Could not save the copy: " + e.getMessage());
        }
        return true;
    }

    private static void msg(Activity a, String title, String m) {
        new AlertDialog.Builder(a).setTitle(title).setMessage(m).setPositiveButton("OK", null).show();
    }
}
