package com.strickland.jeepdash.core;

import java.util.List;

/**
 * The name of the road at a place, read from the map tiles already on the tablet (the "transportation_name" lines of an OpenFreeMap
 * vector tile). The router's own data carries no street names, so the turn banner takes them from here. A name is given only when
 * a named road line passes within {@link #MAX_M} of the place; otherwise null, and the banner shows the turn without a name.
 */
public final class StreetName {
    private StreetName() { }

    public static final int ZOOM = 14;
    /** A named line farther than this from the route is some other road. */
    public static final double MAX_M = 18;
    /** The name is read this far past the turn (metres along the route), where the Jeep is on the new road. */
    public static final double[] SAMPLE_M = {30, 60, 100};

    public static int tileX(double lon, int z) { return (int) Math.floor((lon + 180.0) / 360.0 * (1 << z)); }

    public static int tileY(double lat, int z) {
        double r = Math.toRadians(lat);
        return (int) Math.floor((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * (1 << z));
    }

    /** The named road nearest a point in one decoded tile: its name (or its ref, such as "I 95") or null; out[0] gets the metres when given. */
    public static String nearest(List<Mvt.Layer> layers, int z, int tx, int ty, double lat, double lon, double[] out) {
        double n = Math.pow(2, z);
        double wx = (lon + 180.0) / 360.0 * n, r = Math.toRadians(lat), wy = (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n;
        double mPerTile = 40075016.686 * Math.cos(r) / n;
        String best = null;
        double bd = Double.MAX_VALUE;
        for (Mvt.Layer l : layers) {
            if (!l.name.equals("transportation_name")) continue;
            double ext = l.extent <= 0 ? 4096 : l.extent;
            for (Mvt.Feature f : l.features) {
                if (f.type != Mvt.LINE) continue;
                String name = f.str("name");
                if (name == null || name.trim().isEmpty()) name = f.str("name_en");
                if (name == null || name.trim().isEmpty()) name = f.str("ref");
                if (name == null || name.trim().isEmpty()) continue;
                for (int[] p : f.parts) {
                    for (int i = 0; i + 3 < p.length; i += 2) {
                        double d = LineSimplify.segDist(wx, wy, tx + p[i] / ext, ty + p[i + 1] / ext, tx + p[i + 2] / ext, ty + p[i + 3] / ext) * mPerTile;
                        if (d < bd) { bd = d; best = name.trim(); }
                    }
                }
            }
        }
        if (out != null && out.length > 0) out[0] = bd;
        return bd <= MAX_M ? best : null;
    }

    /** Gives a decoded tile for z/x/y, or null when the tablet does not have it. */
    public interface Tiles { List<Mvt.Layer> tile(int z, int x, int y); }

    /**
     * Fills in the street of every step from the tiles: the road the route is on shortly after the maneuver (two of the three
     * sample places must agree, so a crossing road is not picked up). Steps the tiles cannot name keep null. Returns how many got a name.
     */
    public static int fill(NavRoute route, Tiles tiles) {
        int named = 0;
        for (NavRoute.Step s : route.steps) {
            if (s.turn == NavRoute.Turn.ARRIVE) continue;
            String[] got = new String[SAMPLE_M.length];
            for (int k = 0; k < SAMPLE_M.length; k++) {
                double at = s.atM + SAMPLE_M[k];
                if (at > route.totalM()) break;
                double[] p = route.pointAt(at);
                int x = tileX(p[1], ZOOM), y = tileY(p[0], ZOOM);
                List<Mvt.Layer> t = tiles.tile(ZOOM, x, y);
                if (t != null) got[k] = nearest(t, ZOOM, x, y, p[0], p[1], null);
            }
            String pick = null;
            for (int a = 0; a < got.length && pick == null; a++)
                for (int b = a + 1; b < got.length; b++)
                    if (got[a] != null && got[a].equals(got[b])) { pick = got[a]; break; }
            if (pick != null) { s.street = pick; named++; }
        }
        return named;
    }
}
