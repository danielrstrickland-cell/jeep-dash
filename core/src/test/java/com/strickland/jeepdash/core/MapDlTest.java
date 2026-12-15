package com.strickland.jeepdash.core;

import java.util.Arrays;
import java.util.List;

/** Map release 4: download state wording, speed and time left, failure reasons, FWC paging and parsing, contours, the Corbett preset. */
public class MapDlTest {
    public static void speedAndTimeLeft() {
        MapDl.Speed s = new MapDl.Speed();
        T.near(0, s.bps(), 0.01, "no samples");
        s.add(0, 0);
        s.add(2000, 2_000_000);
        T.near(1_000_000, s.bps(), 1, "1 MB/s over 2 s");
        s.add(4000, 6_000_000);
        T.near(1_500_000, s.bps(), 1, "1.5 MB/s over 4 s");
        s.add(1000, 10);
        T.near(0, s.bps(), 0.01, "a count that goes backwards clears the history");
        T.eq(-1L, MapDl.etaSeconds(1000, 0), "no speed, no estimate");
        T.eq(0L, MapDl.etaSeconds(0, 5000), "nothing left");
        T.eq(100L, MapDl.etaSeconds(10_000_000, 100_000), "100 s");
        T.eq("about 2 min left", MapDl.eta(100), "minutes");
        T.eq("under a minute left", MapDl.eta(20), "seconds");
        T.eq("about 1 h 30 min left", MapDl.eta(5400), "hours");
        T.eq("", MapDl.eta(-1), "unknown");
        T.eq("2.1 MB/s", MapDl.speed(2.1 * 1048576), "speed text");
        T.eq("512 KB/s", MapDl.speed(512 * 1024), "kb speed");
        T.eq("", MapDl.speed(10), "too slow to say");
    }

    public static void totalIsExtrapolatedOnceEnoughIsDone() {
        T.eq(50_000_000L, MapDl.totalBytes(0, 0, 0, 50_000_000L), "estimate before anything is done");
        T.eq(100L, MapDl.totalBytes(10, 100, 1000, 0), "extrapolated: 10 bytes for 100 of 1000");
        T.eq(900L, MapDl.totalBytes(900, 5, 1000, 100), "never under what is already done");
        T.near(43, MapDl.percent(43, 100), 0.001, "percent");
        T.near(100, MapDl.percent(300, 100), 0.001, "capped");
    }

    public static void layerLinesSayProgressDoneAndFailed() {
        String run = MapDl.line(MapDl.Layer.SATELLITE, MapDl.State.RUNNING, 18L << 20, 41L << 20, 2.1 * 1048576, 240, null, "");
        T.eq("Satellite: 44% · 18 MB of 41 MB · 2.1 MB/s · about 4 min left", run, "running line");
        T.eq("Map: Done · 14 MB", MapDl.line(MapDl.Layer.MAP, MapDl.State.DONE, 14L << 20, 14L << 20, 0, 0, null, ""), "done line");
        T.eq("Routing: Failed: server said 403 (refused)", MapDl.line(MapDl.Layer.ROUTING, MapDl.State.FAILED, 0, 0, 0, 0, MapDl.http(403), ""), "failed line");
        T.eq("Routing: Waiting · no Wi-Fi", MapDl.line(MapDl.Layer.ROUTING, MapDl.State.WAITING, 0, 0, 0, 0, MapDl.NO_WIFI, ""), "waiting line");
        T.ok(MapDl.line(MapDl.Layer.MAP, MapDl.State.PAUSED, 5, 10, 0, 0, null, "").contains("Paused at 50%"), "paused line");
        T.ok(MapDl.line(MapDl.Layer.PUBLIC, MapDl.State.RUNNING, 3L << 20, 0, 0, -1, null, "120 areas").contains("3.0 MB so far"), "no total yet");
        T.eq("0.5 MB", MapDl.mb(500_000), "small sizes keep a decimal");
        T.eq("1.5 GB", MapDl.mb(3L << 29), "gigabytes");
    }

