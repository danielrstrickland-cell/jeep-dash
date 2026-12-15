package com.strickland.jeepdash.core;

import java.util.Locale;

/**
 * Palm Beach County's 2025 aerial photos (flown January 2025, 4 bands: red, green, blue and near infrared) as a map layer, with no Android.
 *
 * <p>The county serves them from an ArcGIS ImageServer. An ImageServer has no tile cache and no /tile/z/y/x address; it draws any box on
 * request with the documented {@code exportImage} operation. So the map source is an ordinary raster source whose tile address carries
 * MapLibre's {@code {bbox-epsg-3857}} token: MapLibre fills in each tile's box in Web Mercator metres and the server draws exactly that
 * square (256 by 256 pixels, JPEG, bands 0,1,2 = red, green, blue; the infrared band is left out). {@link #exportUrl} does the same sum in
 * plain Java, so the address can be checked and tested.
 *
 * <p>Licence: the service's licence fields are blank. Personal use, fetched gently (two requests at a time, Wi-Fi only, saved so each tile
 * is fetched once). Credit: {@link #ATTRIBUTION}. Nothing here was checked against the live service from the build machine (it cannot reach
 * it); {@link #checkInfo} verifies the service's own description when a download starts.
 */
public final class CountyAerial {
    private CountyAerial() { }

    public static final String SERVICE = "https://gis.pbcgov.org/image/rest/services/Aerialphotography_2025_Webmercator/ImageServer";
    public static final String HOST = "gis.pbcgov.org";
    public static final String ATTRIBUTION = "Imagery: Palm Beach County, 2025";
    public static final String LABEL = "County 2025 (Palm Beach)";
    /** At most this many requests at once to the county's server. */
    public static final int PARALLEL = 2;
    public static final int VIEW_MAX_ZOOM = 20;
    /** Average JPEG size of one 256 px tile, for the estimate. */
    public static final double TILE_KB = 22;
    /** The most tiles one area may ask for (about 3 GB), and the biggest area offered at all. */
    public static final long TILE_BUDGET = 150_000;
    public static final double MAX_SQMI = 750;      // the whole Delray Beach to Jupiter box (about 700) fits, at zoom 18 within the tile budget
    public static final int MIN_DOWNLOAD_ZOOM = 12;
    /** No county tile is asked for below this zoom (one tile would be a whole county of blank edges); the USGS imagery shows there. */
    public static final int MIN_SOURCE_ZOOM = 10;

    /** MapLibre's token for the tile's box (Web Mercator metres, west,south,east,north). */
    public static final String BBOX_TOKEN = "{bbox-epsg-3857}";

    /** The county's outline, coarse (about a mile): south edge at the Broward line, the coast, the Martin County line, the lake side. (lat, lon) pairs. */
    private static final double[][] COUNTY = {
            {26.318, -80.875}, {26.318, -80.068}, {26.40, -80.066}, {26.52, -80.035}, {26.65, -80.034}, {26.80, -80.030},
            {26.90, -80.040}, {26.975, -80.070}, {26.975, -80.875}};

    /** The tile address for a raster source: the county draws each box MapLibre asks for. */
    public static String tileTemplate() {
        return SERVICE + "/exportImage?bbox=" + BBOX_TOKEN + "&bboxSR=3857&imageSR=3857&size=256,256&format=jpg&bandIds=0,1,2&f=image";
    }

    /** The service's own description, to check it before downloading. */
    public static String infoUrl() { return SERVICE + "?f=pjson"; }

    /** The county box the raster source is limited to (west, south, east, north); tiles outside it are never asked for, so the USGS imagery shows there. */
    public static double[] bounds() { return new double[]{-80.875, 26.318, -80.03, 26.975}; }

    // ---------------- Web Mercator ----------------

    private static final double R = 6378137.0, ORIGIN = Math.PI * R;

    public static double mercX(double lon) { return Math.toRadians(lon) * R; }

    public static double mercY(double lat) { return Math.log(Math.tan(Math.PI / 4 + Math.toRadians(lat) / 2)) * R; }

    /** A tile's box in Web Mercator metres: west, south, east, north (what MapLibre puts in place of the token). */
    public static double[] bbox(int z, int x, int y) {
        double size = 2 * ORIGIN / (1L << z);
        double west = -ORIGIN + x * size, north = ORIGIN - y * size;
        return new double[]{west, north - size, west + size, north};
    }

