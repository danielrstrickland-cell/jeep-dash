package com.strickland.jeepdash.core;

/**
 * Line thinning on the CPU (Douglas-Peucker with a tolerance in metres) and the small geometry the navigation shares: bearings,
 * turn angles, the nearest point on a segment. Work done here is work the tablet's small graphics chip does not get.
 */
public final class LineSimplify {
    private LineSimplify() { }

    /** Metres in a degree of latitude on the sphere TrailLog.metres uses. */
    static final double M_PER_DEG = 6371000 * Math.PI / 180;

    /** Which of the points from..to (inclusive) to keep; the two ends always stay. */
    public static boolean[] keep(double[] lat, double[] lon, int from, int to, double tolM) {
        int n = to - from + 1;
        boolean[] keep = new boolean[Math.max(0, n)];
        if (n <= 0) return keep;
        keep[0] = true;
        keep[n - 1] = true;
        if (n <= 2 || tolM <= 0) {
            java.util.Arrays.fill(keep, true);
            return keep;
        }
        double lat0 = lat[from], kx = Math.cos(Math.toRadians(lat0)) * M_PER_DEG, ky = M_PER_DEG;
        int[] stack = new int[64];
        int sp = 0;
        stack[sp++] = 0;
        stack[sp++] = n - 1;
        while (sp > 0) {
            int b = stack[--sp], a = stack[--sp];
            double ax = lon[from + a] * kx, ay = lat[from + a] * ky, bx = lon[from + b] * kx, by = lat[from + b] * ky;
            double best = -1;
            int at = -1;
            for (int i = a + 1; i < b; i++) {
                double d = segDist(lon[from + i] * kx, lat[from + i] * ky, ax, ay, bx, by);
                if (d > best) { best = d; at = i; }
            }
            if (at >= 0 && best > tolM) {
                keep[at] = true;
                if (sp + 4 > stack.length) stack = java.util.Arrays.copyOf(stack, stack.length * 2);
                stack[sp++] = a;
                stack[sp++] = at;
                stack[sp++] = at;
                stack[sp++] = b;
            }
        }
        return keep;
    }

    /** The indices kept out of the first count points. */
    public static int[] indices(double[] lat, double[] lon, int count, double tolM) {
        boolean[] k = keep(lat, lon, 0, count - 1, tolM);
        int n = 0;
        for (boolean b : k) if (b) n++;
        int[] out = new int[n];
        n = 0;
        for (int i = 0; i < k.length; i++) if (k[i]) out[n++] = i;
        return out;
    }

    static double segDist(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
        double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / l2));
        return Math.hypot(ax + t * dx - px, ay + t * dy - py);
    }

    /** Compass bearing in degrees (0 = north, 90 = east) from the first point to the second. */
    public static double bearing(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2), dl = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dl) * Math.cos(p2), x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360;
    }

    /** The turn from one bearing to another in degrees, -180..180: negative is left, positive is right. NaN counts as no turn. */
    public static double turn(double from, double to) {
        if (Double.isNaN(from) || Double.isNaN(to)) return 0;
        double d = (to - from) % 360;
        if (d > 180) d -= 360;
        if (d <= -180) d += 360;
        return d;
    }

    /**
     * The nearest place on the segment a-b to a point: {metres from the point to the segment, how far along the segment 0..1}.
     * Flat-earth sums around the point, good to centimetres over the few hundred metres a road segment spans.
     */
    public static double[] nearest(double lat, double lon, double aLat, double aLon, double bLat, double bLon) {
        double kx = Math.cos(Math.toRadians(lat)) * M_PER_DEG, ky = M_PER_DEG;
        double ax = (aLon - lon) * kx, ay = (aLat - lat) * ky, bx = (bLon - lon) * kx, by = (bLat - lat) * ky;
        double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
        double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, (-ax * dx - ay * dy) / l2));
        return new double[]{Math.hypot(ax + t * dx, ay + t * dy), t};
    }
}
