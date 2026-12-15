package com.strickland.jeepdash.core;

/**
 * The map's fixed numbers in one place: zoom ranges, the offline download limits of the free OpenFreeMap server, and the
 * (rough) average tile sizes used for the "about X MB" estimate shown before a download starts. The estimate is only
 * a planning figure; the finished download reports the real bytes.
 */
public final class MapLimits {
    private MapLimits() { }

    /** Vector tiles: the server's own top zoom (14); the map overzooms them up to {@link #VIEW_MAX_ZOOM}. */
    public static final int VECTOR_MIN_ZOOM = 0, VECTOR_MAX_ZOOM = 14, VIEW_MAX_ZOOM = 20;
    /** Terrain (Terrarium PNG) tiles: kept to z12 (about 38 m a pixel) so a download stays small; the shading overzooms above that. */
    public static final int DEM_MAX_ZOOM = 12;

    /** OpenFreeMap's terms: at most 3,000 tiles and 50 MB per offline download, 4 requests in flight, parts started by the user. */
    public static final int SERVER_MAX_TILES = 3000, MAX_PARALLEL = 4;
    public static final double SERVER_MAX_MB = 50;
    /** Parts are cut a little under the server's limits, because the phone's own tile cover can differ by a few percent. */
    public static final int PART_MAX_TILES = 2700;
    public static final double PART_MAX_MB = 42;
    /** Most parts one area may need; beyond this the area is too big to offer. */
    public static final int MAX_PARTS = 40;

    /** Average sizes (KB) for the estimate: a vector tile over mixed country and town, a Terrarium PNG. */
    public static final double VECTOR_TILE_KB = 14, DEM_TILE_KB = 40;
    /** Do not start a download with less than this much free space (bytes). */
    public static final long MIN_FREE_BYTES = 1024L * 1024 * 1024;

    public static final String TILEJSON_URL = "https://tiles.openfreemap.org/planet";
    public static final String GLYPHS_URL = "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf";
    public static final String DEM_URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png";
    public static final String ATTRIBUTION = "© OpenStreetMap contributors · OpenFreeMap";
    public static final String DEM_ATTRIBUTION = "Terrain: Mapzen/AWS Terrain Tiles, USGS 3DEP";

    /** Satellite: USGS The National Map imagery (public domain, US only), plain XYZ raster tiles (note the z/y/x order). The service lists levels to 23; level 18 is about 0.5 m a pixel here (2 ft), as sharp as the USGS imagery gets in Palm Beach County. */
    public static final String SAT_URL = "https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/{z}/{y}/{x}";
    public static final String SAT_HOST = "basemap.nationalmap.gov";
    public static final int SAT_MAX_ZOOM = 18;
    /** A free government service: a gentle request rate (at most 3 at once). */
    public static final int SAT_PARALLEL = 3;
    public static final double SAT_TILE_KB = 28;
    public static final String SAT_ATTRIBUTION = "Imagery: USGS The National Map";

    /** The User-Agent every tile request carries, so the server can tell this app apart. */
    public static String userAgent(String versionName) {
        return "JeepDash/" + (versionName == null || versionName.isEmpty() ? "dev" : versionName) + " (personal offline map)";
    }
}
