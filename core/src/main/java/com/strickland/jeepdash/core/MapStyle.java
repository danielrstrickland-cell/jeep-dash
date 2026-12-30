package com.strickland.jeepdash.core;

import java.util.Locale;

/**
 * The map's style (MapLibre style spec v8) written in code, one per look: dark (Jeep Center), Holo, XP (light), 80s retro and
 * Topo + terrain. Everything the OpenMapTiles schema carries is drawn: land cover and use, parks, terrain shading, water and
 * waterways, building footprints and outlines, every road class with bridges and tunnels, track and path dashes, the housenumber
 * layer, place, water, park and peak names, POI names, road names along their lines. Trails and dirt roads get an orange dashed
 * highlight on top (layers whose id starts with "hi-", switched on and off by the Overlays chip). The moving layers (colored drive, way
 * back dots, the Jeep, the download area) are GeoJSON sources the app fills.
 *
 * Tiles: OpenFreeMap vectors (schema layers transportation, transportation_name, building, housenumber, poi, place, water,
 * waterway, landuse, landcover, park, boundary, aeroway, water_name, mountain_peak) overzoomed from 14, and Terrarium elevation
 * tiles for the shading. No Google. The schema has no "tracktype", so dashes follow class, surface and mtb_scale.
 */
public final class MapStyle {
    private MapStyle() { }

    public enum Theme { DARK, HOLO, XP, RETRO, TOPO, SATELLITE, COUNTY }

    public static final String SRC_VECTOR = "ofm", SRC_DEM = "dem", SRC_DRIVE = "drive", SRC_BACK = "wayback", SRC_ME = "me", SRC_AREA = "area",
            SRC_SAT = "sat", SRC_PUBLIC = "public", SRC_SPOTS = "spots", SRC_PIN = "pin", SRC_ROUTE = "route", SRC_WMA = "wma", SRC_CONTOURS = "contours",
            SRC_COUNTY = "county", SRC_TRAIL = "trail", SRC_WET = "wet", SRC_NHD = "nhd", SRC_CORBETT = "corbett",
            SRC_COMMUTE_ALT = "commute-alt", SRC_COMMUTE_LAB = "commute-lab", SRC_OFFROAD = "offroad";
    /** Layer id prefixes the Overlays chips switch: FWC wildlife area data and contour lines. */
    public static final String WMA_PREFIX = "wma-", CONTOUR_PREFIX = "ct-";
    /** Layer id prefixes the Corbett extras chips switch: Florida National Scenic Trail, National Wetlands Inventory, National Hydrography water lines. */
    public static final String TRAIL_PREFIX = "fnst-", WET_PREFIX = "nwi-", NHD_PREFIX = "nhd-";
    /** Layer id prefix of the bundled "Corbett (FWC map)" overlay, see {@link CorbettMap}. */
    public static final String CORBETT_PREFIX = "cb-";
    /** Where the Florida Trail's orange-red and the wetlands' teal come from, for the tap code. */
    public static final String TRAIL_COLOR = "#ff4a1c";
    public static final String HATCH_IMAGE = "hatch-green", PUBLIC_PREFIX = "pub-";
    public static final String ARROW_IMAGE = "jeep-arrow";
    /** The route line's purple. */
    public static final String ROUTE_COLOR = "#a855f7";
    public static final String HIGHLIGHT_PREFIX = "hi-";
    /** Source-layer names this style reads (also what the tests hold it to). */
    public static final String[] SOURCE_LAYERS = {"transportation", "transportation_name", "building", "housenumber", "poi", "place", "water",
            "waterway", "landuse", "landcover", "park", "boundary", "aeroway", "water_name", "mountain_peak", "aerodrome_label"};

    private static final String REG = "[\"Noto Sans Regular\"]", BOLD = "[\"Noto Sans Bold\"]", ITALIC = "[\"Noto Sans Italic\"]";

    /** The dash look names the app uses, to the map look that goes with it. */
    public static Theme forLook(String look) {
        if (look == null) return Theme.DARK;
        switch (look.toLowerCase(Locale.US)) {
            case "xp": return Theme.XP;
            case "retro": return Theme.RETRO;
            case "holo": return Theme.HOLO;
            default: return Theme.DARK;
        }
    }

    // ---------------- colours ----------------

    private static final class P {
        String bg, water, waterLine, wood, grass, farm, wetland, sand, rock, ice, resid, comm, indus, other, parkFill, parkLine,
                bldgFill, bldgLine, boundary, motorway, trunk, primary, secondary, tertiary, minor, service, casing, trackBase, trail,
                rail, label, halo, labelWater, labelPark, poi, shade, shadeHi, shadeAccent, backCasing, hnum;
        double shadeExag, landAlpha = 1;
        boolean topo, sat;
    }

