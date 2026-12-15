package com.strickland.jeepdash;

import android.content.Context;

import com.strickland.jeepdash.core.DownloadJob;
import com.strickland.jeepdash.core.CountyAerial;
import com.strickland.jeepdash.core.DownloadQueue;
import com.strickland.jeepdash.core.Fwc;
import com.strickland.jeepdash.core.GeoPoly;
import com.strickland.jeepdash.core.MapDl;
import com.strickland.jeepdash.core.MapDl.Layer;
import com.strickland.jeepdash.core.MapDl.State;
import com.strickland.jeepdash.core.MapExtras;
import com.strickland.jeepdash.core.MapLimits;
import com.strickland.jeepdash.core.MapStyle;
import com.strickland.jeepdash.core.MapTiles;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.strickland.jeepdash.MapDlStore.LayerRec;
import com.strickland.jeepdash.MapDlStore.Rec;

/**
 * One map area's download as a job of the shared download service: map parts, terrain and satellite (MapLibre regions, one part at a time,
 * all three kinds of a part together), then routing data, public land, FWC wildlife area data, contours and the search index, each as a
 * layer with its own state kept in the area's record ({@link MapDlStore}). A layer that fails is marked with its reason and the job goes on
 * with the others; starting the area again retries the failed ones. Every event is logged with the tag MAPDL.
 */
final class MapJob implements DownloadJob {
    static final String KIND = "map";

    private static final long STEP_MS = 15_000, STALL_MS = 3 * 60_000;

    static String jobId(String areaId) { return KIND + ":" + areaId; }

    /** Teaches the download service to rebuild map jobs from its saved queue (call once from Application.onCreate). */
    static void register() {
        DownloadService.register(KIND, (c, e) -> {
            Rec r = MapDlStore.get(c, e.id.substring(KIND.length() + 1));
            return r == null ? null : new MapJob(c.getApplicationContext(), r, e.wifiOnly);
        });
    }

    /** Queues the area (main thread, a foreground screen): the service starts, in the foreground, and keeps going with the screen off. */
    static void enqueue(Context c, Rec r) {
        r.retryFailed();
        MapDlStore.put(c, r);
        Diag.info(MapDl.LOG_TAG, MapDl.ev(r.name, null, "queued", "layers " + layerKeys(r) + ", wifiOnly=" + r.wifiOnly));
        DownloadService.enqueue(c, KIND, jobId(r.id), titleOf(r), r.wifiOnly);
    }

    static String titleOf(Rec r) { return r.id.equals(MapDlStore.HIDDEN_ROUTING) ? "Routing data" : r.id.equals(MapDlStore.HIDDEN_INDEX) ? "Search index" : "Map: " + r.name; }

    private static String layerKeys(Rec r) {
        StringBuilder sb = new StringBuilder();
        for (Layer l : r.layers.keySet()) sb.append(sb.length() > 0 ? "," : "").append(l.key);
        return sb.toString();
    }

    private final Context ctx;
    private final Rec rec;
    private final boolean wifiOnly;
    private boolean begun, loaded;
    private final Set<String> kindFailed = new HashSet<>();
    private String status = "";

    MapJob(Context c, Rec r, boolean wifiOnly) { ctx = c; rec = r; this.wifiOnly = wifiOnly; }

    @Override public String id() { return jobId(rec.id); }

    @Override public String title() { return titleOf(rec); }

    @Override public boolean wifiOnly() { return wifiOnly; }

    @Override public void save() { MapDlStore.save(ctx, rec, true); }

    @Override public String statusLine(Step st) { return status.isEmpty() ? null : status; }

    /** The service calls this on every way out but finishing (Pause, Stop, Cancel, Android's limit, a failure): the MapLibre regions go INACTIVE. */
    @Override public void onHalt() { halt(); }

    @Override public long bytesDone() {
        long b = 0;
        for (LayerRec l : rec.layers.values()) b += l.done;
        return b;
    }

    @Override public long bytesTotal() {
        long b = 0;
        for (LayerRec l : rec.layers.values()) b += l.state == State.DONE ? l.done : Math.max(l.total, Math.max(l.estBytes, l.done));
        return b > 0 ? b : -1;
    }

    // ---------------- the steps ----------------

