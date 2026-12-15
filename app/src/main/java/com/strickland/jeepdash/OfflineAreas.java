package com.strickland.jeepdash;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.strickland.jeepdash.core.MapLimits;
import com.strickland.jeepdash.core.MapParts;
import com.strickland.jeepdash.core.MapTiles;

import org.json.JSONException;
import org.json.JSONObject;
import org.maplibre.android.geometry.LatLngBounds;
import org.maplibre.android.offline.OfflineGeometryRegionDefinition;
import org.maplibre.android.offline.OfflineManager;
import org.maplibre.android.offline.OfflineRegion;
import org.maplibre.android.offline.OfflineRegionError;
import org.maplibre.android.offline.OfflineRegionStatus;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Offline map areas on MapLibre's OfflineManager. One download region is one part of an area (an area bigger than the free server
 * allows is cut into parts by core MapParts, and each part is started by the owner). The area's name, its part number and the part
 * count are kept in the region's own metadata, so the list needs no second store. Main thread only.
 */
final class OfflineAreas {
    /** One part as the list shows it. */
    static final class Row {
        final OfflineRegion region;
        final String areaId, name, kind;
        final int part, parts;
        final double estMb;
        long bytes, done, required;
        boolean complete, active, error;
        String message = "";

        Row(OfflineRegion r, JSONObject m) {
            region = r;
            areaId = m.optString("id", "r" + r.getId());
            name = m.optString("name", "Area");
            kind = m.optString("kind", "vec");
            part = m.optInt("part", 1);
            parts = m.optInt("parts", 1);
            estMb = m.optDouble("est", 0);
        }

        boolean sat() { return "sat".equals(kind); }

        double percent() { return required <= 0 ? 0 : Math.min(100, done * 100.0 / required); }
    }

    /** One area with all its parts. */
    static final class Area {
        final String id, name;
        /** The map parts (roads, names, terrain). */
        final List<Row> parts = new ArrayList<>();
        /** The satellite imagery parts, when the area has them. */
        final List<Row> sat = new ArrayList<>();
        Area(String id, String name) { this.id = id; this.name = name; }

        List<Row> allRows() { List<Row> l = new ArrayList<>(parts); l.addAll(sat); return l; }
        boolean hasSat() { return !sat.isEmpty(); }
        int completeSat() { int n = 0; for (Row r : sat) if (r.complete) n++; return n; }
        long bytes() { long b = 0; for (Row r : parts) b += r.bytes; for (Row r : sat) b += r.bytes; return b; }
        int completeParts() { int n = 0; for (Row r : parts) if (r.complete) n++; return n; }
        int expectedParts() { return parts.isEmpty() ? 1 : parts.get(0).parts; }
        boolean anyActive() { for (Row r : allRows()) if (r.active) return true; return false; }
        boolean anyError() { for (Row r : allRows()) if (r.error) return true; return false; }
    }

    interface Listener { void onChanged(); void onMessage(String text); }

    private final Context ctx;
    private final OfflineManager manager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Row> rows = new ArrayList<>();
    private Listener listener;
    private boolean wifiOnly = true;

    OfflineAreas(Context c) {
        ctx = c.getApplicationContext();
        MapKit.init(ctx);
        manager = OfflineManager.getInstance(ctx);
    }

    void setListener(Listener l) { listener = l; }

    void setWifiOnly(boolean on) { wifiOnly = on; }

    private void changed() { if (listener != null) listener.onChanged(); }

    private void say(String s) { if (listener != null) listener.onMessage(s); }

    /** The areas, in the order they were made. */
    List<Area> areas() {
        Map<String, Area> m = new LinkedHashMap<>();
        for (Row r : rows) {
            Area a = m.get(r.areaId);
            if (a == null) { a = new Area(r.areaId, r.name); m.put(r.areaId, a); }
            (r.sat() ? a.sat : a.parts).add(r);
        }
        for (Area a : m.values()) {
            java.util.Collections.sort(a.parts, (x, y) -> Integer.compare(x.part, y.part));
            java.util.Collections.sort(a.sat, (x, y) -> Integer.compare(x.part, y.part));
        }
        return new ArrayList<>(m.values());
    }