    private static P palette(Theme t) {
        P p = new P();
        p.backCasing = "rgba(0,0,0,0.6)";
        switch (t) {
            case HOLO:
                p.bg = "#02080d"; p.water = "#06202e"; p.waterLine = "#0e5470"; p.wood = "#04130f"; p.grass = "#05140f"; p.farm = "#061510";
                p.wetland = "#06201e"; p.sand = "#12170f"; p.rock = "#0b1318"; p.ice = "#0e1c26"; p.resid = "#040d13"; p.comm = "#071822";
                p.indus = "#0a121a"; p.other = "#061610"; p.parkFill = "#06261a"; p.parkLine = "#1f8f63"; p.bldgFill = "#07161f"; p.bldgLine = "#0e4a62";
                p.boundary = "#2f7f99"; p.motorway = "#29d3ff"; p.trunk = "#29d3ff"; p.primary = "#1fb6e0"; p.secondary = "#178fb3"; p.tertiary = "#12708c";
                p.minor = "#0f566c"; p.service = "#0b3f50"; p.casing = "#02080d"; p.trackBase = "#1d6a80"; p.trail = "#ff9d2e"; p.rail = "#1a4a5a";
                p.label = "#bfefff"; p.halo = "#02080d"; p.labelWater = "#52b6e6"; p.labelPark = "#4fd9a0"; p.poi = "#5ae0ff"; p.hnum = "#7fc8e0";
                p.shade = "#000000"; p.shadeHi = "#1b5a74"; p.shadeAccent = "#000000"; p.shadeExag = 0.45;
                break;
            case XP:
                p.bg = "#e9ecdf"; p.water = "#a9c9e8"; p.waterLine = "#86b0da"; p.wood = "#cddcb4"; p.grass = "#dbe6c3"; p.farm = "#e6e8cf";
                p.wetland = "#cfe0c8"; p.sand = "#eee6c4"; p.rock = "#dcdad2"; p.ice = "#f4f8fb"; p.resid = "#e4e2d8"; p.comm = "#e8dccb";
                p.indus = "#dcd8d0"; p.other = "#d4e2bd"; p.parkFill = "#bfdca8"; p.parkLine = "#6aa84f"; p.bldgFill = "#d9d5c8"; p.bldgLine = "#b9b3a3";
                p.boundary = "#8a8aa8"; p.motorway = "#f5a742"; p.trunk = "#f7bb5e"; p.primary = "#f9d27d"; p.secondary = "#fff3c4"; p.tertiary = "#ffffff";
                p.minor = "#ffffff"; p.service = "#fbfaf5"; p.casing = "#b4ae9c"; p.trackBase = "#a07040"; p.trail = "#d9480f"; p.rail = "#9a9a9a";
                p.label = "#35332e"; p.halo = "rgba(255,255,255,0.85)"; p.labelWater = "#3a6ea5"; p.labelPark = "#3f7a2c"; p.poi = "#8a5a00"; p.hnum = "#6b675c";
                p.shade = "#5f5e4b"; p.shadeHi = "#ffffff"; p.shadeAccent = "#8a8670"; p.shadeExag = 0.5; p.backCasing = "rgba(0,0,0,0.55)";
                break;
            case RETRO:
                p.bg = "#0b0017"; p.water = "#1b0b3a"; p.waterLine = "#7b2cff"; p.wood = "#10062a"; p.grass = "#0f0624"; p.farm = "#0d0520";
                p.wetland = "#150a33"; p.sand = "#1a0b2a"; p.rock = "#140a28"; p.ice = "#1f1040"; p.resid = "#0d0520"; p.comm = "#16082e";
                p.indus = "#120826"; p.other = "#0f0626"; p.parkFill = "#0f1f3a"; p.parkLine = "#00f0b0"; p.bldgFill = "#160a30"; p.bldgLine = "#ff2bd6";
                p.boundary = "#b06cff"; p.motorway = "#ff2bd6"; p.trunk = "#ff2bd6"; p.primary = "#ff6ad5"; p.secondary = "#00f0ff"; p.tertiary = "#00c8e0";
                p.minor = "#8a5cff"; p.service = "#5a3fb0"; p.casing = "#0b0017"; p.trackBase = "#b36b00"; p.trail = "#ffe600"; p.rail = "#4a2f8a";
                p.label = "#fff3a8"; p.halo = "#0b0017"; p.labelWater = "#7bd8ff"; p.labelPark = "#00f0b0"; p.poi = "#00f0ff"; p.hnum = "#c9a0ff";
                p.shade = "#12002a"; p.shadeHi = "#5a2cff"; p.shadeAccent = "#12002a"; p.shadeExag = 0.35;
                break;
            case SATELLITE: case COUNTY:   // roads, names and trails drawn over the imagery (a hybrid): bright lines with dark casing, white labels
                p.sat = true;
                p.bg = "#101418"; p.water = "#14304f"; p.waterLine = "#7fc3ff"; p.bldgFill = "#000000"; p.bldgLine = "#ffffff"; p.boundary = "#ffffff";
                p.motorway = "#ffb347"; p.trunk = "#ffd27a"; p.primary = "#ffe29a"; p.secondary = "#ffffff"; p.tertiary = "#f2f4f8"; p.minor = "#e4e8f0";
                p.service = "#cfd5e0"; p.casing = "#101418"; p.trackBase = "#f0c27a"; p.trail = "#ff8a1e"; p.rail = "#d0d0d0";
                p.label = "#ffffff"; p.halo = "#0a0d12"; p.labelWater = "#a8d8ff"; p.labelPark = "#9be8b8"; p.poi = "#ffd27a"; p.hnum = "#e6ebf5";
                p.parkLine = "#7be0a0"; p.shade = "#000000"; p.shadeHi = "#ffffff"; p.shadeAccent = "#000000"; p.shadeExag = 0;
                break;
            case TOPO:
                p.topo = true;
                p.bg = "#efe9d8"; p.water = "#a8d0f0"; p.waterLine = "#6fa8d8"; p.wood = "#bcd7a0"; p.grass = "#d6e6b4"; p.farm = "#e9ecc8";
                p.wetland = "#c3dcc0"; p.sand = "#f0e3b8"; p.rock = "#d9d2c4"; p.ice = "#f4f8fb"; p.resid = "#ece3d0"; p.comm = "#ebd9c4";
                p.indus = "#ddd5c8"; p.other = "#cfe0b6"; p.parkFill = "#b6d89a"; p.parkLine = "#5f9a42"; p.bldgFill = "#d8c9b0"; p.bldgLine = "#a8946e";
                p.boundary = "#8d6e9a"; p.motorway = "#e8a14b"; p.trunk = "#ecb15e"; p.primary = "#f1c27a"; p.secondary = "#fbf6e6"; p.tertiary = "#fbf6e6";
                p.minor = "#f8f5ec"; p.service = "#f3efe2"; p.casing = "#a89878"; p.trackBase = "#8d5a2b"; p.trail = "#d9480f"; p.rail = "#8a8a8a";
                p.label = "#3a3322"; p.halo = "rgba(245,239,223,0.9)"; p.labelWater = "#2f6aa0"; p.labelPark = "#3a7a24"; p.poi = "#7a4f1a"; p.hnum = "#6b5a3a";
                p.shade = "#3f321c"; p.shadeHi = "#ffffff"; p.shadeAccent = "#6b5a3a"; p.shadeExag = 1.0;
                break;
            default:   // DARK
                p.bg = "#0e1320"; p.water = "#14304f"; p.waterLine = "#1d4a78"; p.wood = "#112519"; p.grass = "#132219"; p.farm = "#151e19";
                p.wetland = "#12282a"; p.sand = "#2a2820"; p.rock = "#252a31"; p.ice = "#2a3342"; p.resid = "#111726"; p.comm = "#182033";
                p.indus = "#191c26"; p.other = "#152018"; p.parkFill = "#0f2e1e"; p.parkLine = "#2fa05a"; p.bldgFill = "#1b2335"; p.bldgLine = "#304059";
                p.boundary = "#5b6b8a"; p.motorway = "#ffb347"; p.trunk = "#f5c26b"; p.primary = "#f5c26b"; p.secondary = "#e8eaf0"; p.tertiary = "#cfd5e3";
                p.minor = "#98a2b8"; p.service = "#6f7a91"; p.casing = "#0b0f1a"; p.trackBase = "#8a6a45"; p.trail = "#ff8a1e"; p.rail = "#4a5568";
                p.label = "#e6ebf5"; p.halo = "#0b0f1a"; p.labelWater = "#6fa8e0"; p.labelPark = "#6fd09a"; p.poi = "#f2b24c"; p.hnum = "#8e9ab3";
                p.shade = "#000000"; p.shadeHi = "#3a4a66"; p.shadeAccent = "#000000"; p.shadeExag = 0.4;
                break;
        }
        return p;
    }

    // ---------------- JSON pieces ----------------

    private static final class B {
        final StringBuilder layers = new StringBuilder();
        boolean first = true;
        void add(String id, String type, String src, String srcLayer, String filter, String layout, String paint, int minz, int maxz) {
            if (!first) layers.append(',');
            first = false;
            layers.append("{\"id\":\"").append(id).append("\",\"type\":\"").append(type).append("\",\"source\":\"").append(src).append('"');
            if (srcLayer != null) layers.append(",\"source-layer\":\"").append(srcLayer).append('"');
            if (minz > 0) layers.append(",\"minzoom\":").append(minz);
            if (maxz > 0 && maxz < 24) layers.append(",\"maxzoom\":").append(maxz);
            if (filter != null) layers.append(",\"filter\":").append(filter);
            if (layout != null) layers.append(",\"layout\":{").append(layout).append('}');
            if (paint != null) layers.append(",\"paint\":{").append(paint).append('}');
            layers.append('}');
        }
    }

    private static String num(double v) { 
        if (v == Math.rint(v)) return String.valueOf((long) v);
        // three decimals by hand: a style has hundreds of these, and String.format is far slower
        long m = Math.round(Math.abs(v) * 1000);
        String f = String.valueOf(1000 + m % 1000).substring(1);
        return (v < 0 && m > 0 ? "-" : "") + m / 1000 + "." + f;
    }

    private static String q(String s) { return "\"" + s + "\""; }

    /** Line width in px at zoom 14 = k, scaled up toward z20 and down toward z5. */
    private static String width(double k) {
        return "[\"interpolate\",[\"exponential\",1.5],[\"zoom\"],5," + num(k * 0.15) + ",8," + num(k * 0.3) + ",11," + num(k * 0.55) + ",14," + num(k)
                + ",17," + num(k * 2.2) + ",20," + num(k * 5) + "]";
    }

    private static String zoomSize(int z1, double s1, int z2, double s2, int z3, double s3) {
        return "[\"interpolate\",[\"linear\"],[\"zoom\"]," + z1 + "," + num(s1) + "," + z2 + "," + num(s2) + "," + z3 + "," + num(s3) + "]";
    }

    private static String fillPaint(String color, double opacity) { return "\"fill-color\":" + q(color) + ",\"fill-opacity\":" + num(opacity); }

    private static String in(String field, String... vals) {
        StringBuilder sb = new StringBuilder("[\"in\",").append(q(field));
        for (String v : vals) sb.append(',').append(q(v));
        return sb.append(']').toString();
    }

    private static String all(String... f) {
        StringBuilder sb = new StringBuilder("[\"all\"");
        for (String s : f) sb.append(',').append(s);
        return sb.append(']').toString();
    }

    private static String eq(String field, String v) { return "[\"==\"," + q(field) + "," + q(v) + "]"; }

    private static final String NAME = "[\"coalesce\",[\"get\",\"name_en\"],[\"get\",\"name\"]]";

