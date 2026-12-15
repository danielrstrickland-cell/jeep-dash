package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * Commute learning's numbers, all from the logged trips: each trip's stretches and how long each took (entry and exit time by
 * interpolation between fixes), the median and spread per stretch (overall, per 15-minute departure bucket, weekday or weekend),
 * the distinct routes his trips fall into with their door-to-door medians, and the departure-time bars.
 */
public final class CommuteStats {
    private CommuteStats() { }

    public static final int BUCKET_MIN = 15, MIN_N = 3;
    public static final double SAME_STRETCH_M = 120;

    /** A stretch of road seen on his trips (the same place cut the same way every time). */
    public static final class Canon {
        public final int id;
        public final String name, fromCross, toCross;
        public final double sLat, sLon, eLat, eLon, lengthM;
        Canon(int id, CommuteStretches.Stretch s) {
            this.id = id; name = s.name; fromCross = s.fromCross; toCross = s.toCross;
            sLat = s.sLat; sLon = s.sLon; eLat = s.eLat; eLon = s.eLon; lengthM = s.lengthM();
        }
        public String label() { return toCross != null && !toCross.isEmpty() ? name + " near " + toCross : name; }
    }

    /** Stretches by place: a stretch matches one already there when the name is the same and both ends are within 120 m. */
    public static final class Book {
        public final List<Canon> all = new ArrayList<>();

        public int find(CommuteStretches.Stretch s) {
            for (Canon c : all)
                if (c.name.equals(s.name) && TrailLog.metres(c.sLat, c.sLon, s.sLat, s.sLon) <= SAME_STRETCH_M && TrailLog.metres(c.eLat, c.eLon, s.eLat, s.eLon) <= SAME_STRETCH_M) return c.id;
            return -1;
        }

        public int add(CommuteStretches.Stretch s) {
            int f = find(s);
            if (f >= 0) return f;
            all.add(new Canon(all.size(), s));
            return all.size() - 1;
        }
    }

    /** One trip with its stretches and the book id of each (-1 for the partial first and last stretch, which are not timed). */
    public static final class TripRun {
        public final CommuteTrips.Trip trip;
        public final List<CommuteStretches.Stretch> stretches;
        public final int[] ids;
        public TripRun(CommuteTrips.Trip t, List<CommuteStretches.Stretch> s, Book book) {
            trip = t;
            stretches = s;
            ids = new int[s.size()];
            for (int i = 0; i < ids.length; i++) ids[i] = s.get(i).partial ? -1 : book.add(s.get(i));
        }
        public double minutes() { return trip.durationMin(); }
        public int bucket(TimeZone tz) { return trip.startMinuteOfDay(tz) / BUCKET_MIN * BUCKET_MIN; }
        public double secondsOf(int id) {
            for (int i = 0; i < ids.length; i++) if (ids[i] == id) return stretches.get(i).seconds();
            return Double.NaN;
        }
    }

    public static double median(List<Double> v) {
        if (v.isEmpty()) return Double.NaN;
        List<Double> s = new ArrayList<>(v);
        Collections.sort(s);
        int n = s.size();
        return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2;
    }

    /** The value at a fraction (0..1) of the sorted list, interpolated. */
    public static double quantile(List<Double> v, double q) {
        if (v.isEmpty()) return Double.NaN;
        List<Double> s = new ArrayList<>(v);
        Collections.sort(s);
        double pos = q * (s.size() - 1);
        int lo = (int) Math.floor(pos), hi = (int) Math.ceil(pos);
        return s.get(lo) + (s.get(hi) - s.get(lo)) * (pos - lo);
    }

    /** One stretch's times over the trips. */
    public static final class StretchStat {
        public final Canon canon;
        public final List<Double> secs = new ArrayList<>();
        public final Map<Integer, List<Double>> byBucket = new LinkedHashMap<>();
        StretchStat(Canon c) { canon = c; }
        public int n() { return secs.size(); }
        public double medianS() { return median(secs); }
        /** The best the stretch usually goes: the 10th percentile of its times. */
        public double bestS() { return quantile(secs, 0.1); }
        public double spreadS() { return quantile(secs, 0.9) - quantile(secs, 0.1); }
        public double delayS() { return medianS() - bestS(); }
        public int nIn(int bucket) { List<Double> l = byBucket.get(bucket); return l == null ? 0 : l.size(); }
        public double medianIn(int bucket) { List<Double> l = byBucket.get(bucket); return l == null ? Double.NaN : median(l); }
    }

    /** Green, yellow or red against that stretch's own best. */
    public enum Pace { GOOD("#3ddc6a"), SLOWER("#f2c230"), BAD("#ff4040"), UNKNOWN("#8a93a0");
        public final String color;
        Pace(String c) { color = c; }
    }

