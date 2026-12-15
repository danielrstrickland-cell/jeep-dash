package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The named roads around a set of drives, read from the stored vector tiles' transportation_name lines (the same z14 tiles
 * the street-name lookup and the search index use). Pure: tiles in, nearest-road questions out. Used to cut a drive into
 * named stretches; nothing here is measured, it is the map's own geometry.
 */
public final class RoadMap {
    public static final double CELL_DEG = 0.003;      // about 330 m
    private static final double M_PER_DEG = 6371000 * Math.PI / 180;

    /** One named road line. */
    public static final class Road {
        public final String name, cls;
        public final double[] lat, lon;
        public Road(String name, String cls, double[] lat, double[] lon) { this.name = name; this.cls = cls == null ? "" : cls; this.lat = lat; this.lon = lon; }
        /** Motorway, trunk, primary, secondary and tertiary roads: the ones whose crossing is a real intersection to time between. */
        public boolean major() { return MAJOR.contains(cls); }
    }

    private static final java.util.Set<String> MAJOR = new java.util.HashSet<>(java.util.Arrays.asList("motorway", "trunk", "primary", "secondary", "tertiary"));

    /** The nearest road to a place. */
    public static final class Hit {
        public final Road road;
        public final double distM;
        /** Compass bearing of the road segment that was nearest (0..180, a road has no direction). */
        public final double bearing;
        Hit(Road r, double d, double b) { road = r; distM = d; bearing = b; }
    }

    private final List<Road> roads = new ArrayList<>();
    private final Map<Long, List<int[]>> grid = new HashMap<>();

    public int size() { return roads.size(); }

    public void add(Road r) {
        if (r.lat.length < 2 || r.name == null || r.name.isEmpty()) return;
        int ri = roads.size();
        roads.add(r);
        for (int s = 0; s + 1 < r.lat.length; s++) {
            int c0 = cell(r.lat[s]), c1 = cell(r.lat[s + 1]), d0 = cell(r.lon[s]), d1 = cell(r.lon[s + 1]);
            for (int a = Math.min(c0, c1); a <= Math.max(c0, c1); a++)
                for (int b = Math.min(d0, d1); b <= Math.max(d0, d1); b++)
                    grid.computeIfAbsent(key(a, b), k -> new ArrayList<>()).add(new int[]{ri, s});
        }
    }

    private static int cell(double deg) { return (int) Math.floor(deg / CELL_DEG); }
    private static long key(int a, int b) { return ((long) a << 32) ^ (b & 0xffffffffL); }

    /** Adds the named road lines of one decoded tile (z/x/y). */
    public void addTile(List<Mvt.Layer> layers, int z, int tx, int ty) {
        double n = Math.pow(2, z);
        for (Mvt.Layer l : layers) {
            if (!l.name.equals("transportation_name")) continue;
            double ext = l.extent <= 0 ? 4096 : l.extent;
            for (Mvt.Feature f : l.features) {
                if (f.type != Mvt.LINE) continue;
                String name = first(f.str("name"), f.str("name_en"), f.str("ref"));
                if (name == null) continue;
                for (int[] p : f.parts) {
                    int cnt = p.length / 2;
                    if (cnt < 2) continue;
                    double[] la = new double[cnt], lo = new double[cnt];
                    for (int i = 0; i < cnt; i++) {
                        double wx = tx + p[2 * i] / ext, wy = ty + p[2 * i + 1] / ext;
                        lo[i] = wx / n * 360.0 - 180.0;
                        la[i] = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * wy / n))));
                    }
                    add(new Road(name, f.str("class"), la, lo));
                }
            }
        }
    }

    private static String first(String... s) {
        for (String x : s) if (x != null && !x.trim().isEmpty()) return x.trim();
        return null;
    }

    /** The nearest road within maxM, or null. */
    public Hit nearest(double lat, double lon, double maxM) { return nearest(lat, lon, maxM, null, false); }

    /** The nearest road within maxM whose name is not {@code exclude} (and which is major when asked), or null. */
    public Hit nearest(double lat, double lon, double maxM, String exclude, boolean majorOnly) {
        double kx = Math.cos(Math.toRadians(lat)) * M_PER_DEG;
        int r = (int) Math.ceil(maxM / (CELL_DEG * M_PER_DEG)) ;
        int c0 = cell(lat), d0 = cell(lon);
        Hit best = null;
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        for (int a = c0 - r; a <= c0 + r; a++) {
            for (int b = d0 - r; b <= d0 + r; b++) {
                List<int[]> l = grid.get(key(a, b));
                if (l == null) continue;
                for (int[] e : l) {
                    long id = ((long) e[0] << 24) | e[1];
                    if (!seen.add(id)) continue;
                    Road rd = roads.get(e[0]);
                    if (exclude != null && rd.name.equals(exclude)) continue;
                    if (majorOnly && !rd.major()) continue;
                    double ax = (rd.lon[e[1]] - lon) * kx, ay = (rd.lat[e[1]] - lat) * M_PER_DEG, bx = (rd.lon[e[1] + 1] - lon) * kx, by = (rd.lat[e[1] + 1] - lat) * M_PER_DEG;
                    double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
                    double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, (-ax * dx - ay * dy) / l2));
                    double d = Math.hypot(ax + t * dx, ay + t * dy);
                    if (d <= maxM && (best == null || d < best.distM)) {
                        double brg = (Math.toDegrees(Math.atan2(dx, dy)) + 360) % 180;
                        best = new Hit(rd, d, brg);
                    }
                }
            }
        }
        return best;
    }

    /** Every road of the map (for picking waypoints). */
    public List<Road> roads() { return roads; }

    /** Angle between two undirected bearings, 0..90. */
    public static double angle(double a, double b) {
        double d = Math.abs(a % 180 - b % 180);
        if (d > 90) d = 180 - d;
        return d;
    }
}