    // ---------------- build ----------------

    /** The whole style as JSON text. highlightTrails sets whether the orange trail and dirt layers start visible. */
    public static String build(Theme theme, boolean highlightTrails) { return build(theme, highlightTrails, true); }

    /** The same with the public land overlay (PAD-US) switched on or off to start with. */
    public static String build(Theme theme, boolean highlightTrails, boolean publicLand) { return build(theme, highlightTrails, publicLand, true, true, true); }

    /** The style the vector offline download reads: every layer but the terrain shading, so no terrain tiles are in it (they have their own download). */
    public static String buildVectorDownload() { return build(Theme.DARK, true, true, true, true, false); }

    /** The style the terrain offline download reads: only the elevation source and one hillshade layer, so only terrain tiles are fetched. */
    public static String buildTerrainDownload() {
        return "{\"version\":8,\"name\":\"Jeep Dash terrain download\",\"sources\":{" + demSource() + "},\"layers\":["
                + "{\"id\":\"hillshade\",\"type\":\"hillshade\",\"source\":\"" + SRC_DEM + "\"}]}";
    }

    private static String demSource() {
        return q(SRC_DEM) + ":{\"type\":\"raster-dem\",\"tiles\":[" + q(MapLimits.DEM_URL) + "],\"encoding\":\"terrarium\",\"tileSize\":256,\"minzoom\":0,\"maxzoom\":"
                + MapLimits.DEM_MAX_ZOOM + ",\"attribution\":" + q(MapLimits.DEM_ATTRIBUTION) + "}";
    }

    /** The full style with the FWC wildlife area data and contour overlays switched on or off to start with; dem false leaves out the terrain shading. */
    public static String build(Theme theme, boolean highlightTrails, boolean publicLand, boolean wma, boolean contours, boolean dem) {
        return build(theme, highlightTrails, publicLand, wma, contours, dem, true, true, true, CountyAerial.VIEW_MAX_ZOOM);
    }

    /**
     * The full style with every overlay's starting visibility. countyMaxZoom is how far the county photos go: 20 online, or the shallowest zoom
     * any downloaded area has, so what is on the tablet is what draws (the map enlarges that level above it).
     */
    public static String build(Theme theme, boolean highlightTrails, boolean publicLand, boolean wma, boolean contours, boolean dem,
                               boolean trail, boolean wetlands, boolean water, int countyMaxZoom) {
        return build(theme, highlightTrails, publicLand, wma, contours, dem, trail, wetlands, water, countyMaxZoom, true);
    }