    public static Pace pace(double seconds, double bestS, int n) {
        if (n < MIN_N || Double.isNaN(seconds) || Double.isNaN(bestS)) return Pace.UNKNOWN;
        double delay = seconds - bestS, ratio = bestS <= 0 ? 1 : seconds / bestS;
        if (delay < 15 || ratio < 1.15) return Pace.GOOD;
        if (delay < 40 || ratio < 1.5) return Pace.SLOWER;
        return Pace.BAD;
    }

    /** A distinct way he has driven. */
    public static final class Route {
        public final List<TripRun> trips = new ArrayList<>();
        public final Set<Integer> ids = new HashSet<>();
        public String label = "";
        public double lengthM;
        public String firstName = "", lastName = "";
        public double firstMedS = Double.NaN, lastMedS = Double.NaN;
        public int n() { return trips.size(); }
        public double medianMin() { List<Double> l = new ArrayList<>(); for (TripRun t : trips) l.add(t.minutes()); return median(l); }
        /** The trip nearest the median time: its line is the one drawn. */
        public TripRun typical() {
            double m = medianMin();
            TripRun best = trips.get(0);
            for (TripRun t : trips) if (Math.abs(t.minutes() - m) < Math.abs(best.minutes() - m)) best = t;
            return best;
        }
    }

    public static final class Bar {
        public final int startMin, n;
        public final double medianMin;
        Bar(int s, int n, double m) { startMin = s; this.n = n; medianMin = m; }
    }

    /** Everything worked out for one direction and one kind of day. */
    public static final class Analysis {
        public final List<TripRun> runs;
        public final Book book;
        public final Map<Integer, StretchStat> stats = new LinkedHashMap<>();
        public final List<Route> routes = new ArrayList<>();
        public final List<Bar> bars = new ArrayList<>();
        public Route usual;
        public double medianMin = Double.NaN, minMin = Double.NaN, maxMin = Double.NaN, fastestMin = Double.NaN;
        public int leaveMinute = -1;
        public final TimeZone tz;

        Analysis(List<TripRun> runs, Book book, TimeZone tz) { this.runs = runs; this.book = book; this.tz = tz; }
        public int tripCount() { return runs.size(); }
        public StretchStat stat(int id) { return stats.get(id); }
        /** The fastest way with at least three trips of his own, or the usual one. */
        public Route fastest() {
            Route best = null;
            for (Route r : routes) if (r.n() >= MIN_N && (best == null || r.medianMin() < best.medianMin())) best = r;
            return best == null ? usual : best;
        }
    }

    /** Works out everything for these trips (one direction, one kind of day). */
    public static Analysis analyze(List<TripRun> runs, Book book, TimeZone tz) {
        Analysis a = new Analysis(runs, book, tz);
        if (runs.isEmpty()) return a;
        List<Double> mins = new ArrayList<>(), leave = new ArrayList<>();
        for (TripRun r : runs) {
            mins.add(r.minutes());
            leave.add((double) r.trip.startMinuteOfDay(tz));
            int b = r.bucket(tz);
            for (int i = 0; i < r.ids.length; i++) {
                if (r.ids[i] < 0) continue;
                StretchStat s = a.stats.get(r.ids[i]);
                if (s == null) { s = new StretchStat(book.all.get(r.ids[i])); a.stats.put(r.ids[i], s); }
                double sec = r.stretches.get(i).seconds();
                if (sec <= 0) continue;
                s.secs.add(sec);
                List<Double> bl = s.byBucket.get(b);
                if (bl == null) { bl = new ArrayList<>(); s.byBucket.put(b, bl); }
                bl.add(sec);
            }
        }
        a.medianMin = median(mins);
        if (mins.size() >= 10) { a.minMin = quantile(mins, 0.1); a.maxMin = quantile(mins, 0.9); }
        else { a.minMin = Collections.min(mins); a.maxMin = Collections.max(mins); }
        a.leaveMinute = (int) Math.round(median(leave) / 5) * 5;
        // the bars
        Map<Integer, List<Double>> byB = new java.util.TreeMap<>();
        for (TripRun r : runs) {
            List<Double> l = byB.get(r.bucket(tz));
            if (l == null) { l = new ArrayList<>(); byB.put(r.bucket(tz), l); }
            l.add(r.minutes());
        }
        for (Map.Entry<Integer, List<Double>> e : byB.entrySet()) a.bars.add(new Bar(e.getKey(), e.getValue().size(), median(e.getValue())));
        // routes: a trip joins the first route it shares three quarters of its distance with
        for (TripRun r : runs) {
            Route home = null;
            for (Route rt : a.routes) if (overlap(r, rt.trips.get(0)) >= 0.75) { home = rt; break; }
            if (home == null) { home = new Route(); a.routes.add(home); }
            home.trips.add(r);
            for (int id : r.ids) if (id >= 0) home.ids.add(id);
        }
        a.routes.sort((x, y) -> y.n() - x.n());
        a.usual = a.routes.get(0);
        for (Route rt : a.routes) fillRoute(rt, book);
        Set<String> usualNames = new HashSet<>();
        for (int id : a.usual.ids) usualNames.add(book.all.get(id).name);
        for (Route rt : a.routes) rt.label = routeLabel(rt, book, rt == a.usual ? null : usualNames);
        Route f = a.fastest();
        a.fastestMin = f == null ? Double.NaN : f.medianMin();
        return a;
    }

