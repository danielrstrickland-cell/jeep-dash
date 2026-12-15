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
        Preset(String id, String name, String note, double south, double west, double north, double east) {
            this.id = id; this.name = name; this.note = note; this.south = south; this.west = west; this.north = north; this.east = east;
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

    public static List<Preset> all() {
        List<Preset> l = new ArrayList<>();
        l.add(DELRAY_JUPITER);
        l.add(PORT_ST_LUCIE);
        return l;
    }
}
