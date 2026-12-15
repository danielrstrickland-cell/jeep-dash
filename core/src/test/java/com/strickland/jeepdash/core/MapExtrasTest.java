package com.strickland.jeepdash.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Map batch 4: county aerials (ImageServer box maths, containment, offer), KML/KMZ parsing and clipping, HTML to text, ArcGIS layer discovery and paging. */
public class MapExtrasTest {
    // ---------------- county aerials ----------------

    public static void tileBoxIsTheWebMercatorSquare() {
        double[] w = CountyAerial.bbox(0, 0, 0);
        T.near(-20037508.342789244, w[0], 1e-3, "world west");
        T.near(-20037508.342789244, w[1], 1e-3, "world south");
        T.near(20037508.342789244, w[2], 1e-3, "world east");
        T.near(20037508.342789244, w[3], 1e-3, "world north");
        double[] t = CountyAerial.bbox(1, 1, 0);
        T.near(0, t[0], 1e-6, "z1 x1 y0 west");
        T.near(0, t[1], 1e-6, "south");
        T.near(20037508.342789244, t[3], 1e-3, "north");
        // the tile that holds a point has the point inside its box
        int z = 19, x = MapTiles.tileX(-80.4, z), y = MapTiles.tileY(26.86, z);
        double[] b = CountyAerial.bbox(z, x, y);
        T.ok(CountyAerial.mercX(-80.4) > b[0] && CountyAerial.mercX(-80.4) < b[2], "x inside the tile");
        T.ok(CountyAerial.mercY(26.86) > b[1] && CountyAerial.mercY(26.86) < b[3], "y inside the tile");
        T.near(b[2] - b[0], b[3] - b[1], 1e-6, "square");
        T.near(2 * 20037508.342789244 / (1 << z), b[2] - b[0], 1e-6, "tile size");
    }

    public static void exportUrlIsTheDocumentedImageServerCall() {
        String t = CountyAerial.tileTemplate();
        T.ok(t.startsWith("https://gis.pbcgov.org/image/rest/services/Aerialphotography_2025_Webmercator/ImageServer/exportImage?"), "host and operation");
        T.ok(t.contains("bbox={bbox-epsg-3857}") && t.contains("bboxSR=3857") && t.contains("imageSR=3857") && t.contains("size=256,256")
                && t.contains("format=jpg") && t.contains("bandIds=0,1,2") && t.endsWith("&f=image"), "every documented parameter: " + t);
        String u = CountyAerial.exportUrl(0, 0, 0);
        T.ok(u.contains("bbox=-20037508.342789,-20037508.342789,20037508.342789,20037508.342789"), "world tile box filled in: " + u);
        T.ok(!u.contains("{"), "no token left");
    }

    public static void countyContainment() {
        T.ok(CountyAerial.inCounty(26.7153, -80.0534 - 0.05), "West Palm Beach");
        T.ok(CountyAerial.inCounty(26.865, -80.40), "Corbett");
        T.ok(!CountyAerial.inCounty(27.27, -80.35), "Port St. Lucie is St. Lucie County");
        T.ok(!CountyAerial.inCounty(26.10, -80.15), "Fort Lauderdale is Broward");
        T.ok(!CountyAerial.inCounty(26.70, -79.5), "out at sea");
        T.ok(CountyAerial.inCounty(MapPresets.CORBETT.poly()), "the Corbett box is inside");
        T.ok(!CountyAerial.inCounty(MapPresets.PORT_ST_LUCIE.poly()), "Port St. Lucie box is not");
        T.ok(!CountyAerial.inCounty(GeoPoly.rect(26.9, -80.5, 27.1, -80.4)), "a box over the line is not");
    }

    public static void offerPicksTheDeepestZoomWithinTheTileBudget() {
        CountyAerial.Offer small = CountyAerial.offer(MapPresets.box("h", "Home", "", 26.715, -80.20, 3).poly());
        T.ok(small.ok && small.maxZoom == 20, "a 3 mile box gets zoom 20: " + small.maxZoom);
        T.ok(small.tiles <= CountyAerial.TILE_BUDGET, "within budget");
        CountyAerial.Offer c = CountyAerial.offer(MapPresets.CORBETT.poly());
        T.ok(c.ok && c.maxZoom >= 17 && c.maxZoom < 20, "Corbett box is offered at a lower zoom: " + c.maxZoom);
        T.ok(c.tiles <= CountyAerial.TILE_BUDGET && c.sizeText().length() > 0, "budget " + c.tiles);
        CountyAerial.Offer outside = CountyAerial.offer(MapPresets.PORT_ST_LUCIE.poly());
        T.ok(!outside.ok && outside.why.contains("not inside Palm Beach County"), "outside the county says so: " + outside.why);
        CountyAerial.Offer big = CountyAerial.offer(MapPresets.box("big", "Big", "", 26.65, -80.45, 20).poly());
        T.ok(!big.ok && big.why.contains("too big"), "a 400 sq mi box is too big: " + big.why);
        double prev = 21;
        for (double mi : new double[]{2, 4, 7, 10, 13.5}) {
            CountyAerial.Offer o = CountyAerial.offer(MapPresets.box("x", "x", "", 26.85, -80.40, mi).poly());
            T.ok(o.ok && o.maxZoom <= prev, mi + " mi box zoom " + o.maxZoom);
            prev = o.maxZoom;
        }
    }

