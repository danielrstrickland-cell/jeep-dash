package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The Holo Drive scene's "Map ground": a square of real ground round the Jeep, as one picture (satellite tiles
 * stitched together) laid over one mesh (heights from terrain tiles). This class is the sums only: where the
 * square is, which tiles cover it and where each lands in the picture, the mesh, the slope under the truck, and
 * where a route or breadcrumb falls in the picture. The square is cut straight out of the web map's own
 * projection (over 600 m the stretch is under a hundredth of a percent), so tiles land in it with a plain scale
 * and shift. Local metres: east and north from the square's middle. Picture pixels: x east, y south, row 0 north.
 *
 * The numbers are sized for one tablet (Lenovo TB361FU, Mali-G57): one picture, one mesh, both made on the
 * processor and handed to the graphics chip only when the square moves.
 */
public final class GroundPatch {
    /** The square's side, metres. */
    public static final double SIZE_M = 600;
    /** The Jeep this far from the middle: time for a new square. */
    public static final double SHIFT_M = 110;
    /** Rolling faster than LEAD_MPS, the new square's middle is put LEAD_M ahead, so it lasts about 200 m of road. */
    public static final double LEAD_M = 90, LEAD_MPS = 5;
    /** Mesh squares along a side: 88 by 88 is 15,488 triangles and 7,921 corners. */
    public static final int CELLS = 88;
    public static final int VERTS = (CELLS + 1) * (CELLS + 1), TRIANGLES = CELLS * CELLS * 2;
    /** Floats per mesh corner: x, y, z, u, v (20 bytes, a multiple of 4 as Filament wants). */
    public static final int VERTEX_FLOATS = 5;
    /** The picture's side in pixels: sharp while slow, a quarter of the bytes at speed (it is replaced more often then). */
    public static final int TEX_SHARP = 2048, TEX_FAST = 1024;
    public static final double FAST_MPS = 15;
    /** Imagery is looked for from the sharpest zoom down to this one. */
    public static final int SAT_MIN_ZOOM = 13;
    /** Terrain is looked for from the stored zoom down to this one. */
    public static final int DEM_MIN_ZOOM = 9;
    /** Everything further from the camera than HAZE_FROM_M fades out, gone by HAZE_FROM_M + HAZE_OVER_M (inside the nearest edge). */
    public static final double HAZE_FROM_M = 80, HAZE_OVER_M = 100;
    /** The breadcrumb's dots: one every so many metres of the recorded path. */
    public static final double DOT_EVERY_M = 6, DOT_RADIUS_M = 0.8, ROUTE_WIDTH_M = 3.2;
    /** The lines are baked again when the breadcrumb has grown this much, but not more often than REBAKE_MS. */
    public static final double REBAKE_M = 25;
    public static final long REBAKE_MS = 15_000;

    private static final double EARTH_M = 40075016.686;

    public final double lat0, lon0, sizeM;
    public final int tex;
    /** The middle in map units (0..1 across the world) and ground metres per map unit at this latitude. */
    private final double mx0, my0, metres;

    public GroundPatch(double lat0, double lon0, double sizeM, int tex) {
        this.lat0 = lat0;
        this.lon0 = lon0;
        this.sizeM = sizeM;
        this.tex = tex;
        mx0 = mapX(lon0);
        my0 = mapY(lat0);
        metres = EARTH_M * Math.cos(Math.toRadians(lat0));
    }

    /** Longitude as a share of the world map's width (0 at 180 W). */
    public static double mapX(double lon) { return (lon + 180) / 360; }