    @Override
    public Step runStep(Control c) throws Exception {
        try {
            if (!begun) begin();
            Layer next = nextOpen();
            if (next == null) return finish();
            try {
                switch (next) {
                    case MAP: case TERRAIN: case SATELLITE: case COUNTY: stepMaps(c); break;
                    case ROUTING: stepRouting(c); break;
                    case PUBLIC: stepPublic(c); break;
                    case WMA: stepWma(c); break;
                    case CONTOURS: stepContours(c); break;
                    case TRAIL: stepExtra(c, Layer.TRAIL); break;
                    case WETLANDS: stepExtra(c, Layer.WETLANDS); break;
                    case WATER: stepExtra(c, Layer.WATER); break;
                    case INFO: stepInfo(c); break;
                    case ADDRESS: stepAddress(c); break;
                    default: stepSearch(c);
                }
            } catch (Stopped | Failed s) {
                throw s;
            } catch (Exception e) {
                // one layer going wrong does not stop the others
                for (Layer l : openMapLayers(next)) fail(rec.layer(l), MapNet.reason(e));
                Diag.warn(MapDl.LOG_TAG, rec.name + " | " + next.key + " | step threw " + e);
            }
            publish();
            return Step.progress(permille(), 1000, "");
        } catch (Stopped s) {
            halt();
            throw s;
        }
    }

    private void begin() throws Failed {
        begun = true;
        boolean resume = false;
        for (LayerRec l : rec.layers.values()) if (l.done > 0 || l.state == State.DONE) resume = true;
        Diag.info(MapDl.LOG_TAG, MapDl.ev(rec.name, null, resume ? "resume" : "start", "layers " + layerKeys(rec) + ", free " + MapDl.mb(MapKit.freeBytes(ctx))));
        if (MapKit.freeBytes(ctx) < MapLimits.MIN_FREE_BYTES) {
            for (LayerRec l : rec.layers.values()) if (l.open()) { l.state = State.FAILED; l.reason = MapDl.STORAGE_LOW; }
            Diag.warn(MapDl.LOG_TAG, MapDl.ev(rec.name, null, "fail", MapDl.STORAGE_LOW));
            MapDlStore.save(ctx, rec, true);
            throw new Failed("Stopped: less than 1 GB free on this tablet. Delete something, then tap Resume.", true);
        }
    }

    private Layer nextOpen() {
        for (LayerRec l : rec.layers.values()) if (l.open()) return l.layer;
        return null;
    }

    private Step finish() {
        int failed = 0;
        String first = "";
        long bytes = 0;
        for (LayerRec l : rec.layers.values()) {
            bytes += l.done;
            if (l.state == State.FAILED) { failed++; if (first.isEmpty()) first = l.layer.label + ": " + l.reason; }
        }
        status = rec.name + ": " + (failed == 0 ? "all downloaded (" + MapDl.mb(bytes) + ")" : failed + " layer" + (failed > 1 ? "s" : "") + " failed (" + first + ")");
        Diag.info(MapDl.LOG_TAG, MapDl.ev(rec.name, null, "finish", failed == 0 ? "all layers done, " + MapDl.mb(bytes) : failed + " failed, " + MapDl.mb(bytes) + " stored"));
        MapDlStore.save(ctx, rec, true);
        return Step.finished(1000, 1000);
    }

    private int permille() {
        double[] w = new double[rec.layers.size()], f = new double[w.length];
        int i = 0;
        for (LayerRec l : rec.layers.values()) {
            w[i] = Math.max(1, l.estBytes / 1048576.0);
            f[i] = l.state == State.DONE || l.state == State.FAILED || l.state == State.SKIPPED ? 1 : l.frac;
            i++;
        }
        return MapDl.overallPermille(w, f);
    }

    /** Sets the notification line from the layer being worked on and tells the service (which refreshes the screens and the wake lock). */
    private void publish() {
        Layer cur = nextOpen();
        LayerRec l = cur == null ? null : rec.layer(cur);
        status = l == null ? rec.name : rec.name + " · " + l.line();
        MapDlStore.save(ctx, rec, false);
        DownloadService.progress(status, permille(), 1000);
    }

    private void startLayer(LayerRec l) {
        if (l.state == State.RUNNING) return;
        boolean again = l.done > 0 || l.state == State.PAUSED;
        l.state = State.RUNNING;
        l.reason = "";
        if (l.started == 0 || !again) l.started = System.currentTimeMillis();
        l.speed.clear();
        l.bps = 0;
        l.eta = -1;
        Diag.info(MapDl.LOG_TAG, MapDl.ev(rec.name, l.layer, again ? "resume" : "start", again ? MapDl.mb(l.done) + " already" : ""));
    }

