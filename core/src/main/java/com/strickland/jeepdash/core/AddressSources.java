package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Where the address data comes from: the one place for every service address of the county address packs and the Census geocoder.
 * Written against the documented ArcGIS REST "query" operation and the Census TIGER/Line folder layout; the build machine could not reach
 * these hosts, so the addresses below were taken from the public service directories and are not tested from here.
 */
public final class AddressSources {
    private AddressSources() { }

    /** US Census Geocoder (public domain, no key): the only online geocoder, used only when nothing offline matched. */
    public static final String CENSUS_GEOCODER = "https://geocoding.geo.census.gov/geocoder/locations/onelineaddress";
    public static final String CENSUS_BENCHMARK = "Public_AR_Current";
    /** Folder years tried newest first for the TIGER/Line address ranges. */
    public static final int[] TIGER_YEARS = {2025, 2024, 2023};
    public static final String TIGER_HOST = "https://www2.census.gov/geo/tiger/";

    public static final int PAGE = 1000, MAX_PAGES = 2000;

    /** Names of the ArcGIS attributes of a county's address layer ("" = the layer has none). */
    public static final class Fields {
        public final String number, pre, name, type, post, unit, city, city2, zip;

        public Fields(String number, String pre, String name, String type, String post, String unit, String city, String city2, String zip) {
            this.number = number; this.pre = pre; this.name = name; this.type = type; this.post = post; this.unit = unit; this.city = city; this.city2 = city2; this.zip = zip;
        }

        public String[] outFields() {
            List<String> l = new ArrayList<>();
            for (String f : new String[]{number, pre, name, type, post, unit, city, city2, zip}) if (f != null && !f.isEmpty() && !l.contains(f)) l.add(f);
            return l.toArray(new String[0]);
        }
    }

    public static final class County {
        public final String id, fips, name, shortName, license;
        /** Approximate bounding box (generous; the pack covers the whole county). */
        public final double south, west, north, east;
        /** Address point layers tried in order (layer addresses, no trailing slash). Empty = no verified county point layer: ranges only. */
        public final String[] pointServices;
        public final Fields fields;
        public final double estPointsMb, estRangesMb;

        County(String fips, String name, String shortName, double south, double west, double north, double east, String[] pointServices, Fields fields,
               double estPointsMb, double estRangesMb, String license) {
            this.id = "addr:" + fips; this.fips = fips; this.name = name; this.shortName = shortName; this.south = south; this.west = west; this.north = north;
            this.east = east; this.pointServices = pointServices; this.fields = fields; this.estPointsMb = estPointsMb; this.estRangesMb = estRangesMb; this.license = license;
        }

        public boolean touches(double s, double w, double n, double e) { return s <= north && n >= south && w <= east && e >= west; }

        public String title() { return "Address pack: " + name; }
    }

    public static final List<County> COUNTIES = new ArrayList<>();

    static {
        // Palm Beach County: Planning Division "Situs Address" layer of the county's OpenData folder (ArcGIS Server directory lists it; the layer
        // states no copyright or terms; Florida public records, chapter 119). Field names from the layer description.
        COUNTIES.add(new County("12099", "Palm Beach County", "Palm Beach", 26.31, -81.06, 26.98, -79.99,
                new String[]{"https://pbcmaps.pbcgov.org/arcgis/rest/services/OpenData/open_data_v2/FeatureServer/0"},
                new Fields("STREET_NO", "", "STREET_NAME", "STREET_SUFFIX", "", "APARTMENT", "CITY", "ZIP_CITY", "ZIP_CODE"),
                110, 25,
                "Palm Beach County Planning Division, Situs Address layer (county OpenData service). The layer states no copyright or terms of use; Florida public record. "
                        + "US Census TIGER/Line address ranges are public domain."));
        // St. Lucie County: no address point layer could be confirmed from the public directories, so the pack is the Census TIGER/Line ranges
        // until a verified layer address is added to pointServices.
        COUNTIES.add(new County("12111", "St. Lucie County", "St. Lucie", 27.05, -80.90, 27.56, -80.10,
                new String[0],
                new Fields("", "", "", "", "", "", "", "", ""),
                0, 8,
                "US Census TIGER/Line address ranges (public domain). No St. Lucie County address point layer is used yet."));
    }

    public static County county(String fipsOrId) {
        for (County c : COUNTIES) if (c.fips.equals(fipsOrId) || c.id.equals(fipsOrId)) return c;
        return null;
    }

    /** Counties a box touches (for ticking "Address search (county)" by default). */
    public static List<County> touching(double s, double w, double n, double e) {
        List<County> out = new ArrayList<>();
        for (County c : COUNTIES) if (c.touches(s, w, n, e)) out.add(c);
        return out;
    }

    // ---------------- ArcGIS ----------------

    /** Layer query URL for a whole-county box and a page at offset: JSON (Esri JSON), WGS 84 points, ordered by OBJECTID so paging is stable. */
    public static String pointsUrl(County c, String service, int offset) {
        String env = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", c.west, c.south, c.east, c.north);
        return service + "/query?where=1%3D1&geometry=" + env + "&geometryType=esriGeometryEnvelope&inSR=4326&spatialRel=esriSpatialRelIntersects"
                + "&outFields=" + String.join(",", c.fields.outFields()) + "&returnGeometry=true&outSR=4326&geometryPrecision=6&orderByFields=OBJECTID"
                + "&resultOffset=" + offset + "&resultRecordCount=" + PAGE + "&f=json";
    }

    public static String countUrl(County c, String service) {
        String env = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", c.west, c.south, c.east, c.north);
        return service + "/query?where=1%3D1&geometry=" + env + "&geometryType=esriGeometryEnvelope&inSR=4326&spatialRel=esriSpatialRelIntersects&returnCountOnly=true&f=json";
    }