    /** Latitude as a share of the world map's height (0 at the top, about 85 N). */
    public static double mapY(double lat) {
        double s = Math.sin(Math.toRadians(Math.max(-85.0511, Math.min(85.0511, lat))));
        return 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI);
    }

    public static double lonOf(double mapX) { return mapX * 360 - 180; }

    public static double latOf(double mapY) { return Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * mapY)))); }

    // ---------------- where things are ----------------

    /** A position as {east, north} metres from the middle. */
    public double[] toLocal(double lat, double lon) {
        return new double[]{(mapX(lon) - mx0) * metres, (my0 - mapY(lat)) * metres};
    }

    /** {lat, lon} of a point east and north of the middle. */
    public double[] toLatLon(double east, double north) {
        return new double[]{latOf(my0 - north / metres), lonOf(mx0 + east / metres)};
    }

    public double pxPerM() { return tex / sizeM; }

    /** A position in the picture: {x, y} pixels (it may be outside 0..tex). */
    public double[] toPixel(double lat, double lon) {
        double[] l = toLocal(lat, lon);
        return new double[]{(l[0] + sizeM / 2) * pxPerM(), (sizeM / 2 - l[1]) * pxPerM()};
    }

    /** {lat, lon} of a picture pixel. */
    public double[] pixelToLatLon(double x, double y) {
        return toLatLon(x / pxPerM() - sizeM / 2, sizeM / 2 - y / pxPerM());
    }

    /** Metres from the middle to a position. */
    public double distanceM(double lat, double lon) {
        double[] l = toLocal(lat, lon);
        return Math.hypot(l[0], l[1]);
    }

    // ---------------- which square ----------------

    /** True when there is no square yet or the Jeep has left its middle area. */
    public static boolean needsShift(GroundPatch p, double lat, double lon) {
        return p == null || p.distanceM(lat, lon) > SHIFT_M;
    }

    /** The middle {lat, lon} for a new square: on the Jeep, or LEAD_M ahead along its bearing when it is rolling. */
    public static double[] centreFor(double lat, double lon, double bearingDeg, double speedMps) {
        if (Double.isNaN(bearingDeg) || !(speedMps >= LEAD_MPS)) return new double[]{lat, lon};
        GroundPatch here = new GroundPatch(lat, lon, SIZE_M, TEX_FAST);
        double b = Math.toRadians(bearingDeg);
        return here.toLatLon(Math.sin(b) * LEAD_M, Math.cos(b) * LEAD_M);
    }

    /** The picture's side for a speed. */
    public static int texFor(double speedMps) { return speedMps >= FAST_MPS ? TEX_FAST : TEX_SHARP; }

    /** A new square for the Jeep here, going this way at this speed. */
    public static GroundPatch around(double lat, double lon, double bearingDeg, double speedMps) {
        double[] c = centreFor(lat, lon, bearingDeg, speedMps);
        return new GroundPatch(c[0], c[1], SIZE_M, texFor(speedMps));
    }

    // ---------------- tiles ----------------

    /** One map tile and the square of the picture it fills (pixels; it may hang over the picture's edge). */
    public static final class Tile {
        public final int z, x, y;
        public final double left, top, size;

        Tile(int z, int x, int y, double left, double top, double size) {
            this.z = z; this.x = x; this.y = y; this.left = left; this.top = top; this.size = size;
        }
    }

    /** The tile numbers {x0, y0, x1, y1} at a zoom that cover the square grown by marginM on every side. */
    public int[] tileRange(int zoom, double marginM) {
        double n = Math.scalb(1.0, zoom), half = (sizeM / 2 + marginM) / metres;
        int max = (int) n - 1;
        return new int[]{clamp((int) Math.floor((mx0 - half) * n), 0, max), clamp((int) Math.floor((my0 - half) * n), 0, max),
                clamp((int) Math.floor((mx0 + half) * n), 0, max), clamp((int) Math.floor((my0 + half) * n), 0, max)};
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** Every tile of a zoom that touches the square, with where it goes in the picture. */
    public List<Tile> tiles(int zoom) {
        int[] r = tileRange(zoom, 0);
        double n = Math.scalb(1.0, zoom), half = sizeM / 2 / metres, scale = tex / (2 * half);
        List<Tile> out = new ArrayList<>();
        for (int y = r[1]; y <= r[3]; y++)
            for (int x = r[0]; x <= r[2]; x++)
                out.add(new Tile(zoom, x, y, (x / n - (mx0 - half)) * scale, (y / n - (my0 - half)) * scale, scale / n));
        return out;
    }

    /** Ground metres per tile pixel (256 a tile) at a zoom here: the imagery's sharpness. */
    public double metresPerTilePixel(int zoom) { return metres / Math.scalb(256.0, zoom); }

    // ---------------- the surface ----------------

    /** The square's heights: one for every mesh corner, row 0 along the north edge, metres above sea level. */
    public static final class Surface {
        public final GroundPatch patch;
        public final float[] h;
        /** The height at the middle (the mesh is built round it), the lowest and the highest. */
        public final float ref, min, max;
        /** False when there was no terrain for the place: the surface is flat. */
        public final boolean real;

        Surface(GroundPatch patch, float[] h, boolean real) {
            this.patch = patch;
            this.h = h;
            this.real = real;
            float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
            for (float v : h) {
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
            }
            min = lo;
            max = hi;
            ref = (float) heightAt(0, 0);
        }

        /** The ground's height at a point east and north of the middle (held at the edge outside the square). */
        public double heightAt(double east, double north) {
            double cell = patch.sizeM / CELLS;
            double fx = Math.max(0, Math.min(CELLS, (east + patch.sizeM / 2) / cell));
            double fy = Math.max(0, Math.min(CELLS, (patch.sizeM / 2 - north) / cell));
            int i = Math.min(CELLS - 1, (int) fx), j = Math.min(CELLS - 1, (int) fy);
            double u = fx - i, v = fy - j;
            int row = j * (CELLS + 1) + i;
            double top = h[row] * (1 - u) + h[row + 1] * u, bottom = h[row + CELLS + 1] * (1 - u) + h[row + CELLS + 2] * u;
            return top * (1 - v) + bottom * v;
        }

        /**
         * How the ground tilts a truck standing at a point and facing a bearing: {pitch, roll} in degrees, pitch
         * positive nose up, roll positive leaning to its right (the left wheels higher). From the heights under the
         * axles and under the wheels of each side.
         */
        public double[] slope(double east, double north, double bearingDeg, double wheelbaseM, double trackM) {
            double b = Math.toRadians(bearingDeg), fx = Math.sin(b), fy = Math.cos(b);
            // the truck's left is its heading turned a quarter turn anticlockwise
            double lx = -fy, ly = fx, a = wheelbaseM / 2, t = trackM / 2;
            double front = heightAt(east + fx * a, north + fy * a), rear = heightAt(east - fx * a, north - fy * a);
            double left = heightAt(east + lx * t, north + ly * t), right = heightAt(east - lx * t, north - ly * t);
            return new double[]{Math.toDegrees(Math.atan2(front - rear, wheelbaseM)), Math.toDegrees(Math.atan2(left - right, trackM))};
        }

        /**
         * The mesh corners, VERTEX_FLOATS each: x east, y up from the middle's height, z south (metres), then the
         * picture's u, v (v 0 along the north edge).
         */
        public float[] vertices() {
            float[] out = new float[VERTS * VERTEX_FLOATS];
            double cell = patch.sizeM / CELLS, half = patch.sizeM / 2;
            int k = 0;
            for (int j = 0; j <= CELLS; j++) {
                for (int i = 0; i <= CELLS; i++) {
                    out[k++] = (float) (i * cell - half);
                    out[k++] = h[j * (CELLS + 1) + i] - ref;
                    out[k++] = (float) (j * cell - half);
                    out[k++] = i / (float) CELLS;
                    out[k++] = j / (float) CELLS;
                }
            }
            return out;
        }
    }

    /** The mesh's triangles (the same for every square), each wound anticlockwise seen from above. */
    public static short[] indices() {
        short[] out = new short[TRIANGLES * 3];
        int k = 0, w = CELLS + 1;
        for (int j = 0; j < CELLS; j++) {
            for (int i = 0; i < CELLS; i++) {
                int a = j * w + i, b = a + 1, c = a + w, d = c + 1;
                out[k++] = (short) a; out[k++] = (short) c; out[k++] = (short) b;
                out[k++] = (short) b; out[k++] = (short) c; out[k++] = (short) d;
            }
        }
        return out;
    }

    /** A flat surface at sea level: what is shown where no terrain is stored. */
    public Surface flat() { return new Surface(this, new float[VERTS], false); }

    /**
     * The surface from terrain tiles (a grid of whole Terrarium tiles, see {@link Contours.Grid}; it should cover
     * {@link #tileRange} of its zoom with a margin of two of its pixels). Heights are read smoothly between the
     * terrain's pixels (a cubic B-spline: no creases and no overshoot); the sea floor is not drawn, water is level 0.
     * Null or incomplete terrain gives {@link #flat}.
     */
    public Surface surface(Contours.Grid dem) {
        if (dem == null || !dem.complete()) return flat();
        float[] h = new float[VERTS];
        double n = Math.scalb(1.0, dem.zoom), cell = sizeM / CELLS, half = sizeM / 2;
        double[] wx = new double[4], wy = new double[4];
        int k = 0;
        for (int j = 0; j <= CELLS; j++) {
            // the terrain's pixel middles sit at +0.5
            double py = ((my0 + (j * cell - half) / metres) * n - dem.y0) * Contours.TILE - 0.5;
            int y = (int) Math.floor(py);
            bspline(py - y, wy);
            for (int i = 0; i <= CELLS; i++) {
                double px = ((mx0 + (i * cell - half) / metres) * n - dem.x0) * Contours.TILE - 0.5;
                int x = (int) Math.floor(px);
                bspline(px - x, wx);
                double sum = 0;
                for (int b = 0; b < 4; b++) {
                    int yy = clamp(y - 1 + b, 0, dem.h - 1) * dem.w;
                    double row = 0;
                    for (int a = 0; a < 4; a++) row += wx[a] * Math.max(0f, dem.z[yy + clamp(x - 1 + a, 0, dem.w - 1)]);
                    sum += wy[b] * row;
                }
                h[k++] = (float) sum;
            }
        }
        return new Surface(this, h, true);
    }

    private static void bspline(double t, double[] w) {
        double t2 = t * t, t3 = t2 * t;
        w[0] = (1 - 3 * t + 3 * t2 - t3) / 6;
        w[1] = (4 - 6 * t2 + 3 * t3) / 6;
        w[2] = (1 + 3 * t + 3 * t2 - 3 * t3) / 6;
        w[3] = t3 / 6;
    }

    // ---------------- the truck on it ----------------

    /** The truck's turn about the up axis (radians, see TruckPose: 0 faces +Z) for a compass bearing, north being -Z and east +X. */
    public static double yawFor(double bearingDeg) { return Math.PI - Math.toRadians(bearingDeg); }

    /**
     * The turn that lays a truck already facing yawRad onto a slope: nose up by pitchDeg, leaning right by rollDeg,
     * about the ground point under its middle (the origin).
     */
    public static double[] tilt(double yawRad, double pitchDeg, double rollDeg) {
        double s = Math.sin(yawRad), c = Math.cos(yawRad);
        double[] nose = {s, 0, c}, left = {c, 0, -s};
        return Mat4.mul(Mat4.rotate(nose, Math.toRadians(rollDeg)), Mat4.rotate(left, -Math.toRadians(pitchDeg)));
    }

    // ---------------- lines in the picture ----------------

    /**
     * A path (the route) as picture pixels: its pieces that cross the picture grown by marginPx, each {x, y, x, y, ...},
     * cut at that edge so nothing far away is handed to the painter.
     */
    public List<float[]> lines(double[] lat, double[] lon, int n, double marginPx) {
        List<float[]> out = new ArrayList<>();
        double lo = -marginPx, hi = tex + marginPx;
        List<Float> cur = new ArrayList<>();
        double[] seg = new double[4];
        double px = 0, py = 0;
        for (int i = 0; i < n; i++) {
            double[] p = toPixel(lat[i], lon[i]);
            if (i > 0) {
                seg[0] = px; seg[1] = py; seg[2] = p[0]; seg[3] = p[1];
                boolean in = clip(seg, lo, hi);
                boolean joins = in && !cur.isEmpty() && seg[0] == px && seg[1] == py;
                if (!joins) flush(cur, out);
                if (in) {
                    if (cur.isEmpty()) { cur.add((float) seg[0]); cur.add((float) seg[1]); }
                    cur.add((float) seg[2]);
                    cur.add((float) seg[3]);
                    if (seg[2] != p[0] || seg[3] != p[1]) flush(cur, out);      // it left the picture
                }
            }
            px = p[0];
            py = p[1];
        }
        flush(cur, out);
        return out;
    }

    private static void flush(List<Float> cur, List<float[]> out) {
        if (cur.size() >= 4) {
            float[] a = new float[cur.size()];
            for (int i = 0; i < a.length; i++) a[i] = cur.get(i);
            out.add(a);
        }
        cur.clear();
    }

    /** Cuts a segment {x0, y0, x1, y1} to the square lo..hi (Liang-Barsky); false when none of it is inside. */
    static boolean clip(double[] s, double lo, double hi) {
        double dx = s[2] - s[0], dy = s[3] - s[1], t0 = 0, t1 = 1;
        double[] p = {-dx, dx, -dy, dy}, q = {s[0] - lo, hi - s[0], s[1] - lo, hi - s[1]};
        for (int i = 0; i < 4; i++) {
            if (p[i] == 0) {
                if (q[i] < 0) return false;
            } else {
                double t = q[i] / p[i];
                if (p[i] < 0) { if (t > t1) return false; t0 = Math.max(t0, t); }
                else { if (t < t0) return false; t1 = Math.min(t1, t); }
            }
        }
        double x0 = s[0], y0 = s[1];
        if (t1 < 1) { s[2] = x0 + t1 * dx; s[3] = y0 + t1 * dy; }
        if (t0 > 0) { s[0] = x0 + t0 * dx; s[1] = y0 + t0 * dy; }
        return true;
    }

    /**
     * The breadcrumb's dots as picture pixels {x, y, x, y, ...}: one every everyM metres of the recorded path
     * (measured from its start, so a dot stays where it is from one square to the next), those inside the picture
     * grown by marginPx.
     */
    public float[] dots(double[] lat, double[] lon, int n, double everyM, double marginPx) {
        List<Float> out = new ArrayList<>();
        if (n > 0) dot(lat[0], lon[0], marginPx, out);
        double next = everyM, at = 0;
        for (int i = 1; i < n; i++) {
            double len = TrailLog.metres(lat[i - 1], lon[i - 1], lat[i], lon[i]);
            if (!(len > 0)) continue;
            // a stretch nowhere near the square is only measured
            boolean near = distanceM(lat[i], lon[i]) < sizeM + len;
            while (next <= at + len) {
                if (near) {
                    double f = (next - at) / len;
                    dot(lat[i - 1] + (lat[i] - lat[i - 1]) * f, lon[i - 1] + (lon[i] - lon[i - 1]) * f, marginPx, out);
                }
                next += everyM;
            }
            at += len;
        }
        float[] a = new float[out.size()];
        for (int i = 0; i < a.length; i++) a[i] = out.get(i);
        return a;
    }

    private void dot(double lat, double lon, double marginPx, List<Float> out) {
        double[] p = toPixel(lat, lon);
        if (p[0] < -marginPx || p[1] < -marginPx || p[0] > tex + marginPx || p[1] > tex + marginPx) return;
        out.add((float) p[0]);
        out.add((float) p[1]);
    }

    // ---------------- the vector map as a picture (when no imagery is stored) ----------------

    /** The zoom of the stored vector tiles the fallback picture is painted from. */
    public static final int VECTOR_ZOOM = 14;

    /** Width in metres a road of this OpenMapTiles class is painted at; 0 for what is not painted. */
    public static double roadWidthM(String cls) {
        if (cls == null) return 0;
        switch (cls) {
            case "motorway": return 14;
            case "trunk": return 12;
            case "primary": return 10;
            case "secondary": return 9;
            case "tertiary": return 8;
            case "minor": return 6.5;
            case "service": return 4;
            case "track": return 3;
            case "path": return 1.5;
            case "rail": return 2;
            default: return 0;
        }
    }

    /** Paint colours (0xRRGGBB) of the fallback picture: open ground, water, woods and parks, buildings, paved roads, dirt. */
    public static final int LAND = 0x6f7353, WATER = 0x2f5d7c, GREEN = 0x4d6b3c, BUILDING = 0x8d8a80, ROAD = 0x4a4a48,
            DIRT = 0x9a8562, ROUTE = 0xa855f7, ROUTE_EDGE = 0x3b1a66, DOT = 0xffffff, DOT_EDGE = 0x202020;

    /** True for a road class that is dirt (painted in the dirt colour). */
    public static boolean dirt(String cls) { return "track".equals(cls) || "path".equals(cls); }
}
