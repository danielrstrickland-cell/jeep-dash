package com.strickland.jeepdash.core;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/** Map release 2: presets, satellite, public land paging, saved spots GPX, the vector tile decoder and the offline search. */
public class MapR2Test {
    private static Mvt.FeatureSpec pt(int x, int y, int... tags) {
        return new Mvt.FeatureSpec(Mvt.POINT, tags, new long[]{(1 << 3) | 1, Mvt.Builder.zig(x), Mvt.Builder.zig(y)});
    }

    private static Mvt.FeatureSpec line(int[] tags, int... xy) {
        long[] g = new long[3 + 1 + (xy.length / 2 - 1) * 2];
        int n = 0;
        g[n++] = (1 << 3) | 1;
        g[n++] = Mvt.Builder.zig(xy[0]);
        g[n++] = Mvt.Builder.zig(xy[1]);
        g[n++] = ((xy.length / 2 - 1) << 3) | 2;
        for (int i = 1; i < xy.length / 2; i++) {
            g[n++] = Mvt.Builder.zig(xy[2 * i] - xy[2 * i - 2]);
            g[n++] = Mvt.Builder.zig(xy[2 * i + 1] - xy[2 * i - 1]);
        }
        return new Mvt.FeatureSpec(Mvt.LINE, tags, g);
    }

