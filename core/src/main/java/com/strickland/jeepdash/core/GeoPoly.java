package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A simple polygon on the earth (open ring, the last point is not repeated), in degrees. Pure maths for the map's download areas. */
public final class GeoPoly {
    static final double R_M = 6371008.8, SQ_M_PER_SQ_MI = 2589988.110336;

    public final double[] lat, lon;

    public GeoPoly(double[] lat, double[] lon) {
        if (lat.length != lon.length) throw new IllegalArgumentException("lat/lon length");
        this.lat = lat;
        this.lon = lon;
    }

    public static GeoPoly rect(double lat1, double lon1, double lat2, double lon2) {
        double a = Math.min(lat1, lat2), b = Math.max(lat1, lat2), c = Math.min(lon1, lon2), d = Math.max(lon1, lon2);
        return new GeoPoly(new double[]{a, a, b, b}, new double[]{c, d, d, c});
    }

    public int size() { return lat.length; }

    public double minLat() { double m = 1e9; for (double v : lat) m = Math.min(m, v); return m; }
    public double maxLat() { double m = -1e9; for (double v : lat) m = Math.max(m, v); return m; }
    public double minLon() { double m = 1e9; for (double v : lon) m = Math.min(m, v); return m; }
    public double maxLon() { double m = -1e9; for (double v : lon) m = Math.max(m, v); return m; }

    /** Area in square miles (spherical polygon, fine for areas up to a few states). */
    public double areaSqMi() {
        int n = size();
        if (n < 3) return 0;
        double s = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            double dl = Math.toRadians(lon[j] - lon[i]);
            s += dl * (2 + Math.sin(Math.toRadians(lat[i])) + Math.sin(Math.toRadians(lat[j])));
        }
        return Math.abs(s) * R_M * R_M / 2 / SQ_M_PER_SQ_MI;
    }

    /** Even-odd point test. */
    public boolean contains(double plat, double plon) {
        boolean in = false;
        int n = size();
        for (int i = 0, j = n - 1; i < n; j = i++) {
            if ((lat[i] > plat) != (lat[j] > plat)
                    && plon < (lon[j] - lon[i]) * (plat - lat[i]) / (lat[j] - lat[i]) + lon[i]) in = !in;
        }
        return in;
    }

    /** Douglas-Peucker with a tolerance in metres, so a finger-drawn lasso of hundreds of points becomes a few dozen. At least 3 points stay. */
    public GeoPoly simplify(double tolM) {
        int n = size();
        if (n <= 4) return this;
        double lat0 = (minLat() + maxLat()) / 2, kx = Math.cos(Math.toRadians(lat0)) * 111320, ky = 110540;
        double[] x = new double[n], y = new double[n];
        for (int i = 0; i < n; i++) { x[i] = lon[i] * kx; y[i] = lat[i] * ky; }
        boolean[] keep = new boolean[n];
        keep[0] = true;
        keep[n - 1] = true;
        java.util.ArrayDeque<int[]> st = new java.util.ArrayDeque<>();
        st.push(new int[]{0, n - 1});
        while (!st.isEmpty()) {
            int[] r = st.pop();
            double best = -1;
            int at = -1;
            for (int i = r[0] + 1; i < r[1]; i++) {
                double d = segDist(x[i], y[i], x[r[0]], y[r[0]], x[r[1]], y[r[1]]);
                if (d > best) { best = d; at = i; }
            }
            if (at >= 0 && best > tolM) {
                keep[at] = true;
                st.push(new int[]{r[0], at});
                st.push(new int[]{at, r[1]});
            }
        }
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) if (keep[i]) out.add(new double[]{lat[i], lon[i]});
        if (out.size() < 3) return this;
        double[] a = new double[out.size()], b = new double[out.size()];
        for (int i = 0; i < a.length; i++) { a[i] = out.get(i)[0]; b[i] = out.get(i)[1]; }
        return new GeoPoly(a, b);
    }

    private static double segDist(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
        double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / l2));
        double cx = ax + t * dx - px, cy = ay + t * dy - py;
        return Math.sqrt(cx * cx + cy * cy);
    }

    /** The part of this polygon inside a lat/lon box (Sutherland-Hodgman); null when nothing is left. */
    public GeoPoly clip(double minLat, double maxLat, double minLon, double maxLon) {
        List<double[]> pts = new ArrayList<>();
        for (int i = 0; i < size(); i++) pts.add(new double[]{lat[i], lon[i]});
        for (int edge = 0; edge < 4 && pts.size() >= 3; edge++) {
            List<double[]> out = new ArrayList<>();
            for (int i = 0; i < pts.size(); i++) {
                double[] a = pts.get(i), b = pts.get((i + 1) % pts.size());
                boolean ina = inside(a, edge, minLat, maxLat, minLon, maxLon), inb = inside(b, edge, minLat, maxLat, minLon, maxLon);
                if (ina) out.add(a);
                if (ina != inb) out.add(cross(a, b, edge, minLat, maxLat, minLon, maxLon));
            }
            pts = out;
        }
        if (pts.size() < 3) return null;
        double[] a = new double[pts.size()], b = new double[pts.size()];
        for (int i = 0; i < a.length; i++) { a[i] = pts.get(i)[0]; b[i] = pts.get(i)[1]; }
        return new GeoPoly(a, b);
    }

    private static boolean inside(double[] p, int edge, double minLat, double maxLat, double minLon, double maxLon) {
        switch (edge) {
            case 0: return p[0] >= minLat;
            case 1: return p[0] <= maxLat;
            case 2: return p[1] >= minLon;
            default: return p[1] <= maxLon;
        }
    }

    private static double[] cross(double[] a, double[] b, int edge, double minLat, double maxLat, double minLon, double maxLon) {
        double v = edge == 0 ? minLat : edge == 1 ? maxLat : edge == 2 ? minLon : maxLon;
        if (edge < 2) {
            double t = (v - a[0]) / (b[0] - a[0]);
            return new double[]{v, a[1] + t * (b[1] - a[1])};
        }
        double t = (v - a[1]) / (b[1] - a[1]);
        return new double[]{a[0] + t * (b[0] - a[0]), v};
    }

    /** GeoJSON Polygon geometry (closed ring, lon then lat). */
    public String geoJsonGeometry() {
        StringBuilder sb = new StringBuilder("{\"type\":\"Polygon\",\"coordinates\":[[");
        for (int i = 0; i <= size(); i++) {
            int k = i % size();
            if (i > 0) sb.append(',');
            sb.append(String.format(Locale.US, "[%.6f,%.6f]", lon[k], lat[k]));
        }
        return sb.append("]]}").toString();
    }
}