    /** Same, with the starting visibility of the Corbett (FWC map) overlay too. */
    public static String build(Theme theme, boolean highlightTrails, boolean publicLand, boolean wma, boolean contours, boolean dem,
                               boolean trail, boolean wetlands, boolean water, int countyMaxZoom, boolean corbett) {
        P p = palette(theme);
        B b = new B();
        String V = SRC_VECTOR;
        boolean land = !p.sat;      // the satellite look shows the imagery instead of land, water and terrain fills

        b.add("background", "background", V, null, null, null, "\"background-color\":" + q(p.bg), 0, 0);
        if (p.sat) b.add("imagery", "raster", SRC_SAT, null, null, null, "\"raster-opacity\":1", 0, 0);
        // County photos over the USGS imagery: the county source is limited to the county's box, so outside it the USGS imagery shows through
        if (theme == Theme.COUNTY) b.add("imagery-county", "raster", SRC_COUNTY, null, null, null, "\"raster-opacity\":1,\"raster-fade-duration\":0", 0, 0);
        if (land) {

        // land cover and land use
        b.add("lc-wood", "fill", V, "landcover", eq("class", "wood"), null, fillPaint(p.wood, 1), 0, 0);
        b.add("lc-grass", "fill", V, "landcover", eq("class", "grass"), null, fillPaint(p.grass, 1), 0, 0);
        b.add("lc-farm", "fill", V, "landcover", eq("class", "farmland"), null, fillPaint(p.farm, 1), 0, 0);
        b.add("lc-wetland", "fill", V, "landcover", eq("class", "wetland"), null, fillPaint(p.wetland, 1), 0, 0);
        b.add("lc-sand", "fill", V, "landcover", eq("class", "sand"), null, fillPaint(p.sand, 1), 0, 0);
        b.add("lc-rock", "fill", V, "landcover", eq("class", "rock"), null, fillPaint(p.rock, 1), 0, 0);
        b.add("lc-ice", "fill", V, "landcover", eq("class", "ice"), null, fillPaint(p.ice, 1), 0, 0);
        b.add("lu-resid", "fill", V, "landuse", in("class", "residential", "suburb", "neighbourhood", "quarter"), null, fillPaint(p.resid, 1), 0, 0);
        b.add("lu-comm", "fill", V, "landuse", in("class", "commercial", "retail", "bus_station"), null, fillPaint(p.comm, 1), 0, 0);
        b.add("lu-indus", "fill", V, "landuse", in("class", "industrial", "quarry", "railway", "military", "dam"), null, fillPaint(p.indus, 1), 0, 0);
        b.add("lu-public", "fill", V, "landuse", in("class", "school", "university", "college", "kindergarten", "hospital", "stadium"), null, fillPaint(p.comm, 1), 0, 0);
        b.add("lu-green", "fill", V, "landuse", in("class", "cemetery", "pitch", "playground", "garden", "zoo", "theme_park", "campsite", "track"), null, fillPaint(p.other, 1), 0, 0);
        b.add("park-fill", "fill", V, "park", "[\"==\",\"$type\",\"Polygon\"]", null, fillPaint(p.parkFill, p.topo ? 0.55 : 0.6), 0, 0);
        b.add("park-line", "line", V, "park", "[\"==\",\"$type\",\"Polygon\"]", "\"line-join\":\"round\"",
                "\"line-color\":" + q(p.parkLine) + ",\"line-width\":" + zoomSize(6, 0.6, 12, 1.2, 18, 2.4) + ",\"line-opacity\":0.7,\"line-dasharray\":[4,2]", 0, 0);

        // terrain shading (raster-dem), under the water and roads
        if (dem) b.add("hillshade", "hillshade", SRC_DEM, null, null, null,
                "\"hillshade-exaggeration\":" + num(p.shadeExag) + ",\"hillshade-shadow-color\":" + q(p.shade) + ",\"hillshade-highlight-color\":" + q(p.shadeHi)
                        + ",\"hillshade-accent-color\":" + q(p.shadeAccent) + ",\"hillshade-illumination-direction\":335", 2, 0);
        if (dem && p.topo) {       // a second light from the other side etches the ridges and gullies (the contour-like look)
            b.add("hillshade-ridges", "hillshade", SRC_DEM, null, null, null,
                    "\"hillshade-exaggeration\":0.55,\"hillshade-shadow-color\":" + q(p.shadeAccent) + ",\"hillshade-highlight-color\":\"#ffffff\""
                            + ",\"hillshade-accent-color\":" + q(p.shade) + ",\"hillshade-illumination-direction\":135", 8, 0);
        }
        }

        // water
        if (land) {
            b.add("aero-area", "fill", V, "aeroway", all("[\"==\",\"$type\",\"Polygon\"]", in("class", "runway", "taxiway", "apron", "aerodrome")), null, fillPaint(p.indus, 1), 8, 0);
            b.add("water", "fill", V, "water", null, null, fillPaint(p.water, 1), 0, 0);
        }
        b.add("waterway-line", "line", V, "waterway", "[\"!=\",\"brunnel\",\"tunnel\"]", "\"line-cap\":\"round\"",
                "\"line-color\":" + q(p.waterLine) + ",\"line-width\":" + width(1.6), 8, 0);
        b.add("aero-line", "line", V, "aeroway", all("[\"==\",\"$type\",\"LineString\"]", in("class", "runway", "taxiway")), null,
                "\"line-color\":" + q(p.minor) + ",\"line-width\":" + width(3), 10, 0);

        // buildings: footprint fill from z13, outline from z14
        if (land) b.add("building", "fill", V, "building", null, null, fillPaint(p.bldgFill, 0.9), 13, 0);
        b.add("building-outline", "line", V, "building", null, null,
                "\"line-color\":" + q(p.bldgLine) + ",\"line-width\":" + zoomSize(14, 0.4, 17, 0.9, 20, 1.6), 14, 0);

        // Corbett extras under the roads: wetlands (translucent teal by type) and water lines (USGS NHD)
        String wetVis = wetlands ? "\"visibility\":\"visible\"" : "\"visibility\":\"none\"";
        String wetColor = "[\"match\",[\"get\",\"WETLAND_TYPE\"],\"Freshwater Emergent Wetland\",\"#2ec4b6\",\"Freshwater Forested/Shrub Wetland\",\"#1f9e8f\","
                + "\"Freshwater Pond\",\"#5fd3e6\",\"Lake\",\"#4aa8e0\",\"Riverine\",\"#3c8fd0\",\"Estuarine and Marine Wetland\",\"#19b394\","
                + "\"Estuarine and Marine Deepwater\",\"#2d7fb5\",\"#26a69a\"]";
        b.add("nwi-fill", "fill", SRC_WET, null, null, wetVis, "\"fill-color\":" + wetColor + ",\"fill-opacity\":0.36", 0, 0);
        b.add("nwi-line", "line", SRC_WET, null, null, wetVis + ",\"line-join\":\"round\"",
                "\"line-color\":" + wetColor + ",\"line-width\":" + zoomSize(11, 0.3, 16, 0.9, 20, 1.6) + ",\"line-opacity\":0.7", 11, 0);
        String nhdVis = water ? "\"visibility\":\"visible\"" : "\"visibility\":\"none\"";
        b.add("nhd-fill", "fill", SRC_NHD, null, "[\"==\",\"$type\",\"Polygon\"]", nhdVis, "\"fill-color\":" + q(p.sat ? "#7fc3ff" : p.waterLine) + ",\"fill-opacity\":0.35", 0, 0);
        b.add("nhd-line", "line", SRC_NHD, null, "[\"==\",\"$type\",\"LineString\"]", nhdVis + ",\"line-join\":\"round\",\"line-cap\":\"round\"",
                "\"line-color\":" + q(p.sat ? "#7fc3ff" : "#4aa3ff") + ",\"line-width\":" + zoomSize(9, 0.5, 14, 1.4, 20, 3.2) + ",\"line-opacity\":0.9", 9, 0);
        b.add("nhd-name", "symbol", SRC_NHD, null, "[\"==\",\"$type\",\"LineString\"]",
                nhdVis + ",\"symbol-placement\":\"line\",\"symbol-spacing\":380,\"text-field\":[\"coalesce\",[\"get\",\"GNIS_NAME\"],[\"get\",\"gnis_name\"],\"\"],\"text-font\":" + ITALIC + ",\"text-size\":11,\"text-optional\":true",
                "\"text-color\":" + q(p.labelWater) + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.2", 13, 0);

        // public land (PAD-US, stored per downloaded area): hatched green fill, outline, name; switched by the Public land chip
        String pubVis = publicLand ? "\"visibility\":\"visible\"" : "\"visibility\":\"none\"";
        b.add("pub-fill", "fill", SRC_PUBLIC, null, null, pubVis, "\"fill-pattern\":" + q(HATCH_IMAGE) + ",\"fill-opacity\":" + (p.sat ? "0.85" : "0.9"), 0, 0);
        b.add("pub-line", "line", SRC_PUBLIC, null, null, pubVis + ",\"line-join\":\"round\"",
                "\"line-color\":" + q(p.sat ? "#7be0a0" : "#2fa05a") + ",\"line-width\":" + zoomSize(8, 0.8, 14, 1.6, 20, 3) + ",\"line-opacity\":0.9", 0, 0);

        // FWC wildlife management area boundaries (stored per downloaded area), under the roads; switched by the WMA info chip
        String wmaVis = wma ? "\"visibility\":\"visible\"" : "\"visibility\":\"none\"";
        b.add("wma-fill", "fill", SRC_WMA, null, all("[\"==\",\"$type\",\"Polygon\"]", eq("_ds", "wma")), wmaVis,
                "\"fill-color\":" + q(p.sat ? "#ffb347" : "#e08a1e") + ",\"fill-opacity\":0.10", 0, 0);
        b.add("wma-line", "line", SRC_WMA, null, all("[\"==\",\"$type\",\"Polygon\"]", eq("_ds", "wma")), wmaVis + ",\"line-join\":\"round\"",
                "\"line-color\":" + q(p.sat ? "#ffc56e" : "#c9740f") + ",\"line-width\":" + zoomSize(8, 1, 14, 2.2, 20, 3.4) + ",\"line-opacity\":0.95,\"line-dasharray\":[5,2.5]", 0, 0);
        // contour lines made on the tablet from the downloaded terrain: thin, major every 5th interval, labelled in feet
        String ctVis = contours ? "\"visibility\":\"visible\"" : "\"visibility\":\"none\"";
        b.add("ct-line", "line", SRC_CONTOURS, null, null, ctVis + ",\"line-join\":\"round\"",
                "\"line-color\":" + q(p.sat ? "#ffe2a8" : "#8a5a2b") + ",\"line-width\":[\"case\",[\"get\",\"major\"],1.3,0.6],\"line-opacity\":0.8", 11, 0);

        // Florida National Scenic Trail (USFS KMZ, clipped to each downloaded area): a distinct orange-red line with a pale casing, named "Florida Trail"
        String trailVis = trail ? "\"visibility\":\"visible\"" : "\"visibility\":\"none\"";
        b.add("fnst-casing", "line", SRC_TRAIL, null, null, trailVis + ",\"line-join\":\"round\",\"line-cap\":\"round\"",
                "\"line-color\":\"#ffffff\",\"line-opacity\":0.85,\"line-width\":" + zoomSize(8, 3, 14, 7.5, 20, 13), 0, 0);
        b.add("fnst-line", "line", SRC_TRAIL, null, null, trailVis + ",\"line-join\":\"round\",\"line-cap\":\"round\"",
                "\"line-color\":" + q(TRAIL_COLOR) + ",\"line-width\":" + zoomSize(8, 1.6, 14, 4.2, 20, 8) + ",\"line-dasharray\":[4,1.4]", 0, 0);
        b.add("fnst-label", "symbol", SRC_TRAIL, null, null,
                trailVis + ",\"symbol-placement\":\"line\",\"symbol-spacing\":360,\"text-field\":\"Florida Trail\",\"text-font\":" + BOLD + ",\"text-size\":12,\"text-optional\":true",
                "\"text-color\":" + q(TRAIL_COLOR) + ",\"text-halo-color\":\"#ffffff\",\"text-halo-width\":1.8", 9, 0);

        b.add("boundary-country", "line", V, "boundary", all("[\"<=\",\"admin_level\",2]", "[\"!=\",\"maritime\",1]"), "\"line-join\":\"round\"",
                "\"line-color\":" + q(p.boundary) + ",\"line-width\":" + zoomSize(2, 0.6, 8, 1.4, 14, 2.2) + ",\"line-dasharray\":[3,1.5]", 0, 0);
        b.add("boundary-state", "line", V, "boundary", all("[\"any\",[\"==\",\"admin_level\",3],[\"==\",\"admin_level\",4]]", "[\"!=\",\"maritime\",1]"), "\"line-join\":\"round\"",
                "\"line-color\":" + q(p.boundary) + ",\"line-width\":" + zoomSize(4, 0.4, 10, 1, 14, 1.6) + ",\"line-dasharray\":[2,2],\"line-opacity\":0.8", 4, 0);

        // roads: tunnels, then ground, then bridges; inside each, small classes first so big ones sit on top
        String[][] classes = {
                {"path", "path", "1.2", null}, {"track", "track", "2.2", null}, {"service", "service", "1.8", null}, {"minor", "minor", "2.6", null},
                {"tertiary", "tertiary", "3", null}, {"secondary", "secondary", "3.6", null}, {"primary", "primary", "4.2", null},
                {"trunk", "trunk", "4.6", null}, {"motorway", "motorway", "5.2", null}};
        String[] passes = {"tunnel", "ground", "bridge"};
        int[] minZoom = {13, 12, 13, 12, 11, 9, 7, 5, 4};
        for (String pass : passes) {
            String bf = pass.equals("tunnel") ? eq("brunnel", "tunnel") : pass.equals("bridge") ? eq("brunnel", "bridge") : "[\"!in\",\"brunnel\",\"bridge\",\"tunnel\"]";
            for (int i = 0; i < classes.length; i++) {
                String cls = classes[i][0];
                double k = Double.parseDouble(classes[i][2]);
                String color = roadColor(p, cls);
                String filter = all("[\"==\",\"$type\",\"LineString\"]", bf, cls.equals("minor") ? in("class", "minor", "raceway", "busway") : eq("class", cls));
                String id = "road-" + cls + "-" + pass;
                String opacity = pass.equals("tunnel") ? ",\"line-opacity\":0.55" : "";
                if (!cls.equals("path") && !cls.equals("track")) {
                    b.add(id + "-casing", "line", V, "transportation", filter, "\"line-cap\":\"butt\",\"line-join\":\"round\"",
                            "\"line-color\":" + q(p.casing) + ",\"line-width\":" + width(k + 1.4) + opacity, minZoom[i], 0);
                    b.add(id, "line", V, "transportation", filter, "\"line-cap\":\"round\",\"line-join\":\"round\"",
                            "\"line-color\":" + q(color) + ",\"line-width\":" + width(k) + opacity, minZoom[i], 0);
                } else {
                    String dash = cls.equals("track") ? "[2.5,1.5]" : "[1,1.6]";
                    b.add(id, "line", V, "transportation", filter, "\"line-join\":\"round\"",
                            "\"line-color\":" + q(p.trackBase) + ",\"line-width\":" + width(k) + ",\"line-dasharray\":" + dash + opacity, minZoom[i], 0);
                }
            }
        }
        b.add("rail", "line", V, "transportation", all("[\"==\",\"$type\",\"LineString\"]", in("class", "rail", "transit")), null,
                "\"line-color\":" + q(p.rail) + ",\"line-width\":" + width(1.4) + ",\"line-dasharray\":[4,3]", 10, 0);
        b.add("ferry", "line", V, "transportation", eq("class", "ferry"), null,
                "\"line-color\":" + q(p.waterLine) + ",\"line-width\":" + width(1.6) + ",\"line-dasharray\":[3,2]", 8, 0);

        // trails and dirt: the orange dashed highlight (switchable)
        String vis = highlightTrails ? "\"visibility\":\"visible\"" : "\"visibility\":\"none\"";
        String lineLay = vis + ",\"line-join\":\"round\",\"line-cap\":\"butt\"";
        String paved = in("class", "service", "minor", "tertiary", "secondary", "primary", "trunk");
        String trailPaint = "\"line-color\":" + q(p.trail) + ",\"line-width\":";
        b.add("hi-unpaved", "line", V, "transportation", all("[\"==\",\"$type\",\"LineString\"]", eq("surface", "unpaved"), paved), lineLay,
                trailPaint + width(3.4) + ",\"line-dasharray\":[3,1.6]", 9, 0);
        b.add("hi-track", "line", V, "transportation", all("[\"==\",\"$type\",\"LineString\"]", eq("class", "track"), "[\"!has\",\"mtb_scale\"]"), lineLay,
                trailPaint + width(3.8) + ",\"line-dasharray\":[2.4,1.4]", 9, 0);
        b.add("hi-trail", "line", V, "transportation", all("[\"==\",\"$type\",\"LineString\"]", eq("class", "path"), in("subclass", "path", "bridleway"), "[\"!has\",\"mtb_scale\"]"), lineLay,
                trailPaint + width(3) + ",\"line-dasharray\":[1.2,1.4]", 11, 0);
        b.add("hi-mtb", "line", V, "transportation", all("[\"==\",\"$type\",\"LineString\"]", in("class", "path", "track"), "[\"has\",\"mtb_scale\"]"), lineLay,
                trailPaint + width(3.2) + ",\"line-dasharray\":[0.9,1.1]", 9, 0);

        // the surface where the map says what it is (gravel, dirt, sand, ...), along tracks and trails, once zoomed in
        b.add("hi-surface", "symbol", V, "transportation", all("[\"==\",\"$type\",\"LineString\"]", in("class", "track", "path"), "[\"has\",\"surface\"]"),
                vis + ",\"symbol-placement\":\"line\",\"symbol-spacing\":320,\"text-field\":[\"get\",\"surface\"],\"text-font\":" + ITALIC + ",\"text-size\":11,\"text-optional\":true",
                "\"text-color\":" + q(p.trail) + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.4", 14, 0);

        // the moving layers
        b.add("area-fill", "fill", SRC_AREA, null, null, null, "\"fill-color\":\"#3aa0ff\",\"fill-opacity\":[\"case\",[\"get\",\"on\"],0.28,0.14]", 0, 0);
        b.add("area-line", "line", SRC_AREA, null, null, "\"line-join\":\"round\"", "\"line-color\":\"#4da3ff\",\"line-width\":2.6,\"line-dasharray\":[3,2]", 0, 0);
        b.add("drive-casing", "line", SRC_DRIVE, null, null, "\"line-cap\":\"round\",\"line-join\":\"round\"",
                "\"line-color\":\"rgba(0,0,0,0.6)\",\"line-width\":" + zoomSize(8, 3.5, 14, 8, 20, 18), 0, 0);
        b.add("drive", "line", SRC_DRIVE, null, null, "\"line-cap\":\"round\",\"line-join\":\"round\"",
                "\"line-color\":[\"get\",\"c\"],\"line-width\":" + zoomSize(8, 1.8, 14, 5, 20, 12), 0, 0);
        // the route (purple, as in the approved mockup) under the way back dots; "done" marks the part already driven
        b.add("route-casing", "line", SRC_ROUTE, null, "[\"==\",\"$type\",\"LineString\"]", "\"line-cap\":\"round\",\"line-join\":\"round\"",
                "\"line-color\":\"#ffffff\",\"line-width\":" + zoomSize(8, 5, 14, 10, 20, 22), 0, 0);
        b.add("route", "line", SRC_ROUTE, null, "[\"==\",\"$type\",\"LineString\"]", "\"line-cap\":\"round\",\"line-join\":\"round\"",
                "\"line-color\":\"" + ROUTE_COLOR + "\",\"line-width\":" + zoomSize(8, 3.2, 14, 7, 20, 17), 0, 0);
        b.add("route-end", "circle", SRC_ROUTE, null, "[\"==\",\"$type\",\"Point\"]", null, "\"circle-radius\":" + zoomSize(8, 6, 16, 9, 20, 13)
                + ",\"circle-color\":\"" + ROUTE_COLOR + "\",\"circle-stroke-color\":\"#ffffff\",\"circle-stroke-width\":3", 0, 0);
        // Commute panel: a router way dashed purple, and short labels ("slow: 3.2 min for 0.4 mi")
        b.add("commute-alt", "line", SRC_COMMUTE_ALT, null, null, "\"line-cap\":\"butt\",\"line-join\":\"round\"",
                "\"line-color\":\"" + ROUTE_COLOR + "\",\"line-width\":" + zoomSize(8, 3, 14, 6, 20, 14) + ",\"line-dasharray\":[2,1.4]", 0, 0);
        b.add("commute-lab", "symbol", SRC_COMMUTE_LAB, null, null,
                "\"text-field\":[\"get\",\"t\"],\"text-font\":" + BOLD + ",\"text-size\":13,\"text-anchor\":\"top\",\"text-offset\":[0,0.8],\"text-max-width\":14",
                "\"text-color\":\"#ffffff\",\"text-halo-color\":\"#0a0d12\",\"text-halo-width\":1.8", 0, 0);
        b.add("wayback-casing", "line", SRC_BACK, null, null, "\"line-cap\":\"round\",\"line-join\":\"round\"",
                "\"line-color\":" + q(p.backCasing) + ",\"line-width\":" + zoomSize(8, 3, 14, 6, 20, 14), 0, 0);
        b.add("wayback", "line", SRC_BACK, null, null, "\"line-cap\":\"round\",\"line-join\":\"round\"",
                "\"line-color\":\"#ffffff\",\"line-width\":" + zoomSize(8, 1.6, 14, 3.4, 20, 8) + ",\"line-dasharray\":[0.05,2.2]", 0, 0);

        // labels
        String roadName = "[\"coalesce\",[\"get\",\"name\"],[\"get\",\"ref\"]]";
        String textPaint = "\"text-color\":" + q(p.label) + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.6";
        b.add("water-name", "symbol", V, "water_name", null,
                "\"text-field\":" + NAME + ",\"text-font\":" + ITALIC + ",\"text-size\":" + zoomSize(6, 10, 12, 13, 18, 18) + ",\"text-max-width\":8",
                "\"text-color\":" + q(p.labelWater) + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.2", 0, 0);
        b.add("waterway-name", "symbol", V, "waterway", "[\"has\",\"name\"]",
                "\"symbol-placement\":\"line\",\"text-field\":" + NAME + ",\"text-font\":" + ITALIC + ",\"text-size\":" + zoomSize(12, 10, 16, 12, 20, 15),
                "\"text-color\":" + q(p.labelWater) + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.2", 12, 0);
        b.add("park-name", "symbol", V, "park", "[\"==\",\"$type\",\"Point\"]",
                "\"text-field\":" + NAME + ",\"text-font\":" + ITALIC + ",\"text-size\":" + zoomSize(8, 10, 14, 12, 18, 15) + ",\"text-max-width\":7",
                "\"text-color\":" + q(p.labelPark) + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.2", 8, 0);
        b.add("road-name", "symbol", V, "transportation_name", in("class", "motorway", "trunk", "primary", "secondary", "tertiary"),
                "\"symbol-placement\":\"line\",\"text-field\":" + roadName + ",\"text-font\":" + BOLD + ",\"text-size\":" + zoomSize(10, 10, 15, 12, 20, 16)
                        + ",\"text-letter-spacing\":0.04,\"symbol-spacing\":320", textPaint, 10, 0);
        b.add("road-name-minor", "symbol", V, "transportation_name", in("class", "minor", "service", "raceway"),
                "\"symbol-placement\":\"line\",\"text-field\":" + roadName + ",\"text-font\":" + REG + ",\"text-size\":" + zoomSize(13, 9, 16, 11, 20, 15)
                        + ",\"symbol-spacing\":280", textPaint, 13, 0);
        b.add("road-name-trail", "symbol", V, "transportation_name", in("class", "track", "path"),
                "\"symbol-placement\":\"line\",\"text-field\":" + roadName + ",\"text-font\":" + ITALIC + ",\"text-size\":" + zoomSize(12, 9, 16, 11, 20, 15)
                        + ",\"symbol-spacing\":260",
                "\"text-color\":" + q(p.trail) + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.6", 12, 0);
        b.add("poi-dot", "circle", V, "poi", all("[\"has\",\"name\"]", "[\"<=\",\"rank\",25]"), null,
                "\"circle-radius\":" + zoomSize(14, 2.5, 18, 5, 20, 7) + ",\"circle-color\":" + poiColor(p) + ",\"circle-stroke-color\":" + q(p.halo) + ",\"circle-stroke-width\":1", 14, 0);
        b.add("poi-dot-all", "circle", V, "poi", all("[\"has\",\"name\"]", "[\">\",\"rank\",25]"), null,
                "\"circle-radius\":" + zoomSize(16, 2.5, 18, 4, 20, 6) + ",\"circle-color\":" + poiColor(p) + ",\"circle-stroke-color\":" + q(p.halo) + ",\"circle-stroke-width\":1", 16, 0);
        String poiText = "\"text-field\":" + NAME + ",\"text-font\":" + REG + ",\"text-size\":" + zoomSize(14, 10, 18, 12, 20, 14)
                + ",\"text-anchor\":\"top\",\"text-offset\":[0,0.7],\"text-max-width\":7";
        String poiPaint = "\"text-color\":" + q(p.poi) + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.4";
        b.add("poi-name", "symbol", V, "poi", all("[\"has\",\"name\"]", "[\"<=\",\"rank\",25]"), poiText, poiPaint, 14, 0);
        b.add("poi-name-all", "symbol", V, "poi", all("[\"has\",\"name\"]", "[\">\",\"rank\",25]"), poiText, poiPaint, 16, 0);
        b.add("housenumber", "symbol", V, "housenumber", null,
                "\"text-field\":[\"get\",\"housenumber\"],\"text-font\":" + REG + ",\"text-size\":" + zoomSize(17, 9, 19, 11, 20, 13),
                "\"text-color\":" + q(p.hnum) + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1", 17, 0);
        b.add("peak", "symbol", V, "mountain_peak", "[\"has\",\"name\"]",
                "\"text-field\":[\"concat\"," + NAME + ",\"\\n\",[\"to-string\",[\"coalesce\",[\"get\",\"ele_ft\"],[\"get\",\"ele\"]]],\" ft\"],\"text-font\":" + REG
                        + ",\"text-size\":" + zoomSize(10, 10, 14, 12, 18, 14) + ",\"text-anchor\":\"top\"", textPaint, 10, 0);
        b.add("aerodrome", "symbol", V, "aerodrome_label", "[\"has\",\"name\"]",
                "\"text-field\":" + NAME + ",\"text-font\":" + REG + ",\"text-size\":11,\"text-max-width\":7", textPaint, 10, 0);
        placeLayer(b, p, "place-hamlet", in("class", "hamlet", "neighbourhood", "isolated_settlement", "quarter"), 13, 0, 11, 15, REG);
        placeLayer(b, p, "place-suburb", eq("class", "suburb"), 11, 16, 12, 15, REG);
        placeLayer(b, p, "place-village", eq("class", "village"), 9, 16, 12, 16, REG);
        placeLayer(b, p, "place-town", eq("class", "town"), 7, 15, 13, 18, BOLD);
        placeLayer(b, p, "place-city", eq("class", "city"), 4, 14, 14, 22, BOLD);
        placeLayer(b, p, "place-state", in("class", "state", "province"), 3, 8, 11, 15, BOLD);
        placeLayer(b, p, "place-country", eq("class", "country"), 1, 6, 12, 18, BOLD);

        b.add("pub-name", "symbol", SRC_PUBLIC, null, "[\"has\",\"Unit_Nm\"]",
                pubVis + ",\"text-field\":[\"get\",\"Unit_Nm\"],\"text-font\":" + ITALIC + ",\"text-size\":" + zoomSize(9, 10, 14, 12, 18, 15) + ",\"text-max-width\":8",
                "\"text-color\":" + q(p.sat ? "#b8f5cc" : p.labelPark) + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.4", 9, 0);

        b.add("wma-name", "symbol", SRC_WMA, null, all("[\"==\",\"$type\",\"Polygon\"]", eq("_ds", "wma")),
                wmaVis + ",\"text-field\":[\"coalesce\",[\"get\",\"NAME_WMA\"],[\"get\",\"NAME\"]],\"text-font\":" + BOLD + ",\"text-size\":" + zoomSize(8, 10, 13, 13, 18, 16) + ",\"text-max-width\":9",
                "\"text-color\":" + q(p.sat ? "#ffd9a0" : "#9a5408") + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.6", 8, 0);
        b.add("wma-entrance", "circle", SRC_WMA, null, all("[\"==\",\"$type\",\"Point\"]", eq("_ds", "ent")), wmaVis,
                "\"circle-radius\":" + zoomSize(9, 4, 14, 6, 20, 9) + ",\"circle-color\":\"#e08a1e\",\"circle-stroke-color\":\"#ffffff\",\"circle-stroke-width\":1.6", 9, 0);
        b.add("wma-entrance-name", "symbol", SRC_WMA, null, all("[\"==\",\"$type\",\"Point\"]", eq("_ds", "ent")),
                wmaVis + ",\"text-field\":[\"get\",\"NAME_ENT\"],\"text-font\":" + REG + ",\"text-size\":11,\"text-anchor\":\"top\",\"text-offset\":[0,0.9],\"text-max-width\":8,\"text-optional\":true",
                "\"text-color\":" + q(p.sat ? "#ffd9a0" : "#9a5408") + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.5", 12, 0);
        b.add("ct-label", "symbol", SRC_CONTOURS, null, "[\"get\",\"major\"]",
                ctVis + ",\"symbol-placement\":\"line\",\"symbol-spacing\":420,\"text-field\":[\"concat\",[\"to-string\",[\"get\",\"ft\"]],\" ft\"],\"text-font\":" + REG + ",\"text-size\":10,\"text-optional\":true",
                "\"text-color\":" + q(p.sat ? "#ffe2a8" : "#6b4420") + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.3", 13, 0);

        corbettLayers(b, p, corbett);

        // saved spots (pins with their name) and the search result pin
        b.add("spot-circle", "circle", SRC_SPOTS, null, null, null, "\"circle-radius\":" + zoomSize(8, 6, 14, 8, 20, 11)
                + ",\"circle-color\":[\"get\",\"c\"],\"circle-stroke-color\":\"#ffffff\",\"circle-stroke-width\":2.2", 0, 0);
        b.add("spot-name", "symbol", SRC_SPOTS, null, null,
                "\"text-field\":[\"get\",\"n\"],\"text-font\":" + BOLD + ",\"text-size\":" + zoomSize(8, 11, 16, 13, 20, 15)
                        + ",\"text-anchor\":\"top\",\"text-offset\":[0,1],\"text-max-width\":9,\"text-optional\":true",
                "\"text-color\":\"#ffffff\",\"text-halo-color\":\"#0a0d12\",\"text-halo-width\":1.8", 0, 0);
        b.add("pin-circle", "circle", SRC_PIN, null, null, null, "\"circle-radius\":" + zoomSize(8, 8, 16, 10, 20, 13)
                + ",\"circle-color\":\"#ff3b5c\",\"circle-stroke-color\":\"#ffffff\",\"circle-stroke-width\":2.6", 0, 0);
        b.add("pin-name", "symbol", SRC_PIN, null, null,
                "\"text-field\":[\"get\",\"n\"],\"text-font\":" + BOLD + ",\"text-size\":13,\"text-anchor\":\"top\",\"text-offset\":[0,1.1],\"text-max-width\":10",
                "\"text-color\":\"#ffffff\",\"text-halo-color\":\"#0a0d12\",\"text-halo-width\":1.8", 0, 0);

        // off-road marks in one source: trail notes, alert pins, the truck pin, fuel stops and the trip replay marker (each feature carries its colour "c" and label "n")
        b.add("offroad-circle", "circle", SRC_OFFROAD, null, null, null, "\"circle-radius\":" + zoomSize(8, 6, 14, 8, 20, 11)
                + ",\"circle-color\":[\"get\",\"c\"],\"circle-stroke-color\":\"#ffffff\",\"circle-stroke-width\":2", 0, 0);
        b.add("offroad-name", "symbol", SRC_OFFROAD, null, null,
                "\"text-field\":[\"get\",\"n\"],\"text-font\":" + BOLD + ",\"text-size\":" + zoomSize(8, 10, 16, 12, 20, 14)
                        + ",\"text-anchor\":\"top\",\"text-offset\":[0,1],\"text-max-width\":9,\"text-optional\":true",
                "\"text-color\":\"#ffffff\",\"text-halo-color\":\"#0a0d12\",\"text-halo-width\":1.8", 0, 0);

        // the Jeep arrow on top of everything (the app adds the "jeep-arrow" image)
        b.add("me-halo", "circle", SRC_ME, null, null, null, "\"circle-radius\":" + zoomSize(8, 12, 16, 17, 20, 22)
                + ",\"circle-color\":\"rgba(70,140,255,0.28)\",\"circle-stroke-color\":\"rgba(120,180,255,0.7)\",\"circle-stroke-width\":1.5", 0, 0);
        b.add("me-arrow", "symbol", SRC_ME, null, null, "\"icon-image\":" + q(ARROW_IMAGE)
                + ",\"icon-rotate\":[\"get\",\"b\"],\"icon-rotation-alignment\":\"map\",\"icon-pitch-alignment\":\"map\",\"icon-allow-overlap\":true,\"icon-ignore-placement\":true,\"icon-size\":1", null, 0, 0);

        StringBuilder sb = new StringBuilder();
        sb.append("{\"version\":8,\"name\":\"Jeep Dash ").append(theme.name().toLowerCase(Locale.US)).append("\",");
        sb.append("\"glyphs\":").append(q(MapLimits.GLYPHS_URL)).append(',');
        sb.append("\"sources\":{");
        sb.append(q(SRC_VECTOR)).append(":{\"type\":\"vector\",\"url\":").append(q(MapLimits.TILEJSON_URL)).append(",\"maxzoom\":").append(MapLimits.VECTOR_MAX_ZOOM)
                .append(",\"attribution\":").append(q(MapLimits.ATTRIBUTION)).append("}");
        if (p.sat) sb.append(',').append(satSource());
        if (theme == Theme.COUNTY) sb.append(',').append(countySource(countyMaxZoom));
        if (!p.sat && dem) sb.append(',').append(demSource());
        for (String g : new String[]{SRC_DRIVE, SRC_BACK, SRC_ME, SRC_AREA, SRC_PUBLIC, SRC_SPOTS, SRC_PIN, SRC_ROUTE, SRC_WMA, SRC_CONTOURS, SRC_TRAIL, SRC_WET, SRC_NHD, SRC_CORBETT, SRC_COMMUTE_ALT, SRC_COMMUTE_LAB, SRC_OFFROAD})
            sb.append(',').append(q(g)).append(":{\"type\":\"geojson\",\"data\":").append(MapGeoJson.EMPTY).append('}');
        sb.append("},\"layers\":[").append(b.layers).append("]}");
        return sb.toString();
    }

    /**
     * The "Corbett (FWC map)" overlay (features traced from FWC's J.W. Corbett map, bundled with the app): light zone fills, trails dashed brown, unimproved
     * roads dashed dark, improved roads solid, route numbers and campsite letters. Plain fills, lines and a few hundred labels, nothing heavy for the GPU.
     */
    private static void corbettLayers(B b, P p, boolean on) {
        String vis = on ? "\"visibility\":\"visible\"" : "\"visibility\":\"none\"";
        String S = SRC_CORBETT;
        String line = vis + ",\"line-join\":\"round\",\"line-cap\":\"round\"";
        String halo = "\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.6";
        String zone = "[\"match\",[\"get\",\"z\"],\"rifles\",\"#2f80ed\",\"centerfire\",\"#9b51e0\",\"burnsed\",\"#f2994a\",\"bowman\",\"#27ae60\",\"closed\",\"#eb5757\",\"private\",\"#8e6e53\",\"#8a8a8a\"]";
        b.add("cb-zone-fill", "fill", S, null, eq("t", "zone"), vis, "\"fill-color\":" + zone + ",\"fill-opacity\":0.16", 9, 0);
        b.add("cb-zone-line", "line", S, null, eq("t", "zone"), line, "\"line-color\":" + zone + ",\"line-width\":1.2,\"line-opacity\":0.7", 10, 0);
        b.add("cb-canal", "line", S, null, eq("t", "canal"), line, "\"line-color\":" + q(p.sat ? "#7fc3ff" : "#4aa3ff") + ",\"line-width\":" + zoomSize(9, 0.8, 14, 2, 20, 4), 10, 0);
        b.add("cb-ft", "line", S, null, eq("t", "ft"), line, "\"line-color\":" + q(TRAIL_COLOR) + ",\"line-width\":" + zoomSize(9, 1.4, 14, 3, 20, 6) + ",\"line-dasharray\":[4,1.4]", 9, 0);
        b.add("cb-rail", "line", S, null, eq("t", "rail"), line, "\"line-color\":" + q(p.sat ? "#e0e0e0" : "#555555") + ",\"line-width\":" + zoomSize(9, 1, 14, 1.8, 20, 3) + ",\"line-dasharray\":[2,2]", 11, 0);
        b.add("cb-power", "line", S, null, eq("t", "power"), line, "\"line-color\":" + q(p.sat ? "#e8d27a" : "#7a6a1a") + ",\"line-width\":" + zoomSize(9, 0.8, 14, 1.4, 20, 2.4) + ",\"line-dasharray\":[6,2]", 10, 0);
        b.add("cb-paved", "line", S, null, eq("t", "paved"), line, "\"line-color\":" + q(p.sat ? "#ffffff" : "#444444") + ",\"line-width\":" + zoomSize(9, 1.4, 14, 3, 20, 6), 9, 0);
        b.add("cb-road-imp-casing", "line", S, null, all(in("t", "road", "route"), eq("k", "improved")), line, "\"line-color\":\"#ffffff\",\"line-opacity\":0.8,\"line-width\":" + zoomSize(9, 2.4, 14, 5, 20, 9), 10, 0);
        b.add("cb-road-imp", "line", S, null, all(in("t", "road", "route"), eq("k", "improved")), line, "\"line-color\":\"#222222\",\"line-width\":" + zoomSize(9, 1.4, 14, 3, 20, 6), 10, 0);
        b.add("cb-road-unimp", "line", S, null, all(in("t", "road", "route"), eq("k", "unimproved")), line, "\"line-color\":" + q(p.sat ? "#f5f5f5" : "#2b2b2b") + ",\"line-width\":" + zoomSize(9, 1.4, 14, 3, 20, 6) + ",\"line-dasharray\":[3.5,2]", 10, 0);
        b.add("cb-trail", "line", S, null, all(eq("t", "route"), eq("k", "trail")), line, "\"line-color\":" + q(p.sat ? "#d9a066" : "#8b5a2b") + ",\"line-width\":" + zoomSize(9, 1.3, 14, 2.8, 20, 5) + ",\"line-dasharray\":[1.6,1.6]", 10, 0);
        b.add("cb-route-label", "symbol", S, null, eq("t", "route"),
                vis + ",\"symbol-placement\":\"line\",\"symbol-spacing\":260,\"text-field\":[\"get\",\"n\"],\"text-font\":" + BOLD + ",\"text-size\":12,\"text-optional\":true",
                "\"text-color\":" + q(p.sat ? "#ffe2a8" : "#6b3d10") + "," + halo, 11, 0);
        b.add("cb-road-name", "symbol", S, null, eq("t", "road"),
                vis + ",\"symbol-placement\":\"line\",\"symbol-spacing\":320,\"text-field\":[\"get\",\"name\"],\"text-font\":" + REG + ",\"text-size\":11,\"text-optional\":true",
                "\"text-color\":" + q(p.sat ? "#ffffff" : "#222222") + "," + halo, 13, 0);
        b.add("cb-canal-name", "symbol", S, null, eq("t", "canal"),
                vis + ",\"symbol-placement\":\"line\",\"symbol-spacing\":380,\"text-field\":[\"get\",\"name\"],\"text-font\":" + ITALIC + ",\"text-size\":11,\"text-optional\":true",
                "\"text-color\":" + q(p.labelWater) + "," + halo, 12, 0);
        b.add("cb-pt", "circle", S, null, in("t", "check", "entrance", "site"), vis,
                "\"circle-radius\":" + zoomSize(9, 3.5, 14, 5.5, 20, 8) + ",\"circle-color\":[\"match\",[\"get\",\"t\"],\"check\",\"#111111\",\"entrance\",\"#e08a1e\",\"#2d9cdb\"],\"circle-stroke-color\":\"#ffffff\",\"circle-stroke-width\":1.6", 10, 0);
        b.add("cb-pt-name", "symbol", S, null, in("t", "check", "entrance", "site"),
                vis + ",\"text-field\":[\"get\",\"name\"],\"text-font\":" + REG + ",\"text-size\":11,\"text-anchor\":\"top\",\"text-offset\":[0,0.9],\"text-max-width\":9,\"text-optional\":true",
                "\"text-color\":" + q(p.sat ? "#ffffff" : "#222222") + "," + halo, 13, 0);
        b.add("cb-camp", "circle", S, null, eq("t", "camp"), vis,
                "\"circle-radius\":" + zoomSize(9, 5, 14, 8, 20, 12) + ",\"circle-color\":\"#2e8b3d\",\"circle-stroke-color\":\"#ffffff\",\"circle-stroke-width\":1.6", 10, 0);
        b.add("cb-camp-letter", "symbol", S, null, eq("t", "camp"),
                vis + ",\"text-field\":[\"get\",\"n\"],\"text-font\":" + BOLD + ",\"text-size\":" + zoomSize(9, 9, 14, 12, 20, 16) + ",\"text-allow-overlap\":true",
                "\"text-color\":\"#ffffff\"", 10, 0);
    }

    /** The county photos: a raster source whose address carries MapLibre's bbox token, limited to the county's box. */
    private static String countySource(int maxZoom) {
        double[] bb = CountyAerial.bounds();
        return q(SRC_COUNTY) + ":{\"type\":\"raster\",\"tiles\":[" + q(CountyAerial.tileTemplate()) + "],\"tileSize\":256,\"minzoom\":" + CountyAerial.MIN_SOURCE_ZOOM + ",\"maxzoom\":"
                + Math.max(10, Math.min(CountyAerial.VIEW_MAX_ZOOM, maxZoom)) + ",\"bounds\":[" + num(bb[0]) + "," + num(bb[1]) + "," + num(bb[2]) + "," + num(bb[3])
                + "],\"attribution\":" + q(CountyAerial.ATTRIBUTION) + "}";
    }

    /** The style the county photo download reads: only that source and one layer, so only county tiles are fetched, down to maxZoom. */
    public static String buildCountyDownload(int maxZoom) {
        return "{\"version\":8,\"name\":\"Jeep Dash county download\",\"sources\":{" + countySource(maxZoom) + "},\"layers\":["
                + "{\"id\":\"imagery-county\",\"type\":\"raster\",\"source\":\"" + SRC_COUNTY + "\"}]}";
    }

    private static String satSource() {
        return q(SRC_SAT) + ":{\"type\":\"raster\",\"tiles\":[" + q(MapLimits.SAT_URL) + "],\"tileSize\":256,\"minzoom\":0,\"maxzoom\":" + MapLimits.SAT_MAX_ZOOM
                + ",\"attribution\":" + q(MapLimits.SAT_ATTRIBUTION) + "}";
    }

    /** The style the satellite offline download reads: only the imagery source and one layer, so only imagery tiles are fetched. */
    public static String buildSatelliteDownload() {
        return "{\"version\":8,\"name\":\"Jeep Dash satellite download\",\"sources\":{" + satSource() + "},\"layers\":["
                + "{\"id\":\"imagery\",\"type\":\"raster\",\"source\":\"" + SRC_SAT + "\"}]}";
    }

    private static String roadColor(P p, String cls) {
        switch (cls) {
            case "motorway": return p.motorway;
            case "trunk": return p.trunk;
            case "primary": return p.primary;
            case "secondary": return p.secondary;
            case "tertiary": return p.tertiary;
            case "minor": return p.minor;
            case "service": return p.service;
            default: return p.trackBase;
        }
    }

    /** A circle colour that depends on the kind of place: fuel, food, shops, lodging and camping, services, the rest. */
    private static String poiColor(P p) {
        return "[\"match\",[\"get\",\"class\"],[\"fuel\",\"charging_station\"],\"#ffb300\",[\"grocery\",\"shop\",\"convenience\",\"clothing_store\",\"department_store\",\"pharmacy\"],\"#4da3ff\","
                + "[\"restaurant\",\"fast_food\",\"cafe\",\"bar\",\"beer\",\"ice_cream\"],\"#ff7a59\",[\"lodging\",\"campsite\",\"caravan_site\"],\"#b388ff\","
                + "[\"hospital\",\"doctor\",\"dentist\",\"police\",\"fire_station\"],\"#ff4d4d\",[\"parking\",\"bus\",\"railway\"],\"#8e9ab3\"," + q(p.poi) + "]";
    }

    private static void placeLayer(B b, P p, String id, String filter, int minz, int maxz, double s1, double s2, String font) {
        b.add(id, "symbol", SRC_VECTOR, "place", filter,
                "\"text-field\":" + NAME + ",\"text-font\":" + font + ",\"text-size\":" + zoomSize(minz, s1, minz + 5, (s1 + s2) / 2, minz + 10, s2)
                        + ",\"text-max-width\":8,\"text-padding\":4",
                "\"text-color\":" + q(p.label) + ",\"text-halo-color\":" + q(p.halo) + ",\"text-halo-width\":1.8", minz, maxz);
    }
}
