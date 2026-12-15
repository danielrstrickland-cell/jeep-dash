package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * Contour lines from elevation tiles, with no Android: Terrarium decoding, a grid made of whole tiles, a light smoothing, marching squares
 * per level, joining the pieces into lines, thinning them and writing GeoJSON. Meant for flat country such as Florida, where a 2 ft
 * interval still draws something. All on the CPU, no GPU use; the map only draws the finished lines.
 */
public final class Contours {
    private Contours() { }

    public static final double FT = 0.3048;
    public static final int TILE = 256;

    /** Metres from a Terrarium pixel (red, green, blue 0 to 255). */
    public static float elevation(int r, int g, int b) { return (float) (r * 256.0 + g + b / 256.0 - 32768.0); }

    /** A grid of whole tiles at one zoom, filled tile by tile. */
    public static final class Grid {
        public final int zoom, x0, y0, tilesX, tilesY, w, h;
        public final float[] z;
        private final boolean[] filled;

        public Grid(int zoom, int x0, int y0, int tilesX, int tilesY) {
            this.zoom = zoom; this.x0 = x0; this.y0 = y0; this.tilesX = tilesX; this.tilesY = tilesY;
            w = tilesX * TILE;
            h = tilesY * TILE;
            z = new float[w * h];
            filled = new boolean[tilesX * tilesY];
        }

        /** Puts one 256 by 256 tile (ARGB pixels as Bitmap.getPixels gives them) at its place; tx, ty are the tile's own numbers. */
        public void put(int tx, int ty, int[] argb) {
            int cx = tx - x0, cy = ty - y0;
            if (cx < 0 || cy < 0 || cx >= tilesX || cy >= tilesY || argb == null || argb.length < TILE * TILE) return;
            for (int j = 0; j < TILE; j++) {
                int row = (cy * TILE + j) * w + cx * TILE;
                for (int i = 0; i < TILE; i++) {
                    int p = argb[j * TILE + i];
                    z[row + i] = elevation((p >> 16) & 255, (p >> 8) & 255, p & 255);
                }
            }
            filled[cy * tilesX + cx] = true;
        }

        public boolean complete() { for (boolean f : filled) if (!f) return false; return true; }

        public int tilesDone() { int n = 0; for (boolean f : filled) if (f) n++; return n; }

        public float min() { float m = Float.MAX_VALUE; for (float v : z) m = Math.min(m, v); return m; }

        public float max() { float m = -Float.MAX_VALUE; for (float v : z) m = Math.max(m, v); return m; }
    }

    /** The tile range (x0, y0, x1, y1) covering a box at a zoom. */
    public static int[] tileRange(double south, double west, double north, double east, int zoom) {
        return new int[]{MapTiles.tileX(west, zoom), MapTiles.tileY(north, zoom), MapTiles.tileX(east, zoom), MapTiles.tileY(south, zoom)};
    }

    public static int tileCount(double south, double west, double north, double east, int zoom) {
        int[] r = tileRange(south, west, north, east, zoom);
        return (r[2] - r[0] + 1) * (r[3] - r[1] + 1);
    }

    /** A line of constant height: step is the level number (height = step times the interval), points in degrees. */
    public static final class Line {
        public final int step;
        public final double[] lat, lon;
        public final boolean closed;

        Line(int step, double[] lat, double[] lon, boolean closed) { this.step = step; this.lat = lat; this.lon = lon; this.closed = closed; }

        public int size() { return lat.length; }
    }

    /** Smooths the grid with [1 2 1] across and down, a number of times (data has noise a contour would follow). */
    public static float[] smooth(float[] z, int w, int h, int passes) {
        float[] a = z.clone(), t = new float[z.length];
        for (int p = 0; p < passes; p++) {
            for (int y = 0; y < h; y++) {
                int r = y * w;
                for (int x = 0; x < w; x++) {
                    float l = a[r + Math.max(0, x - 1)], c = a[r + x], rr = a[r + Math.min(w - 1, x + 1)];
                    t[r + x] = (l + 2 * c + rr) * 0.25f;
                }
            }
            for (int y = 0; y < h; y++) {
                int up = Math.max(0, y - 1) * w, mid = y * w, dn = Math.min(h - 1, y + 1) * w;
                for (int x = 0; x < w; x++) a[mid + x] = (t[up + x] + 2 * t[mid + x] + t[dn + x]) * 0.25f;
            }
        }
        return a;
    }