    // ---------------- list ----------------

    void refresh() {
        manager.listOfflineRegions(new OfflineManager.ListOfflineRegionsCallback() {
            @Override public void onList(OfflineRegion[] regions) {
                List<Row> fresh = new ArrayList<>();
                if (regions != null) {
                    for (OfflineRegion r : regions) {
                        Row old = find(r.getId());
                        Row row = old != null ? old : new Row(r, meta(r));
                        if (old == null) watch(row);
                        fresh.add(row);
                        status(row);
                    }
                }
                rows.clear();
                rows.addAll(fresh);
                changed();
            }

            @Override public void onError(String error) { say("Could not list the saved areas: " + error); }
        });
    }

    private Row find(long id) {
        for (Row r : rows) if (r.region.getId() == id) return r;
        return null;
    }

    private static JSONObject meta(OfflineRegion r) {
        try {
            return new JSONObject(new String(r.getMetadata(), StandardCharsets.UTF_8));
        } catch (JSONException | RuntimeException e) {
            return new JSONObject();
        }
    }

    private void status(final Row row) {
        row.region.getStatus(new OfflineRegion.OfflineRegionStatusCallback() {
            @Override public void onStatus(OfflineRegionStatus s) { apply(row, s); changed(); }
            @Override public void onError(String error) { /* the next refresh asks again */ }
        });
    }

    private void apply(Row row, OfflineRegionStatus s) {
        row.bytes = s.getCompletedResourceSize();
        row.done = s.getCompletedResourceCount();
        row.required = s.getRequiredResourceCount();
        row.complete = s.isComplete();
        row.active = s.getDownloadState() == OfflineRegion.STATE_ACTIVE && !s.isComplete();
    }

    // ---------------- download ----------------

    /** Why a part cannot start right now, or null when it can. */
    String blocker() {
        if (MapKit.freeBytes(ctx) < MapLimits.MIN_FREE_BYTES) return "Less than 1 GB free on this tablet: delete something first.";
        if (!MapKit.online(ctx)) return "No network: connect to Wi-Fi to download.";
        if (wifiOnly && !MapKit.onWifi(ctx)) return "Wi-Fi only is on and this is not Wi-Fi.";
        return null;
    }

    /** Creates the region for one part and starts it; with satellite on, the imagery region for the same part starts beside it. */
    void startPart(final String areaId, final String name, final int part, final int parts, final MapParts.Part p, final boolean withSat) {
        String why = blocker();
        if (why != null) { say(why); return; }
        try {
            create(MapKit.downloadStyleUrl(ctx), areaId, name, part, parts, p, "vec", MapLimits.VECTOR_MAX_ZOOM, Math.round(p.estMb()));
            if (withSat)
                create(MapKit.satDownloadStyleUrl(ctx), areaId, name, part, parts, p, "sat", MapLimits.SAT_MAX_ZOOM,
                        Math.round(MapTiles.tiles(p.poly, 0, MapLimits.SAT_MAX_ZOOM) * MapLimits.SAT_TILE_KB / 1024.0));
        } catch (java.io.IOException | JSONException | RuntimeException e) {
            say("Could not start the download: " + e.getMessage());
        }
    }

    private void create(String styleUrl, String areaId, String name, int part, int parts, MapParts.Part p, String kind, int maxZoom, long estMb)
            throws java.io.IOException, JSONException {
        JSONObject m = new JSONObject();
        m.put("id", areaId).put("name", name).put("part", part).put("parts", parts).put("kind", kind)
                .put("est", estMb).put("sq", Math.round(p.poly.areaSqMi())).put("t", System.currentTimeMillis());
        OfflineGeometryRegionDefinition def = new OfflineGeometryRegionDefinition(styleUrl,
                org.maplibre.geojson.Polygon.fromJson(p.poly.geoJsonGeometry()), MapLimits.VECTOR_MIN_ZOOM, maxZoom,
                ctx.getResources().getDisplayMetrics().density);
        manager.createOfflineRegion(def, m.toString().getBytes(StandardCharsets.UTF_8), new OfflineManager.CreateOfflineRegionCallback() {
            @Override public void onCreate(OfflineRegion region) {
                Row row = new Row(region, meta(region));
                rows.add(row);
                watch(row);
                region.setDownloadState(OfflineRegion.STATE_ACTIVE);
                row.active = true;
                changed();
            }

            @Override public void onError(String error) { say("Could not start the download: " + error); }
        });
    }

