package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Cuts a path (one of his logged trips, or a router's route) into named stretches of about 0.2 to 1 mile: where the road
 * changes name, at the major roads that cross it, and every mile at most. Each stretch has the time the path took to drive
 * it. The same cutting is used for his trips and for the router's alternatives so their stretches can be compared.
 */
public final class CommuteStretches {
    private CommuteStretches() { }

    public static final double MATCH_M = 30, MIN_RUN_M = 40, MIN_STRETCH_M = 250, MAX_STRETCH_M = 1609, CROSS_M = 14, CROSS_ANGLE = 35;
    public static final String UNMAPPED = "Unmapped road";

    public static final class Stretch {
        public String name, fromCross, toCross;
        public double startM, endM, tInS, tOutS;
        public double sLat, sLon, eLat, eLon;
        public int startIdx, endIdx;
        /** First or last stretch of the path: it begins or ends where the path does, not at a junction, so it is not timed. */
        public boolean partial;
        public double lengthM() { return endM - startM; }
        public double seconds() { return tOutS - tInS; }
        /** "Okeechobee Blvd near Military Trail". */
        public String label() { return toCross != null && !toCross.isEmpty() ? name + " near " + toCross : name; }
    }

    /** What is cut: positions, distance along and seconds from the start. */
    public static final class Path {
        public final double[] lat, lon, cumM, tS;
        public Path(double[] lat, double[] lon, double[] cumM, double[] tS) { this.lat = lat; this.lon = lon; this.cumM = cumM; this.tS = tS; }

        public static Path of(CommuteTrips.Trip t) {
            double[] ts = new double[t.size()];
            for (int i = 0; i < ts.length; i++) ts[i] = (t.wallMs[i] - t.wallMs[0]) / 1000.0;
            return new Path(t.lat, t.lon, t.cumM, ts);
        }

        /** A router's line with its own running times (null when it gave none). */
        public static Path of(NavRoute r) {
            if (r.timeS == null) return null;
            return new Path(r.lat, r.lon, r.distM, r.timeS);
        }

        public int size() { return lat.length; }

        public double timeAtM(double m) {
            int n = size();
            if (m <= 0) return tS[0];
            if (m >= cumM[n - 1]) return tS[n - 1];
            int lo = 0, hi = n - 1;
            while (hi - lo > 1) { int mid = (lo + hi) >>> 1; if (cumM[mid] <= m) lo = mid; else hi = mid; }
            double span = cumM[hi] - cumM[lo], f = span <= 0 ? 0 : (m - cumM[lo]) / span;
            return tS[lo] + f * (tS[hi] - tS[lo]);
        }

        public double latAtM(double m) { return interp(lat, m); }
        public double lonAtM(double m) { return interp(lon, m); }

        private double interp(double[] a, double m) {
            int n = size();
            if (m <= 0) return a[0];
            if (m >= cumM[n - 1]) return a[n - 1];
            int lo = 0, hi = n - 1;
            while (hi - lo > 1) { int mid = (lo + hi) >>> 1; if (cumM[mid] <= m) lo = mid; else hi = mid; }
            double span = cumM[hi] - cumM[lo], f = span <= 0 ? 0 : (m - cumM[lo]) / span;
            return a[lo] + f * (a[hi] - a[lo]);
        }
    }

    private static final class Run {
        String name, from, to;
        int s, e;       // point indices, inclusive; a run ends where the next one starts
        Run(String n, int s, int e) { name = n; this.s = s; this.e = e; }
    }

    public static List<Stretch> cut(Path p, RoadMap map) {
        int n = p.size();
        List<Stretch> out = new ArrayList<>();
        if (n < 2 || p.cumM[n - 1] <= 0) return out;
        // 1. the road under each fix
        String[] nm = new String[n];
        RoadMap.Hit[] hit = new RoadMap.Hit[n];
        for (int i = 0; i < n; i++) {
            hit[i] = map.nearest(p.lat[i], p.lon[i], MATCH_M);
            if (hit[i] != null) nm[i] = hit[i].road.name;
        }
        String carry = null;
        for (int i = 0; i < n; i++) { if (nm[i] != null) carry = nm[i]; else nm[i] = carry; }
        carry = null;
        for (int i = n - 1; i >= 0; i--) { if (nm[i] != null) carry = nm[i]; else nm[i] = carry; }
        for (int i = 0; i < n; i++) if (nm[i] == null) nm[i] = UNMAPPED;
        // 2. runs of one name; a run under 40 m is a crossing road, not a turn: it joins the run before it
        List<Run> runs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (!runs.isEmpty() && runs.get(runs.size() - 1).name.equals(nm[i])) runs.get(runs.size() - 1).e = i;
            else { if (!runs.isEmpty()) runs.get(runs.size() - 1).e = i; runs.add(new Run(nm[i], i, i)); }
        }
        boolean changed = true;
        while (changed && runs.size() > 1) {
            changed = false;
            for (int k = 0; k < runs.size(); k++) {
                Run r = runs.get(k);
                if (p.cumM[r.e] - p.cumM[r.s] >= MIN_RUN_M || runs.size() == 1) continue;
                int into = k > 0 ? k - 1 : 1;
                Run t = runs.get(into);
                t.s = Math.min(t.s, r.s);
                t.e = Math.max(t.e, r.e);
                runs.remove(k);
                // neighbours that now share a name become one
                for (int q = 0; q + 1 < runs.size(); q++)
                    if (runs.get(q).name.equals(runs.get(q + 1).name)) { runs.get(q).e = runs.get(q + 1).e; runs.remove(q + 1); q--; }
                changed = true;
                break;
            }
        }
        for (int k = 0; k < runs.size(); k++) {
            runs.get(k).from = k > 0 ? runs.get(k - 1).name : null;
            runs.get(k).to = k + 1 < runs.size() ? runs.get(k + 1).name : null;
            if (UNMAPPED.equals(runs.get(k).from)) runs.get(k).from = null;
            if (UNMAPPED.equals(runs.get(k).to)) runs.get(k).to = null;
        }
        // 3. a major road crossing inside a run cuts it in two (when both pieces are long enough)
        List<Stretch> raw = new ArrayList<>();
        for (Run r : runs) {
            List<int[]> cuts = new ArrayList<>();       // {index}
            List<String> crossNames = new ArrayList<>();
            int i = r.s;
            while (i <= r.e) {
                RoadMap.Hit h = crossing(map, p, i, r.name);
                if (h == null) { i++; continue; }
                String cname = h.road.name;
                int bestI = i;
                double bestD = h.distM;
                int j = i + 1;
                while (j <= r.e) {
                    RoadMap.Hit h2 = crossing(map, p, j, r.name);
                    if (h2 == null || !h2.road.name.equals(cname)) break;
                    if (h2.distM < bestD) { bestD = h2.distM; bestI = j; }
                    j++;
                }
                cuts.add(new int[]{bestI});
                crossNames.add(cname);
                i = j;
            }
            int prev = r.s;
            String prevCross = r.from;
            for (int c = 0; c < cuts.size(); c++) {
                int at = cuts.get(c)[0];
                if (at <= prev || at >= r.e) continue;
                if (p.cumM[at] - p.cumM[prev] < MIN_STRETCH_M || p.cumM[r.e] - p.cumM[at] < MIN_STRETCH_M) continue;
                raw.add(make(p, r.name, prev, at, prevCross, crossNames.get(c)));
                prev = at;
                prevCross = crossNames.get(c);
            }
            raw.add(make(p, r.name, prev, r.e, prevCross, r.to));
        }
        // 4. short pieces join the longer neighbour
        changed = true;
        while (changed && raw.size() > 1) {
            changed = false;
            for (int k = 0; k < raw.size(); k++) {
                Stretch s = raw.get(k);
                if (s.lengthM() >= MIN_STRETCH_M) continue;
                Stretch a = k > 0 ? raw.get(k - 1) : null, b = k + 1 < raw.size() ? raw.get(k + 1) : null;
                Stretch into = a == null ? b : b == null ? a : a.lengthM() >= b.lengthM() ? a : b;
                if (into == a) { a.endIdx = s.endIdx; a.endM = s.endM; a.toCross = s.toCross; }
                else { b.startIdx = s.startIdx; b.startM = s.startM; b.fromCross = s.fromCross; }
                raw.remove(k);
                changed = true;
                break;
            }
        }
        // 5. at most a mile each
        for (Stretch s : raw) {
            int parts = (int) Math.ceil(s.lengthM() / MAX_STRETCH_M);
            if (parts <= 1) { out.add(s); continue; }
            double step = s.lengthM() / parts;
            for (int q = 0; q < parts; q++) {
                double a = s.startM + q * step, b = q == parts - 1 ? s.endM : s.startM + (q + 1) * step;
                Stretch t = new Stretch();
                t.name = s.name;
                t.startM = a;
                t.endM = b;
                t.fromCross = q == 0 ? s.fromCross : null;
                t.toCross = q == parts - 1 ? s.toCross : null;
                t.startIdx = q == 0 ? s.startIdx : indexAt(p, a);
                t.endIdx = q == parts - 1 ? s.endIdx : indexAt(p, b);
                out.add(t);
            }
        }
        for (Stretch s : out) {
            s.tInS = p.timeAtM(s.startM);
            s.tOutS = p.timeAtM(s.endM);
            s.sLat = p.latAtM(s.startM);
            s.sLon = p.lonAtM(s.startM);
            s.eLat = p.latAtM(s.endM);
            s.eLon = p.lonAtM(s.endM);
        }
        out.get(0).partial = true;
        out.get(out.size() - 1).partial = true;
        return out;
    }

    private static int indexAt(Path p, double m) {
        int best = 0;
        for (int i = 0; i < p.size(); i++) if (Math.abs(p.cumM[i] - m) < Math.abs(p.cumM[best] - m)) best = i;
        return best;
    }

    private static Stretch make(Path p, String name, int s, int e, String from, String to) {
        Stretch t = new Stretch();
        t.name = name;
        t.startIdx = s;
        t.endIdx = e;
        t.startM = p.cumM[s];
        t.endM = p.cumM[e];
        t.fromCross = from;
        t.toCross = to;
        return t;
    }

    /** A different major road that crosses the path here (within 14 m and at a real angle), or null. */
    private static RoadMap.Hit crossing(RoadMap map, Path p, int i, String own) {
        RoadMap.Hit h = map.nearest(p.lat[i], p.lon[i], CROSS_M, own, true);
        if (h == null) return null;
        int a = Math.max(0, i - 1), b = Math.min(p.size() - 1, i + 1);
        if (a == b) return null;
        double brg = LineSimplify.bearing(p.lat[a], p.lon[a], p.lat[b], p.lon[b]);
        return RoadMap.angle(brg, h.bearing) >= CROSS_ANGLE ? h : null;
    }
}
