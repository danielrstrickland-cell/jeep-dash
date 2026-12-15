package com.strickland.jeepdash;

import android.content.Context;

import com.strickland.jeepdash.core.DownloadJob;
import com.strickland.jeepdash.core.MapGeoJson;
import com.strickland.jeepdash.core.MapLimits;
import com.strickland.jeepdash.core.PadUs;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Public land (PAD-US, USGS, public domain) kept per downloaded area: when an area is downloaded the polygons for its box are fetched from
 * the USGS ArcGIS feature service a page at a time (core PadUs builds the query and decides when the last page came) and stored in
 * files/map/public/AREAID.part (the features only, comma separated). Showing it needs no connection: {@link #merged} joins every area's file
 * into one GeoJSON for the map. Fetching runs on the caller's background thread.
 */
final class PublicLand {
    interface Progress { void on(String text, long bytes); }

    private PublicLand() { }

    static File file(Context c, String areaId) { return new File(MapKit.dir(c, "public"), areaId + ".part"); }

    static boolean has(Context c, String areaId) { return file(c, areaId).isFile(); }

    static void delete(Context c, String areaId) {
        //noinspection ResultOfMethodCallIgnored
        file(c, areaId).delete();
    }

    /**
     * Fetches and stores the polygons for a box, in the download service (waits for the allowed network, stops when cancelled). Returns null
     * when done, or the reason in plain words ("server said 403 (refused)"). The file size is passed to progress as it grows.
     */
    static String fetch(Context c, String areaId, double south, double west, double north, double east, boolean wifiOnly,
                        java.util.function.BooleanSupplier cancelled, Progress progress) throws DownloadJob.Stopped {
        String lastError = "no answer";
        for (String service : PadUs.SERVICES) {
            File tmp = new File(file(c, areaId).getPath() + ".tmp");
            long written = 0;
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                int offset = 0, total = 0;
                boolean first = true;
                while (offset >= 0) {
                    JSONObject page = new JSONObject(MapNet.getText(c, PadUs.queryUrl(service, south, west, north, east, offset), wifiOnly, cancelled, null));
                    if (page.has("error")) throw new IOException("service said " + page.optJSONObject("error"));
                    JSONArray feats = page.optJSONArray("features");
                    if (feats == null) throw new IOException("no features list in the answer");
                    for (int i = 0; i < feats.length(); i++) {
                        JSONObject f = feats.getJSONObject(i);
                        if (f.isNull("geometry")) continue;
                        byte[] b = ((first ? "" : ",") + f.toString()).getBytes(StandardCharsets.UTF_8);
                        out.write(b);
                        written += b.length;
                        first = false;
                    }
                    total += feats.length();
                    boolean exceeded = page.optBoolean("exceededTransferLimit", false)
                            || (page.optJSONObject("properties") != null && page.optJSONObject("properties").optBoolean("exceededTransferLimit", false));
                    if (progress != null) progress.on(total + " areas so far", written);
                    offset = PadUs.nextOffset(offset, feats.length(), exceeded);
                }
            } catch (DownloadJob.Stopped s) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                throw s;
            } catch (IOException | JSONException | RuntimeException e) {
                lastError = e instanceof JSONException ? "the answer was not readable" : MapNet.reason(e);
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                continue;
            }
            File dest = file(c, areaId);
            if (dest.exists() && !dest.delete()) return "could not replace the stored public land";
            if (!tmp.renameTo(dest)) return "could not store the public land";
            return null;
        }
        return lastError;
    }

    /** Every stored area's polygons as one FeatureCollection (the empty collection when none are stored). */
    static String merged(Context c) {
        File[] files = MapKit.dir(c, "public").listFiles((d, n) -> n.endsWith(".part"));
        if (files == null || files.length == 0) return MapGeoJson.EMPTY;
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        boolean first = true;
        for (File f : files) {
            try (InputStream in = new java.io.FileInputStream(f)) {
                ByteArrayOutputStream o = new ByteArrayOutputStream((int) Math.max(16, f.length()));
                byte[] b = new byte[32768];
                int n;
                while ((n = in.read(b)) > 0) o.write(b, 0, n);
                String part = new String(o.toByteArray(), StandardCharsets.UTF_8);
                if (part.isEmpty()) continue;
                if (!first) sb.append(',');
                sb.append(part);
                first = false;
            } catch (IOException e) {
                Diag.warn("MAP", "could not read " + f.getName() + ": " + e);
            }
        }
        return sb.append("]}").toString();
    }
}