    /** Share of the first trip's timed distance that the second also drove (by shared book stretches). */
    static double overlap(TripRun a, TripRun b) {
        double tot = 0, shared = 0;
        Set<Integer> bs = new HashSet<>();
        for (int id : b.ids) if (id >= 0) bs.add(id);
        for (int i = 0; i < a.ids.length; i++) {
            if (a.ids[i] < 0) continue;
            double len = a.stretches.get(i).lengthM();
            tot += len;
            if (bs.contains(a.ids[i])) shared += len;
        }
        double tot2 = 0;
        for (int i = 0; i < b.ids.length; i++) if (b.ids[i] >= 0) tot2 += b.stretches.get(i).lengthM();
        double base = Math.max(tot, tot2);
        return base <= 0 ? 1 : shared / base;
    }

    private static void fillRoute(Route rt, Book book) {
        List<Double> fm = new ArrayList<>(), lm = new ArrayList<>(), len = new ArrayList<>();
        for (TripRun t : rt.trips) {
            len.add(t.trip.distM());
            if (!t.stretches.isEmpty()) {
                CommuteStretches.Stretch f = t.stretches.get(0), l = t.stretches.get(t.stretches.size() - 1);
                rt.firstName = f.name;
                rt.lastName = l.name;
                fm.add(f.seconds());
                lm.add(l.seconds());
            }
        }
        rt.lengthM = median(len);
        rt.firstMedS = median(fm);
        rt.lastMedS = median(lm);
    }

    /** "Okeechobee Blvd": the road he spent most distance on; for a way unlike the usual one, "Via X" with X the longest road not on the usual way. */
    static String routeLabel(Route rt, Book book, Set<String> usualNames) {
        Map<String, Double> m = new LinkedHashMap<>();
        TripRun t = rt.typical();
        for (int i = 0; i < t.ids.length; i++) {
            CommuteStretches.Stretch s = t.stretches.get(i);
            if (CommuteStretches.UNMAPPED.equals(s.name)) continue;
            m.merge(s.name, s.lengthM(), Double::sum);
        }
        String top = null;
        double best = -1;
        for (Map.Entry<String, Double> e : m.entrySet()) {
            if (usualNames != null && usualNames.contains(e.getKey())) continue;
            if (e.getValue() > best) { best = e.getValue(); top = e.getKey(); }
        }
        if (top == null) for (Map.Entry<String, Double> e : m.entrySet()) if (e.getValue() > best) { best = e.getValue(); top = e.getKey(); }
        if (top == null) return usualNames == null ? "your usual way" : "another way";
        return usualNames == null ? top : "Via " + top;
    }

    /** "7:45 AM" from minutes after midnight. */
    public static String clock(int minuteOfDay) {
        int h = minuteOfDay / 60 % 24, m = minuteOfDay % 60;
        return String.format(Locale.US, "%d:%02d %s", h % 12 == 0 ? 12 : h % 12, m, h < 12 ? "AM" : "PM");
    }

    /** "7:45" (no AM/PM) for the bar labels. */
    public static String clockShort(int minuteOfDay) {
        int h = minuteOfDay / 60 % 24, m = minuteOfDay % 60;
        return String.format(Locale.US, "%d:%02d", h % 12 == 0 ? 12 : h % 12, m);
    }

    /** "24.3". */
    public static String min1(double m) { return String.format(Locale.US, "%.1f", m); }

    /** The pace of a stretch on a typical trip, for the colored line. */
    public static Pace paceOf(Analysis a, int id, int bucket) {
        StretchStat s = a.stat(id);
        if (s == null) return Pace.UNKNOWN;
        double sec = bucket >= 0 && s.nIn(bucket) >= MIN_N ? s.medianIn(bucket) : s.medianS();
        return pace(sec, s.bestS(), s.n());
    }

    /** Used by tests: a quick fresh book. */
    public static Book newBook() { return new Book(); }

}
