package com.strickland.jeepdash.core;

import java.util.BitSet;

/** Web-Mercator tile maths and how many tiles cover a polygon (the numbers the offline download plans with). */
public final class MapTiles {
    private MapTiles() { }

    static final double MAX_LAT = 85.0511287798;

    /** Tile-space x (0..2^z) of a longitude. */
    public static double worldX(double lon, int z) { return (lon + 180.0) / 360.0 * (1L << z); }

    /** Tile-space y (0..2^z) of a latitude. */
    public static double worldY(double lat, int z) {
        double l = Math.max(-MAX_LAT, Math.min(MAX_LAT, lat));
        double s = Math.sin(Math.toRadians(l));
        return (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * (1L << z);
    }

    public static int tileX(double lon, int z) { return clamp((int) Math.floor(worldX(lon, z)), z); }

    public static int tileY(double lat, int z) { return clamp((int) Math.floor(worldY(lat, z)), z); }

    private static int clamp(int v, int z) { return Math.max(0, Math.min((1 << z) - 1, v)); }

    /** Longitude of a tile's west edge. */
    public static double tileLon(int x, int z) { return x / (double) (1L << z) * 360.0 - 180.0; }

    /** Latitude of a tile's north edge. */
    public static double tileLat(int y, int z) {
        double n = Math.PI - 2 * Math.PI * y / (double) (1L << z);
        return Math.toDegrees(Math.atan(Math.sinh(n)));
    }

    /** How many tiles at one zoom touch the polygon (an edge-touching tile counts, so this errs on the high side by a few). */
    public static long tilesAt(GeoPoly p, int z) {
        int n = p.size();
        if (n < 3) return 0;
        double[] xs = new double[n], ys = new double[n];
        double minX = 1e18, maxX = -1e18, minY = 1e18, maxY = -1e18;
        for (int i = 0; i < n; i++) {
            xs[i] = worldX(p.lon[i], z);
            ys[i] = worldY(p.lat[i], z);
            minX = Math.min(minX, xs[i]); maxX = Math.max(maxX, xs[i]);
            minY = Math.min(minY, ys[i]); maxY = Math.max(maxY, ys[i]);
        }
        int x0 = clamp((int) Math.floor(minX), z), x1 = clamp((int) Math.floor(maxX), z);
        int y0 = clamp((int) Math.floor(minY), z), y1 = clamp((int) Math.floor(maxY), z);
        int width = x1 - x0 + 1;
        long total = 0;
        BitSet cols = new BitSet(width);
        double[] cross = new double[n];
        for (int row = y0; row <= y1; row++) {
            cols.clear();
            double top = row, bot = row + 1;
            for (int i = 0; i < n; i++) {                       // tiles the outline passes through in this row
                int j = (i + 1) % n;
                double ax = xs[i], ay = ys[i], bx = xs[j], by = ys[j];
                if ((ay < top && by < top) || (ay > bot && by > bot)) continue;
                double ta = 0, tb = 1;
                double dy = by - ay;
                if (dy != 0) {
                    double t1 = (top - ay) / dy, t2 = (bot - ay) / dy;
                    ta = Math.max(0, Math.min(t1, t2));
                    tb = Math.min(1, Math.max(t1, t2));
                }
                double xa = ax + (bx - ax) * ta, xb = ax + (bx - ax) * tb;
                mark(cols, Math.min(xa, xb), Math.max(xa, xb), x0, x1);
            }
            double mid = row + 0.5;                              // tiles wholly inside, from the row's centre line
            int c = 0;
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                double ay = ys[i], by = ys[j];
                if ((ay <= mid) != (by <= mid)) cross[c++] = xs[i] + (mid - ay) / (by - ay) * (xs[j] - xs[i]);
            }
            java.util.Arrays.sort(cross, 0, c);
            for (int k = 0; k + 1 < c; k += 2) mark(cols, cross[k], cross[k + 1], x0, x1);
            total += cols.cardinality();
        }
        return total;
    }

    private static void mark(BitSet cols, double xa, double xb, int x0, int x1) {
        int a = Math.max(x0, (int) Math.floor(xa)), b = Math.min(x1, (int) Math.floor(xb));
        if (b >= a) cols.set(a - x0, b - x0 + 1);
    }

    /** Tiles over a zoom range (inclusive). */
    public static long tiles(GeoPoly p, int zMin, int zMax) {
        long t = 0;
        for (int z = zMin; z <= zMax; z++) t += tilesAt(p, z);
        return t;
    }
}