    private void finishLayer(LayerRec l, String detail) {
        l.state = State.DONE;
        l.ended = System.currentTimeMillis();
        l.frac = 1;
        l.bps = 0;
        l.eta = 0;
        if (detail != null) l.detail = detail;
        Diag.info(MapDl.LOG_TAG, MapDl.ev(rec.name, l.layer, "done", MapDl.mb(l.done) + (l.detail.isEmpty() ? "" : ", " + l.detail)));
        MapDlStore.save(ctx, rec, true);
    }

    private void fail(LayerRec l, String reason) {
        if (l == null || !l.open()) return;
        l.state = State.FAILED;
        l.reason = reason;
        l.ended = System.currentTimeMillis();
        l.bps = 0;
        Diag.warn(MapDl.LOG_TAG, MapDl.ev(rec.name, l.layer, "fail", reason + ", " + MapDl.mb(l.done) + " stored"));
        MapDlStore.save(ctx, rec, true);
    }

    private void wait(LayerRec l, String reason) {
        if (l.state == State.RUNNING) {
            l.state = State.PAUSED;
            l.reason = reason;
            l.bps = 0;
            Diag.info(MapDl.LOG_TAG, MapDl.ev(rec.name, l.layer, "pause", reason));
        }
    }

    private void skip(LayerRec l, String why) {
        l.state = State.SKIPPED;
        l.reason = why;
        Diag.info(MapDl.LOG_TAG, MapDl.ev(rec.name, l.layer, "skip", why));
    }

    private void note(LayerRec l, long bytes, String detail) {
        long now = System.currentTimeMillis();
        l.done = bytes;
        if (l.total < bytes) l.total = 0;
        if (detail != null) l.detail = detail;
        l.speed.add(now, bytes);
        l.bps = l.speed.bps();
        l.eta = l.total > 0 ? MapDl.etaSeconds(l.total - bytes, l.bps) : -1;
        if (l.total > 0) l.frac = Math.min(0.99, bytes / (double) l.total);
        publish();
    }

    /** Called when the service stops us (Pause, Stop, Android's limit): the work in MapLibre stops and every running layer shows Paused. */
    private void halt() {
        try { MainCall.run(() -> OfflineAreas.shared(ctx).pauseArea(rec.id)); } catch (Exception ignored) { /* shutting down */ }
        for (LayerRec l : rec.layers.values()) if (l.state == State.RUNNING) wait(l, "paused");
        MapDlStore.save(ctx, rec, true);
    }

    private List<Layer> openMapLayers(Layer l) {
        if (l == Layer.MAP || l == Layer.TERRAIN || l == Layer.SATELLITE || l == Layer.COUNTY) {
            List<Layer> out = new java.util.ArrayList<>();
            for (Layer x : new Layer[]{Layer.MAP, Layer.TERRAIN, Layer.SATELLITE, Layer.COUNTY}) if (rec.has(x) && rec.layer(x).open()) out.add(x);
            return out;
        }
        return java.util.Collections.singletonList(l);
    }

    // ---------------- map, terrain, satellite (MapLibre regions) ----------------

    private static final class Agg {
        long bytes, est;
        double frac;
        int complete;
        String error = "";
    }

    private static final class Snap {
        int part;
        Agg vec = new Agg(), dem = new Agg(), sat = new Agg(), cty = new Agg();
    }

    private void ensureLoaded() throws Exception {
        if (loaded) return;
        final CountDownLatch l = new CountDownLatch(1);
        MainCall.run(() -> OfflineAreas.shared(ctx).refresh(l::countDown));
        l.await(10, TimeUnit.SECONDS);
        loaded = true;
    }

    private boolean countyChecked;
    private long[] countyTiles;

