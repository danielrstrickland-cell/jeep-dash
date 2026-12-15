package com.strickland.jeepdash;

import android.content.Context;

import com.strickland.jeepdash.core.MapLimits;
import com.strickland.jeepdash.core.RouteSegments;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * What offline routing keeps on the tablet, under files/map/route: the routing segment files (segments/*.rd5, one per 5 by 5
 * degree square, fetched from brouter.de with a map area), the two profiles (profiles/car.brf and jeep4wd.brf, copied from the
 * app) and the tag table beside them (profiles/lookups.dat: the server's copy when it was fetched with the segments, otherwise the
 * app's own). Downloads resume where they stopped and a file is only put in place once it is whole.
 */
final class RouteData {
    private RouteData() { }

    static final String CAR = "car.brf", JEEP = "jeep4wd.brf";
    private static final String TABLE = "lookups.dat", SERVER_TABLE = "lookups.server.dat";

    static File segmentDir(Context c) { return MapKit.dir(c, "route/segments"); }
    static File profileDir(Context c) { return MapKit.dir(c, "route/profiles"); }
    static File segment(Context c, String name) { return new File(segmentDir(c), name + RouteSegments.SUFFIX); }
    static boolean has(Context c, String name) { return segment(c, name).isFile(); }

    /** The squares of a box that are not on the tablet yet. */
    static List<String> missing(Context c, double south, double west, double north, double east) {
        List<String> out = new ArrayList<>();
        for (String n : RouteSegments.names(south, west, north, east)) if (!has(c, n)) out.add(n);
        return out;
    }

    /** Every segment file on the tablet. */
    static List<File> files(Context c) {
        List<File> out = new ArrayList<>();
        File[] fs = segmentDir(c).listFiles();
        if (fs != null) for (File f : fs) if (f.getName().endsWith(RouteSegments.SUFFIX)) out.add(f);
        java.util.Collections.sort(out);
        return out;
    }

    static long bytes(Context c) {
        long b = 0;
        for (File f : files(c)) b += f.length();
        return b;
    }

    private static byte[] asset(Context c, String name) throws IOException {
        try (InputStream in = c.getAssets().open("route/" + name)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            return o.toByteArray();
        }
    }

    private static void write(File f, byte[] b) throws IOException {
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(b); }
        if (!tmp.renameTo(f)) { //noinspection ResultOfMethodCallIgnored
            f.delete();
            if (!tmp.renameTo(f)) throw new IOException("could not write " + f.getName());
        }
    }

    private static byte[] read(File f) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            byte[] b = new byte[(int) r.length()];
            r.readFully(b);
            return b;
        }
    }

    /** The tag-table version a segment file on the tablet was built with, or -1. */
    static int segmentVersion(File f) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            byte[] head = new byte[8];
            r.readFully(head);
            return RouteSegments.lookupVersion(head);
        } catch (IOException e) {
            return -1;
        }
    }

    /**
     * Puts the profiles and the right tag table in place and returns the profile file. The table must be of the version the segment
     * files were built with: the server's copy (fetched with them) when it is, else the app's own. Background thread.
     */
    static File prepare(Context c, String profile) throws IOException {
        File dir = profileDir(c);
        for (String p : new String[]{CAR, JEEP}) {
            byte[] want = asset(c, p);
            File f = new File(dir, p);
            if (!f.isFile() || f.length() != want.length || !java.util.Arrays.equals(read(f), want)) write(f, want);
        }
        int segVersion = -1;
        for (File f : files(c)) { segVersion = segmentVersion(f); if (segVersion > 0) break; }
        byte[] own = asset(c, TABLE), pick = own;
        File server = new File(dir, SERVER_TABLE);
        if (server.isFile()) {
            byte[] s = read(server);
            int sv = RouteSegments.tableVersion(new String(s, 0, Math.min(s.length, 400), StandardCharsets.UTF_8));
            int ov = RouteSegments.tableVersion(new String(own, 0, Math.min(own.length, 400), StandardCharsets.UTF_8));
            if (sv > 0 && (segVersion < 0 || sv == segVersion || ov != segVersion)) pick = s;
        }
        File table = new File(dir, TABLE);
        if (!table.isFile() || table.length() != pick.length || !java.util.Arrays.equals(read(table), pick)) write(table, pick);
        return new File(dir, profile);
    }

    interface Progress {
        /** name is the file, done and total are bytes (total 0 when the server did not say). */
        void on(String name, long done, long total);
    }

    private static volatile boolean cancel;
    private static volatile boolean running;

    static boolean downloading() { return running; }
    static void cancel() { cancel = true; }

    private static OkHttpClient client(Context c) {
        final String ua = MapLimits.userAgent(MapKit.versionName(c));
        return new OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS)
                .addInterceptor(chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", ua).build())).build();
    }

    /**
     * Fetches the named segment files one after the other, then the server's tag table. Returns null when all are on the tablet, or a
     * sentence saying what stopped it (what was fetched so far is kept, and the next try carries on from there). Background thread.
     */
    static String download(Context c, List<String> names, boolean wifiOnly, Progress progress) {
        if (running) return "Routing data is already downloading.";
        running = true;
        cancel = false;
        try {
            OkHttpClient http = client(c);
            for (String name : names) {
                if (has(c, name)) continue;
                String err = fetch(c, http, RouteSegments.url(name), segment(c, name), name + RouteSegments.SUFFIX, wifiOnly, progress, true);
                if (err != null) return err;
            }
            // the tag table that goes with what the server has now; without it the app's own copy is used
            String err = fetch(c, http, RouteSegments.LOOKUPS_URL, new File(profileDir(c), SERVER_TABLE), "tag table", wifiOnly, progress, false);
            if (err != null) Diag.warn("MAP", "routing tag table not fetched (" + err + "): the app's own copy is used");
            Diag.info("MAP", "routing data on the tablet: " + files(c).size() + " file(s), " + OfflineAreas.sizeText(bytes(c)));
            return null;
        } finally {
            running = false;
        }
    }

    private static String fetch(Context c, OkHttpClient http, String url, File dest, String label, boolean wifiOnly, Progress progress, boolean segment) {
        File part = new File(dest.getParentFile(), dest.getName() + ".part");
        for (int attempt = 0; attempt < 4; attempt++) {
            if (cancel) return "Routing data download stopped. Tap Routing data to carry on.";
            if (!MapKit.online(c)) return "No network: routing data needs a connection once.";
            if (wifiOnly && !MapKit.onWifi(c)) return "Wi-Fi only is on and this is not Wi-Fi: routing data is waiting.";
            if (segment && MapKit.freeBytes(c) < MapLimits.MIN_FREE_BYTES) return "Less than 1 GB free on this tablet: routing data was not fetched.";
            long have = segment && part.isFile() ? part.length() : 0;
            Request.Builder rq = new Request.Builder().url(url);
            if (have > 0) rq.header("Range", "bytes=" + have + "-");
            try (Response r = http.newCall(rq.build()).execute()) {
                if (r.code() == 404) return segment ? "The routing server has no file " + label + " (open sea, or a name it does not know)." : "not on the server";
                if (r.code() == 416) { //noinspection ResultOfMethodCallIgnored
                    part.delete();
                    continue;
                }
                if (!r.isSuccessful() || r.body() == null) throw new IOException("the server answered " + r.code());
                boolean append = have > 0 && r.code() == 206;
                long len = r.body().contentLength(), total = len > 0 ? len + (append ? have : 0) : 0, done = append ? have : 0;
                long lastSaid = 0;
                try (InputStream in = r.body().byteStream(); FileOutputStream out = new FileOutputStream(part, append)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancel) return "Routing data download stopped. Tap Routing data to carry on.";
                        out.write(buf, 0, n);
                        done += n;
                        long now = android.os.SystemClock.elapsedRealtime();
                        if (progress != null && now - lastSaid > 500) { lastSaid = now; progress.on(label, done, total); }
                    }
                }
                if (total > 0 && done < total) throw new IOException("the connection dropped at " + OfflineAreas.sizeText(done));
                if (segment && segmentVersion(part) < 0) { //noinspection ResultOfMethodCallIgnored
                    part.delete();
                    return "What the routing server sent for " + label + " is not a routing file.";
                }
                if (!segment) {
                    byte[] b = read(part);
                    if (RouteSegments.tableVersion(new String(b, 0, Math.min(b.length, 400), StandardCharsets.UTF_8)) < 0) { //noinspection ResultOfMethodCallIgnored
                        part.delete();
                        return "not a tag table";
                    }
                }
                //noinspection ResultOfMethodCallIgnored
                dest.delete();
                if (!part.renameTo(dest)) return "Could not save " + label + " on the tablet.";
                if (progress != null) progress.on(label, done, done);
                return null;
            } catch (IOException | RuntimeException e) {
                Diag.warn("MAP", "routing data " + label + " attempt " + (attempt + 1) + ": " + e);
                if (attempt == 3) return "Routing data " + label + ": " + (e.getMessage() == null ? "the download failed" : e.getMessage()) + ". Tap Routing data to carry on from where it stopped.";
                try { Thread.sleep(1500L * (attempt + 1)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); return "Routing data download stopped."; }
            }
        }
        return "Routing data " + label + ": the download failed.";
    }

    /** Removes every segment file (the area list's "Delete routing data"). */
    static void deleteAll(Context c) {
        File[] fs = segmentDir(c).listFiles();
        if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
        //noinspection ResultOfMethodCallIgnored
        new File(profileDir(c), SERVER_TABLE).delete();
    }
}
