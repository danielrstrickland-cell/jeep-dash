package com.strickland.jeepdash;

import android.content.Context;

import com.strickland.jeepdash.core.MapDl;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What each map download knows about itself, kept per area in files/map/dl/AREAID.json: the box, the parts it was cut into, which layers it
 * has and how each one stands (progress, sizes, plain-words reason when it failed, when it finished). The download job writes it as it goes;
 * the Map tab reads it for the per-layer lines. Hidden records ("routing", "index") are downloads that belong to no area.
 */
final class MapDlStore {
    private MapDlStore() { }

    static final String P_INDEX = "map_index_sig", HIDDEN_ROUTING = "routing", HIDDEN_INDEX = "index";

    static final class LayerRec {
        final MapDl.Layer layer;
        volatile MapDl.State state = MapDl.State.WAITING;
        volatile long done, total, started, ended, estBytes;      // bytes
        volatile double frac;                                      // 0 to 1, for the overall bar
        volatile String reason = "", detail = "";
        volatile double bps;
        volatile long eta = -1;
        final MapDl.Speed speed = new MapDl.Speed();

        LayerRec(MapDl.Layer l) { layer = l; }

        String line() { return MapDl.line(layer, state, done, total, bps, eta, reason, detail); }

        boolean open() { return state == MapDl.State.WAITING || state == MapDl.State.RUNNING || state == MapDl.State.PAUSED; }
    }

    static final class PartDef {
        double[] lat, lon;
        double estMb, vectorMb;
        long satTiles;
    }

    static final class Rec {
        String id, name = "", note = "";
        double south, west, north, east;
        boolean hidden, wifiOnly = true;
        long created, updated;
        String indexSig = "";
        final List<PartDef> parts = new ArrayList<>();
        final List<String> routeNames = new ArrayList<>();
        final Map<MapDl.Layer, LayerRec> layers = new LinkedHashMap<>();
        double contourFt = 2;
        /** Deepest zoom of the county aerial download (0 when the area has none). */
        int countyZoom;
        long saved;

        LayerRec layer(MapDl.Layer l) { return layers.get(l); }

        boolean has(MapDl.Layer l) { return layers.containsKey(l); }

        void add(MapDl.Layer l) { if (!layers.containsKey(l)) layers.put(l, new LayerRec(l)); }

        boolean anyOpen() { for (LayerRec r : layers.values()) if (r.open()) return true; return false; }

        boolean anyFailed() { for (LayerRec r : layers.values()) if (r.state == MapDl.State.FAILED) return true; return false; }

        /** Sets the failed layers back to waiting so a new run tries them again. */
        void retryFailed() {
            for (LayerRec r : layers.values()) if (r.state == MapDl.State.FAILED || r.state == MapDl.State.SKIPPED) { r.state = MapDl.State.WAITING; r.reason = ""; }
        }

        void reset(MapDl.Layer l) {
            LayerRec r = layers.get(l);
            if (r == null) return;
            r.state = MapDl.State.WAITING;
            r.reason = "";
            r.detail = "";
            r.done = r.total = 0;
            r.frac = 0;
            r.bps = 0;
            r.eta = -1;
            r.speed.clear();
        }
    }

    private static final Map<String, Rec> CACHE = new ConcurrentHashMap<>();

    private static File dir(Context c) { return MapKit.dir(c, "dl"); }

    private static File file(Context c, String id) { return new File(dir(c), id + ".json"); }

    static synchronized Rec get(Context c, String id) {
        Rec r = CACHE.get(id);
        if (r != null) return r;
        File f = file(c, id);
        if (!f.isFile()) return null;
        try {
            r = parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            if (r != null) CACHE.put(id, r);
            return r;
        } catch (IOException | JSONException | RuntimeException e) {
            Diag.warn(MapDl.LOG_TAG, "could not read the record of " + id + ": " + e);
            return null;
        }
    }

    static synchronized List<Rec> all(Context c) {
        List<Rec> out = new ArrayList<>();
        File[] fs = dir(c).listFiles((d, n) -> n.endsWith(".json"));
        if (fs != null) for (File f : fs) {
            Rec r = get(c, f.getName().substring(0, f.getName().length() - 5));
            if (r != null) out.add(r);
        }
        java.util.Collections.sort(out, (a, b) -> Long.compare(a.created, b.created));
        return out;
    }

    static synchronized void put(Context c, Rec r) {
        CACHE.put(r.id, r);
        save(c, r, true);
    }

    static synchronized void delete(Context c, String id) {
        CACHE.remove(id);
        //noinspection ResultOfMethodCallIgnored
        file(c, id).delete();
    }

