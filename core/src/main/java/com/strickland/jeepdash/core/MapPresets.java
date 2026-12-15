package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;

/** One-tap download areas for the owner's driving range (West Palm Beach, Florida) and the home position the map opens on with no GPS fix. */
public final class MapPresets {
    private MapPresets() { }

    /** West Palm Beach: where the map opens until there is a GPS fix or a remembered position. */
    public static final double HOME_LAT = 26.7153, HOME_LON = -80.0534;
    public static final double HOME_ZOOM = 11;

    public static final class Preset {
        public final String id, name, note;
        public final double south, west, north, east;
        /** True for a one-tap "everything" pack: satellite, routing, public land, FWC wildlife area data and contours all switch on. */
        public final boolean fullPack;
        Preset(String id, String name, String note, double south, double west, double north, double east) { this(id, name, note, south, west, north, east, false); }
        Preset(String id, String name, String note, double south, double west, double north, double east, boolean fullPack) {
            this.id = id; this.name = name; this.note = note; this.south = south; this.west = west; this.north = north; this.east = east; this.fullPack = fullPack;
        }
        public GeoPoly poly() { return GeoPoly.rect(south, west, north, east); }
        public double centerLat() { return (south + north) / 2; }
        public double centerLon() { return (west + east) / 2; }
    }

    /** A square box of the given side in miles around a point. */
    public static Preset box(String id, String name, String note, double lat, double lon, double miles) {
        double half = miles / 2;
        double dLat = half / 69.0;
        double dLon = half / (69.17 * Math.cos(Math.toRadians(lat)));
        return new Preset(id, name, note, lat - dLat, lon - dLon, lat + dLat, lon + dLon);
    }

    /** Delray Beach to Jupiter, coast to the western communities (Wellington, Royal Palm Beach, Loxahatchee, Jupiter Farms, Boynton, Lake Worth). */
    public static final Preset DELRAY_JUPITER = new Preset("delray-jupiter", "Delray Beach to Jupiter",
            "Coast to the western communities", 26.42, -80.32, 26.98, -80.03);

    /** Port St. Lucie: a small box, about 6 by 6 miles; the owner can redraw it. */
    public static final Preset PORT_ST_LUCIE = box("psl", "Port St. Lucie", "About 6 x 6 mi, redraw it if you like", 27.27, -80.35, 6);

    /**
     * J.W. Corbett Wildlife Management Area (Palm Beach County, west of West Palm Beach): the owner's box, lat 26.78 to 26.95, lon -80.53 to
     * -80.27, about 190 sq mi, so the whole area and its approaches fit. The WMA's own boundary is fetched from FWC when it downloads (the
     * box was not checked against PAD-US or FWC from the build machine, which cannot reach them).
     */
    public static final Preset CORBETT = new Preset("corbett", "J.W. Corbett WMA",
            "Everything: map, trails, satellite, county aerials, terrain, routing, public land, FWC data, contours, Florida Trail, wetlands, water lines, area info", 26.78, -80.53, 26.95, -80.27, true);

    /** Contour interval used for the Corbett pack (feet): the country is flat. */
    public static final double CORBETT_CONTOUR_FT = 2;

    public static List<Preset> all() {
        List<Preset> l = new ArrayList<>();
        l.add(DELRAY_JUPITER);
        l.add(PORT_ST_LUCIE);
        l.add(CORBETT);
        return l;
    }
}
