package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The ways he could go. Measured ways are routes his own trips fell into (door-to-door median, trip count). Router ways
 * (BRouter, Car profile, offline) are compared stretch by stretch with his usual way: the stretches the two share cancel, the
 * stretches only the usual way has are taken at his measured medians, and the stretches only the router way has are his
 * measured medians where he has driven them (at least 3 trips) and the router's own time (speed limits) where he has not,
 * which is flagged "estimate" with the share of the time that is estimated.
 */
public final class CommuteAlt {
    private CommuteAlt() { }

    /** A way to go: measured from his trips, or a router's line compared with them. */
    public static final class Way {
        public String label;
        public double minutes;
        public int trips;                  // his trips on it (0 for a router way with none measured)
        public boolean estimate;
        public double estShare;            // share of the time that is estimated (0..1)
        public boolean usual;
        public CommuteStats.Route route;   // measured ways
        public Alt alt;                    // router ways
        public String past = "";           // the road of the usual way this one skips
        public double savingMin;           // against the usual way (positive = faster)
    }

    /** A router's line cut into stretches. */
    public static final class Alt {
        public final String label;
        public final CommuteStretches.Path path;
        public final List<CommuteStretches.Stretch> stretches;
        public Alt(String label, CommuteStretches.Path path, RoadMap map) {
            this.label = label;
            this.path = path;
            this.stretches = CommuteStretches.cut(path, map);
        }
        public double lengthM() { return path.cumM[path.size() - 1]; }
    }

    public static Way measured(CommuteStats.Analysis a, CommuteStats.Route r) {
        Way w = new Way();
        w.route = r;
        w.usual = r == a.usual;
        w.label = r == a.usual ? "Usual: " + r.label : r.label;
        w.minutes = r.medianMin();
        w.trips = r.n();
        w.savingMin = a.usual.medianMin() - w.minutes;
        if (r != a.usual) {
            double best = 0;
            for (int id : a.usual.ids) {
                if (r.ids.contains(id)) continue;
                CommuteStats.StretchStat s = a.stat(id);
                if (s != null && s.medianS() > best) { best = s.medianS(); w.past = s.canon.name; }
            }
        }
        return w;
    }

    /** The router's way against his usual one; null when it is the same as a way already measured or cannot be compared. */
    public static Way evaluate(CommuteStats.Analysis a, Alt alt) {
        CommuteStats.Route usual = a.usual;
        if (usual == null || alt.stretches.isEmpty()) return null;
        Set<Integer> altIds = new HashSet<>();
        double altOnlyM = 0, altOnlyS = 0, estS = 0, usualOnlyS = 0;
        String past = "";
        double pastS = 0;
        int last = alt.stretches.size() - 1;
        for (int i = 0; i <= last; i++) {
            CommuteStretches.Stretch s = alt.stretches.get(i);
            if (s.partial) {
                String usualEnd = i == 0 ? usual.firstName : usual.lastName;
                if (s.name.equals(usualEnd) && !(i == 0 && last == 0)) continue;     // the same road at that end: shared
                altOnlyM += s.lengthM();
                altOnlyS += s.seconds();
                estS += s.seconds();
                continue;
            }
            int id = a.book.find(s);
            if (id >= 0) altIds.add(id);
            if (id >= 0 && usual.ids.contains(id)) continue;                         // shared with the usual way
            altOnlyM += s.lengthM();
            CommuteStats.StretchStat st = id >= 0 ? a.stat(id) : null;
            if (st != null && st.n() >= CommuteStats.MIN_N) altOnlyS += st.medianS();
            else { altOnlyS += s.seconds(); estS += s.seconds(); }
        }
        for (int id : usual.ids) {
            if (altIds.contains(id)) continue;
            CommuteStats.StretchStat st = a.stat(id);
            if (st == null) continue;
            usualOnlyS += st.medianS();
            if (st.medianS() > pastS) { pastS = st.medianS(); past = st.canon.name; }
        }
        // the ends: a different first or last road than his usual one
        if (!alt.stretches.get(0).partial || !alt.stretches.get(0).name.equals(usual.firstName)) {
            if (!Double.isNaN(usual.firstMedS)) usualOnlyS += usual.firstMedS;
        }
        if (!alt.stretches.get(last).name.equals(usual.lastName) && last > 0) {
            if (!Double.isNaN(usual.lastMedS)) usualOnlyS += usual.lastMedS;
        }
        if (altOnlyM < 0.15 * alt.lengthM()) return null;                           // it is his usual way
        double totalS = usual.medianMin() * 60 - usualOnlyS + altOnlyS;
        if (totalS <= 60) return null;
        // the same as a way he has driven: that one is already listed with real times
        for (CommuteStats.Route r : a.routes) {
            if (r == usual) continue;
            Set<Integer> shared = new HashSet<>(altIds);
            shared.retainAll(r.ids);
            if (!altIds.isEmpty() && shared.size() >= 0.75 * Math.max(altIds.size(), r.ids.size())) return null;
        }
        Way w = new Way();
        w.alt = alt;
        w.label = alt.label;
        w.minutes = totalS / 60;
        w.estimate = estS > 0;
        w.estShare = Math.min(1, estS / totalS);
        w.savingMin = usual.medianMin() - w.minutes;
        w.past = past;
        return w;
    }

    // ---------------- picking the waypoints for the router's alternatives ----------------

