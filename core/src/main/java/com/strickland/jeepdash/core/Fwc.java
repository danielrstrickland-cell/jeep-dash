package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Florida Fish and Wildlife Conservation Commission (FWC) open data for a downloaded area: the datasets (every service address in the one
 * list below), the ArcGIS REST query for a bounding box and its paging, splitting a page into features, tagging each feature with its
 * dataset, and the words shown when one is tapped. Written against the documented ArcGIS REST "query" operation; the app fetches and stores
 * the pages. FWC publishes only these two datasets as open data (see README for the licence notes): roads and trails, hunt zones, closed
 * areas, campsites, check stations and gates are NOT on FWC's open data service, so they are not offered.
 */
public final class Fwc {
    private Fwc() { }

    public static final String ATTRIBUTION = "Wildlife management area data: Florida Fish and Wildlife Conservation Commission (FWC)";
    /** Shown with every FWC tap and in the WMA info card: never rules, seasons, permits or hunt dates. */
    public static final String REGS_NOTE = "Seasons, permits, hunt dates and closures are not in this data and change every year. Check FWC's current regulations (myfwc.com) before you go.";
    public static final int PAGE = 1000, MAX_PAGES = 20;
    public static final String PROP_DS = "_ds";

    public static final class Dataset {
        public final String id, label, license, metadataDate;
        /** Services tried in order until one answers (layer addresses, no trailing slash). */
        public final String[] services;
        public final boolean polygons;
        /** Attribute names kept for the tap text, in the order shown, with their labels. */
        public final String[][] fields;

        Dataset(String id, String label, boolean polygons, String license, String metadataDate, String[] services, String[][] fields) {
            this.id = id; this.label = label; this.polygons = polygons; this.license = license; this.metadataDate = metadataDate;
            this.services = services; this.fields = fields;
        }
    }

    private static final String HOST = "https://gis.myfwc.com/mapping/rest/services/Open_Data/";

    /** The datasets fetched for an area, in order. Only FWC's own Open_Data services, whose metadata or service page carries no use restriction. */
    public static final List<Dataset> DATASETS = new ArrayList<>();

    static {
        DATASETS.add(new Dataset("wma", "Wildlife management area boundaries", true,
                "FWC metadata: \"unrestricted\" and \"in the public domain\"; credit FWC, do not present as anything but an FWC dataset",
                "2020-01-01",
                new String[]{HOST + "Wildlife_Management_Areas_Florida/MapServer/1"},
                new String[][]{{"NAME_WMA", "Name"}, {"NAME", "Name"}, {"TYPE", "Type"}, {"MGT_TYPE", "Managed as"}, {"FWC_REGION", "FWC region"},
                        {"AREA_SQMI", "Area (sq mi)"}, {"WEBSITE", "Website"}, {"YR_LAST_UP", "Year last updated"}, {"MTH_LST_UP", "Month last updated"}}));
        DATASETS.add(new Dataset("ent", "Wildlife management area entrances", false,
                "FWC Open_Data service, no use restriction stated; \"intended as a general reference map only\"; credit FWC",
                "",
                new String[]{HOST + "Wildlife_Management_Area_Entrances_Florida/MapServer/0"},
                new String[][]{{"NAME_ENT", "Entrance"}, {"NAME_WMA", "Area"}, {"TYPE_ENT", "Type"}, {"TYPE_MGT", "Managed as"}, {"WEBSITE", "Website"}}));
    }

    public static Dataset dataset(String id) {
        for (Dataset d : DATASETS) if (d.id.equals(id)) return d;
        return null;
    }

    /** Layer query URL for a bounding box and a page starting at offset (GeoJSON, WGS 84). */
    public static String queryUrl(String service, double south, double west, double north, double east, int offset) {
        String env = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", west, south, east, north);
        return service + "/query?where=1%3D1&geometry=" + env + "&geometryType=esriGeometryEnvelope&inSR=4326&spatialRel=esriSpatialRelIntersects"
                + "&outSR=4326&outFields=*&returnGeometry=true&geometryPrecision=6&orderByFields=OBJECTID&resultOffset=" + offset
                + "&resultRecordCount=" + PAGE + "&f=geojson";
    }

    /** The service's own description (for its last edit date). */
    public static String infoUrl(String service) { return service + "?f=json"; }

    /** Offset of the next page, or -1 when this was the last. */
    public static int nextOffset(int offset, int returned, boolean exceeded) {
        if (returned <= 0) return -1;
        if (!exceeded && returned < PAGE) return -1;
        int next = offset + returned;
        return next / PAGE >= MAX_PAGES ? -1 : next;
    }

    /** True when the page says the service has more ("exceededTransferLimit":true, at the top or in "properties"). */
    public static boolean exceeded(String page) {
        return page != null && page.replace(" ", "").contains("\"exceededTransferLimit\":true");
    }

