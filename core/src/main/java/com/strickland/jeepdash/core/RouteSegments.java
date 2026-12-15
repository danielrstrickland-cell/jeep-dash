package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The routing data files (BRouter "rd5" segments): one file per 5 by 5 degree square, named by its south-west corner, for example
 * W85_N25.rd5 covers longitude -85 to -80 and latitude 25 to 30 (all of South Florida west of the 80th meridian). They are fetched
 * from brouter.de (OpenStreetMap data, ODbL) with the map area and kept on the tablet; routing then needs no connection.
 */
public final class RouteSegments {
    private RouteSegments() { }

    public static final String BASE_URL = "https://brouter.de/brouter/segments4/";
    /** The tag table that goes with the server's segment files (fetched with them; the copy in the app is the fallback). */
    public static final String LOOKUPS_URL = "https://brouter.de/brouter/profiles2/lookups.dat";
    public static final String SUFFIX = ".rd5";
    public static final String ATTRIBUTION = "Routing: BRouter · © OpenStreetMap contributors";
    /** No area may ask for more squares than this (a typing slip, not a real area). */
    public static final int MAX_FILES = 6;

    /** The square holding a point, for example "W85_N25". */
    public static String name(double lat, double lon) {
        int lo = (int) Math.floor(lon / 5.0) * 5, la = (int) Math.floor(lat / 5.0) * 5;
        return (lo < 0 ? "W" + (-lo) : "E" + lo) + "_" + (la < 0 ? "S" + (-la) : "N" + la);
    }

    /** Every square a box touches, west to east then south to north. An edge exactly on a 5 degree line does not pull in the next square. */
    public static List<String> names(double south, double west, double north, double east) {
        List<String> out = new ArrayList<>();
        if (north < south || east < west) return out;
        double eps = 1e-9;
        int lo0 = (int) Math.floor(west / 5.0) * 5, lo1 = (int) Math.floor((east - eps) / 5.0) * 5;
        int la0 = (int) Math.floor(south / 5.0) * 5, la1 = (int) Math.floor((north - eps) / 5.0) * 5;
        if (lo1 < lo0) lo1 = lo0;
        if (la1 < la0) la1 = la0;
        for (int la = la0; la <= la1; la += 5)
            for (int lo = lo0; lo <= lo1; lo += 5) {
                if (la < -90 || la >= 90 || lo < -180 || lo >= 180) continue;
                out.add(name(la + 1, lo + 1));
            }
        return out;
    }

    public static String url(String name) { return BASE_URL + name + SUFFIX; }

    /**
     * The tag-table version a segment file was built with, read from its first 8 bytes (the top 16 bits of the first number),
     * or -1 when the bytes are not a segment file's start. The router refuses a file whose version differs from its table's.
     */
    public static int lookupVersion(byte[] head) {
        if (head == null || head.length < 8) return -1;
        int v = ((head[0] & 0xff) << 8) | (head[1] & 0xff);
        return v > 0 && v < 1000 ? v : -1;
    }

    /** The version line of a lookups.dat text ("---lookupversion:10"), or -1. */
    public static int tableVersion(String lookupsText) {
        if (lookupsText == null) return -1;
        int at = lookupsText.indexOf("---lookupversion:");
        if (at < 0) return -1;
        int i = at + 17, j = i;
        while (j < lookupsText.length() && Character.isDigit(lookupsText.charAt(j))) j++;
        try {
            return j > i ? Integer.parseInt(lookupsText.substring(i, j)) : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