    /**
     * Waypoints for ways round a slow stretch: for each side of the usual way, the point on a major road about 1.5 km from
     * the slow stretch (700 m to 3 km), not on the slow road, and at least 400 m from the usual path, nearest the ideal.
     * Returns {lat, lon} pairs, at most one per side.
     */
    public static List<double[]> viaPoints(RoadMap map, double[] pathLat, double[] pathLon, double slowLat, double slowLon, String slowName) {
        List<double[]> out = new ArrayList<>();
        int n = pathLat.length;
        if (n < 2) return out;
        // heading of the usual way at the slow stretch
        int near = 0;
        double nd = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double d = TrailLog.metres(pathLat[i], pathLon[i], slowLat, slowLon);
            if (d < nd) { nd = d; near = i; }
        }
        int a = Math.max(0, near - 3), b = Math.min(n - 1, near + 3);
        double kx = Math.cos(Math.toRadians(slowLat));
        double dx = (pathLon[b] - pathLon[a]) * kx, dy = pathLat[b] - pathLat[a];
        double dl = Math.hypot(dx, dy);
        if (dl == 0) return out;
        dx /= dl;
        dy /= dl;
        double[] best = new double[2];
        double[] bestScore = {Double.MAX_VALUE, Double.MAX_VALUE};
        double[][] pick = new double[2][];
        for (RoadMap.Road r : map.roads()) {
            if (!r.major() || r.name.equals(slowName)) continue;
            for (int i = 0; i < r.lat.length; i++) {
                double d = TrailLog.metres(slowLat, slowLon, r.lat[i], r.lon[i]);
                if (d < 700 || d > 3000) continue;
                if (distToPath(pathLat, pathLon, r.lat[i], r.lon[i]) < 400) continue;
                double vx = (r.lon[i] - slowLon) * kx, vy = r.lat[i] - slowLat;
                int side = dx * vy - dy * vx > 0 ? 0 : 1;
                double along = Math.abs(dx * vx + dy * vy) / Math.hypot(vx, vy);     // 0 = straight across, 1 = ahead or behind
                double score = Math.abs(d - 1500) + along * 1500;
                if (score < bestScore[side]) { bestScore[side] = score; pick[side] = new double[]{r.lat[i], r.lon[i]}; }
            }
        }
        for (double[] p : pick) if (p != null) out.add(p);
        return out;
    }

    /** Metres from a point to the nearest fix of a path (fixes are close enough together for this). */
    public static double distToPath(double[] lat, double[] lon, double pLat, double pLon) {
        double best = Double.MAX_VALUE;
        for (int i = 0; i < lat.length; i++) {
            double d = TrailLog.metres(lat[i], lon[i], pLat, pLon);
            if (d < best) best = d;
        }
        return best;
    }

    /** True when the path stays at least radiusM from a place. */
    public static boolean avoids(CommuteStretches.Path p, double lat, double lon, double radiusM) {
        for (int i = 0; i + 1 < p.size(); i++) {
            double[] h = LineSimplify.nearest(lat, lon, p.lat[i], p.lon[i], p.lat[i + 1], p.lon[i + 1]);
            if (h[0] < radiusM) return false;
        }
        return true;
    }

    /** Joins legs (each a router line with times) into one path: times carry on, the shared waypoint is not repeated. */
    public static CommuteStretches.Path join(List<CommuteStretches.Path> legs) {
        List<Double> la = new ArrayList<>(), lo = new ArrayList<>(), ts = new ArrayList<>();
        double t0 = 0;
        for (int k = 0; k < legs.size(); k++) {
            CommuteStretches.Path p = legs.get(k);
            for (int i = k == 0 ? 0 : 1; i < p.size(); i++) { la.add(p.lat[i]); lo.add(p.lon[i]); ts.add(t0 + p.tS[i] - p.tS[0]); }
            t0 = ts.get(ts.size() - 1);
        }
        double[] a = new double[la.size()], o = new double[la.size()], t = new double[la.size()], c = new double[la.size()];
        for (int i = 0; i < a.length; i++) {
            a[i] = la.get(i);
            o[i] = lo.get(i);
            t[i] = ts.get(i);
            if (i > 0) c[i] = c[i - 1] + TrailLog.metres(a[i - 1], o[i - 1], a[i], o[i]);
        }
        return new CommuteStretches.Path(a, o, c, t);
    }

    /**
     * Waypoints that make the router follow a way: the middle of its (up to) two longest timed stretches that are not in skip,
     * in driving order, as {lat, lon}. With none left (every stretch skipped) the longest stretches are used anyway.
     */
    public static double[][] waypoints(CommuteStretches.Path p, List<CommuteStretches.Stretch> stretches, Set<Integer> skip, CommuteStats.Book book) {
        List<CommuteStretches.Stretch> cand = new ArrayList<>();
        for (CommuteStretches.Stretch s : stretches) {
            if (s.partial) continue;
            if (skip != null && skip.contains(book.find(s))) continue;
            cand.add(s);
        }
        if (cand.isEmpty()) for (CommuteStretches.Stretch s : stretches) if (!s.partial) cand.add(s);
        cand.sort((x, y) -> Double.compare(y.lengthM(), x.lengthM()));
        List<CommuteStretches.Stretch> pick = new ArrayList<>(cand.subList(0, Math.min(2, cand.size())));
        pick.sort((x, y) -> Double.compare(x.startM, y.startM));
        double[][] out = new double[pick.size()][];
        for (int i = 0; i < out.length; i++) {
            double m = (pick.get(i).startM + pick.get(i).endM) / 2;
            out[i] = new double[]{p.latAtM(m), p.lonAtM(m)};
        }
        return out;
    }
}
