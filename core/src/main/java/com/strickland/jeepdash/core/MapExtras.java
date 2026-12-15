package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * The extra map layers for a downloaded area (made for J.W. Corbett WMA, usable anywhere the data exists), with no Android: every service
 * address in the one list below, ArcGIS layer discovery, the bbox query and its paging, the wetland and water descriptions shown on a tap, the
 * FWC page list, and the line that says rules change. The data is fetched once per area and stored; drawing it needs no connection.
 *
 * <p>Nothing here was checked against the live services from the build machine (government hosts are blocked there); every address is the
 * agency's documented one and the app shows the reason when one does not answer.
 */
public final class MapExtras {
    private MapExtras() { }

    public static final String TRAIL = "trail", WETLANDS = "wet", WATER = "water", INFO = "info";

    /** Florida National Scenic Trail: the US Forest Service's official KMZ (federal data). */
    public static final String TRAIL_URL = "https://www.fs.usda.gov/media/270340";
    public static final String TRAIL_ATTRIBUTION = "Florida National Scenic Trail: US Forest Service";
    /** USFWS National Wetlands Inventory (public domain): map service roots tried in order; the layer called "Wetlands" is found from the service's own list. */
    public static final String[] WETLAND_SERVICES = {
            "https://fwsprimary.wim.usgs.gov/server/rest/services/Wetlands/MapServer",
            "https://www.fws.gov/wetlandsmapservice/rest/services/Wetlands/MapServer"};
    public static final String WETLAND_ATTRIBUTION = "Wetlands: US Fish & Wildlife Service, National Wetlands Inventory";
    /** USGS National Hydrography Dataset (public domain): the large-scale flowlines and waterbodies (found by name in the service's list). */
    public static final String[] NHD_SERVICES = {"https://hydro.nationalmap.gov/arcgis/rest/services/nhd/MapServer"};
    public static final String WATER_ATTRIBUTION = "Water lines: USGS National Hydrography Dataset";

    /** FWC's J.W. Corbett pages kept as text, and the page that lists the WMA brochures. */
    public static final String[][] FWC_PAGES = {
            {"J.W. Corbett WMA", "https://myfwc.com/recreation/lead/j-w-corbett/"},
            {"Planning your visit", "https://myfwc.com/recreation/lead/j-w-corbett/planning-your-visit/"},
            {"Things to do", "https://myfwc.com/recreation/lead/j-w-corbett/things-to-do/"}};
    public static final String BROCHURES_URL = "https://myfwc.com/hunting/wma-brochures/";
    public static final String BROCHURE_WORD = "corbett";
    public static final String INFO_ATTRIBUTION = "Area information: Florida Fish and Wildlife Conservation Commission (FWC)";
    public static final String RULES_LINE = "Rules change: check FWC's current regulations before you go.";

    public static final int PAGE = 1000, MAX_PAGES = 80;
    /** The biggest area the wetland and water downloads accept (sq mi): a few tens of thousands of shapes. */
    public static final double MAX_SQMI = 250;
    /** Lines and shapes are thinned to this many metres on the way in. */
    public static final double THIN_M = 3;

    /** The Florida box the trail applies to: south, west, north, east. */
    public static boolean inFlorida(double south, double west, double north, double east) {
        return north >= 24.4 && south <= 31.1 && east >= -87.7 && west <= -79.9;
    }

    /** True when a box (south, west, north, east) touches the J.W. Corbett box, so its area information is offered. */
    public static boolean touchesCorbett(double south, double west, double north, double east) {
        MapPresets.Preset c = MapPresets.CORBETT;
        return south <= c.north && north >= c.south && west <= c.east && east >= c.west;
    }

    // ---------------- ArcGIS layers by name ----------------