    /** Offset of the next page, or -1 when this was the last. */
    public static int nextOffset(int offset, int returned, boolean exceeded) {
        if (returned <= 0) return -1;
        if (!exceeded && returned < PAGE) return -1;
        int next = offset + returned;
        return next / PAGE >= MAX_PAGES ? -1 : next;
    }

    /** The count out of a returnCountOnly answer, or -1. */
    public static long countIn(String page) {
        try {
            Object o = Json.parse(page);
            if (o instanceof java.util.Map) {
                Object c = ((java.util.Map<?, ?>) o).get("count");
                if (c instanceof Number) return ((Number) c).longValue();
            }
        } catch (RuntimeException ignored) { /* not JSON */ }
        return -1;
    }

    /** One page of an address layer: the points (those with a house number, a street and a position) and whether the service says there is more. */
    public static final class Page {
        public final List<AddressSearch.Point> points = new ArrayList<>();
        public int features;
        public boolean exceeded;
        public String error;
    }

    @SuppressWarnings("unchecked")
    public static Page parsePage(String text, Fields f) {
        Page p = new Page();
        String err = Fwc.errorIn(text);
        if (err != null) { p.error = err; return p; }
        Object root;
        try { root = Json.parse(text); } catch (RuntimeException e) { p.error = "the answer was not JSON"; return p; }
        if (!(root instanceof java.util.Map)) { p.error = "the answer was not JSON"; return p; }
        java.util.Map<String, Object> m = (java.util.Map<String, Object>) root;
        Object ex = m.get("exceededTransferLimit");
        p.exceeded = Boolean.TRUE.equals(ex);
        Object feats = m.get("features");
        if (!(feats instanceof List)) { p.error = "the answer had no features list"; return p; }
        for (Object fo : (List<Object>) feats) {
            if (!(fo instanceof java.util.Map)) continue;
            java.util.Map<String, Object> feat = (java.util.Map<String, Object>) fo;
            p.features++;
            Object ao = feat.get("attributes"), go = feat.get("geometry");
            if (!(ao instanceof java.util.Map) || !(go instanceof java.util.Map)) continue;
            java.util.Map<String, Object> a = (java.util.Map<String, Object>) ao, g = (java.util.Map<String, Object>) go;
            Object x = g.get("x"), y = g.get("y");
            if (!(x instanceof Number) || !(y instanceof Number)) continue;
            double lon = ((Number) x).doubleValue(), lat = ((Number) y).doubleValue();
            if (Math.abs(lat) > 90 || Math.abs(lon) > 180) continue;
            String city = str(a, f.city);
            if (city.isEmpty()) city = str(a, f.city2);
            AddressParse.Parsed q = AddressParse.fromColumns(str(a, f.number), str(a, f.unit), str(a, f.pre), str(a, f.name), str(a, f.type), str(a, f.post), city, str(a, f.zip));
            if (q.num < 0 || q.name.isEmpty()) continue;
            p.points.add(new AddressSearch.Point(q.number, q.num, q.unit, q.pre, q.name, q.type, q.post, q.city, q.zip, lat, lon));
        }
        return p;
    }

    private static String str(java.util.Map<String, Object> a, String k) {
        if (k == null || k.isEmpty()) return "";
        Object v = a.get(k);
        if (v == null) return "";
        if (v instanceof Double && ((Double) v) == Math.rint((Double) v)) return String.valueOf(((Double) v).longValue());
        return String.valueOf(v).trim();
    }

    // ---------------- TIGER ----------------

    public static String tigerUrl(County c, int year) {
        return TIGER_HOST + "TIGER" + year + "/ADDRFEAT/tl_" + year + "_" + c.fips + "_addrfeat.zip";
    }

    // ---------------- Census geocoder ----------------

    /** The one online request: only the typed address text, nothing else. */
    public static String censusUrl(String address) {
        try {
            return CENSUS_GEOCODER + "?address=" + java.net.URLEncoder.encode(address == null ? "" : address.trim(), "UTF-8") + "&benchmark=" + CENSUS_BENCHMARK + "&format=json";
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Matches out of a Census geocoder answer (result.addressMatches[].matchedAddress and coordinates x = lon, y = lat). */
    @SuppressWarnings("unchecked")
    public static List<AddressSearch.Hit> parseCensus(String text) {
        List<AddressSearch.Hit> out = new ArrayList<>();
        try {
            Object root = Json.parse(text);
            if (!(root instanceof java.util.Map)) return out;
            Object res = ((java.util.Map<String, Object>) root).get("result");
            if (!(res instanceof java.util.Map)) return out;
            Object ms = ((java.util.Map<String, Object>) res).get("addressMatches");
            if (!(ms instanceof List)) return out;
            for (Object mo : (List<Object>) ms) {
                if (!(mo instanceof java.util.Map)) continue;
                java.util.Map<String, Object> m = (java.util.Map<String, Object>) mo;
                Object co = m.get("coordinates"), ma = m.get("matchedAddress");
                if (!(co instanceof java.util.Map) || ma == null) continue;
                Object x = ((java.util.Map<String, Object>) co).get("x"), y = ((java.util.Map<String, Object>) co).get("y");
                if (!(x instanceof Number) || !(y instanceof Number)) continue;
                out.add(new AddressSearch.Hit(String.valueOf(ma), AddressSearch.SRC_ONLINE, ((Number) y).doubleValue(), ((Number) x).doubleValue(), 60));
            }
        } catch (RuntimeException ignored) { /* unreadable answer: no hits */ }
        return out;
    }
}