    public static void serviceDescriptionCheck() {
        T.eq(null, CountyAerial.checkInfo("{\"name\":\"x\",\"bandCount\":4,\"extent\":{\"xmin\":-9000000}}"), "4 bands is fine");
        T.ok(CountyAerial.checkInfo("{\"bandCount\":1,\"extent\":{}}").contains("1 band"), "one band is not colour");
        T.ok(CountyAerial.checkInfo("{\"error\":{\"code\":404,\"message\":\"Service not found\"}}").contains("404"), "error answer");
        T.ok(CountyAerial.checkInfo("<html>").contains("not an image service"), "a web page");
        T.ok(CountyAerial.checkInfo("").contains("empty"), "empty");
    }

    public static void countyStyleHasTheBoxTokenAndBounds() {
        String s = MapStyle.build(MapStyle.Theme.COUNTY, true, true, true, true, true, true, true, true, 18);
        T.ok(s.contains("{bbox-epsg-3857}") && s.contains("\"id\":\"imagery-county\"") && s.contains("\"maxzoom\":18") && s.contains("\"bounds\":["), "county source");
        T.ok(s.contains("Imagery: Palm Beach County, 2025"), "credit in the source");
        String d = MapStyle.buildCountyDownload(19);
        T.ok(d.contains("\"maxzoom\":19") && d.contains("imagery-county") && !d.contains("ofm"), "download style has only the county source");
        T.ok(!MapStyle.build(MapStyle.Theme.SATELLITE, true).contains("imagery-county"), "the USGS look is unchanged");
        T.ok(MapStyle.build(MapStyle.Theme.DARK, true).contains("fnst-line") && MapStyle.build(MapStyle.Theme.DARK, true).contains("nwi-fill")
                && MapStyle.build(MapStyle.Theme.DARK, true).contains("nhd-line"), "extras layers are in every look");
    }

    // ---------------- KML and KMZ ----------------

    private static final String KML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>FNST</name>"
            + "<Placemark><name>Corbett segment</name><description><![CDATA[<p>Hike &amp; ride</p>]]></description>"
            + "<ExtendedData><Data name=\"Status\"><value>Open</value></Data><SchemaData><SimpleData name=\"Miles\">12.5</SimpleData></SchemaData></ExtendedData>"
            + "<LineString><coordinates>-80.40,26.80,0 -80.40,26.85,0 -80.30,26.85,0 -80.30,26.99,0</coordinates></LineString></Placemark>"
            + "<Placemark><name>Multi</name><MultiGeometry><LineString><coordinates>-81.0,27.0 -81.1,27.1</coordinates></LineString>"
            + "<LineString><coordinates>-80.35,26.82 -80.34,26.83</coordinates></LineString></MultiGeometry></Placemark>"
            + "<Placemark><name>A point</name><Point><coordinates>-80.3,26.8</coordinates></Point></Placemark></Document></kml>";