    private static byte[] gzip(byte[] b) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (GZIPOutputStream g = new GZIPOutputStream(o)) { g.write(b); }
        return o.toByteArray();
    }

    /** A made-up tile at z14 over West Palm Beach: Main Street, a Shell, a house "123" next to Main Street and one next to Oak Ave. */
    private static byte[] sampleTile() {
        Mvt.Builder b = new Mvt.Builder();
        b.layer("transportation_name", Arrays.asList("name", "class"), Arrays.<Object>asList("Main Street", "minor", "Oak Avenue"),
                Arrays.asList(line(new int[]{0, 0, 1, 1}, 0, 1000, 4000, 1000), line(new int[]{0, 2, 1, 1}, 3000, 0, 3000, 4000)));
        b.layer("poi", Arrays.asList("name", "class", "rank"), Arrays.<Object>asList("Shell", "fuel", 5.0),
                Arrays.asList(pt(2000, 1100, 0, 0, 1, 1, 2, 2)));
        b.layer("housenumber", Arrays.asList("housenumber"), Arrays.<Object>asList("123", "77"),
                Arrays.asList(pt(1000, 1200, 0, 0), pt(2900, 3000, 0, 1)));
        b.layer("place", Arrays.asList("name", "class"), Arrays.<Object>asList("Royal Palm Beach", "village"),
                Arrays.asList(pt(500, 500, 0, 0, 1, 1)));
        return b.build();
    }

    public static void mvtDecodesLayersTagsAndGeometry() throws Exception {
        List<Mvt.Layer> l = Mvt.decode(sampleTile());
        T.eq(4, l.size(), "four layers");
        Mvt.Layer tn = l.get(0);
        T.eq("transportation_name", tn.name, "layer name");
        T.eq(4096, tn.extent, "extent");
        Mvt.Feature f = tn.features.get(0);
        T.eq(Mvt.LINE, f.type, "line type");
        T.eq("Main Street", f.str("name"), "tag value");
        T.eq("minor", f.str("class"), "second tag");
        T.ok(Arrays.equals(new int[]{0, 1000, 4000, 1000}, f.parts.get(0)), "line points from deltas");
        T.eq("Oak Avenue", tn.features.get(1).str("name"), "second feature");
        Mvt.Feature shell = l.get(1).features.get(0);
        T.eq("Shell", shell.str("name"), "poi name");
        T.eq("5", shell.str("rank"), "numbers print without .0");
        T.ok(Arrays.equals(new int[]{2000, 1100}, shell.parts.get(0)), "point");
    }

    public static void mvtReadsGzipZlibAndPlain() throws Exception {
        byte[] raw = sampleTile();
        T.eq(4, Mvt.decode(gzip(raw)).size(), "gzip");
        java.util.zip.Deflater d = new java.util.zip.Deflater();
        d.setInput(raw);
        d.finish();
        byte[] buf = new byte[raw.length + 100];
        int n = d.deflate(buf);
        T.eq(4, Mvt.decode(Arrays.copyOf(buf, n)).size(), "zlib");
        T.eq(4, Mvt.decode(raw).size(), "plain");
    }

    public static void mvtPolygonsCloseAndBadDataFails() throws Exception {
        long[] g = {(1 << 3) | 1, Mvt.Builder.zig(10), Mvt.Builder.zig(10), (2 << 3) | 2, Mvt.Builder.zig(20), 0, 0, Mvt.Builder.zig(20), (1 << 3) | 7};
        byte[] t = new Mvt.Builder().layer("park", Arrays.asList("name"), Arrays.<Object>asList("X"),
                Arrays.asList(new Mvt.FeatureSpec(Mvt.POLYGON, new int[]{0, 0}, g))).build();
        int[] ring = Mvt.decode(t).get(0).features.get(0).parts.get(0);
        T.eq(8, ring.length, "ring has 3 points plus the closing one");
        T.eq(ring[0], ring[6], "closed x");
        T.eq(ring[1], ring[7], "closed y");
        boolean threw = false;
        try { Mvt.decode(new byte[]{0x1a, 0x7f, 0x01}); } catch (java.io.IOException e) { threw = true; }
        T.ok(threw, "a cut-off tile is an error, not a crash");
    }

    public static void indexFindsStreetsPoisPlacesAndAddresses() throws Exception {
        List<MapSearch.Entry> e = MapSearch.index(Mvt.decode(sampleTile()), 14, 4430, 6760);
        boolean street = false, shell = false, place = false, a123 = false, a77 = false;
        for (MapSearch.Entry x : e) {
            if (x.kind.equals("street") && x.name.equals("Main Street")) street = true;
            if (x.kind.equals("poi") && x.name.equals("Shell")) { shell = true; T.ok(x.extra.contains("gas"), "fuel POI is found by 'gas'"); }
            if (x.kind.equals("place") && x.name.equals("Royal Palm Beach")) place = true;
            if (x.name.equals("123 Main Street")) a123 = true;
            if (x.name.equals("77 Oak Avenue")) a77 = true;
        }
        T.ok(street && shell && place, "street, poi and place are indexed");
        T.ok(a123, "house 123 takes the nearest street, Main Street");
        T.ok(a77, "house 77 takes Oak Avenue");
        // the tile's own place on the earth: z14 x4430 y6760 is near 26.7N 80.0W? check the math against MapTiles instead
        MapSearch.Entry s = null;
        for (MapSearch.Entry x : e) if (x.name.equals("Shell")) s = x;
        double expLon = MapTiles.tileLon(4430, 14) + (2000 / 4096.0) * (MapTiles.tileLon(4431, 14) - MapTiles.tileLon(4430, 14));
        T.near(expLon, s.lon, 1e-9, "longitude of a tile point");
        double top = MapTiles.tileLat(6760, 14), bot = MapTiles.tileLat(6761, 14);
        T.ok(s.lat < top && s.lat > bot, "latitude lies inside the tile");
    }

    public static void searchTextAndRanking() {
        T.eq("main* st*", MapSearch.match("  Main, St. "), "prefix words");
        T.eq("123* main*", MapSearch.match("123 Main"), "address words");
        T.ok(MapSearch.match("  ") == null && MapSearch.match(null) == null, "empty is no search");
        T.ok(MapSearch.match("x\" OR 1=1 --").equals("x* or* 1* 1*"), "quotes and operators are only words");
        List<MapSearch.Hit> hits = new ArrayList<>();
        hits.add(new MapSearch.Hit("Main Street", "street", "street", 26.80, -80.05, false, null));
        hits.add(new MapSearch.Hit("Main Street", "street", "street", 26.72, -80.05, false, null));
        hits.add(new MapSearch.Hit("Publix", "poi", "grocery", 26.70, -80.05, false, null));
        hits.add(new MapSearch.Hit("Publix", "poi", "grocery", 26.7001, -80.0501, false, null));
        hits.add(new MapSearch.Hit("Publix", "poi", "grocery", 26.90, -80.10, false, null));
        List<MapSearch.Hit> r = MapSearch.rank(hits, 26.7153, -80.0534, 10);
        T.eq(3, r.size(), "one street per name, and two Publix within 100 m are one");
        T.eq("Main Street", r.get(0).name, "nearest first");
        T.near(26.72, r.get(0).lat, 1e-9, "the nearer Main Street is kept");
        T.eq("Publix", r.get(1).name, "then the next nearest");
        T.ok(MapSearch.distanceText(100).equals("330 ft") && MapSearch.distanceText(8046.7).equals("5.0 mi"), "distance text");
        T.ok(MapSearch.distanceOrder("lat", "lon", 26.7, -80.0).contains("lat - 26.700000"), "sql order");
    }

    public static void savedSpotsAreSearchable() {
        Spot a = new Spot("1", "Rim Rock trailhead", 26.8, -80.2);
        a.category = Spot.Category.TRAILHEAD;
        Spot b = new Spot("2", "Cheap gas", 26.7, -80.1);
        b.category = Spot.Category.GAS;
        List<Spot> all = Arrays.asList(a, b);
        T.eq(1, MapSearch.spotHits(all, "rim ro").size(), "name prefix");
        T.eq("2", MapSearch.spotHits(all, "gas").get(0).spotId, "category word");
        T.eq(0, MapSearch.spotHits(all, "zzz").size(), "no match");
        T.ok(MapSearch.spotHits(all, "trail").get(0).saved, "marked saved");
    }

    public static void gpxHasWaypointsAndEscapes() {
        Spot s = new Spot("1", "Bob's <camp> & \"fire\"", 26.71535, -80.05339);
        s.note = "gate code 1234\nbring ice";
        s.category = Spot.Category.CAMP;
        s.timeMs = 1700000000000L;
        String x = Gpx.write(Arrays.asList(s), "Jeep Dash");
        T.ok(x.contains("<wpt lat=\"26.715350\" lon=\"-80.053390\">"), "coordinates");
        T.ok(x.contains("<name>Bob&apos;s &lt;camp&gt; &amp; &quot;fire&quot;</name>"), "escaped name");
        T.ok(x.contains("<desc>gate code 1234\nbring ice</desc>") && x.contains("<type>Camp</type>"), "note and type");
        T.ok(x.contains("<time>2023-11-14T22:13:20Z</time>"), "time");
        T.ok(x.startsWith("<?xml") && x.trim().endsWith("</gpx>"), "wrapped");
        Spot u = new Spot("2", "", 1, 2);
        T.ok(Gpx.write(Arrays.asList(u), "x").contains("<name>Spot 1.0000, 2.0000</name>"), "unnamed spot gets a title");
    }

    public static void presetsCoverTheDrivingRange() {
        MapPresets.Preset dj = MapPresets.DELRAY_JUPITER;
        T.ok(dj.poly().contains(MapPresets.HOME_LAT, MapPresets.HOME_LON), "West Palm Beach is inside Delray to Jupiter");
        T.ok(dj.poly().contains(26.934, -80.094) && dj.poly().contains(26.46, -80.07), "Jupiter and Delray are inside");
        T.ok(dj.poly().contains(26.66, -80.27), "Loxahatchee/Wellington side is inside");
        MapPresets.Preset psl = MapPresets.PORT_ST_LUCIE;
        T.near(36, psl.poly().areaSqMi(), 2.0, "Port St. Lucie box is about 6 x 6 mi");
        T.near(27.27, psl.centerLat(), 1e-6, "psl center lat");
        T.near(-80.35, psl.centerLon(), 1e-6, "psl center lon");
        for (MapPresets.Preset p : MapPresets.all()) {
            MapParts.Plan plan = MapParts.plan(p.poly());
            T.ok(!plan.tooBig && plan.parts.size() >= 1, p.name + " splits into parts the server allows: " + plan.parts.size());
            for (MapParts.Part q : plan.parts) T.ok(q.vectorTiles <= MapLimits.PART_MAX_TILES, p.name + " part under the tile limit");
        }
        T.near(26.7153, MapPresets.HOME_LAT, 1e-9, "home lat");
        T.near(-80.0534, MapPresets.HOME_LON, 1e-9, "home lon");
    }

    public static void satelliteTileMathAndStyle() {
        GeoPoly psl = MapPresets.PORT_ST_LUCIE.poly();
        long z18 = MapTiles.tiles(psl, 0, MapLimits.SAT_MAX_ZOOM);
        T.ok(z18 > 3000 && z18 < 15000, "a 6 x 6 mi box is several thousand imagery tiles to z18: " + z18);
        Map<String, Object> st = MapTest.parse(MapStyle.buildSatelliteDownload());
        T.ok(((Map<?, ?>) st.get("sources")).size() == 1, "the satellite download style has only the imagery source");
        String hybrid = MapStyle.build(MapStyle.Theme.SATELLITE, true);
        T.ok(hybrid.contains("road-minor-ground") && hybrid.contains("road-name") && hybrid.contains("hi-trail"), "roads, names and trails are drawn over the imagery");
        T.ok(!MapStyle.build(MapStyle.Theme.DARK, true).contains("basemap.nationalmap"), "other looks do not carry the imagery source");
    }

    public static void padUsQueryAndPaging() {
        String u = PadUs.queryUrl(PadUs.SERVICES[0], 26.42, -80.32, 26.98, -80.03, 500);
        T.ok(u.contains("/query?where=1%3D1&geometry=-80.320000,26.420000,-80.030000,26.980000&geometryType=esriGeometryEnvelope&inSR=4326"), "envelope is west,south,east,north");
        T.ok(u.contains("outSR=4326") && u.contains("outFields=Unit_Nm,Mang_Name,Pub_Access,Des_Tp") && u.endsWith("&f=geojson"), "fields and format");
        T.ok(u.contains("resultOffset=500&resultRecordCount=" + PadUs.PAGE), "page window");
        T.eq(-1, PadUs.nextOffset(0, 0, false), "empty page ends");
        T.eq(-1, PadUs.nextOffset(0, 120, false), "short page ends");
        T.eq(500, PadUs.nextOffset(0, 500, false), "full page continues");
        T.eq(130, PadUs.nextOffset(0, 130, true), "exceeded transfer limit continues from what was returned");
        T.eq(-1, PadUs.nextOffset(PadUs.PAGE * PadUs.MAX_PAGES, 500, true), "safety stop");
        T.eq("US Forest Service", PadUs.manager("USFS"), "manager code");
        T.eq("Open access", PadUs.access("OA"), "access code");
        T.ok(PadUs.describe("Loxahatchee NWR", "FWS", "OA").contains("Manager: US Fish & Wildlife Service"), "tap text");
        T.eq("Public land\nManager: Unknown\nPublic access: Unknown", PadUs.describe(null, null, null), "missing values say unknown, never invented");
    }

    public static void spotsAndPinsAsGeoJson() {
        Spot s = new Spot("a\"b", "Q \"x\"", 26.7, -80.1);
        String j = MapGeoJson.spots(Arrays.asList(s));
        Map<String, Object> m = MapTest.parse(j);
        T.eq(1, ((List<?>) m.get("features")).size(), "one pin");
        T.ok(MapTest.parse(MapGeoJson.pin(26.7, -80.1, "A\nB")) != null, "pin parses");
    }
}