    /** Before any county tile is asked for: the county's server describes itself as the colour aerial service (a plain reason when it does not). */
    private void checkCounty(Control c) throws Exception {
        countyChecked = true;
        LayerRec l = rec.layer(Layer.COUNTY);
        if (l == null || !l.open()) return;
        startLayer(l);
        String why;
        try {
            why = CountyAerial.checkInfo(MapNet.getText(ctx, CountyAerial.infoUrl(), wifiOnly, c::cancelled, null));
        } catch (Stopped s) {
            throw s;
        } catch (java.io.IOException | RuntimeException e) {
            why = MapNet.reason(e);
        }
        if (why != null) {
            kindFailed.add("cty");
            fail(l, why);
        } else {
            Diag.info(MapDl.LOG_TAG, MapDl.ev(rec.name, Layer.COUNTY, "service ok", CountyAerial.SERVICE + ", zoom to " + rec.countyZoom));
        }
    }

    private void stepMaps(Control c) throws Exception {
        ensureLoaded();
        if (!countyChecked && rec.has(Layer.COUNTY)) checkCounty(c);
        final boolean wantSat = rec.has(Layer.SATELLITE);
        final boolean wantCty = rec.has(Layer.COUNTY) && rec.countyZoom > 0;
        long end = System.currentTimeMillis() + STEP_MS;
        int startPart = -1;
        while (true) {
            if (c.cancelled()) throw new Stopped();
            if (MapKit.freeBytes(ctx) < MapLimits.MIN_FREE_BYTES / 2) {
                MainCall.run(() -> OfflineAreas.shared(ctx).pauseArea(rec.id));
                for (Layer l : openMapLayers(Layer.MAP)) fail(rec.layer(l), MapDl.STORAGE_LOW);
                throw new Failed("Stopped: the tablet is nearly out of space. Delete something, then tap Resume.", true);
            }
            final boolean netOk = DownloadService.networkOk(wifiOnly);
            final Snap snap = MainCall.call(() -> drive(netOk, wantSat, wantCty));
            if (startPart < 0) startPart = snap.part;
            apply(Layer.MAP, "vec", snap.vec, netOk);
            if (rec.has(Layer.TERRAIN)) apply(Layer.TERRAIN, "dem", snap.dem, netOk);
            if (wantSat) apply(Layer.SATELLITE, "sat", snap.sat, netOk);
            if (wantCty) apply(Layer.COUNTY, "cty", snap.cty, netOk);
            publish();
            if (snap.part == 0 || snap.part != startPart || !netOk) return;
            DownloadService.sleep(1000, c::cancelled);
            if (System.currentTimeMillis() > end) return;
        }
    }

    /** Main thread: runs the current part and reads every part's state. */
    private Snap drive(boolean netOk, boolean wantSat, boolean wantCty) {
        OfflineAreas off = OfflineAreas.shared(ctx);
        int n = rec.parts.size();
        java.util.List<String> kl = new java.util.ArrayList<>(java.util.Arrays.asList("vec", "dem"));
        if (wantSat) kl.add("sat");
        if (wantCty) kl.add("cty");
        String[] kinds = kl.toArray(new String[0]);
        if (wantCty && countyTiles == null) {
            countyTiles = new long[n];
            for (int p = 0; p < n; p++) countyTiles[p] = MapTiles.tiles(new GeoPoly(rec.parts.get(p).lat, rec.parts.get(p).lon), 0, rec.countyZoom);
        }
        Snap s = new Snap();
        for (int p = 1; p <= n && s.part == 0; p++) {
            for (String k : kinds) {
                if (kindFailed.contains(k)) continue;
                OfflineAreas.Row r = off.row(rec.id, k, p);
                if (r == null || !r.complete) { s.part = p; break; }
            }
        }
        if (s.part > 0) {
            MapDlStore.PartDef pd = rec.parts.get(s.part - 1);
            off.drive(rec.id, rec.name, s.part, n, new GeoPoly(pd.lat, pd.lon), pd.estMb, pd.vectorMb, wantSat, wantCty ? rec.countyZoom : 0, netOk, kindFailed);
        }
        long now = android.os.SystemClock.elapsedRealtime();
        for (String k : kinds) {
            Agg a = k.equals("vec") ? s.vec : k.equals("dem") ? s.dem : k.equals("cty") ? s.cty : s.sat;
            for (int p = 1; p <= n; p++) {
                MapDlStore.PartDef pd = rec.parts.get(p - 1);
                double estKind = k.equals("vec") ? pd.vectorMb : k.equals("dem") ? Math.max(0, pd.estMb - pd.vectorMb)
                        : k.equals("cty") ? countyTiles[p - 1] * CountyAerial.TILE_KB / 1024.0 : pd.satTiles * MapLimits.SAT_TILE_KB / 1024.0;
                long estBytes = Math.round(estKind * 1048576);
                OfflineAreas.Row r = off.row(rec.id, k, p);
                if (r == null) { a.est += estBytes; continue; }
                a.bytes += r.bytes;
                if (r.complete) { a.est += r.bytes; a.frac += 1; a.complete++; continue; }
                a.est += MapDl.totalBytes(r.bytes, r.done, r.required, estBytes);
                a.frac += r.required > 0 ? Math.min(1, r.done / (double) r.required) : 0;
                if (r.limit) a.error = MapDl.TILE_LIMIT;
                else if (netOk && r.active && r.errors > 0 && now - r.lastProgressMs > 60_000) a.error = r.lastError;
                else if (netOk && r.active && now - r.lastProgressMs > STALL_MS) a.error = r.lastError.isEmpty() ? "no progress for 3 minutes" : r.lastError;
            }
            a.frac /= Math.max(1, n);
            if (!a.error.isEmpty()) { kindFailed.add(k); off.pauseKind(rec.id, k); }
        }
        return s;
    }