    /**
     * The id of the layer in an ArcGIS MapServer's {@code ?f=json} answer whose name has every word (case-insensitive), preferring a plain
     * layer over a group and, between several, the one whose name has the word "large" ("NHDFlowline - Large Scale"); -1 when none.
     */
    public static int pickLayer(String serviceJson, String... words) {
        if (serviceJson == null) return -1;
        int k = serviceJson.indexOf("\"layers\"");
        if (k < 0) return -1;
        List<String> objs = Fwc.features("{\"features\":" + serviceJson.substring(serviceJson.indexOf('[', k)) + "}");
        int best = -1, bestScore = -1;
        for (String o : objs) {
            String name = stringField(o, "name");
            Integer id = intField(o, "id");
            if (name == null || id == null) continue;
            String ln = name.toLowerCase(Locale.US);
            boolean all = true;
            for (String w : words) if (!ln.contains(w.toLowerCase(Locale.US))) all = false;
            if (!all) continue;
            int score = 1;
            if (ln.contains("large")) score += 2;
            if (words.length > 0 && ln.trim().equals(words[0].toLowerCase(Locale.US))) score += 4;
            if (!o.replace(" ", "").contains("\"subLayerIds\":[")) score += 1;
            if (score > bestScore) { bestScore = score; best = id; }
        }
        return best;
    }

    static String stringField(String obj, String key) {
        int i = obj.indexOf("\"" + key + "\"");
        if (i < 0) return null;
        i = obj.indexOf(':', i) + 1;
        while (i < obj.length() && obj.charAt(i) == ' ') i++;
        if (i >= obj.length() || obj.charAt(i) != '"') return null;
        StringBuilder b = new StringBuilder();
        for (i++; i < obj.length() && obj.charAt(i) != '"'; i++) {
            if (obj.charAt(i) == '\\' && i + 1 < obj.length()) i++;
            b.append(obj.charAt(i));
        }
        return b.toString();
    }

    static Integer intField(String obj, String key) {
        int i = obj.indexOf("\"" + key + "\"");
        if (i < 0) return null;
        i = obj.indexOf(':', i) + 1;
        while (i < obj.length() && obj.charAt(i) == ' ') i++;
        int j = i;
        while (j < obj.length() && Character.isDigit(obj.charAt(j))) j++;
        try { return j > i ? Integer.valueOf(obj.substring(i, j)) : null; } catch (NumberFormatException e) { return null; }
    }

    /** The service description address ({@code root?f=json}) that lists its layers. */
    public static String listUrl(String root) { return root + "?f=json"; }

    /** Query address for a layer, a bbox (south, west, north, east) and a page: GeoJSON, WGS 84, thinned to about THIN_M metres, ordered for paging. */
    public static String queryUrl(String layerUrl, double south, double west, double north, double east, int offset, String outFields) {
        String env = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", west, south, east, north);
        double tol = THIN_M / 111_000.0;
        return layerUrl + "/query?where=1%3D1&geometry=" + env + "&geometryType=esriGeometryEnvelope&inSR=4326&spatialRel=esriSpatialRelIntersects"
                + "&outSR=4326&outFields=" + outFields + "&returnGeometry=true&geometryPrecision=6&maxAllowableOffset=" + String.format(Locale.US, "%.7f", tol)
                + "&orderByFields=OBJECTID&resultOffset=" + offset + "&resultRecordCount=" + PAGE + "&f=geojson";
    }

    /** Offset of the next page, or -1 when this was the last (same rule as the FWC pages, with this class's page size and cap). */
    public static int nextOffset(int offset, int returned, boolean exceeded) {
        if (returned <= 0) return -1;
        if (!exceeded && returned < PAGE) return -1;
        int next = offset + returned;
        return next / PAGE >= MAX_PAGES ? -1 : next;
    }

    public static final String WETLAND_FIELDS = "ATTRIBUTE,WETLAND_TYPE,ACRES";

    // ---------------- what a tap says ----------------

    /** First attribute found under any of these names, ignoring case. */
    public static String pick(Function<String, String> value, String... names) {
        for (String n : names) {
            for (String v : new String[]{n, n.toLowerCase(Locale.US), n.toUpperCase(Locale.US)}) {
                String x = value.apply(v);
                if (x != null && !x.trim().isEmpty() && !x.equals("null")) return x.trim();
            }
        }
        return null;
    }

    /** The wetland class from a Cowardin code's first letters ("PFO1A" is forested wetland), in plain words. */
    public static String cowardin(String code) {
        if (code == null || code.isEmpty()) return null;
        String c = code.toUpperCase(Locale.US);
        String system;
        switch (c.charAt(0)) {
            case 'P': system = "Palustrine (freshwater marsh, swamp or pond)"; break;
            case 'L': system = "Lacustrine (lake)"; break;
            case 'R': system = "Riverine (river or canal)"; break;
            case 'E': system = "Estuarine (tidal, brackish)"; break;
            case 'M': system = "Marine (open ocean)"; break;
            default: return null;
        }
        String cls = "";
        if (c.startsWith("PFO") || c.startsWith("EFO")) cls = ", forested";
        else if (c.startsWith("PSS") || c.startsWith("ESS")) cls = ", scrub-shrub";
        else if (c.startsWith("PEM") || c.startsWith("EEM")) cls = ", emergent (marsh)";
        else if (c.startsWith("PUB") || c.startsWith("PAB")) cls = ", pond with a bottom of mud or plants";
        return system + cls;
    }

