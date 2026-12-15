package com.strickland.jeepdash;

import android.content.Context;

import com.strickland.jeepdash.core.DownloadJob;
import com.strickland.jeepdash.core.Fwc;
import com.strickland.jeepdash.core.MapDl;
import com.strickland.jeepdash.core.MapGeoJson;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;

/**
 * FWC open data (core {@link Fwc}) kept per downloaded area: files/map/fwc/AREAID/DATASET.part holds that dataset's features for the
 * area's box (each tagged with its dataset, comma separated, like the public land files) and DATASET.meta the fetch date and count.
 * {@link #merged} joins everything into one FeatureCollection for the WMA info overlay, which needs no connection.
 */
final class FwcStore {
    private FwcStore() { }

    interface Progress { void on(String text, long bytes); }

    static File dir(Context c, String areaId) { return MapKit.dir(c, "fwc/" + areaId); }

    static File part(Context c, String areaId, String ds) { return new File(dir(c, areaId), ds + ".part"); }

    private static File meta(Context c, String areaId, String ds) { return new File(dir(c, areaId), ds + ".meta"); }

    static boolean has(Context c, String areaId) {
        for (Fwc.Dataset d : Fwc.DATASETS) if (part(c, areaId, d.id).isFile()) return true;
        return false;
    }

    static void delete(Context c, String areaId) {
        File[] fs = dir(c, areaId).listFiles();
        if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
        //noinspection ResultOfMethodCallIgnored
        dir(c, areaId).delete();
    }

    static long bytes(Context c, String areaId) {
        long b = 0;
        File[] fs = dir(c, areaId).listFiles();
        if (fs != null) for (File f : fs) b += f.length();
        return b;
    }

    /**
     * Fetches every dataset for a box. Returns null when all worked, else the reasons ("Wildlife management area entrances: server said 403
     * (refused)"); a dataset that worked stays stored even when another failed. summary gets "boundaries 3, entrances 12".
     */
    static String fetch(Context c, String areaId, double south, double west, double north, double east, boolean wifiOnly,
                        BooleanSupplier cancelled, StringBuilder summary, Progress progress) throws DownloadJob.Stopped {
        StringBuilder fails = new StringBuilder();
        long total = 0;
        for (Fwc.Dataset d : Fwc.DATASETS) {
            String err = null;
            for (String service : d.services) {
                File tmp = new File(part(c, areaId, d.id).getPath() + ".tmp");
                int count = 0;
                long written = 0;
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    int offset = 0;
                    boolean first = true;
                    while (offset >= 0) {
                        String page = MapNet.getText(c, Fwc.queryUrl(service, south, west, north, east, offset), wifiOnly, cancelled, null);
                        String bad = Fwc.errorIn(page);
                        if (bad != null) throw new IOException(bad);
                        java.util.List<String> feats = Fwc.features(page);
                        if (feats.isEmpty() && !page.contains("\"features\"")) throw new IOException("the answer had no features list");
                        for (String f : feats) {
                            if (Fwc.noGeometry(f)) continue;
                            byte[] b = ((first ? "" : ",") + Fwc.tag(f, d.id)).getBytes(StandardCharsets.UTF_8);
                            out.write(b);
                            written += b.length;
                            first = false;
                            count++;
                        }
                        if (progress != null) progress.on(d.label + ": " + count, total + written);
                        offset = Fwc.nextOffset(offset, feats.size(), Fwc.exceeded(page));
                    }
                } catch (DownloadJob.Stopped s) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                    throw s;
                } catch (IOException | RuntimeException e) {
                    err = MapNet.reason(e);
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                    continue;
                }
                long edited = 0;
                try { edited = Fwc.lastEdit(MapNet.getText(c, Fwc.infoUrl(service), wifiOnly, cancelled, null)); } catch (IOException | RuntimeException ignored) { /* the date is optional */ }
                File dest = part(c, areaId, d.id);
                //noinspection ResultOfMethodCallIgnored
                dest.delete();
                if (!tmp.renameTo(dest)) { err = "could not store " + d.label; continue; }
                try {
                    write(meta(c, areaId, d.id), new JSONObject().put("fetched", System.currentTimeMillis()).put("count", count).put("edited", edited)
                            .put("service", service).toString());
                } catch (JSONException | IOException ignored) { /* the data is there without it */ }
                total += written;
                if (summary.length() > 0) summary.append(", ");
                summary.append(d.id.equals("wma") ? "boundaries " : "entrances ").append(count);
                err = null;
                break;
            }
            if (err != null) {
                if (fails.length() > 0) fails.append("; ");
                fails.append(d.label).append(": ").append(err);
            }
        }
        return fails.length() == 0 ? null : fails.toString();
    }

    private static void write(File f, String text) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(text.getBytes(StandardCharsets.UTF_8)); }
    }

    private static String read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream((int) Math.max(16, f.length()));
            byte[] b = new byte[32768];
            int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return new String(o.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** "2026-12-15" when this dataset was last fetched for any area, or "". */
    static String fetchedDate(Context c, String ds) {
        long best = 0;
        File[] areas = MapKit.dir(c, "fwc").listFiles();
        if (areas != null) for (File a : areas) {
            File m = new File(a, ds + ".meta");
            if (!m.isFile()) continue;
            try { best = Math.max(best, new JSONObject(read(m)).optLong("fetched")); } catch (IOException | JSONException ignored) { /* skip */ }
        }
        return best == 0 ? "" : MapDl.date(best);
    }

    /** The dataset's own last edit date when the service gave one, else "". */
    static String editedDate(Context c, String ds) {
        long best = 0;
        File[] areas = MapKit.dir(c, "fwc").listFiles();
        if (areas != null) for (File a : areas) {
            File m = new File(a, ds + ".meta");
            if (!m.isFile()) continue;
            try { best = Math.max(best, new JSONObject(read(m)).optLong("edited")); } catch (IOException | JSONException ignored) { /* skip */ }
        }
        return best == 0 ? "" : Fwc.dateOfEpoch(best);
    }

    /** The stored entrance features of every area, comma-joined (what core ScenicDrives.entrances reads), or "" when none are stored. */
    static String entranceText(Context c) {
        File[] areas = MapKit.dir(c, "fwc").listFiles();
        StringBuilder sb = new StringBuilder();
        if (areas != null) for (File a : areas) {
            File f = new File(a, "ent.part");
            if (!f.isFile()) continue;
            try {
                String t = read(f);
                if (t.isEmpty()) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(t);
            } catch (IOException e) {
                Diag.warn("MAP", "could not read " + f.getPath() + ": " + e);
            }
        }
        return sb.toString();
    }

    /** Every stored area's features as one FeatureCollection (EMPTY when none). */
    static String merged(Context c) {
        File[] areas = MapKit.dir(c, "fwc").listFiles();
        if (areas == null) return MapGeoJson.EMPTY;
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        boolean first = true;
        for (File a : areas) {
            File[] fs = a.listFiles((d, n) -> n.endsWith(".part"));
            if (fs == null) continue;
            for (File f : fs) {
                try {
                    String part = read(f);
                    if (part.isEmpty()) continue;
                    if (!first) sb.append(',');
                    sb.append(part);
                    first = false;
                } catch (IOException e) {
                    Diag.warn("MAP", "could not read " + f.getName() + ": " + e);
                }
            }
        }
        return first ? MapGeoJson.EMPTY : sb.append("]}").toString();
    }
}