    /**
     * Marching squares over the grid: every level (a whole number of intervals, in metres) between the lowest and highest height.
     * Lines shorter than minSegments cells are dropped as noise. Points are raw (one per crossed cell edge); thin them with {@link #thin}.
     */
    public static List<Line> generate(float[] z, int w, int h, int zoom, int originTileX, int originTileY, double intervalM, int minSegments) {
        List<Line> out = new ArrayList<>();
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (float v : z) { if (v < lo) lo = v; if (v > hi) hi = v; }
        if (hi <= lo) return out;
        int k0 = (int) Math.ceil(lo / intervalM), k1 = (int) Math.floor(hi / intervalM);
        double world = TILE * (double) (1L << zoom), ox = originTileX * (double) TILE, oy = originTileY * (double) TILE;
        for (int k = k0; k <= k1; k++) {
            float level = (float) (k * intervalM);
            IntList sa = new IntList(), sb = new IntList();
            for (int y = 0; y < h - 1; y++) {
                int r0 = y * w, r1 = r0 + w;
                for (int x = 0; x < w - 1; x++) {
                    float tl = z[r0 + x], tr = z[r0 + x + 1], br = z[r1 + x + 1], bl = z[r1 + x];
                    int c = (tl >= level ? 1 : 0) | (tr >= level ? 2 : 0) | (br >= level ? 4 : 0) | (bl >= level ? 8 : 0);
                    if (c == 0 || c == 15) continue;
                    int T = 2 * (y * w + x), B = 2 * ((y + 1) * w + x), L = 2 * (y * w + x) + 1, R = 2 * (y * w + x + 1) + 1;
                    switch (c) {
                        case 1: case 14: sa.add(L); sb.add(T); break;
                        case 2: case 13: sa.add(T); sb.add(R); break;
                        case 3: case 12: sa.add(L); sb.add(R); break;
                        case 4: case 11: sa.add(R); sb.add(B); break;
                        case 6: case 9: sa.add(T); sb.add(B); break;
                        case 7: case 8: sa.add(L); sb.add(B); break;
                        case 5: case 10: {
                            boolean centerUp = (tl + tr + br + bl) * 0.25f >= level;
                            boolean tlConnectedToBr = (c == 5) == centerUp;     // case 5: tl and br are above; case 10: tr and bl are
                            if (tlConnectedToBr) { sa.add(T); sb.add(R); sa.add(L); sb.add(B); }
                            else { sa.add(L); sb.add(T); sa.add(R); sb.add(B); }
                            break;
                        }
                        default: break;
                    }
                }
            }
            link(out, k, sa, sb, z, w, level, zoom, world, ox, oy, minSegments);
        }
        return out;
    }

    private static final class IntList {
        int[] a = new int[256];
        int n;
        void add(int v) { if (n == a.length) a = java.util.Arrays.copyOf(a, n * 2); a[n++] = v; }
    }

    private static void link(List<Line> out, int step, IntList sa, IntList sb, float[] z, int w, float level, int zoom, double world, double ox, double oy, int minSegments) {
        int n = sa.n;
        if (n == 0) return;
        HashMap<Integer, Integer> first = new HashMap<>(n * 2), second = new HashMap<>();
        for (int i = 0; i < n; i++) {
            for (int e : new int[]{sa.a[i], sb.a[i]}) {
                if (first.putIfAbsent(e, i) != null) second.put(e, i);
            }
        }
        boolean[] seen = new boolean[n];
        for (int s = 0; s < n; s++) {
            if (seen[s]) continue;
            seen[s] = true;
            IntList fwd = new IntList(), back = new IntList();
            int tail = sb.a[s], cur = s;
            fwd.add(sa.a[s]);
            fwd.add(tail);
            boolean closed = false;
            while (true) {
                int nx = other(first, second, tail, cur);
                if (nx < 0) break;
                if (seen[nx]) { closed = nx == s; break; }
                seen[nx] = true;
                tail = sa.a[nx] == tail ? sb.a[nx] : sa.a[nx];
                fwd.add(tail);
                cur = nx;
            }
            if (!closed) {
                int head = sa.a[s];
                cur = s;
                while (true) {
                    int nx = other(first, second, head, cur);
                    if (nx < 0 || seen[nx]) break;
                    seen[nx] = true;
                    head = sa.a[nx] == head ? sb.a[nx] : sa.a[nx];
                    back.add(head);
                    cur = nx;
                }
            }
            int total = fwd.n + back.n;
            if (total - 1 < minSegments) continue;
            double[] lat = new double[total], lon = new double[total];
            int at = 0;
            for (int i = back.n - 1; i >= 0; i--) at = point(lat, lon, at, back.a[i], z, w, level, zoom, world, ox, oy);
            for (int i = 0; i < fwd.n; i++) at = point(lat, lon, at, fwd.a[i], z, w, level, zoom, world, ox, oy);
            out.add(new Line(step, lat, lon, closed));
        }
    }