    public static void failureReasonsArePlainWords() {
        T.eq("server said 403 (refused)", MapDl.http(403), "403");
        T.eq("server said 429 (too many requests, it is busy)", MapDl.http(429), "429");
        T.eq("server said 503 (server trouble)", MapDl.http(503), "503");
        T.eq(MapDl.NO_NETWORK, MapDl.exception("java.net.UnknownHostException", "Unable to resolve host x"), "unknown host");
        T.eq("the connection timed out", MapDl.exception("java.net.SocketTimeoutException", "timeout"), "timeout");
        T.eq("storage full", MapDl.exception("java.io.IOException", "write failed: ENOSPC (No space left on device)"), "no space");
        T.eq("server said 404 (not found)", MapDl.exception("java.io.IOException", "HTTP 404"), "code in the message");
        T.eq("server said 403 (refused)", MapDl.exception("java.io.IOException", "the server answered 403"), "answered form");
        T.eq(MapDl.TILE_LIMIT, MapDl.mapLibre("REASON_OTHER", "Tile count limit exceeded"), "tile limit by text");
        T.eq("server said 403 (refused)", MapDl.mapLibre("REASON_SERVER", "HTTP status code 403"), "maplibre http");
        T.eq("server said 404 (not found)", MapDl.mapLibre("REASON_NOT_FOUND", ""), "not found");
        T.ok(MapDl.mapLibre("REASON_CONNECTION", "").contains("dropped"), "connection");
    }

    public static void planAndOverallShare() {
        List<MapDl.Layer> all = MapDl.plan(true, true, true, true);
        T.eq(8, all.size(), "every layer");
        T.eq(MapDl.Layer.SEARCH, all.get(all.size() - 1), "search index last");
        T.eq(4, MapDl.plan(false, false, false, false).size(), "map, terrain, public land, search");
        T.eq(500, MapDl.overallPermille(new double[]{10, 10}, new double[]{1, 0}), "half");
        T.eq(0, MapDl.overallPermille(new double[]{}, new double[]{}), "nothing");
        T.eq(MapDl.Layer.WMA, MapDl.Layer.byKey("fwc"), "key lookup");
        T.eq(MapDl.State.DONE, MapDl.State.byName("DONE"), "state lookup");
        T.ok(MapDl.ev("Corbett", MapDl.Layer.MAP, "start", "part 1/1").startsWith("Corbett | map | start"), "log line");
        T.eq("Map: Corbett download paused (Android's 6-hour daily limit). Tap to continue.", DownloadPolicy.timeoutNote("Map: Corbett"), "timeout note names the job");
        T.eq("Manual download paused (Android's 6-hour daily limit). Tap to continue.", DownloadPolicy.TIMEOUT_NOTE, "the manual's note is unchanged");
    }

    // ---------------- FWC ----------------

    public static void fwcQueryAndPaging() {
        Fwc.Dataset d = Fwc.dataset("wma");
        T.ok(d != null && d.polygons && d.services.length >= 1, "boundaries dataset");
        String u = Fwc.queryUrl(d.services[0], 26.78, -80.53, 26.95, -80.27, 1000);
        T.ok(u.startsWith(d.services[0] + "/query?"), "query on the layer");
        T.ok(u.contains("geometry=-80.530000,26.780000,-80.270000,26.950000"), "envelope is west,south,east,north");
        T.ok(u.contains("resultOffset=1000") && u.contains("f=geojson") && u.contains("inSR=4326"), "paging and format");
        T.eq(-1, Fwc.nextOffset(0, 0, true), "empty page is the end");
        T.eq(-1, Fwc.nextOffset(0, 12, false), "short page is the end");
        T.eq(1000, Fwc.nextOffset(0, 1000, false), "full page goes on");
        T.eq(500, Fwc.nextOffset(0, 500, true), "service says more");
        T.eq(-1, Fwc.nextOffset(Fwc.PAGE * (Fwc.MAX_PAGES - 1), Fwc.PAGE, true), "page limit");
        T.ok(Fwc.exceeded("{\"features\":[],\"exceededTransferLimit\": true}"), "exceeded flag");
        T.ok(!Fwc.exceeded("{\"features\":[]}"), "no flag");
        T.eq("service said 400 (Invalid query)", Fwc.errorIn("{\"error\":{\"code\":400,\"message\":\"Invalid query\"}}"), "error object");
        T.eq(null, Fwc.errorIn("{\"type\":\"FeatureCollection\",\"features\":[]}"), "no error");
        T.ok(Fwc.DATASETS.size() == 2 && Fwc.dataset("ent") != null && !Fwc.dataset("ent").polygons, "two datasets");
    }