    /** Writes the record; unless forced, at most about every 4 seconds (progress arrives many times a second). */
    static synchronized void save(Context c, Rec r, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - r.saved < 4000) return;
        r.saved = now;
        r.updated = now;
        try {
            File f = file(c, r.id), tmp = new File(f.getParentFile(), r.id + ".tmp");
            Files.write(tmp.toPath(), toJson(r).toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | JSONException | RuntimeException e) {
            Diag.warn(MapDl.LOG_TAG, "could not save the record of " + r.id + ": " + e);
        }
    }

    private static JSONObject toJson(Rec r) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", r.id).put("name", r.name).put("note", r.note).put("s", r.south).put("w", r.west).put("n", r.north).put("e", r.east)
                .put("hidden", r.hidden).put("wifi", r.wifiOnly).put("created", r.created).put("updated", r.updated).put("sig", r.indexSig).put("ft", r.contourFt).put("cz", r.countyZoom);
        JSONArray parts = new JSONArray();
        for (PartDef p : r.parts) {
            JSONObject po = new JSONObject();
            JSONArray la = new JSONArray(), lo = new JSONArray();
            for (int i = 0; i < p.lat.length; i++) { la.put(p.lat[i]); lo.put(p.lon[i]); }
            po.put("lat", la).put("lon", lo).put("est", p.estMb).put("vec", p.vectorMb).put("sat", p.satTiles);
            parts.put(po);
        }
        o.put("parts", parts);
        JSONArray rn = new JSONArray();
        for (String s : r.routeNames) rn.put(s);
        o.put("route", rn);
        JSONArray ls = new JSONArray();
        for (LayerRec l : r.layers.values()) {
            ls.put(new JSONObject().put("k", l.layer.key).put("st", l.state.name()).put("done", l.done).put("total", l.total).put("t0", l.started)
                    .put("t1", l.ended).put("est", l.estBytes).put("f", l.frac).put("why", l.reason).put("d", l.detail));
        }
        o.put("layers", ls);
        return o;
    }

    private static Rec parse(String text) throws JSONException {
        JSONObject o = new JSONObject(text);
        Rec r = new Rec();
        r.id = o.getString("id");
        r.name = o.optString("name", "Area");
        r.note = o.optString("note", "");
        r.south = o.optDouble("s"); r.west = o.optDouble("w"); r.north = o.optDouble("n"); r.east = o.optDouble("e");
        r.hidden = o.optBoolean("hidden");
        r.wifiOnly = o.optBoolean("wifi", true);
        r.created = o.optLong("created");
        r.updated = o.optLong("updated");
        r.indexSig = o.optString("sig", "");
        r.contourFt = o.optDouble("ft", 2);
        r.countyZoom = o.optInt("cz", 0);
        JSONArray parts = o.optJSONArray("parts");
        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject po = parts.getJSONObject(i);
            PartDef p = new PartDef();
            JSONArray la = po.getJSONArray("lat"), lo = po.getJSONArray("lon");
            p.lat = new double[la.length()];
            p.lon = new double[la.length()];
            for (int k = 0; k < p.lat.length; k++) { p.lat[k] = la.getDouble(k); p.lon[k] = lo.getDouble(k); }
            p.estMb = po.optDouble("est"); p.vectorMb = po.optDouble("vec"); p.satTiles = po.optLong("sat");
            r.parts.add(p);
        }
        JSONArray rn = o.optJSONArray("route");
        for (int i = 0; rn != null && i < rn.length(); i++) r.routeNames.add(rn.getString(i));
        JSONArray ls = o.optJSONArray("layers");
        for (int i = 0; ls != null && i < ls.length(); i++) {
            JSONObject lo = ls.getJSONObject(i);
            MapDl.Layer l = MapDl.Layer.byKey(lo.optString("k"));
            if (l == null) continue;
            LayerRec lr = new LayerRec(l);
            lr.state = MapDl.State.byName(lo.optString("st"));
            if (lr.state == MapDl.State.RUNNING) lr.state = MapDl.State.PAUSED;      // the process died mid-way: it carries on when queued again
            lr.done = lo.optLong("done"); lr.total = lo.optLong("total"); lr.started = lo.optLong("t0"); lr.ended = lo.optLong("t1");
            lr.estBytes = lo.optLong("est"); lr.frac = lo.optDouble("f"); lr.reason = lo.optString("why", ""); lr.detail = lo.optString("d", "");
            r.layers.put(l, lr);
        }
        return r;
    }

    /** Which finished map parts exist now (a change means the search index is out of date). */
    static String indexSig(List<OfflineAreas.Area> areas) {
        StringBuilder sb = new StringBuilder();
        for (OfflineAreas.Area a : areas) for (OfflineAreas.Row r : a.parts) if (r.complete) sb.append(r.region.getId()).append(',');
        return sb.toString();
    }
}