    /** The full request address for one tile. */
    public static String exportUrl(int z, int x, int y) {
        double[] b = bbox(z, x, y);
        return tileTemplate().replace(BBOX_TOKEN, String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", b[0], b[1], b[2], b[3]));
    }

    // ---------------- where it applies ----------------

    public static boolean inCounty(double lat, double lon) {
        boolean in = false;
        for (int i = 0, j = COUNTY.length - 1; i < COUNTY.length; j = i++) {
            if ((COUNTY[i][0] > lat) != (COUNTY[j][0] > lat)
                    && lon < (COUNTY[j][1] - COUNTY[i][1]) * (lat - COUNTY[i][0]) / (COUNTY[j][0] - COUNTY[i][0]) + COUNTY[i][1]) in = !in;
        }
        return in;
    }

    /** How far (degrees, about a mile) a corner may stick out past the county box: a box drawn along the coast reaches into the sea. */
    private static final double EDGE_DEG = 0.02;

    /**
     * True when the shape's centre lies inside the county outline and every corner is inside the county or at most about a mile
     * past the county box (the coast, the Martin County line). The few tiles past the line come back as plain ground or sea.
     */
    public static boolean inCounty(GeoPoly p) {
        double[] b = bounds();
        for (int i = 0; i < p.size(); i++) {
            double la = p.lat[i], lo = p.lon[i];
            if (inCounty(la, lo)) continue;
            if (lo < b[0] - EDGE_DEG || la < b[1] - EDGE_DEG || lo > b[2] + EDGE_DEG || la > b[3] + EDGE_DEG) return false;
        }
        return inCounty((p.minLat() + p.maxLat()) / 2, (p.minLon() + p.maxLon()) / 2);
    }

    /** What an area may have: whether it is offered, how far in it is downloaded, how many tiles and about how big, or why not. */
    public static final class Offer {
        public final boolean ok;
        public final int maxZoom;
        public final long tiles;
        public final String why;

        Offer(boolean ok, int maxZoom, long tiles, String why) { this.ok = ok; this.maxZoom = maxZoom; this.tiles = tiles; this.why = why; }

        public double estMb() { return tiles * TILE_KB / 1024.0; }

        public String sizeText() { return estMb() >= 1024 ? String.format(Locale.US, "%.1f GB", estMb() / 1024) : Math.round(estMb()) + " MB"; }
    }

    /** The area's offer: inside the county, not too big, and the deepest zoom (up to 20) whose tile count stays within {@link #TILE_BUDGET}. */
    public static Offer offer(GeoPoly shape) {
        if (!inCounty(shape)) return new Offer(false, 0, 0, "This area is not inside Palm Beach County, so the county photos do not cover it (USGS imagery is used there).");
        double sq = shape.areaSqMi();
        if (sq > MAX_SQMI) return new Offer(false, 0, 0, String.format(Locale.US,
                "This area is %.0f sq mi: too big for the county photos (the limit is %.0f sq mi). Draw a smaller area.", sq, MAX_SQMI));
        for (int z = VIEW_MAX_ZOOM; z >= MIN_DOWNLOAD_ZOOM; z--) {
            long t = MapTiles.tiles(shape, 0, z);
            if (t <= TILE_BUDGET) return new Offer(true, z, t, "");
        }
        return new Offer(false, 0, 0, "This area is too big for the county photos. Draw a smaller area.");
    }

    // ---------------- the service's description ----------------

    /** Null when the service's {@code ?f=pjson} answer looks like the aerial ImageServer (3 or more bands, a Web Mercator extent), else why not. */
    public static String checkInfo(String json) {
        if (json == null || json.trim().isEmpty()) return "the county server gave an empty answer";
        String e = Fwc.errorIn(json);
        if (e != null) return e;
        String j = json.replace(" ", "");
        if (!j.contains("\"bandCount\":")) return "the county server's answer was not an image service description";
        int i = j.indexOf("\"bandCount\":") + 12, k = i;
        while (k < j.length() && Character.isDigit(j.charAt(k))) k++;
        int bands = 0;
        try { bands = Integer.parseInt(j.substring(i, k)); } catch (NumberFormatException ignored) { /* stays 0 */ }
        if (bands < 3) return "the county image service has " + bands + " band" + (bands == 1 ? "" : "s") + ", not colour photos";
        if (!j.contains("\"fullExtent\"") && !j.contains("\"extent\"")) return "the county image service gave no extent";
        return null;
    }
}