    public static void fwcSplitsAndTagsFeatures() {
        String page = "{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"properties\":{\"NAME_WMA\":\"J.W. Corbett } WMA\",\"q\":\"a\\\"b\"},"
                + "\"geometry\":{\"type\":\"Polygon\",\"coordinates\":[[[-80.4,26.8],[-80.3,26.8],[-80.3,26.9],[-80.4,26.8]]]}},"
                + "{\"type\":\"Feature\",\"properties\":null,\"geometry\":null}],\"exceededTransferLimit\":false}";
        List<String> f = Fwc.features(page);
        T.eq(2, f.size(), "two features despite braces inside strings");
        T.ok(f.get(0).contains("J.W. Corbett } WMA") && f.get(0).endsWith("}}"), "first intact");
        T.ok(!Fwc.noGeometry(f.get(0)), "has geometry");
        T.ok(Fwc.noGeometry(f.get(1)), "no geometry");
        String t = Fwc.tag(f.get(0), "wma");
        T.ok(t.contains("\"properties\":{\"_ds\":\"wma\",\"NAME_WMA\""), "tag first in properties: " + t);
        T.ok(Fwc.tag(f.get(1), "ent").contains("\"properties\":{\"_ds\":\"ent\"}"), "null properties replaced");
        T.ok(Fwc.tag("{\"type\":\"Feature\",\"properties\":{},\"geometry\":null}", "x").contains("{\"_ds\":\"x\"}"), "empty properties");
        T.eq(0, Fwc.features("{}").size(), "no features list");
        T.eq(0, Fwc.features(null).size(), "null page");
    }

    public static void fwcTapTextCarriesTheRegulationsNote() {
        Fwc.Dataset d = Fwc.dataset("wma");
        java.util.Map<String, String> v = new java.util.HashMap<>();
        v.put("NAME_WMA", "J.W. Corbett WMA");
        v.put("MGT_TYPE", "Lead");
        v.put("AREA_SQMI", "95.1");
        v.put("WEBSITE", "null");
        String s = Fwc.describe(d, v::get, "2026-12-15");
        T.ok(s.contains("Name: J.W. Corbett WMA") && s.contains("Managed as: Lead") && s.contains("Area (sq mi): 95.1"), "attributes shown");
        T.ok(!s.contains("Website"), "null values left out");
        T.ok(s.contains("Check FWC's current regulations") && s.contains("dataset dated 2020-01-01") && s.contains("fetched 2026-12-15"), "note and dates");
        T.ok(!s.toLowerCase().contains("open season") && !s.toLowerCase().contains("permit required"), "no rules stated as fact");
        T.eq("2023-11-14", Fwc.dateOfEpoch(1_700_000_000_000L), "epoch ms");
        T.eq("2023-11-14", Fwc.dateOfEpoch(1_700_000_000L), "epoch seconds");
        T.eq(1_700_000_000_000L, Fwc.lastEdit("{\"editingInfo\":{\"lastEditDate\":1700000000000}}"), "last edit");
        T.eq(0L, Fwc.lastEdit("{\"editingInfo\":{\"lastEditDate\":null}}"), "null edit date");
    }

    // ---------------- contours ----------------

    public static void terrariumDecodes() {
        T.near(0.0, Contours.elevation(128, 0, 0), 1e-6, "sea level");
        T.near(10.5, Contours.elevation(128, 10, 128), 1e-6, "10.5 m");
        T.near(-5.0, Contours.elevation(127, 251, 0), 1e-6, "below sea level");
    }

    private static float[] cone(int w, int h, double peak) {
        float[] z = new float[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) z[y * w + x] = (float) Math.max(0, peak - Math.hypot(x - w / 2.0, y - h / 2.0) * peak / (w / 2.0));
        return z;
    }

