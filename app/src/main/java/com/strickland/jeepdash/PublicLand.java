package com.strickland.jeepdash;

import android.content.Context;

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
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Public land (PAD-US, USGS, public domain) kept per downloaded area: when an area is downloaded the polygons for its box are fetched from
 * the USGS ArcGIS feature service a page at a time (core PadUs builds the query and decides when the last page came) and stored in
 * files/map/public/AREAID.part (the features only, comma separated). Showing it needs no connection: {@link #merged} joins every area's file
 * into one GeoJSON for the map. Fetching runs on the caller's background thread.
 */
final class PublicLand {
    interface Progress { void on(String text); }

    private PublicLand() { }

    static File file(Context c, String areaId) { return new File(MapKit.dir(c, "public"), areaId + ".part"); }

    static boolean has(Context c, String areaId) { return file(c, areaId).isFile(); }

    static void delete(Context c, String areaId) {
        //noinspection ResultOfMethodCallIgnored
        file(c, areaId).delete();
    }

    /** Fetches and stores the polygons for a box. Returns null when done, or a plain sentence saying why not. */
    static String fetch(Context c, String areaId, double south, double west, double north, double east, Progress progress) {
        String lastError = "no answer";
        String ua = MapLimits.userAgent(MapKit.versionName(c));
        for (String service : PadUs.SERVICES) {
            File tmp = new File(file(c, areaId).getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                int offset = 0, total = 0;
                boolean first = true;
                while (offset >= 0) {
                    JSONObject page = getJson(PadUs.queryUrl(service, south, west, north, east, offset), ua);
                    if (page.has("error")) throw new IOException("service said: " + page.optJSONObject("error"));
                    JSONArray feats = page.optJSONArray("features");
                    if (feats == null) throw new IOException("no features list in the answer");
                    for (int i = 0; i < feats.length(); i++) {
                        JSONObject f = feats.getJSONObject(i);
                        if (f.isNull("geometry")) continue;
                        out.write(((first ? "" : ",") + f.toString()).getBytes(StandardCharsets.UTF_8));
                        first = false;
                    }
                    total += feats.length();
                    boolean exceeded = page.optBoolean("exceededTransferLimit", false)
                            || (page.optJSONObject("properties") != null && page.optJSONObject("properties").optBoolean("exceededTransferLimit", false));
                    if (progress != null) progress.on("Public land: " + total + " areas so far");
                    offset = PadUs.nextOffset(offset, feats.length(), exceeded);
                }
            } catch (IOException | JSONException | RuntimeException e) {
                lastError = e.getMessage() == null ? e.toString() : e.getMessage();
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                continue;
            }
            File dest = file(c, areaId);
            if (dest.exists() && !dest.delete()) return "could not replace the stored public land";
            if (!tmp.renameTo(dest)) return "could not store the public land";
            return null;
        }
        return "the public land service did not answer (" + lastError + ")";
    }

    private static JSONObject getJson(String url, String ua) throws IOException, JSONException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(60000);
        h.setRequestProperty("User-Agent", ua);
        h.setRequestProperty("Accept", "application/json, application/geo+json");
        try {
            int code = h.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = new BufferedInputStream(h.getInputStream())) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[16384];
                int n;
                while ((n = in.read(b)) > 0) o.write(b, 0, n);
                return new JSONObject(new String(o.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            h.disconnect();
        }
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