    public static String describeWetland(Function<String, String> value) {
        StringBuilder b = new StringBuilder("Wetland");
        String type = pick(value, "WETLAND_TYPE"), code = pick(value, "ATTRIBUTE"), acres = pick(value, "ACRES");
        if (type != null) b.append('\n').append("Type: ").append(type);
        if (code != null) {
            b.append('\n').append("Code: ").append(code);
            String w = cowardin(code);
            if (w != null) b.append(" (").append(w).append(')');
        }
        if (acres != null) b.append('\n').append("Size: ").append(trimNumber(acres)).append(" acres");
        b.append("\n\nSource: US Fish & Wildlife Service, National Wetlands Inventory (public domain). It is a mapping survey from photos, not a field check: the ground can differ.");
        return b.toString();
    }

    public static String describeWater(Function<String, String> value) {
        String name = pick(value, "GNIS_NAME", "gnis_name"), type = pick(value, "FTYPE", "ftype"), km = pick(value, "LENGTHKM", "lengthkm"),
                sqkm = pick(value, "AREASQKM", "areasqkm"), code = pick(value, "FCODE", "fcode");
        StringBuilder b = new StringBuilder(name == null ? "Water" : name);
        if (type != null) b.append('\n').append("Type: ").append(type.matches("\\d+") ? "code " + type : type);
        if (code != null && type == null) b.append('\n').append("Feature code: ").append(code);
        if (km != null) b.append('\n').append("Length: ").append(String.format(Locale.US, "%.2f mi", parse(km) * 0.621371));
        if (sqkm != null) b.append('\n').append("Area: ").append(String.format(Locale.US, "%.1f acres", parse(sqkm) * 247.105));
        b.append("\n\nSource: USGS National Hydrography Dataset (public domain). Water levels change; canals and ditches may be dry or private.");
        return b.toString();
    }

    public static String describeTrail(Function<String, String> value, String fetched) {
        String name = pick(value, "name");
        StringBuilder b = new StringBuilder("Florida National Scenic Trail");
        if (name != null && !name.equalsIgnoreCase("Florida National Scenic Trail")) b.append('\n').append("Segment: ").append(name);
        for (String[] f : new String[][]{{"Status", "Status"}, {"Type", "Type"}, {"Surface", "Surface"}, {"Manager", "Manager"}, {"Owner", "Owner"}, {"Miles", "Miles"}, {"Length", "Length"}}) {
            String v = pick(value, f[0]);
            if (v != null) b.append('\n').append(f[1]).append(": ").append(v);
        }
        String d = pick(value, "description");
        if (d != null) b.append('\n').append(d.length() > 400 ? d.substring(0, 400) + "..." : d);
        b.append("\n\nSource: US Forest Service, official Florida National Scenic Trail data (federal)");
        if (fetched != null && !fetched.isEmpty()) b.append(", fetched ").append(fetched);
        b.append(". The trail is closed in places and re-routed often: check the Florida Trail Association's notices (floridatrail.org) before you hike or drive to it.");
        return b.toString();
    }

    private static double parse(String s) {
        try { return Double.parseDouble(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    private static String trimNumber(String s) {
        double v = parse(s);
        return v == 0 ? s : v >= 10 ? String.format(Locale.US, "%.0f", v) : String.format(Locale.US, "%.2f", v);
    }

    // ---------------- area information (FWC pages) ----------------

    /** The stored text of one FWC page as shown offline: its title, the page's address, the date downloaded, then the text. */
    public static String infoHeader(String title, String url, String date) {
        return title + "\n" + url + "\nDownloaded " + date + "\n" + RULES_LINE + "\n\n";
    }

    /** What the Area info screen opens with: every page's header and a closing credit and the rules line. */
    public static List<String> infoPageList() {
        List<String> l = new ArrayList<>();
        for (String[] p : FWC_PAGES) l.add(p[0]);
        return l;
    }
}