    private void watch(final Row row) {
        row.region.setObserver(new OfflineRegion.OfflineRegionObserver() {
            @Override public void onStatusChanged(OfflineRegionStatus s) {
                apply(row, s);
                if (s.isComplete()) row.region.setDownloadState(OfflineRegion.STATE_INACTIVE);
                else if (s.getDownloadState() == OfflineRegion.STATE_ACTIVE && MapKit.freeBytes(ctx) < MapLimits.MIN_FREE_BYTES / 2) {
                    row.region.setDownloadState(OfflineRegion.STATE_INACTIVE);       // stop well before the tablet is full
                    row.message = "Stopped: the tablet is nearly out of space";
                    say("Download stopped: the tablet is nearly out of space.");
                }
                changed();
            }

            @Override public void onError(OfflineRegionError error) {
                row.error = true;
                row.message = error.getReason() + ": " + error.getMessage();
                changed();
            }

            @Override public void mapboxTileCountLimitExceeded(long limit) { say("Tile limit reached (" + limit + ")."); }
        });
    }

    /** Called about every 2 s while a list is on screen: moves paused downloads along and applies the Wi-Fi rule. */
    void tick() {
        boolean any = false;
        for (Row r : rows) {
            if (r.active && wifiOnly && !MapKit.onWifi(ctx)) {
                r.region.setDownloadState(OfflineRegion.STATE_INACTIVE);
                r.active = false;
                r.message = "Paused: not on Wi-Fi";
                any = true;
            }
        }
        if (any) changed();
    }

    void pause(Row r) {
        r.region.setDownloadState(OfflineRegion.STATE_INACTIVE);
        r.active = false;
        r.message = "Paused";
        changed();
    }

    void resume(Row r) {
        String why = blocker();
        if (why != null) { say(why); return; }
        watch(r);
        r.error = false;
        r.message = "";
        r.region.setDownloadState(OfflineRegion.STATE_ACTIVE);
        r.active = true;
        changed();
    }

    /** Update: re-checks every saved tile against the server and downloads what changed. */
    void update(final Row r) {
        String why = blocker();
        if (why != null) { say(why); return; }
        r.region.invalidate(new OfflineRegion.OfflineRegionInvalidateCallback() {
            @Override public void onInvalidate() { resume(r); }
            @Override public void onError(String error) { say("Could not update: " + error); }
        });
    }

    void delete(final Area a) {
        final List<Row> mine = a.allRows();
        for (final Row r : mine) {
            r.region.setDownloadState(OfflineRegion.STATE_INACTIVE);
            r.region.delete(new OfflineRegion.OfflineRegionDeleteCallback() {
                @Override public void onDelete() { rows.remove(r); changed(); }
                @Override public void onError(String error) { say("Could not delete: " + error); }
            });
        }
    }

    /** Where an area lies (to zoom the map to it): west, south, east, north; null when unknown. */
    static double[] bounds(Area a) {
        double w = 1e9, s = 1e9, e = -1e9, n = -1e9;
        for (Row r : a.parts) {
            if (!(r.region.getDefinition() instanceof OfflineGeometryRegionDefinition)) continue;
            LatLngBounds b = ((OfflineGeometryRegionDefinition) r.region.getDefinition()).getBounds();
            w = Math.min(w, b.getLonWest());
            s = Math.min(s, b.getLatSouth());
            e = Math.max(e, b.getLonEast());
            n = Math.max(n, b.getLatNorth());
        }
        return w > e ? null : new double[]{w, s, e, n};
    }

    static String sizeText(long bytes) {
        if (bytes >= 1L << 30) return String.format(java.util.Locale.US, "%.1f GB", bytes / (double) (1L << 30));
        return String.format(java.util.Locale.US, "%d MB", Math.max(bytes > 0 ? 1 : 0, Math.round(bytes / 1048576.0)));
    }

}