    /** The service answered with an error object ({"error":{...}}) instead of features. */
    public static String errorIn(String page) {
        if (page == null) return "empty answer";
        String p = page.trim();
        int e = p.indexOf("\"error\"");
        if (e >= 0 && p.indexOf("\"features\"") < 0) {
            int m = p.indexOf("\"message\"", e);
            int c = p.indexOf("\"code\"", e);
            String code = "";
            if (c >= 0) {
                int i = c + 6;
                while (i < p.length() && !Character.isDigit(p.charAt(i))) i++;
                int j = i;
                while (j < p.length() && Character.isDigit(p.charAt(j))) j++;
                code = i < j ? p.substring(i, j) : "";
            }
            String msg = "";
            if (m >= 0) {
                int q1 = p.indexOf('"', p.indexOf(':', m) + 1), q2 = q1 < 0 ? -1 : p.indexOf('"', q1 + 1);
                if (q1 >= 0 && q2 > q1) msg = p.substring(q1 + 1, q2);
            }
            return "service said " + (code.isEmpty() ? "error" : code) + (msg.isEmpty() ? "" : " (" + msg + ")");
        }
        return null;
    }

    /** The raw JSON text of each feature of the page's "features" array (braces matched, strings respected). */
    public static List<String> features(String page) {
        List<String> out = new ArrayList<>();
        if (page == null) return out;
        int k = page.indexOf("\"features\"");
        if (k < 0) return out;
        int i = page.indexOf('[', k);
        if (i < 0) return out;
        i++;
        int depth = 0, start = -1;
        boolean inStr = false;
        for (; i < page.length(); i++) {
            char c = page.charAt(i);
            if (inStr) {
                if (c == '\\') i++;
                else if (c == '"') inStr = false;
                continue;
            }
            if (c == '"') inStr = true;
            else if (c == '{') { if (depth++ == 0) start = i; }
            else if (c == '}') { if (--depth == 0 && start >= 0) { out.add(page.substring(start, i + 1)); start = -1; } }
            else if (c == ']' && depth == 0) break;
        }
        return out;
    }

    /** True when a feature has no usable geometry ("geometry":null or missing). */
    public static boolean noGeometry(String feature) {
        String f = feature.replace(" ", "");
        return !f.contains("\"geometry\":{");
    }

    /** The feature with "_ds":"id" added to its properties (so one map source can hold several datasets). */
    public static String tag(String feature, String dsId) {
        String t = "\"" + PROP_DS + "\":\"" + dsId + "\"";
        int p = feature.indexOf("\"properties\"");
        if (p < 0) {
            int end = feature.lastIndexOf('}');
            return end < 0 ? feature : feature.substring(0, end) + ",\"properties\":{" + t + "}}";
        }
        int colon = feature.indexOf(':', p);
        int i = colon + 1;
        while (i < feature.length() && Character.isWhitespace(feature.charAt(i))) i++;
        if (feature.startsWith("null", i)) return feature.substring(0, i) + "{" + t + "}" + feature.substring(i + 4);
        if (i < feature.length() && feature.charAt(i) == '{') {
            int j = i + 1;
            while (j < feature.length() && Character.isWhitespace(feature.charAt(j))) j++;
            boolean empty = j < feature.length() && feature.charAt(j) == '}';
            return feature.substring(0, i + 1) + t + (empty ? "" : ",") + feature.substring(i + 1);
        }
        return feature;
    }

    /** The tap text: dataset title, each kept attribute that has a value, then the regulations note. {@code value} gives an attribute or null. */
    public static String describe(Dataset d, java.util.function.Function<String, String> value, String fetched) {
        StringBuilder b = new StringBuilder(d.label);
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String[] f : d.fields) {
            String v = value.apply(f[0]);
            if (v == null || v.trim().isEmpty() || v.equals("null") || !seen.add(f[1])) continue;
            b.append('\n').append(f[1]).append(": ").append(v.trim());
        }
        b.append("\n\nSource: FWC open data");
        if (!d.metadataDate.isEmpty()) b.append(" (dataset dated ").append(d.metadataDate).append(")");
        if (fetched != null && !fetched.isEmpty()) b.append(", fetched ").append(fetched);
        b.append(".\n").append(REGS_NOTE);
        return b.toString();
    }

    /** Seconds-or-millis epoch to a date (ArcGIS gives milliseconds). */
    public static String dateOfEpoch(long v) { return MapDl.date(v < 100_000_000_000L ? v * 1000 : v); }

    /** The last edit date (epoch ms) a layer's "?f=json" description gives, or 0. */
    public static long lastEdit(String info) {
        if (info == null) return 0;
        int i = info.indexOf("\"lastEditDate\"");
        if (i < 0) return 0;
        i = info.indexOf(':', i) + 1;
        while (i < info.length() && !Character.isDigit(info.charAt(i))) { if (info.charAt(i) == 'n') return 0; i++; }
        int j = i;
        while (j < info.length() && Character.isDigit(info.charAt(j))) j++;
        try { return Long.parseLong(info.substring(i, j)); } catch (NumberFormatException e) { return 0; }
    }
}
