package com.strickland.jeepdash;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.MediaStore;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Hands each finished drive log (drive logs, MARK captures, engine-stopped captures) to a folder the driver
 * picked once, normally a Google Drive folder. It uses the system folder picker, so there is no sign-in and no
 * key in the app: the Drive app does the upload. Only the file name (drive-date-time) is used; nothing about the
 * dongle goes with it. Files already handed over are remembered by name, so each goes once.
 */
final class DriveShare {
    private DriveShare() { }

    static final int REQ_PICK = 51;
    private static final String K_TREE = "share_tree", K_WIFI = "share_wifi_only", K_DONE = "share_done", K_STATUS = "share_status";
    private static final int MAX_PER_RUN = 25;
    private static boolean running;

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("dash", Context.MODE_PRIVATE);
    }

    /** Names of the files already handed over (the Logs tab's "not yet shared" count). */
    static Set<String> sentNames(Context c) { return new HashSet<>(prefs(c).getStringSet(K_DONE, new HashSet<>())); }

    static boolean on(Context c) { return prefs(c).getString(K_TREE, null) != null; }

    static boolean wifiOnly(Context c) { return prefs(c).getBoolean(K_WIFI, true); }

    static void setWifiOnly(Context c, boolean v) { prefs(c).edit().putBoolean(K_WIFI, v).apply(); }

    static String status(Context c) { return prefs(c).getString(K_STATUS, "Not set up."); }

    static void off(Context c) {
        prefs(c).edit().remove(K_TREE).putString(K_STATUS, "Off.").apply();
    }

    /** True when the folder is provided by the Google Drive app (not the tablet's own storage or an SD card). */
    static boolean isDrive(Uri tree) {
        return tree != null && "com.google.android.apps.docs.storage".equals(tree.getAuthority());
    }

    /** True when a folder has been kept and it is a Drive folder. */
    static boolean onDrive(Context c) {
        String t = prefs(c).getString(K_TREE, null);
        return t != null && isDrive(Uri.parse(t));
    }

    /**
     * Writes a small test file to the chosen folder and says exactly what happened. Runs on the calling thread
     * (call it from a background thread); the result is also kept as the status.
     */
    static String test(Context c) {
        String treeStr = prefs(c).getString(K_TREE, null);
        if (treeStr == null) return "No folder picked yet.";
        Uri tree = Uri.parse(treeStr);
        String where = isDrive(tree) ? "Google Drive folder" : "folder on the tablet's own storage (not Drive: nothing will reach Drive)";
        String name = "jeepdash-test-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".txt";
        String result;
        try {
            ContentResolver r = c.getContentResolver();
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            Uri dst = DocumentsContract.createDocument(r, parent, "text/plain", name);
            if (dst == null) throw new java.io.IOException("the folder refused a new file (no write permission?)");
            try (OutputStream out = r.openOutputStream(dst, "w")) {
                if (out == null) throw new java.io.IOException("could not open the new file for writing");
                out.write("Jeep Dash auto-share test\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            result = "Wrote " + name + " to the " + where + ". "
                    + (isDrive(tree) ? "It should show in Drive within a minute or two." : "Pick a Drive folder instead.");
        } catch (java.io.IOException | RuntimeException e) {
            result = "Test failed on the " + where + ": " + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        prefs(c).edit().putString(K_STATUS, result).apply();
        return result;
    }

    /** Everything auto-share may send: drive logs, the app's own jeepdash-* files, and every file that starts with a vehicle's name (no duplicates). */
    private static List<Uri> candidates(Context c) {
        java.util.LinkedHashSet<Uri> all = new java.util.LinkedHashSet<>(DriveLogStore.list(c));
        all.addAll(DriveLogStore.listNamed(c, "jeepdash-%"));
        all.addAll(DriveLogStore.listVehicleFiles(c));
        return new java.util.ArrayList<>(all);
    }

    /** The logs not yet handed over, as one share-sheet intent (the fallback when the folder will not work); null when none. */
    static Intent unsentIntent(Context c) {
        Set<String> done = prefs(c).getStringSet(K_DONE, new HashSet<>());
        java.util.ArrayList<Uri> out = new java.util.ArrayList<>();
        List<Uri> all = candidates(c);
        // every name from one look at the folder: asking for them one file at a time held the screen for seconds
        java.util.Map<String, String> names = new java.util.HashMap<>();
        for (com.strickland.jeepdash.core.CenterLogs.Entry e : DriveLogStore.listAll(c)) names.put(e.where, e.name);
        for (Uri u : all) {
            String n = names.get(u.toString());
            if (n == null) n = DriveLogStore.nameOf(c, u);
            if (n != null && !done.contains(n) && !n.equals(DriveLogStore.openName())) out.add(u);
            if (out.size() >= 20) break;
        }
        if (out.isEmpty()) return null;
        Intent i = new Intent(Intent.ACTION_SEND_MULTIPLE);
        i.setType("*/*");
        i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, out);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return Intent.createChooser(i, "Send logs (pick Drive)");
    }

    /** Opens the system folder picker; the answer goes to DashActivity.onActivityResult. */
    static Intent pickIntent() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        return i;
    }

    /** Keeps the picked folder across restarts and starts handing over what is waiting. */
    static void picked(Context c, Intent data) {
        if (data == null || data.getData() == null) return;
        Uri tree = data.getData();
        if (!isDrive(tree)) {
            prefs(c).edit().putString(K_STATUS, "Not saved: that folder is on the tablet's own storage, not Google Drive. "
                    + "Pick again and choose Drive in the left-hand list.").apply();
            return;
        }
        try {
            c.getContentResolver().takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (RuntimeException e) {
            prefs(c).edit().putString(K_STATUS, "Could not keep access to that folder: " + e.getMessage()).apply();
            return;
        }
        prefs(c).edit().putString(K_TREE, tree.toString()).putString(K_STATUS, "Folder chosen.").apply();
        kick(c);
    }

    /** Hands over any finished logs not yet sent, on its own thread. Safe to call often. */
    static void kick(Context ctx) {
        final Context c = ctx.getApplicationContext();
        if (!on(c)) return;
        synchronized (DriveShare.class) {
            if (running) return;
            running = true;
        }
        new Thread(() -> {
            try {
                run(c);
            } catch (RuntimeException e) {
                prefs(c).edit().putString(K_STATUS, "Stopped: " + e.getMessage()).apply();
            } finally {
                synchronized (DriveShare.class) { running = false; }
            }
        }, "drive-share").start();
    }

    private static boolean watching;
    private static long lastRetry;

    private static void retry(Context c) {
        long now = android.os.SystemClock.elapsedRealtime();
        synchronized (DriveShare.class) {
            if (now - lastRetry < 30_000) return;           // capability updates come often; once in 30 s is plenty
            lastRetry = now;
        }
        kick(c);
    }

    /**
     * Retries by itself when a connection comes back: every time the default network changes, any finished log not yet handed
     * over is tried again (kick does nothing when auto-share is off or a run is going; a log is only marked sent after it was written).
     */
    static synchronized void watchNetwork(Context ctx) {
        if (watching) return;
        final Context c = ctx.getApplicationContext();
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { retry(c); }
                @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities nc) {
                    if (nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) retry(c);
                }
            });
            watching = true;
        } catch (RuntimeException ignored) {
            // no permission or no service: the logs are tried again the next time one finishes
        }
    }

    private static boolean networkOk(Context c, boolean wifiOnly) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            if (nc == null || !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false;
            if (!wifiOnly) return true;
            return nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
        } catch (RuntimeException e) {
            return false;                       // unknown: wait rather than spend mobile data
        }
    }

    private static void run(Context c) {
        SharedPreferences p = prefs(c);
        String treeStr = p.getString(K_TREE, null);
        if (treeStr == null) return;
        if (!networkOk(c, wifiOnly(c))) {
            p.edit().putString(K_STATUS, "Waiting for " + (wifiOnly(c) ? "Wi-Fi" : "a connection") + ".").apply();
            return;
        }
        Uri tree = Uri.parse(treeStr);
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        ContentResolver r = c.getContentResolver();
        Set<String> done = new HashSet<>(p.getStringSet(K_DONE, new HashSet<>()));
        int sent = 0;
        String failed = null;
        List<Uri> logs = candidates(c);
        for (Uri src : logs) {
            if (sent >= MAX_PER_RUN) break;
            String name = DriveLogStore.nameOf(c, src);
            if (name == null || done.contains(name) || name.equals(DriveLogStore.openName())) continue;
            try (InputStream in = r.openInputStream(src)) {
                if (in == null) continue;
                Uri dst = DocumentsContract.createDocument(r, parent, name.endsWith(".gpx") ? "application/gpx+xml" : name.endsWith(".zip") ? "application/zip" : name.endsWith(".txt") ? "text/plain" : "text/csv", name);
                if (dst == null) throw new java.io.IOException("the folder refused a new file");
                try (OutputStream out = r.openOutputStream(dst, "w")) {
                    if (out == null) throw new java.io.IOException("could not write to the folder");
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                done.add(name);
                sent++;
            } catch (java.io.IOException | RuntimeException e) {
                failed = e.getMessage();
                break;                          // try again next time, in order
            }
        }
        if (failed != null) Diag.warn("SHARE", "auto-share failed: " + failed);
        else if (sent > 0) Diag.info("SHARE", "auto-share sent " + sent + " log(s)");
        p.edit().putStringSet(K_DONE, done).putString(K_STATUS, failed != null
                ? "Last try failed (" + failed + "); will retry."
                : sent > 0 ? "Sent " + sent + " log" + (sent == 1 ? "" : "s") + "." : "Up to date.").apply();
    }
}