    private static byte[] kmz(String kml, String entry) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(o)) {
            z.putNextEntry(new ZipEntry("images/icon.png"));
            z.write(new byte[]{1, 2, 3});
            z.closeEntry();
            z.putNextEntry(new ZipEntry(entry));
            z.write(kml.getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        }
        return o.toByteArray();
    }

    public static void kmlLinesNamesAndAttributes() throws IOException {
        List<Kml.Line> l = Kml.parse(KML.getBytes(StandardCharsets.UTF_8));
        T.eq(3, l.size(), "one line, then two from the multi-geometry; the point is not a line");
        T.eq("Corbett segment", l.get(0).name, "name");
        T.eq(4, l.get(0).size(), "four coordinates");
        T.near(-80.40, l.get(0).lon[0], 1e-9, "lon first");
        T.near(26.80, l.get(0).lat[0], 1e-9, "lat second");
        T.eq("Open", l.get(0).props.get("Status"), "ExtendedData Data");
        T.eq("12.5", l.get(0).props.get("Miles"), "SimpleData");
        T.eq("Hike & ride", l.get(0).props.get("description"), "description tags stripped");
        T.eq("Multi", l.get(1).name, "multi-geometry name");
        T.eq("Multi", l.get(2).name, "second part of it");
    }

    public static void kmzIsUnzipped() throws IOException {
        T.eq(3, Kml.parse(kmz(KML, "doc.kml")).size(), "doc.kml inside a KMZ");
        T.eq(3, Kml.parse(kmz(KML, "Florida Trail.kml")).size(), "any .kml inside a KMZ");
        boolean threw = false;
        try { Kml.parse("<html><body>Page</body></html>".getBytes(StandardCharsets.UTF_8)); } catch (IOException e) { threw = e.getMessage().contains("web page"); }
        T.ok(threw, "a web page is refused in plain words");
        threw = false;
        try { Kml.parse(kmz("x", "readme.txt")); } catch (IOException e) { threw = e.getMessage().contains("no KML"); }
        T.ok(threw, "a KMZ without KML");
        threw = false;
        try { Kml.parse("<kml><Placemark><name>x".getBytes(StandardCharsets.UTF_8)); } catch (IOException e) { threw = true; }
        T.ok(threw, "broken XML");
    }

    public static void clippingCutsAtTheBoxEdge() {
        double[] lat = {26.80, 26.85, 26.85, 26.99}, lon = {-80.40, -80.40, -80.30, -80.30};
        List<double[][]> c = Kml.clip(lat, lon, 26.78, -80.53, 26.95, -80.27);
        T.eq(1, c.size(), "one piece");
        double[][] p = c.get(0);
        T.near(26.80, p[0][0], 1e-9, "starts at the first point");
        T.near(26.95, p[0][p[0].length - 1], 1e-9, "cut at the north edge");
        T.near(-80.30, p[1][p[1].length - 1], 1e-9, "on the same meridian");
        // a line that leaves and returns is two pieces; one that never touches is none
        double[] la2 = {26.8, 26.8, 27.2, 27.2, 26.8}, lo2 = {-80.4, -80.3, -80.3, -80.4, -80.4};
        T.eq(2, Kml.clip(la2, lo2, 26.7, -80.5, 26.9, -80.2).size(), "out and back is two pieces");
        T.eq(0, Kml.clip(new double[]{30, 31}, new double[]{-81, -81}, 26.78, -80.53, 26.95, -80.27).size(), "far away");
        // a segment that crosses the whole box without a vertex inside
        List<double[][]> through = Kml.clip(new double[]{26.8, 26.8}, new double[]{-81, -80}, 26.78, -80.53, 26.95, -80.27);
        T.eq(1, through.size(), "crosses");
        T.near(-80.53, through.get(0)[1][0], 1e-9, "enters at the west edge");
        T.near(-80.27, through.get(0)[1][1], 1e-9, "leaves at the east edge");
    }

    public static void featuresAreGeoJsonTaggedAndThinned() throws IOException {
        List<Kml.Line> l = Kml.parse(KML.getBytes(StandardCharsets.UTF_8));
        List<String> f = Kml.features(l, 26.78, -80.53, 26.95, -80.27, MapExtras.TRAIL, 0);
        T.eq(2, f.size(), "the segment and the in-box part of the multi-geometry");
        T.ok(f.get(0).contains("\"_ds\":\"trail\"") && f.get(0).contains("\"name\":\"Corbett segment\"") && f.get(0).contains("\"Status\":\"Open\""), "properties: " + f.get(0));
        T.ok(f.get(0).contains("\"type\":\"LineString\"") && f.get(0).contains("[-80.400000,26.800000]"), "lon,lat order");
        // thinning drops a point on a straight line
        double[] la = {26.80, 26.81, 26.82}, lo = {-80.4, -80.4, -80.4};
        Kml.Line straight = new Kml.Line("s", new java.util.LinkedHashMap<>(), la, lo);
        String g = Kml.features(java.util.Collections.singletonList(straight), 26, -81, 27, -80, "trail", 5).get(0);
        T.eq(2, g.split("\\],\\[").length, "straight line thinned to its two ends: " + g);
        T.ok(Fwc.features("{\"features\":[" + f.get(0) + "]}").size() == 1, "valid for the shared feature splitter");
    }

    // ---------------- HTML pages ----------------

    private static final String PAGE = "<html><head><title>J.W. Corbett WMA &amp; more</title><script>var x=1;</script></head><body><nav>Menu</nav>"
            + "<main><h1>Corbett</h1><p>Open daily.<br>Bring water &mdash; and a map.</p><ul><li>Hiking</li><li>Birding &#38; wildlife</li></ul>"
            + "<a href=\"/hunting/files/brochures/corbett-wma-brochure.pdf\">J.W. Corbett WMA brochure</a>"
            + "<a href='other.pdf'>Other area</a><a href=\"#top\">Top</a></main><footer>Copyright</footer></body></html>";

    public static void htmlToReadableText() {
        String t = HtmlText.toText(PAGE);
        T.ok(t.startsWith("Corbett\n\nOpen daily.\nBring water - and a map."), "headings and breaks: " + t);
        T.ok(t.contains("Hiking\nBirding & wildlife"), "list items on lines, entities decoded: " + t);
        T.ok(!t.contains("Menu") && !t.contains("var x") && !t.contains("Copyright"), "menu, script and footer dropped: " + t);
        T.eq("J.W. Corbett WMA & more", HtmlText.title(PAGE), "title");
        T.eq("a\n\nb", HtmlText.toText("<p>a</p>\n\n\n<div>   b</div>"), "blank lines collapse");
    }

    public static void brochureLinkIsFoundAndMadeAbsolute() {
        T.eq("https://myfwc.com/hunting/files/brochures/corbett-wma-brochure.pdf", HtmlText.pdfLink(PAGE, "https://myfwc.com/hunting/wma-brochures/", "corbett"), "Corbett brochure");
        T.eq(null, HtmlText.pdfLink(PAGE, "https://myfwc.com/hunting/wma-brochures/", "ocala"), "none for another area");
        T.eq("https://myfwc.com/hunting/wma-brochures/other.pdf", HtmlText.absolute("https://myfwc.com/hunting/wma-brochures/", "other.pdf"), "relative to the page");
        T.eq("https://example.org/x.pdf", HtmlText.absolute("https://myfwc.com/a/", "https://example.org/x.pdf"), "absolute stays");
        T.eq(2, HtmlText.links(PAGE, "https://myfwc.com/x/").size(), "the # link is skipped");
    }

    // ---------------- ArcGIS layers, paging, tap text ----------------

    private static final String SERVICE = "{\"currentVersion\":10.9,\"layers\":[{\"id\":0,\"name\":\"NHD Point Events\",\"parentLayerId\":-1,\"subLayerIds\":null},"
            + "{\"id\":4,\"name\":\"NHDFlowline - Medium Scale\",\"parentLayerId\":-1,\"subLayerIds\":null},"
            + "{\"id\":6,\"name\":\"NHDFlowline - Large Scale\",\"parentLayerId\":-1,\"subLayerIds\":null},"
            + "{\"id\":9,\"name\":\"NHDWaterbody - Large Scale\",\"parentLayerId\":-1,\"subLayerIds\":null},"
            + "{\"id\":12,\"name\":\"Flowline group\",\"parentLayerId\":-1,\"subLayerIds\":[4,6]}],\"tables\":[]}";

    public static void layersAreFoundByName() {
        T.eq(6, MapExtras.pickLayer(SERVICE, "flowline"), "the large-scale plain layer wins");
        T.eq(9, MapExtras.pickLayer(SERVICE, "waterbody"), "waterbody");
        T.eq(-1, MapExtras.pickLayer(SERVICE, "wetlands"), "none");
        T.eq(-1, MapExtras.pickLayer(null, "x"), "null");
        T.eq(2, MapExtras.pickLayer("{\"layers\":[{\"id\":1,\"name\":\"Riparian\"},{\"id\":2,\"name\":\"Wetlands\"}]}", "wetlands"), "the Wetlands layer");
    }

    public static void queryAndPaging() {
        String u = MapExtras.queryUrl("https://x/MapServer/2", 26.78, -80.53, 26.95, -80.27, 2000, MapExtras.WETLAND_FIELDS);
        T.ok(u.startsWith("https://x/MapServer/2/query?"), "layer query");
        T.ok(u.contains("geometry=-80.530000,26.780000,-80.270000,26.950000") && u.contains("inSR=4326") && u.contains("outSR=4326"), "box west,south,east,north: " + u);
        T.ok(u.contains("resultOffset=2000") && u.contains("resultRecordCount=1000") && u.contains("orderByFields=OBJECTID") && u.endsWith("&f=geojson"), "paging and format");
        T.ok(u.contains("outFields=ATTRIBUTE,WETLAND_TYPE,ACRES") && u.contains("maxAllowableOffset="), "fields and thinning");
        T.eq(-1, MapExtras.nextOffset(0, 0, true), "empty page ends it");
        T.eq(-1, MapExtras.nextOffset(0, 400, false), "short page ends it");
        T.eq(1000, MapExtras.nextOffset(0, 1000, false), "a full page goes on");
        T.eq(400, MapExtras.nextOffset(0, 400, true), "the service says there is more");
        T.eq(-1, MapExtras.nextOffset(79000, 1000, true), "page cap");
    }

    public static void tapTextsAreInPlainWords() {
        java.util.Map<String, String> w = new java.util.HashMap<>();
        w.put("WETLAND_TYPE", "Freshwater Forested/Shrub Wetland");
        w.put("ATTRIBUTE", "PFO1A");
        w.put("ACRES", "12.3456");
        String t = MapExtras.describeWetland(w::get);
        T.ok(t.contains("Type: Freshwater Forested/Shrub Wetland") && t.contains("PFO1A (Palustrine (freshwater marsh, swamp or pond), forested)") && t.contains("Size: 12 acres")
                && t.contains("public domain"), t);
        java.util.Map<String, String> n = new java.util.HashMap<>();
        n.put("gnis_name", "Hillsboro Canal");
        n.put("ftype", "Canal/Ditch");
        n.put("lengthkm", "10");
        String x = MapExtras.describeWater(n::get);
        T.ok(x.startsWith("Hillsboro Canal") && x.contains("Type: Canal/Ditch") && x.contains("Length: 6.21 mi"), x);
        java.util.Map<String, String> r = new java.util.HashMap<>();
        r.put("name", "Corbett segment");
        r.put("Status", "Open");
        String f = MapExtras.describeTrail(r::get, "2026-12-15");
        T.ok(f.startsWith("Florida National Scenic Trail\nSegment: Corbett segment\nStatus: Open") && f.contains("fetched 2026-12-15") && f.contains("US Forest Service"), f);
        T.ok(MapExtras.infoHeader("T", "u", "2026-12-15").contains("Rules change: check FWC's current regulations before you go."), "rules line");
        T.ok(MapExtras.touchesCorbett(26.7, -80.4, 26.8, -80.3) && !MapExtras.touchesCorbett(27.2, -80.4, 27.3, -80.3), "touches Corbett");
        T.ok(MapExtras.inFlorida(26, -81, 27, -80) && !MapExtras.inFlorida(40, -75, 41, -74), "Florida box");
    }

    public static void newLayersAreInThePlanInOrder() {
        List<MapDl.Layer> l = MapDl.plan(true, true, true, true, true, true, true, true, true);
        T.eq(MapDl.Layer.SEARCH, l.get(l.size() - 1), "search index last");
        T.ok(l.indexOf(MapDl.Layer.COUNTY) > l.indexOf(MapDl.Layer.SATELLITE) && l.indexOf(MapDl.Layer.INFO) > l.indexOf(MapDl.Layer.TRAIL), "order");
        T.eq(MapDl.Layer.COUNTY, MapDl.Layer.byKey("county"), "key lookup");
        T.eq(MapDl.Layer.WETLANDS, MapDl.Layer.byKey("wetlands"), "key lookup");
        T.eq(4, MapDl.plan(false, false, false, false).size(), "the old plan is unchanged");
        T.ok(MapDl.line(MapDl.Layer.TRAIL, MapDl.State.FAILED, 0, 0, 0, -1, "server said 403 (refused)", "").equals("Florida Trail: Failed: server said 403 (refused)"), "line wording");
    }

    public static void imageryLineSaysWhichPhotos() {
        T.near(0.53, MapDl.metresPerPixel(18, 26.7), 0.01, "zoom 18 at West Palm Beach");
        String cty = MapDl.imagery(MapDl.State.DONE, 19, MapDl.State.DONE, 18, 26.87);
        T.ok(cty.contains("county 2025, zoom 19") && cty.contains("27 cm") && cty.contains("sharpest"), cty);
        String usgs = MapDl.imagery(null, 0, MapDl.State.DONE, 18, 26.7);
        T.ok(usgs.contains("USGS satellite, zoom 18") && usgs.contains("no county photos"), usgs);
        String part = MapDl.imagery(MapDl.State.RUNNING, 20, MapDl.State.DONE, 18, 26.7);
        T.ok(part.contains("USGS") && part.contains("county 2025 photos: not finished"), part);
        T.ok(MapDl.imagery(null, 0, null, 18, 26.7).contains("none, map only"), "map only");
    }
}