    private static int other(HashMap<Integer, Integer> first, HashMap<Integer, Integer> second, int edge, int cur) {
        Integer a = first.get(edge);
        if (a != null && a != cur) return a;
        Integer b = second.get(edge);
        if (b != null && b != cur) return b;
        return -1;
    }

    private static int point(double[] lat, double[] lon, int at, int edge, float[] z, int w, float level, int zoom, double world, double ox, double oy) {
        int cell = edge >> 1;
        int y = cell / w, x = cell % w;
        double px, py;
        if ((edge & 1) == 0) {      // across the top of the cell: from (x,y) to (x+1,y)
            float a = z[cell], b = z[cell + 1];
            px = x + frac(level, a, b);
            py = y;
        } else {                    // down the left: from (x,y) to (x,y+1)
            float a = z[cell], b = z[cell + w];
            px = x;
            py = y + frac(level, a, b);
        }
        double wx = (ox + px + 0.5) / world, wy = (oy + py + 0.5) / world;
        lon[at] = wx * 360.0 - 180.0;
        lat[at] = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * wy))));
        return at + 1;
    }

    private static double frac(float level, float a, float b) {
        float d = b - a;
        return d == 0 ? 0.5 : Math.max(0, Math.min(1, (level - a) / d));
    }

    /** Thins every line (Douglas-Peucker, tolerance in metres), keeping the ends; lines left with under 3 points go. */
    public static List<Line> thin(List<Line> lines, double tolM) {
        List<Line> out = new ArrayList<>(lines.size());
        for (Line l : lines) {
            int[] keep = LineSimplify.indices(l.lat, l.lon, l.size(), tolM);
            if (keep.length < 3 && !(l.size() >= 3 && keep.length >= 2)) continue;
            double[] la = new double[keep.length], lo = new double[keep.length];
            for (int i = 0; i < keep.length; i++) { la[i] = l.lat[keep[i]]; lo[i] = l.lon[keep[i]]; }
            out.add(new Line(l.step, la, lo, l.closed));
        }
        return out;
    }

    public static int points(List<Line> lines) { int n = 0; for (Line l : lines) n += l.size(); return n; }

    /**
     * Thins to tolerance tolM, and again with a coarser one (up to six times) until no more than maxPoints are left, so the file and the
     * map's drawing stay small. Returns the thinned lines.
     */
    public static List<Line> thinTo(List<Line> raw, double tolM, int maxPoints) {
        double tol = tolM;
        List<Line> t = thin(raw, tol);
        for (int i = 0; i < 6 && points(t) > maxPoints; i++) {
            tol *= 1.7;
            t = thin(raw, tol);
        }
        return t;
    }

    /**
     * GeoJSON FeatureCollection, one LineString per line: "ft" the height in feet (a whole number of the interval), "m" in metres, "major"
     * on every fifth interval. intervalFt is the interval in feet that {@code step} counts in.
     */
    public static String geoJson(List<Line> lines, double intervalFt) {
        StringBuilder b = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        boolean first = true;
        for (Line l : lines) {
            if (!first) b.append(',');
            first = false;
            double ft = l.step * intervalFt;
            b.append("{\"type\":\"Feature\",\"properties\":{\"ft\":").append(String.format(Locale.US, "%.0f", ft))
                    .append(",\"m\":").append(String.format(Locale.US, "%.1f", ft * FT)).append(",\"major\":").append(l.step % 5 == 0)
                    .append("},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) b.append(',');
                b.append(String.format(Locale.US, "[%.6f,%.6f]", l.lon[i], l.lat[i]));
            }
            b.append("]}}");
        }
        return b.append("]}").toString();
    }
}