    private void apply(Layer layer, String kind, Agg a, boolean netOk) {
        LayerRec l = rec.layer(layer);
        if (l == null || !l.open()) return;
        int n = rec.parts.size();
        l.estBytes = Math.max(l.estBytes, a.est);
        if (l.state != State.RUNNING) startLayer(l);
        l.done = a.bytes;
        l.total = Math.max(a.bytes, a.est);
        l.frac = a.frac;
        l.speed.add(System.currentTimeMillis(), a.bytes);
        l.bps = l.speed.bps();
        l.eta = MapDl.etaSeconds(l.total - l.done, l.bps);
        if (n > 1) l.detail = "part " + Math.min(n, a.complete + 1) + " of " + n;
        if (a.complete >= n) {
            l.total = a.bytes;
            finishLayer(l, n > 1 ? n + " parts" : "");
        } else if (!a.error.isEmpty()) {
            fail(l, a.error);
        } else if (!netOk) {
            wait(l, wifiOnly && MapKit.online(ctx) ? MapDl.NO_WIFI : MapDl.NO_NETWORK);
        } else if (l.state == State.PAUSED) {
            l.state = State.RUNNING;
            l.reason = "";
        }
    }

    // ---------------- routing ----------------

    private void stepRouting(final Control c) throws Exception {
        final LayerRec l = rec.layer(Layer.ROUTING);
        startLayer(l);
        final List<String> names = new java.util.ArrayList<>(rec.routeNames);
        boolean allHave = true;
        for (String nme : names) if (!RouteData.has(ctx, nme)) allHave = false;
        if (names.isEmpty() || allHave) {
            long b = 0;
            for (String nme : names) b += RouteData.segment(ctx, nme).length();
            l.done = l.total = b;
            finishLayer(l, names.isEmpty() ? "nothing needed" : names.size() + " file" + (names.size() > 1 ? "s" : "") + " already on the tablet");
            return;
        }
        l.estBytes = Math.max(l.estBytes, names.size() * 120L * 1048576);
        final long[] fileTotal = {0};
        String err = RouteData.download(ctx, names, wifiOnly, c::cancelled, (name, done, total) -> {
            long fin = 0;
            for (String nme : names) if (RouteData.has(ctx, nme) && !(total > 0 && done >= total && name.startsWith(nme))) fin += RouteData.segment(ctx, nme).length();
            if (total > 0) fileTotal[0] = total;
            boolean isSegment = name.endsWith(".rd5");
            long cur = isSegment && !(total > 0 && done >= total) ? done : 0;
            long remainingFiles = 0;
            for (String nme : names) if (!RouteData.has(ctx, nme) && !name.startsWith(nme)) remainingFiles++;
            l.total = fin + (isSegment && total > 0 ? total : cur) + remainingFiles * Math.max(fileTotal[0], 60L * 1048576);
            note(l, fin + cur, name + (isSegment ? "" : " (tag table)"));
        });
        if (err == null) {
            long b = 0;
            for (String nme : names) b += RouteData.segment(ctx, nme).length();
            l.done = l.total = b;
            finishLayer(l, names.size() + " file" + (names.size() > 1 ? "s" : ""));
        } else if (RouteData.STOPPED.equals(err)) {
            throw new Stopped();
        } else if (MapDl.NO_WIFI.equals(err) || MapDl.NO_NETWORK.equals(err)) {
            wait(l, err);
            DownloadService.awaitNetwork(wifiOnly, c::cancelled);        // waits for it; the next step carries on from the part file
        } else {
            fail(l, err);
        }
    }