    public static void aConeGivesNestedClosedRings() {
        int w = 120, h = 120;
        float[] z = cone(w, h, 10);
        List<Contours.Line> lines = Contours.generate(z, w, h, 13, 2200, 3400, 2, 4);
        T.ok(lines.size() >= 4, "rings at 2, 4, 6, 8, 10 m: " + lines.size());
        int closed = 0;
        for (Contours.Line l : lines) {
            if (l.closed) closed++;
            T.ok(l.size() >= 5, "ring has points");
        }
        T.ok(closed >= 4, "every ring closes");
        // a ring at 4 m sits at radius 60*(1-0.4)=36 cells; its length is about 2*pi*36 cells
        Contours.Line four = null;
        for (Contours.Line l : lines) if (l.step == 2) four = l;
        T.ok(four != null, "the 4 m ring exists");
        double perim = 0;
        for (int i = 1; i < four.size(); i++) perim += Math.hypot((four.lat[i] - four.lat[i - 1]) * 111_000, (four.lon[i] - four.lon[i - 1]) * 111_000 * Math.cos(Math.toRadians(four.lat[0])));
        double cell = 40_075_000 * Math.cos(Math.toRadians(four.lat[0])) / (256.0 * (1 << 13));
        T.near(2 * Math.PI * 36 * cell, perim, 2 * Math.PI * 36 * cell * 0.04, "ring length close to the true circle");
        T.ok(Contours.points(Contours.thin(lines, cell * 1.5)) < Contours.points(lines), "thinning drops points");
        T.eq(0, Contours.generate(new float[100], 10, 10, 13, 0, 0, 1, 2).size(), "flat ground has no lines");
    }

    public static void aRampGivesStraightOpenLinesAndMajorEveryFifth() {
        int w = 60, h = 40;
        float[] z = new float[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) z[y * w + x] = x * 0.5f;     // 0 to 29.5 m east
        List<Contours.Line> lines = Contours.generate(z, w, h, 12, 1000, 1000, 5, 3);
        T.eq(5, lines.size(), "5, 10, 15, 20, 25 m (0 is the edge)");
        for (Contours.Line l : lines) T.ok(!l.closed, "open at the grid edge");
        String gj = Contours.geoJson(lines, 5 / Contours.FT);
        T.ok(gj.startsWith("{\"type\":\"FeatureCollection\"") && gj.contains("\"LineString\""), "geojson");
        T.ok(gj.contains("\"major\":true") && gj.contains("\"major\":false"), "major flag");
        float[] sm = Contours.smooth(z, w, h, 2);
        T.near(z[20 * w + 30], sm[20 * w + 30], 0.01, "smoothing keeps a ramp");
    }

    public static void gridFillsFromTilePixels() {
        int[] r = Contours.tileRange(26.78, -80.53, 26.95, -80.27, 13);
        T.ok(r[2] - r[0] + 1 >= 6 && r[2] - r[0] + 1 <= 7, "six or seven tiles across at z13");
        T.ok(r[3] - r[1] + 1 >= 4 && r[3] - r[1] + 1 <= 6, "four to six tiles down");
        T.ok(Contours.tileCount(26.78, -80.53, 26.95, -80.27, 13) <= 42, "a few dozen tiles: " + Contours.tileCount(26.78, -80.53, 26.95, -80.27, 13));
        Contours.Grid g = new Contours.Grid(13, 100, 200, 2, 1);
        int[] px = new int[Contours.TILE * Contours.TILE];
        Arrays.fill(px, (0xff << 24) | (130 << 16) | (4 << 8));       // 2 m + 4 m = 516 - 512... 130*256+4-32768 = 516
        g.put(101, 200, px);
        T.ok(!g.complete() && g.tilesDone() == 1, "one of two tiles");
        T.near(516, g.z[Contours.TILE + 5], 1e-6, "decoded into the right half");
        T.near(0, g.z[5], 1e-6, "left half still empty");
        g.put(99, 200, px);
        T.eq(1, g.tilesDone(), "tile outside the grid is ignored");
    }

    public static void corbettPresetIsTheOwnersBoxAndAFullPack() {
        MapPresets.Preset c = MapPresets.CORBETT;
        T.near(26.78, c.south, 1e-9, "south");
        T.near(-80.53, c.west, 1e-9, "west");
        T.near(26.95, c.north, 1e-9, "north");
        T.near(-80.27, c.east, 1e-9, "east");
        T.ok(c.fullPack && !MapPresets.DELRAY_JUPITER.fullPack, "only Corbett is a full pack");
        T.ok(MapPresets.all().contains(c), "listed");
        MapParts.Plan plan = MapParts.plan(c.poly());
        T.ok(!plan.tooBig && plan.parts.size() <= 4, "a few parts at most: " + plan.parts.size());
        T.ok(c.poly().areaSqMi() > 150 && c.poly().areaSqMi() < 230, "about 190 sq mi: " + c.poly().areaSqMi());
    }
}
