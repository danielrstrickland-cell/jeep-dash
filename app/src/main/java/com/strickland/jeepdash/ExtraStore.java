package com.strickland.jeepdash;

import android.content.Context;

import com.strickland.jeepdash.core.DownloadJob;
import com.strickland.jeepdash.core.Fwc;
import com.strickland.jeepdash.core.Kml;
import com.strickland.jeepdash.core.MapDl;
import com.strickland.jeepdash.core.MapExtras;
import com.strickland.jeepdash.core.MapGeoJson;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * The Corbett extras kept per downloaded area, each as GeoJSON features in files/map/extra/KIND/AREAID.part (comma separated, every feature
 * tagged "_ds"): the Florida National Scenic Trail (US Forest Service KMZ, parsed and clipped on the tablet by core {@link Kml}), wetlands
 * (USFWS National Wetlands Inventory) and water lines (USGS NHD flowlines and waterbodies), the last two read from ArcGIS map services a page at a
 * time. {@link #merged} joins every area's file for the map; drawing needs no connection. Runs on the download service's thread.
 */
final class ExtraStore {
    private ExtraStore() { }

    interface Progress { void on(String text, long bytes); }

    static final String[] KINDS = {MapExtras.TRAIL, MapExtras.WETLANDS, MapExtras.WATER};

    private static File dir(Context c, String kind) { return MapKit.dir(c, "extra/" + kind); }

    static File part(Context c, String kind, String areaId) { return new File(dir(c, kind), areaId + ".part"); }

    private static File meta(Context c, String kind, String areaId) { return new File(dir(c, kind), areaId + ".meta"); }

    static boolean has(Context c, String kind, String areaId) { return part(c, kind, areaId).isFile(); }

    static long bytes(Context c, String kind, String areaId) { return part(c, kind, areaId).length(); }

    static long bytes(Context c, String areaId) {
        long b = 0;
        for (String k : KINDS) b += bytes(c, k, areaId);
        return b;
    }

    static void delete(Context c, String areaId) {
        for (String k : KINDS) {
            //noinspection ResultOfMethodCallIgnored
            part(c, k, areaId).delete();
            //noinspection ResultOfMethodCallIgnored
            meta(c, k, areaId).delete();
        }
    }

    /** "2026-12-15" for the newest download of this kind, or "". */
    static String fetchedDate(Context c, String kind) {
        long best = 0;
        File[] fs = dir(c, kind).listFiles((d, n) -> n.endsWith(".meta"));
        if (fs != null) for (File f : fs) {
            try { best = Math.max(best, Long.parseLong(read(f).trim())); } catch (IOException | NumberFormatException ignored) { /* skip */ }
        }
        return best == 0 ? "" : MapDl.date(best);
    }

    private static void stamp(Context c, String kind, String areaId) {
        try (FileOutputStream o = new FileOutputStream(meta(c, kind, areaId))) { o.write(String.valueOf(System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8)); }
        catch (IOException ignored) { /* the data is there without it */ }
    }

    // ---------------- Florida National Scenic Trail ----------------

    /** Downloads the official KMZ, clips it to the box and stores the lines. Null when done (summary says how many), else the reason. */
    static String fetchTrail(Context c, String areaId, double south, double west, double north, double east, boolean wifiOnly,
                             BooleanSupplier cancelled, StringBuilder summary, Progress progress) throws DownloadJob.Stopped {
        if (!MapExtras.inFlorida(south, west, north, east)) {
            summary.append("the Florida Trail is not in this area (it runs only in Florida)");
            return writeFeatures(c, MapExtras.TRAIL, areaId, new java.util.ArrayList<>(), summary, false);
        }
        byte[] data;
        try {
            final long[] got = {0};
            data = MapNet.get(c, MapExtras.TRAIL_URL, wifiOnly, cancelled, n -> { got[0] += n; if (progress != null) progress.on("Florida Trail file: " + MapDl.mb(got[0]), got[0]); });
        } catch (DownloadJob.Stopped s) {
            throw s;
        } catch (IOException | RuntimeException e) {
            return MapNet.reason(e);
        }
        List<Kml.Line> lines;
        try {
            lines = Kml.parse(data);
        } catch (IOException | RuntimeException e) {
            return e.getMessage() == null ? "the trail file could not be read" : e.getMessage();
        }
        if (lines.isEmpty()) return "the trail file had no lines in it";
        List<String> feats = Kml.features(lines, south, west, north, east, MapExtras.TRAIL, 3);
        return writeFeatures(c, MapExtras.TRAIL, areaId, feats, summary, true);
    }

    private static String writeFeatures(Context c, String kind, String areaId, List<String> feats, StringBuilder summary, boolean says) {
        File tmp = new File(part(c, kind, areaId).getPath() + ".tmp");
        long written = 0;
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp))) {
            for (int i = 0; i < feats.size(); i++) {
                byte[] b = ((i == 0 ? "" : ",") + feats.get(i)).getBytes(StandardCharsets.UTF_8);
                out.write(b);
                written += b.length;
            }
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return MapNet.reason(e);
        }
        File dest = part(c, kind, areaId);
        //noinspection ResultOfMethodCallIgnored
        dest.delete();
        if (!tmp.renameTo(dest)) return "could not store the trail";
        stamp(c, kind, areaId);
        if (says) summary.append(feats.isEmpty() ? "none of the Florida Trail passes through this area" : feats.size() + " trail piece" + (feats.size() > 1 ? "s" : "") + ", " + MapDl.mb(written));
        return null;
    }

    // ---------------- wetlands and water (ArcGIS map services) ----------------

    static String fetchWetlands(Context c, String areaId, double south, double west, double north, double east, boolean wifiOnly,
                                BooleanSupplier cancelled, StringBuilder summary, Progress progress) throws DownloadJob.Stopped {
        return fetchArc(c, MapExtras.WETLANDS, areaId, south, west, north, east, wifiOnly, cancelled, summary, progress,
                MapExtras.WETLAND_SERVICES, new String[][]{{"wetlands"}}, MapExtras.WETLAND_FIELDS, new String[]{"wet"}, new String[]{"wetland shapes"});
    }

    static String fetchWater(Context c, String areaId, double south, double west, double north, double east, boolean wifiOnly,
                             BooleanSupplier cancelled, StringBuilder summary, Progress progress) throws DownloadJob.Stopped {
        return fetchArc(c, MapExtras.WATER, areaId, south, west, north, east, wifiOnly, cancelled, summary, progress,
                MapExtras.NHD_SERVICES, new String[][]{{"flowline"}, {"waterbody"}}, "*", new String[]{"water", "water"}, new String[]{"water lines", "lakes and ponds"});
    }

    /**
     * Each layer in layerWords is found by name in the service's own list, then fetched a page at a time and written to one part file. Roots
     * are tried in order for each layer until one answers. Null when everything worked, else the reasons.
     */
    private static String fetchArc(Context c, String kind, String areaId, double south, double west, double north, double east, boolean wifiOnly,
                                   BooleanSupplier cancelled, StringBuilder summary, Progress progress, String[] roots, String[][] layerWords,
                                   String fields, String[] tags, String[] names) throws DownloadJob.Stopped {
        File tmp = new File(part(c, kind, areaId).getPath() + ".tmp");
        StringBuilder fails = new StringBuilder();
        long[] state = {0, 0};            // features written, bytes written
        boolean[] first = {true};
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp))) {
            for (int li = 0; li < layerWords.length; li++) {
                String err = "no answer";
                long before = state[0];
                for (String root : roots) {
                    try {
                        String list = MapNet.getText(c, MapExtras.listUrl(root), wifiOnly, cancelled, null);
                        String bad = Fwc.errorIn(list);
                        if (bad != null) throw new IOException(bad);
                        int id = MapExtras.pickLayer(list, layerWords[li]);
                        if (id < 0) throw new IOException("the service has no " + layerWords[li][0] + " layer");
                        pages(c, root + "/" + id, south, west, north, east, wifiOnly, cancelled, out, first, state, progress, tags[li], names[li], fields);
                        err = null;
                        break;
                    } catch (DownloadJob.Stopped s) {
                        throw s;
                    } catch (IOException | RuntimeException e) {
                        err = MapNet.reason(e);
                        if (state[0] > before) break;            // part of this layer is already written: do not mix two services
                    }
                }
                if (err != null) {
                    if (fails.length() > 0) fails.append("; ");
                    fails.append(names[li]).append(": ").append(err);
                }
            }
        } catch (DownloadJob.Stopped s) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw s;
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return MapNet.reason(e);
        }
        if (fails.length() > 0 && state[0] == 0) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return fails.toString();
        }
        File dest = part(c, kind, areaId);
        //noinspection ResultOfMethodCallIgnored
        dest.delete();
        if (!tmp.renameTo(dest)) return "could not store the data";
        stamp(c, kind, areaId);
        summary.append(state[0]).append(kind.equals(MapExtras.WETLANDS) ? " wetland shapes" : " water features").append(", ").append(MapDl.mb(state[1]));
        return fails.length() == 0 ? null : fails.toString();
    }

    private static void pages(Context c, String layerUrl, double south, double west, double north, double east, boolean wifiOnly, BooleanSupplier cancelled,
                              OutputStream out, boolean[] first, long[] state, Progress progress, String tag, String name, String fields) throws IOException, DownloadJob.Stopped {
        int offset = 0;
        String f = fields;
        while (offset >= 0) {
            String page = MapNet.getText(c, MapExtras.queryUrl(layerUrl, south, west, north, east, offset, f), wifiOnly, cancelled, null);
            String bad = Fwc.errorIn(page);
            if (bad != null) {
                if (!f.equals("*") && bad.toLowerCase(java.util.Locale.US).contains("invalid")) { f = "*"; continue; }       // a field name the service does not have: ask for all
                throw new IOException(bad);
            }
            List<String> feats = Fwc.features(page);
            if (feats.isEmpty() && !page.contains("\"features\"")) throw new IOException("the answer had no features list");
            for (String ft : feats) {
                if (Fwc.noGeometry(ft)) continue;
                byte[] b = ((first[0] ? "" : ",") + Fwc.tag(ft, tag)).getBytes(StandardCharsets.UTF_8);
                out.write(b);
                state[0]++;
                state[1] += b.length;
                first[0] = false;
            }
            if (progress != null) progress.on(name + ": " + state[0], state[1]);
            offset = MapExtras.nextOffset(offset, feats.size(), Fwc.exceeded(page));
        }
    }

    // ---------------- joined for the map ----------------

    static String merged(Context c, String kind) {
        File[] files = dir(c, kind).listFiles((d, n) -> n.endsWith(".part"));
        if (files == null || files.length == 0) return MapGeoJson.EMPTY;
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        boolean first = true;
        for (File f : files) {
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
        return first ? MapGeoJson.EMPTY : sb.append("]}").toString();
    }

    private static String read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) { return new String(Kml.readAll(in), StandardCharsets.UTF_8); }
    }
}