    // ---------------- public land ----------------

    private void stepPublic(Control c) throws Exception {
        final LayerRec l = rec.layer(Layer.PUBLIC);
        startLayer(l);
        l.estBytes = Math.max(l.estBytes, 2 * 1048576L);
        String err = PublicLand.fetch(ctx, rec.id, rec.south, rec.west, rec.north, rec.east, wifiOnly, c::cancelled, (text, bytes) -> note(l, bytes, text));
        if (err == null) {
            l.done = PublicLand.file(ctx, rec.id).length();
            finishLayer(l, l.detail);
        } else {
            fail(l, err);
        }
    }

    // ---------------- FWC wildlife area data ----------------

    private void stepWma(Control c) throws Exception {
        final LayerRec l = rec.layer(Layer.WMA);
        startLayer(l);
        l.estBytes = Math.max(l.estBytes, 1048576L);
        StringBuilder summary = new StringBuilder();
        String err = FwcStore.fetch(ctx, rec.id, rec.south, rec.west, rec.north, rec.east, wifiOnly, c::cancelled, summary, (text, bytes) -> note(l, bytes, text));
        l.done = FwcStore.bytes(ctx, rec.id);
        if (err == null) finishLayer(l, summary.toString());
        else { l.detail = summary.toString(); fail(l, err); }
    }

    // ---------------- contours ----------------

    private void stepContours(Control c) throws Exception {
        final LayerRec l = rec.layer(Layer.CONTOURS);
        startLayer(l);
        l.estBytes = Math.max(l.estBytes, 3 * 1048576L);
        StringBuilder summary = new StringBuilder();
        String err = ContourStore.build(ctx, rec.id, rec.south, rec.west, rec.north, rec.east, rec.contourFt, wifiOnly, c::cancelled, summary, (text, bytes) -> note(l, bytes, text));
        if (err == null) {
            l.done = ContourStore.bytes(ctx, rec.id);
            finishLayer(l, summary.toString());
        } else {
            fail(l, err);
        }
    }

    // ---------------- Corbett extras: Florida Trail, wetlands, water lines ----------------

    private void stepExtra(Control c, Layer layer) throws Exception {
        final LayerRec l = rec.layer(layer);
        startLayer(l);
        StringBuilder summary = new StringBuilder();
        String err;
        if (layer == Layer.TRAIL) {
            l.estBytes = Math.max(l.estBytes, 2 * 1048576L);
            err = ExtraStore.fetchTrail(ctx, rec.id, rec.south, rec.west, rec.north, rec.east, wifiOnly, c::cancelled, summary, (text, bytes) -> note(l, bytes, text));
        } else if (layer == Layer.WETLANDS) {
            l.estBytes = Math.max(l.estBytes, 8 * 1048576L);
            err = ExtraStore.fetchWetlands(ctx, rec.id, rec.south, rec.west, rec.north, rec.east, wifiOnly, c::cancelled, summary, (text, bytes) -> note(l, bytes, text));
        } else {
            l.estBytes = Math.max(l.estBytes, 4 * 1048576L);
            err = ExtraStore.fetchWater(ctx, rec.id, rec.south, rec.west, rec.north, rec.east, wifiOnly, c::cancelled, summary, (text, bytes) -> note(l, bytes, text));
        }
        String kind = layer == Layer.TRAIL ? MapExtras.TRAIL : layer == Layer.WETLANDS ? MapExtras.WETLANDS : MapExtras.WATER;
        l.done = ExtraStore.bytes(ctx, kind, rec.id);
        if (err == null) finishLayer(l, summary.toString());
        else { l.detail = summary.toString(); fail(l, err); }
    }

    // ---------------- FWC area information (pages and brochure) ----------------

