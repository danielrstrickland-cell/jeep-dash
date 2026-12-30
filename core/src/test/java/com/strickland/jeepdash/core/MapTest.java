package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MapTest {
    // a small JSON reader, enough to prove the generated style parses and to look inside it
    private static final class J {
        final String s;
        int i;
        J(String s) { this.s = s; }
        Object value() {
            ws();
            char c = s.charAt(i);
            if (c == '{') {
                Map<String, Object> m = new java.util.LinkedHashMap<>();
                i++; ws();
                if (s.charAt(i) == '}') { i++; return m; }
                while (true) {
                    ws();
                    String k = str();
                    ws(); expect(':');
                    m.put(k, value());
                    ws();
                    if (s.charAt(i) == ',') { i++; continue; }
                    expect('}');
                    return m;
                }
            }
            if (c == '[') {
                List<Object> l = new ArrayList<>();
                i++; ws();
                if (s.charAt(i) == ']') { i++; return l; }
                while (true) {
                    l.add(value());
                    ws();
                    if (s.charAt(i) == ',') { i++; continue; }
                    expect(']');
                    return l;
                }
            }
            if (c == '"') return str();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return null; }
            int st = i;
            while (i < s.length() && "+-.0123456789eE".indexOf(s.charAt(i)) >= 0) i++;
            if (st == i) throw new AssertionError("bad json at " + i + ": " + s.substring(Math.max(0, i - 30), Math.min(s.length(), i + 30)));
            return Double.parseDouble(s.substring(st, i));
        }
        String str() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (s.charAt(i) != '"') {
                char c = s.charAt(i++);
                if (c == '\\') { char d = s.charAt(i++); sb.append(d == 'n' ? '\n' : d); } else sb.append(c);
            }
            i++;
            return sb.toString();
        }
        void expect(char c) { if (s.charAt(i) != c) throw new AssertionError("expected " + c + " at " + i + ": " + s.substring(Math.max(0, i - 30), Math.min(s.length(), i + 30))); i++; }
        void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> parse(String json) {
        J j = new J(json);
        Object o = j.value();
        j.ws();
        T.ok(j.i == json.length(), "no trailing text");
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    public static void everyThemeIsValidJsonWithSoundLayers() {
        for (MapStyle.Theme t : MapStyle.Theme.values()) {
            Map<String, Object> st = parse(MapStyle.build(t, true));
            Map<String, Object> sources = (Map<String, Object>) st.get("sources");
            List<Object> layers = (List<Object>) st.get("layers");
            boolean sat = t == MapStyle.Theme.SATELLITE || t == MapStyle.Theme.COUNTY;
            T.ok(layers.size() > (sat ? 60 : 100), t + " has the detail layers: " + layers.size());
            Set<String> ids = new HashSet<>();
            Set<String> allowed = new HashSet<>(Arrays.asList(MapStyle.SOURCE_LAYERS));
            Set<String> used = new HashSet<>();
            for (Object o : layers) {
                Map<String, Object> l = (Map<String, Object>) o;
                String id = (String) l.get("id");
                T.ok(ids.add(id), "unique layer id " + id);
                T.ok(l.get("type") != null && sources.containsKey(l.get("source")), id + " has a type and a known source");
                String sl = (String) l.get("source-layer");
                if (sl != null) { T.ok(allowed.contains(sl), id + " reads a schema layer: " + sl); used.add(sl); }
                else T.ok(!"vector".equals(((Map<String, Object>) sources.get((String) l.get("source"))).get("type")) || "background".equals(l.get("type")), id + " needs a source-layer");
            }
            for (String need : new String[]{"transportation", "transportation_name", "building", "housenumber", "poi", "place", "waterway",
                    "boundary", "aeroway", "water_name", "mountain_peak"})
                T.ok(used.contains(need), t + " draws " + need);
            if (!sat) for (String need : new String[]{"water", "landuse", "landcover", "park"}) T.ok(used.contains(need), t + " draws " + need);
            T.ok(ids.contains("drive") && ids.contains("wayback") && ids.contains("me-arrow") && ids.contains("spot-circle") && ids.contains("pub-fill"), "the moving layers exist");
            if (!sat) {
                T.ok(ids.contains("hillshade"), "terrain exists");
                Map<String, Object> dem = (Map<String, Object>) sources.get("dem");
                T.eq("terrarium", dem.get("encoding"), "terrain encoding");
                T.eq((double) MapLimits.DEM_MAX_ZOOM, dem.get("maxzoom"), "terrain top zoom");
            } else {
                T.ok(ids.contains("imagery") && !ids.contains("hillshade") && !ids.contains("water") && !ids.contains("lc-wood"), "satellite: imagery, no fills");
                Map<String, Object> sat1 = (Map<String, Object>) sources.get("sat");
                T.eq("raster", sat1.get("type"), "satellite source type");
                T.eq(MapLimits.SAT_URL, ((List<Object>) sat1.get("tiles")).get(0), "satellite tiles url (z/y/x)");
                T.ok(MapLimits.SAT_URL.endsWith("/tile/{z}/{y}/{x}"), "USGS tiles are z/y/x");
                T.eq("Imagery: USGS The National Map", sat1.get("attribution"), "satellite credit");
            }
            T.eq("https://tiles.openfreemap.org/planet", ((Map<String, Object>) sources.get("ofm")).get("url"), "tilejson");
            T.ok(!MapStyle.build(t, true).toLowerCase().contains("google"), "never Google");
        }
    }

    @SuppressWarnings("unchecked")
    public static void trailsHighlightSwitchesAndTopoHasExtraShading() {
        for (boolean on : new boolean[]{true, false}) {
            Map<String, Object> st = parse(MapStyle.build(MapStyle.Theme.DARK, on));
            int hi = 0;
            for (Object o : (List<Object>) st.get("layers")) {
                Map<String, Object> l = (Map<String, Object>) o;
                if (((String) l.get("id")).startsWith(MapStyle.HIGHLIGHT_PREFIX)) {
                    hi++;
                    T.eq(on ? "visible" : "none", ((Map<String, Object>) l.get("layout")).get("visibility"), "visibility of " + l.get("id"));
                    if ("line".equals(l.get("type"))) T.ok(((Map<String, Object>) l.get("paint")).containsKey("line-dasharray"), "dashed");
                }
            }
            T.ok(hi >= 3, "trail and dirt layers: " + hi);
        }
        T.ok(MapStyle.build(MapStyle.Theme.TOPO, true).contains("hillshade-ridges"), "topo's second light");
        T.ok(!MapStyle.build(MapStyle.Theme.DARK, true).contains("hillshade-ridges"), "only topo");
        T.eq(MapStyle.Theme.HOLO, MapStyle.forLook("holo"), "look mapping");
        T.eq(MapStyle.Theme.DARK, MapStyle.forLook("jeep"), "default is dark");
    }

    public static void polygonAreaAndContains() {
        GeoPoly r = GeoPoly.rect(29.0, -82.0, 29.1, -81.9);
        // 0.1 deg lat = 6.9 mi; 0.1 deg lon at 29 deg = 6.05 mi
        T.near(41.8, r.areaSqMi(), 1.0, "area of a box in square miles");
        T.ok(r.contains(29.05, -81.95) && !r.contains(29.2, -81.95), "contains");
        GeoPoly c = r.clip(29.0, 29.05, -82.0, -81.9);
        T.near(r.areaSqMi() / 2, c.areaSqMi(), 0.5, "clip halves the box");
        T.ok(r.clip(30, 31, -82, -81) == null, "nothing left outside");
    }

    public static void simplifyKeepsShape() {
        int n = 400;
        double[] la = new double[n], lo = new double[n];
        for (int i = 0; i < n; i++) { double a = 2 * Math.PI * i / n; la[i] = 29 + 0.05 * Math.sin(a); lo[i] = -82 + 0.05 * Math.cos(a); }
        GeoPoly g = new GeoPoly(la, lo), s = g.simplify(15);
        T.ok(s.size() < 120 && s.size() >= 8, "lasso reduced: " + s.size());
        T.near(g.areaSqMi(), s.areaSqMi(), g.areaSqMi() * 0.02, "area kept");
    }

    public static void tileMaths() {
        T.eq(0, MapTiles.tileX(-180, 0), "z0 x");
        T.eq(1, MapTiles.tileX(0.0001, 1), "z1 x east");
        T.near(0.5, MapTiles.worldY(0, 0), 1e-9, "equator is the middle row");
        T.near(-82.0, MapTiles.tileLon(MapTiles.tileX(-82.0, 10), 10), 0.4, "tile west edge");
        T.eq(1L, MapTiles.tilesAt(GeoPoly.rect(29.0, -82.0, 29.001, -81.999), 8), "a speck is one tile");
        // a box that exactly spans a 4x4 block of tiles at z10 (plus the edge tiles it touches)
        double lat0 = MapTiles.tileLat(400, 10), lat1 = MapTiles.tileLat(404, 10), lon0 = MapTiles.tileLon(300, 10), lon1 = MapTiles.tileLon(304, 10);
        double e = 1e-6;
        GeoPoly box = GeoPoly.rect(lat1 + e, lon0 + e, lat0 - e, lon1 - e);
        T.eq(16L, MapTiles.tilesAt(box, 10), "4 x 4 tiles");
        // a diamond in that block touches fewer than the box does, and only what it touches
        double cLat = (lat0 + lat1) / 2, cLon = (lon0 + lon1) / 2, dLat = (lat0 - lat1) / 2 - e, dLon = (lon1 - lon0) / 2 - e;
        GeoPoly diamond = new GeoPoly(new double[]{cLat + dLat, cLat, cLat - dLat, cLat}, new double[]{cLon, cLon + dLon, cLon, cLon - dLon});
        long d = MapTiles.tilesAt(diamond, 10);
        T.ok(d >= 12 && d <= 16, "diamond count " + d);
        T.eq(Long.valueOf(MapTiles.tilesAt(box, 8) + MapTiles.tilesAt(box, 9)), Long.valueOf(MapTiles.tiles(box, 8, 9)), "range sums the zooms");
    }

    public static void smallAreaIsOnePart() {
        GeoPoly a = GeoPoly.rect(29.0, -82.0, 29.3, -81.7);           // about 25 x 20 miles
        MapParts.Plan p = MapParts.plan(a);
        T.eq(1, p.parts.size(), "one part");
        T.ok(p.parts.get(0).vectorTiles <= MapLimits.PART_MAX_TILES && p.vectorTiles() > 100, "tiles " + p.vectorTiles());
        T.ok(p.estMb() > 1 && !p.tooBig, "estimate");
    }

    public static void bigAreaSplitsUnderTheServerLimit() {
        GeoPoly a = GeoPoly.rect(28.0, -83.5, 31.0, -80.0);          // a few hundred miles wide
        MapParts.Plan p = MapParts.plan(a);
        T.ok(p.parts.size() > 1 && !p.tooBig, "split: " + p.parts.size());
        long sum = 0;
        for (MapParts.Part q : p.parts) {
            T.ok(q.vectorTiles <= MapLimits.SERVER_MAX_TILES, "part within 3000 tiles: " + q.vectorTiles);
            T.ok(q.vectorMb() <= MapLimits.SERVER_MAX_MB, "part within 50 MB estimate");
            sum += q.vectorTiles;
        }
        T.ok(sum >= MapTiles.tiles(a, 0, 14), "the parts cover at least the whole area's tiles: " + sum);
        // the clipped parts add up to the area
        double area = 0;
        for (MapParts.Part q : p.parts) area += q.poly.areaSqMi();
        T.near(a.areaSqMi(), area, a.areaSqMi() * 0.01, "parts tile the area");
        T.ok(MapParts.plan(GeoPoly.rect(10, -120, 60, -60), 40).tooBig, "a continent is refused");
    }

    public static void userAgentNamesTheApp() {
        T.eq("JeepDash/1.0.57 (personal offline map)", MapLimits.userAgent("1.0.57"), "ua");
        T.eq("JeepDash/dev (personal offline map)", MapLimits.userAgent(null), "ua fallback");
    }

    public static void driveLogPositionsAreReadBack() {
        String csv = "time_ms,vehicle,rpm,coolant,speed,gps_lat,gps_lon,gps_alt_m,gps_bearing\n"
                + "0,Jeep,800,190.0,0.0,,,,\n"
                + "1000,Jeep,900,191.0,10.0,29.100000,-82.100000,30.0,90.0\n"
                + "2000,Jeep,1500,199.0,25.0,29.100000,-82.099000,31.0,91.0\n"
                + "3000,Jeep,,205.0,30.0,29.100010,-82.098000,32.0,\n";
        T.ok(DrivePositions.hasPositions(csv.split("\n")[0]), "header has positions");
        T.ok(!DrivePositions.hasPositions("time_ms,vehicle,rpm,coolant"), "old log has none");
        DrivePositions.Track t = DrivePositions.parse(csv, Arrays.asList("coolant", "rpm", "nope"));
        T.eq(3, t.size(), "rows without a fix are skipped");
        T.near(29.1, t.lat(0), 1e-9, "lat");
        T.near(-82.099, t.lon(1), 1e-9, "lon");
        T.ok(Double.isNaN(t.bearing(2)) && t.bearing(1) == 91.0, "blank bearing is NaN");
        T.near(205, t.column("coolant")[2], 1e-9, "coolant column");
        T.ok(Double.isNaN(t.column("rpm")[2]), "blank rpm");
        T.ok(t.has("coolant") && !t.has("nope"), "has column");
        DrivePositions.Parser p = new DrivePositions.Parser(Arrays.asList("coolant"));
        p.line("# vehicle=Jeep");
        p.line("time_ms,vehicle,coolant");
        p.line("0,Jeep,190");
        T.ok(!p.hasPositions() && p.track().size() == 0, "old logs give no points");
    }

    public static void gradeFromRecordedAltitude() {
        StringBuilder sb = new StringBuilder("time_ms,gps_lat,gps_lon,gps_alt_m\n");
        for (int i = 0; i < 20; i++)      // 11 m steps north, 0.55 m up each = 5 %
            sb.append(i * 1000).append(',').append(String.format(java.util.Locale.US, "%.6f", 29.0 + i * 11.1 / 111000.0)).append(",-82.0,").append(100 + i * 0.55).append('\n');
        DrivePositions.Track t = DrivePositions.parse(sb.toString(), new ArrayList<String>());
        double[] g = DrivePositions.grade(t);
        T.ok(Double.isNaN(g[1]), "no grade before 40 m");
        T.near(5, g[19], 1.5, "grade settles near 5 %");
    }

    public static void colorBuckets() {
        SegmentColors.Metric c = SegmentColors.Metric.COOLANT;
        T.eq(-1, SegmentColors.bucket(c, Double.NaN), "no reading");
        T.eq(0, SegmentColors.bucket(c, 150), "below range clamps");
        T.eq(SegmentColors.BUCKETS - 1, SegmentColors.bucket(c, 250), "above range clamps");
        T.eq(SegmentColors.BUCKETS / 2, SegmentColors.bucket(c, 200), "middle");
        T.eq(SegmentColors.NO_DATA, SegmentColors.colorFor(c, Double.NaN), "gray for missing");
        T.ok(!SegmentColors.colorFor(c, 185).equals(SegmentColors.colorFor(c, 219)), "cold and hot differ");
        T.eq("#3aa0ff", SegmentColors.rgb(0), "blue end");
        T.eq("#ff3b30", SegmentColors.rgb(1), "red end");
        T.eq("180F", c.legend()[0], "legend low");
        T.eq("220F", c.legend()[2], "legend high");
        T.eq("+15%", SegmentColors.Metric.FUEL_TRIM.legend()[2], "trim legend");
    }

    @SuppressWarnings("unchecked")
    public static void coloredSegmentsGeoJson() {
        String csv = "time_ms,gps_lat,gps_lon,coolant\n0,29.0,-82.0,185\n1000,29.0005,-82.0,186\n2000,29.001,-82.0,215\n3000,29.0015,-82.0,216\n4000,29.002,-82.0,\n5000,29.0025,-82.0,\n"
                + "6000,29.5,-82.0,200\n7000,29.5005,-82.0,200\n";
        DrivePositions.Track t = DrivePositions.parse(csv, Arrays.asList("coolant"));
        Map<String, Object> g = parse(MapGeoJson.segments(t, t.column("coolant"), SegmentColors.Metric.COOLANT));
        List<Object> f = (List<Object>) g.get("features");
        T.ok(f.size() >= 4, "cool, warm, hot, gray runs, then the far part: " + f.size());
        Set<Object> colors = new HashSet<>();
        for (Object o : f) colors.add(((Map<String, Object>) ((Map<String, Object>) o).get("properties")).get("c"));
        T.ok(colors.contains(SegmentColors.NO_DATA), "missing readings are gray");
        // the 55 km jump is not drawn: no feature spans from lat 29.0025 to 29.5
        for (Object o : f)
            for (Object pt : (List<Object>) ((Map<String, Object>) ((Map<String, Object>) o).get("geometry")).get("coordinates")) {
                double lat = (Double) ((List<Object>) pt).get(1);
                T.ok(lat < 29.1 || lat > 29.4, "no segment across the gap");
            }
        T.eq("{\"type\":\"FeatureCollection\",\"features\":[]}", MapGeoJson.line(new double[1], new double[1], 1), "one point is no line");
        T.ok(parse(MapGeoJson.line(new double[]{29, 29.1}, new double[]{-82, -82}, 2)) != null, "line parses");
        T.ok(parse(MapGeoJson.me(29, -82, 45)) != null && parse(MapGeoJson.polygons(Arrays.asList(GeoPoly.rect(1, 1, 2, 2)), 0)) != null, "other geojson parses");
    }

    public static void wayBackAndHeadingText() {
        T.eq("NE 58°", MapGeoJson.compass(58), "heading");
        T.eq("N 0°", MapGeoJson.compass(359.9), "wraps");
        T.eq("--", MapGeoJson.compass(Double.NaN), "none");
        T.eq("2.2 mi", MapGeoJson.miles(3540), "miles");
    }

    public static void tuneLogWithGpsSpeedAppendsPositionColumns() throws Exception {
        java.io.StringWriter out = new java.io.StringWriter();
        java.util.Set<String> tablet = new HashSet<>(Arrays.asList("gps_mph", "gps_accuracy_m", "gps_lat", "gps_lon", "gps_alt_m", "gps_bearing"));
        TuneLog log = new TuneLog(out, LogProfile.byId("cruise"), 0, Catalog::byId, tablet);
        LiveValues v = new LiveValues();
        v.put("rpm", 1800, 1000);
        v.put("gps_lat", 29.5, 1000);
        v.put("gps_lon", -82.25, 1000);
        T.ok(log.row(1000, 1000, v), "row");
        log.flush();
        String[] lines = out.toString().split("\n");
        String header = lines[lines.length - 2], row = lines[lines.length - 1];
        T.ok(header.endsWith(",gps_lat,gps_lon,gps_alt_m,gps_bearing"), "position columns last: " + header);
        T.ok(row.endsWith(",29.5,-82.25,,"), "position values, blanks for the rest: " + row);
        java.io.StringWriter plain = new java.io.StringWriter();
        new TuneLog(plain, LogProfile.byId("cruise"), 0, Catalog::byId, new HashSet<String>(Arrays.asList("gps_mph", "gps_accuracy_m")));
        T.ok(!plain.toString().contains("gps_lat"), "without the position ids nothing changes");
    }

    public static void driveLogCsvKeepsOldColumnsAndAppendsPositions() throws Exception {
        java.io.StringWriter w = new java.io.StringWriter();
        java.util.List<String> ids = new ArrayList<>(Arrays.asList("rpm", "coolant"));
        ids.addAll(Arrays.asList(DrivePositions.IDS));
        DriveLogWriter dl = new DriveLogWriter(w, ids);
        LiveValues v = new LiveValues();
        v.put("rpm", 900, 1000);
        v.put("gps_lat", 29.123456789, 1000);
        v.put("gps_lon", -82.5, 1000);
        v.put("gps_alt_m", 31.5, 1000);
        dl.row(1000, 1000, v);
        dl.flush();
        T.eq("time_ms,vehicle,rpm,coolant,gps_lat,gps_lon,gps_alt_m,gps_bearing,computer\n1000,Jeep,900.0,,29.123456789,-82.5,31.5,,\n", w.toString(), "old columns first, then position, then the engine computer");
        DrivePositions.Track t = DrivePositions.parse(w.toString(), Arrays.asList("rpm"));
        T.eq(1, t.size(), "and it reads back");
        T.near(29.123456789, t.lat(0), 1e-12, "lat survives");
    }

    public static void mapGaugeSurvivesTheLayoutTextAndReadsNoValue() {
        Layout l = new Layout(1280, 800, 40);
        l.add(new GaugeSpec("g1", "rpm", GaugeType.DIAL, 10, 10, 200, 200));
        l.add(new GaugeSpec("g2", GaugeSpec.MAP_NORTH_UP, GaugeType.MAP, 300, 100, 360, 300));
        Layout back = LayoutCodec.decode(LayoutCodec.encode(l), "jeep", 1280, 800);
        GaugeSpec m = back.find("g2");
        T.ok(m != null && m.isMap() && !m.mapHeadingUp(), "map gauge and its mode come back");
        T.eq(new HashSet<>(Arrays.asList("rpm")), back.activeParamIds(), "the map asks the car for nothing");
        T.ok(new GaugeSpec("g3", GaugeSpec.MAP_HEADING_UP, GaugeType.MAP, 0, 0, 100, 100).mapHeadingUp(), "heading up is the default");
    }
}
