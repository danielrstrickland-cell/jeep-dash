package com.strickland.jeepdash;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.strickland.jeepdash.core.CountyAerial;
import com.strickland.jeepdash.core.GeoPoly;
import com.strickland.jeepdash.core.MapDl;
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
        long bytes, done, required, tileDone, tileBytes;
        boolean complete, active, error, limit, precise, known;
        String message = "", lastError = "";
        int errors;
        long lastProgressMs = android.os.SystemClock.elapsedRealtime();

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

        /** A Palm Beach County aerial photo part. */
        boolean cty() { return "cty".equals(kind); }

        /** A terrain-only part (new areas download terrain apart from the map so each shows its own progress). */
        boolean dem() { return "dem".equals(kind); }

        double percent() { return required <= 0 ? 0 : Math.min(100, done * 100.0 / required); }
    }

    /** One area with all its parts. */
    static final class Area {
        final String id, name;
        /** The map parts (roads, names, terrain). */
        final List<Row> parts = new ArrayList<>();
        /** The satellite imagery parts, when the area has them. */
        final List<Row> sat = new ArrayList<>();
        /** The terrain parts, when the area was downloaded with terrain apart from the map. */
        final List<Row> dem = new ArrayList<>();
        /** The Palm Beach County 2025 aerial parts, when the area has them. */
        final List<Row> cty = new ArrayList<>();
        Area(String id, String name) { this.id = id; this.name = name; }

        List<Row> allRows() { List<Row> l = new ArrayList<>(parts); l.addAll(sat); l.addAll(dem); l.addAll(cty); return l; }
        boolean hasCty() { return !cty.isEmpty(); }
        boolean hasSat() { return !sat.isEmpty(); }
        int completeSat() { int n = 0; for (Row r : sat) if (r.complete) n++; return n; }
        long bytes() { long b = 0; for (Row r : allRows()) b += r.bytes; return b; }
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
    private final java.util.Set<String> creating = new java.util.HashSet<>();
    private static OfflineAreas shared;

    /** The one instance the Map tab and the download job both use (main thread). */
    static synchronized OfflineAreas shared(Context c) {
        if (shared == null) shared = new OfflineAreas(c);
        return shared;
    }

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
            (r.sat() ? a.sat : r.dem() ? a.dem : r.cty() ? a.cty : a.parts).add(r);
        }
        for (Area a : m.values()) {
            java.util.Collections.sort(a.parts, (x, y) -> Integer.compare(x.part, y.part));
            java.util.Collections.sort(a.sat, (x, y) -> Integer.compare(x.part, y.part));
            java.util.Collections.sort(a.dem, (x, y) -> Integer.compare(x.part, y.part));
            java.util.Collections.sort(a.cty, (x, y) -> Integer.compare(x.part, y.part));
        }
        return new ArrayList<>(m.values());
    }

    // ---------------- list ----------------

    void refresh() { refresh(null); }

    /** Lists the saved regions again; done runs (main thread) when the list is in, with or without an error. */
    void refresh(final Runnable done) {
        manager.listOfflineRegions(new OfflineManager.ListOfflineRegionsCallback() {
            @Override public void onList(OfflineRegion[] regions) {
                List<Row> fresh = new ArrayList<>();
                if (regions != null) {
                    for (OfflineRegion r : regions) {
                        // dash-266 and earlier gave the downloader a file:// style it cannot fetch, so those parts never got a tile:
                        // drop them so Download starts them again with a style the downloader can read
                        String su = r.getDefinition() == null ? null : r.getDefinition().getStyleURL();
                        if (su != null && su.startsWith("file://")) {
                            Diag.warn("MAPDL", "removed a part that could never download (old style address); download the area again");
                            r.setDownloadState(OfflineRegion.STATE_INACTIVE);
                            r.delete(new OfflineRegion.OfflineRegionDeleteCallback() {
                                @Override public void onDelete() { }
                                @Override public void onError(String error) { }
                            });
                            continue;
                        }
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
                if (done != null) done.run();
            }

            @Override public void onError(String error) { say("Could not list the saved areas: " + error); if (done != null) done.run(); }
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
        if (s.getCompletedResourceCount() != row.done) row.lastProgressMs = android.os.SystemClock.elapsedRealtime();
        row.bytes = s.getCompletedResourceSize();
        row.tileDone = s.getCompletedTileCount();
        row.tileBytes = s.getCompletedTileSize();
        row.precise = s.isRequiredResourceCountPrecise();
        row.known = true;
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

    /** The rows of one area (a copy; main thread). */
    List<Row> rowsOf(String areaId) {
        List<Row> out = new ArrayList<>();
        for (Row r : rows) if (r.areaId.equals(areaId)) out.add(r);
        return out;
    }

    Row row(String areaId, String kind, int part) {
        for (Row r : rows) if (r.areaId.equals(areaId) && r.kind.equals(kind) && r.part == part) return r;
        return null;
    }

    /**
     * Main thread. Makes one part of an area run: creates the regions that are missing (map, terrain, and satellite when asked), and sets
     * the unfinished ones downloading, or paused when the network is not allowed. Safe to call every second. The kinds in skip are left alone
     * (a layer that failed).
     */
    void drive(String areaId, String name, int part, int parts, GeoPoly poly, double estMb, double vecMb, boolean withSat, int countyZoom, boolean netOk, java.util.Set<String> skip) {
        java.util.List<String> kl = new ArrayList<>(java.util.Arrays.asList("vec", "dem"));
        if (withSat) kl.add("sat");
        if (countyZoom > 0) kl.add("cty");
        String[] kinds = kl.toArray(new String[0]);
        held.remove(areaId);                                // the job runs again: the area may start
        for (String kind : kinds) {
            if (skip.contains(kind)) continue;
            Row r = row(areaId, kind, part);
            if (r == null) {
                String key = areaId + "|" + kind + "|" + part;
                if (!netOk || creating.contains(key)) continue;
                creating.add(key);
                try {
                    createKind(areaId, name, part, parts, poly, estMb, vecMb, countyZoom, kind, key);
                } catch (java.io.IOException | JSONException | RuntimeException e) {
                    creating.remove(key);
                    say("Could not start the download: " + e.getMessage());
                    Diag.warn(MapDl.LOG_TAG, areaId + " | " + kind + " | could not create the region: " + e);
                }
                continue;
            }
            if (r.complete) continue;
            if (!r.known) { status(r); continue; }          // not asked yet: a finished region must not be started again
            if (netOk && !r.active) {
                watch(r);
                r.region.setDownloadState(OfflineRegion.STATE_ACTIVE);
                r.active = true;
                r.lastProgressMs = android.os.SystemClock.elapsedRealtime();
            } else if (!netOk && r.active) {
                r.region.setDownloadState(OfflineRegion.STATE_INACTIVE);
                r.active = false;
            }
        }
    }

    /** Areas whose download the owner paused (or the service stopped): nothing of them may turn ACTIVE until {@link #drive} runs for them again. Main thread. */
    private final java.util.Set<String> held = new java.util.HashSet<>();

    /**
     * Main thread: stops every unfinished region of an area (Pause, Stop, or a layer gave up). Every unfinished region is set INACTIVE, not
     * only the ones this class believes are active: that belief comes from status callbacks that can lag, and a region that was still being
     * created when the pause came is set INACTIVE when it appears (see create) instead of being started.
     */
    void pauseArea(String areaId) {
        held.add(areaId);
        for (Row r : rows) if (r.areaId.equals(areaId) && !r.complete) {
            r.region.setDownloadState(OfflineRegion.STATE_INACTIVE);
            r.active = false;
        }
    }

    /** Main thread: set one kind of an area paused (a failed layer's rows stop pulling). */
    void pauseKind(String areaId, String kind) {
        for (Row r : rows) if (r.areaId.equals(areaId) && r.kind.equals(kind) && !r.complete && r.active) {
            r.region.setDownloadState(OfflineRegion.STATE_INACTIVE);
            r.active = false;
        }
    }

    private void createKind(String areaId, String name, int part, int parts, GeoPoly poly, double estMb, double vecMb, int countyZoom, String kind, final String key) throws java.io.IOException, JSONException {
        switch (kind) {
            case "cty":
                create(MapKit.countyDownloadStyleUrl(ctx, countyZoom), areaId, name, part, parts, poly, "cty", countyZoom,
                        Math.round(MapTiles.tiles(poly, 0, countyZoom) * CountyAerial.TILE_KB / 1024.0), key);
                break;
            case "sat":
                create(MapKit.satDownloadStyleUrl(ctx), areaId, name, part, parts, poly, "sat", MapLimits.SAT_MAX_ZOOM,
                        Math.round(MapTiles.tiles(poly, 0, MapLimits.SAT_MAX_ZOOM) * MapLimits.SAT_TILE_KB / 1024.0), key);
                break;
            case "dem":
                create(MapKit.demDownloadStyleUrl(ctx), areaId, name, part, parts, poly, "dem", MapLimits.DEM_MAX_ZOOM, Math.round(estMb - vecMb), key);
                break;
            default:
                create(MapKit.vecDownloadStyleUrl(ctx), areaId, name, part, parts, poly, "vec", MapLimits.VECTOR_MAX_ZOOM, Math.round(vecMb), key);
        }
    }

    private void create(String styleUrl, String areaId, String name, int part, int parts, GeoPoly poly, String kind, int maxZoom, long estMb, final String key)
            throws java.io.IOException, JSONException {
        JSONObject m = new JSONObject();
        m.put("id", areaId).put("name", name).put("part", part).put("parts", parts).put("kind", kind)
                .put("est", estMb).put("sq", Math.round(poly.areaSqMi())).put("t", System.currentTimeMillis());
        OfflineGeometryRegionDefinition def = new OfflineGeometryRegionDefinition(styleUrl,
                org.maplibre.geojson.Polygon.fromJson(poly.geoJsonGeometry()), MapLimits.VECTOR_MIN_ZOOM, maxZoom,
                ctx.getResources().getDisplayMetrics().density);
        manager.createOfflineRegion(def, m.toString().getBytes(StandardCharsets.UTF_8), new OfflineManager.CreateOfflineRegionCallback() {
            @Override public void onCreate(OfflineRegion region) {
                creating.remove(key);
                Row row = new Row(region, meta(region));
                rows.add(row);
                watch(row);
                if (held.contains(areaId)) {                // paused while the region was being created: leave it stopped
                    region.setDownloadState(OfflineRegion.STATE_INACTIVE);
                    row.active = false;
                } else {
                    region.setDownloadState(OfflineRegion.STATE_ACTIVE);
                    row.active = true;
                }
                changed();
            }

            @Override public void onError(String error) {
                creating.remove(key);
                say("Could not start the download: " + error);
                Diag.warn(MapDl.LOG_TAG, areaId() + " | region create failed | " + error);
            }

            private String areaId() { return key.substring(0, key.indexOf('|')); }
        });
    }

    /**
     * "Offline check": asks MapLibre how many tiles it really has stored for each region of the area. Result text on the main thread.
     */
    void check(final Area a, final java.util.function.Consumer<String> result) {
        final List<Row> mine = a.allRows();
        if (mine.isEmpty()) { result.accept("No map regions are stored for this area."); return; }
        final StringBuilder sb = new StringBuilder();
        final int[] left = {mine.size()};
        final boolean[] allOk = {true};
        final long[] tiles = {0}, bytes = {0};
        for (final Row r : mine) {
            r.region.getStatus(new OfflineRegion.OfflineRegionStatusCallback() {
                @Override public void onStatus(OfflineRegionStatus s) {
                    apply(r, s);
                    String what = r.sat() ? "Satellite" : r.dem() ? "Terrain" : r.cty() ? "County aerials" : "Map";
                    sb.append(what).append(" part ").append(r.part).append(" of ").append(r.parts).append(": ").append(String.format(java.util.Locale.US, "%,d", s.getCompletedTileCount()))
                            .append(" tiles stored (").append(sizeText(s.getCompletedTileSize())).append("), ")
                            .append(String.format(java.util.Locale.US, "%,d of %,d", s.getCompletedResourceCount(), s.getRequiredResourceCount()))
                            .append(" resources").append(s.isRequiredResourceCountPrecise() ? "" : " (count still growing)").append(s.isComplete() ? ", complete" : ", NOT complete").append('\n');
                    if (!s.isComplete()) allOk[0] = false;
                    tiles[0] += s.getCompletedTileCount();
                    bytes[0] += s.getCompletedResourceSize();
                    finish();
                }

                @Override public void onError(String error) { sb.append("A region could not be read: ").append(error).append('\n'); allOk[0] = false; finish(); }

                private void finish() {
                    if (--left[0] > 0) return;
                    sb.append('\n').append(String.format(java.util.Locale.US, "%,d tiles, %s in all. ", tiles[0], sizeText(bytes[0])))
                            .append(allOk[0] ? "Everything MapLibre needs for this area is stored: it works with no connection." : "Some of it is still missing: start the download again to finish it.");
                    String text = sb.toString();
                    Diag.info(MapDl.LOG_TAG, a.name + " | offline check | " + text.replace('\n', ';'));
                    result.accept(text);
                }
            });
        }
    }

    private void watch(final Row row) {
        row.region.setObserver(new OfflineRegion.OfflineRegionObserver() {
            @Override public void onStatusChanged(OfflineRegionStatus s) {
                apply(row, s);
                if (s.isComplete() || (held.contains(row.areaId) && s.getDownloadState() == OfflineRegion.STATE_ACTIVE)) row.region.setDownloadState(OfflineRegion.STATE_INACTIVE);
                else if (s.getDownloadState() == OfflineRegion.STATE_ACTIVE && MapKit.freeBytes(ctx) < MapLimits.MIN_FREE_BYTES / 2) {
                    row.region.setDownloadState(OfflineRegion.STATE_INACTIVE);       // stop well before the tablet is full
                    row.message = "Stopped: the tablet is nearly out of space";
                    say("Download stopped: the tablet is nearly out of space.");
                }
                changed();
            }

            @Override public void onError(OfflineRegionError error) {
                row.error = true;
                row.errors++;
                row.lastError = MapDl.mapLibre(error.getReason(), error.getMessage());
                row.message = error.getReason() + ": " + error.getMessage();
                changed();
            }

            @Override public void mapboxTileCountLimitExceeded(long limit) {
                row.limit = true;
                row.error = true;
                row.lastError = MapDl.TILE_LIMIT;
                say("Tile limit reached (" + limit + ").");
            }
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
        held.remove(r.areaId);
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

    /** Marks every region of the area as out of date (map data re-checked against the server); done runs when all have answered. */
    void invalidateAll(final Area a, final Runnable done) {
        final List<Row> mine = a.allRows();
        if (mine.isEmpty()) { done.run(); return; }
        final int[] left = {mine.size()};
        for (final Row r : mine) {
            r.region.setDownloadState(OfflineRegion.STATE_INACTIVE);
            r.active = false;
            r.region.invalidate(new OfflineRegion.OfflineRegionInvalidateCallback() {
                @Override public void onInvalidate() { r.complete = false; r.known = true; step(); }
                @Override public void onError(String error) { say("Could not update: " + error); step(); }
                private void step() { if (--left[0] == 0) done.run(); }
            });
        }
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