    private void stepInfo(Control c) throws Exception {
        final LayerRec l = rec.layer(Layer.INFO);
        startLayer(l);
        l.estBytes = Math.max(l.estBytes, 3 * 1048576L);
        StringBuilder summary = new StringBuilder();
        String err = AreaInfoStore.fetch(ctx, rec.id, wifiOnly, c::cancelled, summary, (text, bytes) -> note(l, bytes, text));
        l.done = AreaInfoStore.bytes(ctx, rec.id);
        if (err == null) finishLayer(l, summary.toString());
        else { l.detail = summary.toString(); fail(l, err); }
    }

    // ---------------- county address packs ----------------

    /** The address pack of every county the area touches (Palm Beach, St. Lucie), one at a time, carried on across steps from the stored page offset. */
    private void stepAddress(Control c) throws Exception {
        final LayerRec l = rec.layer(Layer.ADDRESS);
        startLayer(l);
        java.util.List<com.strickland.jeepdash.core.AddressSources.County> cs = com.strickland.jeepdash.core.AddressSources.touching(rec.south, rec.west, rec.north, rec.east);
        if (cs.isEmpty()) { skip(l, "this area is not in Palm Beach or St. Lucie County"); return; }
        double est = 0;
        for (com.strickland.jeepdash.core.AddressSources.County cty : cs) est += cty.estPointsMb + cty.estRangesMb;
        l.estBytes = Math.max(l.estBytes, Math.round(est * 1048576));
        int doneCounties = 0;
        StringBuilder sum = new StringBuilder();
        for (com.strickland.jeepdash.core.AddressSources.County cty : cs) {
            if (AddressPack.complete(ctx, cty)) {
                doneCounties++;
                if (sum.length() > 0) sum.append("; ");
                sum.append(cty.shortName).append(": ").append(AddressPack.summary(ctx, cty));
                continue;
            }
            AddressPack.Result r = AddressPack.step(ctx, cty, wifiOnly, c::cancelled, STEP_MS);
            l.done = r.bytes;
            l.total = Math.max(l.estBytes, r.bytes);
            l.frac = Math.min(0.99, (doneCounties + r.frac) / cs.size());
            if (!r.error.isEmpty()) { l.detail = cty.shortName + ": " + r.detail; fail(l, cty.name + ": " + r.error); return; }
            if (!r.done) { l.detail = cty.shortName + ": " + r.detail; return; }       // next step carries on
            doneCounties++;
            if (sum.length() > 0) sum.append("; ");
            sum.append(cty.shortName).append(": ").append(AddressPack.summary(ctx, cty));
        }
        long b = 0;
        for (com.strickland.jeepdash.core.AddressSources.County cty : cs) b += addressBytes(cty);
        l.done = b > 0 ? b : l.done;
        finishLayer(l, sum.toString());
    }

    private long addressBytes(com.strickland.jeepdash.core.AddressSources.County cty) {
        com.strickland.jeepdash.AddressDb db = new com.strickland.jeepdash.AddressDb(ctx);
        try { return db.metaLong(cty.fips, "dl_bytes"); } catch (RuntimeException e) { return 0; } finally { db.close(); }
    }

    // ---------------- search index ----------------

    private void stepSearch(Control c) throws Exception {
        final LayerRec l = rec.layer(Layer.SEARCH);
        LayerRec map = rec.layer(Layer.MAP);
        if (map != null && map.state != State.DONE) { skip(l, "the map was not downloaded"); return; }
        startLayer(l);
        l.estBytes = Math.max(l.estBytes, 4 * 1048576L);
        ensureLoaded();
        final String sig = MapDlStore.indexSig(MainCall.call(() -> OfflineAreas.shared(ctx).areas()));
        SearchDb db = new SearchDb(ctx);
        String err = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            err = db.rebuild((done, total) -> { l.frac = total == 0 ? 0 : Math.min(0.99, done / (double) total); l.detail = done + " of " + total + " map tiles"; publish(); }, c::cancelled);
            if (err == null || !err.toLowerCase(java.util.Locale.US).contains("lock")) break;
            DownloadService.sleep(8000, c::cancelled);
        }
        if (SearchDb.STOPPED.equals(err)) throw new Stopped();
        if (err == null) {
            ctx.getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).edit().putString(MapDlStore.P_INDEX, sig).apply();
            finishLayer(l, l.detail);
        } else {
            ctx.getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).edit().putString(MapDlStore.P_INDEX, sig).apply();     // do not retry by itself; the area menu has Rebuild
            fail(l, err);
        }
    }
}
