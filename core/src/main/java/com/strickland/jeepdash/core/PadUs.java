package com.strickland.jeepdash.core;

import java.util.Locale;

/**
 * PAD-US (USGS Protected Areas Database of the United States, public domain): the public land overlay. This class builds the ArcGIS REST
 * query that fetches the polygons for an area's bounding box (GeoJSON, a page at a time), decides when to ask for the next page, and
 * turns the manager and access codes into words. Written against the documented ArcGIS REST "query" operation; the app fetches and stores
 * the pages.
 */
public final class PadUs {
    private PadUs() { }

    /**
     * Services tried in order until one answers. The first is USGS's PAD-US 3 "Manager Name" feature layer on ArcGIS Online, then the USGS
     * GAP server's PAD-US 3 map service layer. Each is a layer with the fields Unit_Nm, Mang_Name, Pub_Access and Des_Tp.
     */
    public static final String[] SERVICES = {
            "https://services.arcgis.com/v01gqwM5QqNysAAi/arcgis/rest/services/Manager_Name/FeatureServer/0",
            "https://gis1.usgs.gov/arcgis/rest/services/padus3/Manager_Name/MapServer/0"};
    public static final String FIELDS = "Unit_Nm,Mang_Name,Pub_Access,Des_Tp";
    public static final String ATTRIBUTION = "Public land: USGS PAD-US";
    /** Features asked for per page (the services cap a page at 1,000 to 2,000). */
    public static final int PAGE = 500;
    /** Most pages one area may take (a safety stop: 100 pages is 50,000 polygons). */
    public static final int MAX_PAGES = 100;

    /** Layer query URL for a bounding box (south, west, north, east) and a page starting at offset. */
    public static String queryUrl(String service, double south, double west, double north, double east, int offset) {
        String env = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", west, south, east, north);
        return service + "/query?where=1%3D1&geometry=" + env + "&geometryType=esriGeometryEnvelope&inSR=4326&spatialRel=esriSpatialRelIntersects"
                + "&outSR=4326&outFields=" + FIELDS + "&returnGeometry=true&geometryPrecision=5&maxAllowableOffset=0.00004"
                + "&orderByFields=OBJECTID&resultOffset=" + offset + "&resultRecordCount=" + PAGE + "&f=geojson";
    }

    /** Offset of the next page, or -1 when this was the last: the service said it had more (exceededTransferLimit) or the page came back full. */
    public static int nextOffset(int offset, int returned, boolean exceeded) {
        if (returned <= 0) return -1;
        if (!exceeded && returned < PAGE) return -1;
        int next = offset + returned;
        return next / PAGE >= MAX_PAGES ? -1 : next;
    }

    public static String manager(String code) {
        if (code == null) return "Unknown";
        switch (code.trim().toUpperCase(Locale.US)) {
            case "NPS": return "National Park Service";
            case "USFS": return "US Forest Service";
            case "FWS": return "US Fish & Wildlife Service";
            case "BLM": return "Bureau of Land Management";
            case "USACE": return "Army Corps of Engineers";
            case "BOR": return "Bureau of Reclamation";
            case "DOD": return "Department of Defense";
            case "DOE": return "Department of Energy";
            case "TVA": return "Tennessee Valley Authority";
            case "NOAA": return "NOAA";
            case "SFW": return "State fish & wildlife";
            case "SPR": return "State parks & recreation";
            case "SDNR": return "State natural resources";
            case "SLB": return "State land board";
            case "SDOL": return "State department of land";
            case "SDC": return "State conservation";
            case "SOTH": return "State other";
            case "SDOT": return "State transportation";
            case "SU": return "State";
            case "CITY": return "City";
            case "CNTY": return "County";
            case "REG": return "Regional agency";
            case "LOC": return "Local government";
            case "NGO": return "Non-profit";
            case "PVT": return "Private";
            case "JNT": return "Joint management";
            case "TRIB": return "Tribal";
            case "UNK": return "Unknown";
            case "UNKL": return "Unknown local";
            case "UNKS": return "Unknown state";
            default: return code.trim();
        }
    }

    public static String access(String code) {
        if (code == null) return "Unknown";
        switch (code.trim().toUpperCase(Locale.US)) {
            case "OA": return "Open access";
            case "RA": return "Restricted access (permit or fee, or seasonal)";
            case "XA": return "Closed to the public";
            case "UK": return "Unknown";
            default: return code.trim();
        }
    }

    /** The tap text: name, manager, access. */
    public static String describe(String name, String managerCode, String accessCode) {
        String n = name == null || name.trim().isEmpty() ? "Public land" : name.trim();
        return n + "\nManager: " + manager(managerCode) + "\nPublic access: " + access(accessCode);
    }
}
