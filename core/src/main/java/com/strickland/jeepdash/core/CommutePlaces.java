package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Finds the places the logged trips start and end (end points grouped within about 150 m, a DBSCAN-like pass), the pairs of
 * places weekday trips go between, and names the busiest pair Home and Work (home is where mornings start and evenings end).
 * The owner can rename, move or clear them; {@link Setup} is that saved choice. General on purpose: {@link #pairs} lists every
 * frequent pair, the panel shows only Home to Work for now.
 */
public final class CommutePlaces {
    private CommutePlaces() { }

    public static final double RADIUS_M = 150;
    /** A trip end this near a place the owner placed by hand counts as at that place (parking lots are big). */
    public static final double MANUAL_RADIUS_M = 250;

    public static final class Place {
        public String name;
        public double lat, lon;
        public int visits;
        public boolean manual;
        public Place(String name, double lat, double lon, int visits) { this.name = name; this.lat = lat; this.lon = lon; this.visits = visits; }
        public double radiusM() { return manual ? MANUAL_RADIUS_M : RADIUS_M + 50; }
        public boolean contains(double la, double lo) { return TrailLog.metres(lat, lon, la, lo) <= radiusM(); }
    }

    /** A frequent pair of places and how many weekday trips went between them each way. */
    public static final class Pair {
        public final Place a, b;
        public final int aToB, bToA, morningAtoB, eveningBtoA, morningBtoA, eveningAtoB;
        Pair(Place a, Place b, int ab, int ba, int mab, int eba, int mba, int eab) {
            this.a = a; this.b = b; aToB = ab; bToA = ba; morningAtoB = mab; eveningBtoA = eba; morningBtoA = mba; eveningAtoB = eab;
        }
        public int total() { return aToB + bToA; }
    }

    /** Groups points: a point with at least minPts neighbours (itself included) within eps starts a cluster that grows through its neighbours. Returns a cluster number per point, -1 for noise. */
    public static int[] dbscan(double[] lat, double[] lon, double epsM, int minPts) {
        int n = lat.length;
        int[] lab = new int[n];
        java.util.Arrays.fill(lab, -2);       // -2 unseen, -1 noise
        int next = 0;
        for (int i = 0; i < n; i++) {
            if (lab[i] != -2) continue;
            List<Integer> nb = near(lat, lon, i, epsM);
            if (nb.size() < minPts) { lab[i] = -1; continue; }
            int c = next++;
            lab[i] = c;
            for (int q = 0; q < nb.size(); q++) {
                int j = nb.get(q);
                if (lab[j] == -1) lab[j] = c;
                if (lab[j] != -2) continue;
                lab[j] = c;
                List<Integer> nb2 = near(lat, lon, j, epsM);
                if (nb2.size() >= minPts) for (int k : nb2) if (!nb.contains(k)) nb.add(k);
            }
        }
        return lab;
    }

    private static List<Integer> near(double[] lat, double[] lon, int i, double eps) {
        List<Integer> l = new ArrayList<>();
        for (int j = 0; j < lat.length; j++) if (TrailLog.metres(lat[i], lon[i], lat[j], lon[j]) <= eps) l.add(j);
        return l;
    }

    /** The places: every trip's start and end grouped. */
    public static List<Place> places(List<CommuteTrips.Trip> trips) {
        int n = trips.size() * 2;
        double[] la = new double[n], lo = new double[n];
        for (int i = 0; i < trips.size(); i++) {
            la[2 * i] = trips.get(i).startLat();
            lo[2 * i] = trips.get(i).startLon();
            la[2 * i + 1] = trips.get(i).endLat();
            lo[2 * i + 1] = trips.get(i).endLon();
        }
        int[] lab = dbscan(la, lo, RADIUS_M, 2);
        int k = 0;
        for (int l : lab) k = Math.max(k, l + 1);
        List<Place> out = new ArrayList<>();
        for (int c = 0; c < k; c++) {
            double sa = 0, so = 0;
            int cnt = 0;
            for (int i = 0; i < n; i++) if (lab[i] == c) { sa += la[i]; so += lo[i]; cnt++; }
            out.add(new Place("Place " + (c + 1), sa / cnt, so / cnt, cnt));
        }
        return out;
    }

    private static int indexOf(List<Place> ps, double lat, double lon) {
        int best = -1;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < ps.size(); i++) {
            double d = TrailLog.metres(ps.get(i).lat, ps.get(i).lon, lat, lon);
            if (d <= ps.get(i).radiusM() && d < bd) { bd = d; best = i; }
        }
        return best;
    }

    /** Frequent pairs of places by weekday trips, most trips first (at least 2 trips). */
    public static List<Pair> pairs(List<CommuteTrips.Trip> trips, List<Place> places, TimeZone tz) {
        int p = places.size();
        int[][] all = new int[p][p], morn = new int[p][p];
        for (CommuteTrips.Trip t : trips) {
            if (!t.weekday(tz)) continue;
            int a = indexOf(places, t.startLat(), t.startLon()), b = indexOf(places, t.endLat(), t.endLon());
            if (a < 0 || b < 0 || a == b) continue;
            all[a][b]++;
            if (t.startMinuteOfDay(tz) < 12 * 60) morn[a][b]++;
        }
        List<Pair> out = new ArrayList<>();
        for (int a = 0; a < p; a++)
            for (int b = a + 1; b < p; b++) {
                int tot = all[a][b] + all[b][a];
                if (tot < 2) continue;
                out.add(new Pair(places.get(a), places.get(b), all[a][b], all[b][a], morn[a][b], all[b][a] - morn[b][a], morn[b][a], all[a][b] - morn[a][b]));
            }
        out.sort((x, y) -> y.total() - x.total());
        return out;
    }

    /** What the owner chose: names and, where placed or moved by hand, positions. A cleared place is back to automatic. */
    public static final class Setup {
        public String homeName = "Home", workName = "Work";
        public double homeLat = Double.NaN, homeLon = Double.NaN, workLat = Double.NaN, workLon = Double.NaN;

        public boolean homeSet() { return !Double.isNaN(homeLat); }
        public boolean workSet() { return !Double.isNaN(workLat); }
        public void clearHome() { homeLat = homeLon = Double.NaN; homeName = "Home"; }
        public void clearWork() { workLat = workLon = Double.NaN; workName = "Work"; }

        public String encode() {
            return String.format(Locale.US, "%s|%s|%s|%s|%s|%s", homeName.replace('|', ' '), workName.replace('|', ' '), homeLat, homeLon, workLat, workLon);
        }

        public static Setup decode(String s) {
            Setup u = new Setup();
            if (s == null) return u;
            String[] f = s.split("\\|", -1);
            if (f.length < 6) return u;
            try {
                u.homeName = f[0].isEmpty() ? "Home" : f[0];
                u.workName = f[1].isEmpty() ? "Work" : f[1];
                u.homeLat = Double.parseDouble(f[2]);
                u.homeLon = Double.parseDouble(f[3]);
                u.workLat = Double.parseDouble(f[4]);
                u.workLon = Double.parseDouble(f[5]);
            } catch (NumberFormatException e) {
                return new Setup();
            }
            return u;
        }
    }

    /** Home and Work as the panel uses them, or null where there are none (yet). */
    public static final class Resolved {
        public final Place home, work;
        public final int tripsBetween;          // weekday trips between them found automatically (0 when both were placed by hand)
        Resolved(Place h, Place w, int n) { home = h; work = w; tripsBetween = n; }
        public boolean ready() { return home != null && work != null; }
    }

    /**
     * Home and Work: the owner's own where set, otherwise from the busiest weekday pair. When only one is set by hand the
     * other is the busiest partner of that place. Home is the end the mornings start from (and evenings return to).
     */
    public static Resolved resolve(Setup setup, List<CommuteTrips.Trip> trips, TimeZone tz) {
        Place h = null, w = null;
        if (setup.homeSet()) { h = new Place(setup.homeName, setup.homeLat, setup.homeLon, 0); h.manual = true; }
        if (setup.workSet()) { w = new Place(setup.workName, setup.workLat, setup.workLon, 0); w.manual = true; }
        if (h != null && w != null) return new Resolved(h, w, 0);
        List<Place> ps = places(trips);
        List<Pair> pairs = pairs(trips, ps, tz);
        Pair pick = null;
        for (Pair pr : pairs) {
            if (h != null && !(h.contains(pr.a.lat, pr.a.lon) || h.contains(pr.b.lat, pr.b.lon))) continue;
            if (w != null && !(w.contains(pr.a.lat, pr.a.lon) || w.contains(pr.b.lat, pr.b.lon))) continue;
            pick = pr;
            break;
        }
        if (pick == null) return new Resolved(h, w, 0);
        // which end is home: mornings leave it, evenings come back to it
        int aHome = pick.morningAtoB + pick.eveningBtoA, bHome = pick.morningBtoA + pick.eveningAtoB;
        Place home = aHome >= bHome ? pick.a : pick.b, work = home == pick.a ? pick.b : pick.a;
        if (h != null) { work = h.contains(pick.a.lat, pick.a.lon) ? pick.b : pick.a; home = h; }
        if (w != null) { home = w.contains(pick.a.lat, pick.a.lon) ? pick.b : pick.a; work = w; }
        Place rh = h != null ? h : new Place(setup.homeName, home.lat, home.lon, home.visits);
        Place rw = w != null ? w : new Place(setup.workName, work.lat, work.lon, work.visits);
        return new Resolved(rh, rw, pick.total());
    }

    /** The trips that went from one place to the other (any day), oldest first. */
    public static List<CommuteTrips.Trip> between(List<CommuteTrips.Trip> trips, Place from, Place to) {
        List<CommuteTrips.Trip> out = new ArrayList<>();
        for (CommuteTrips.Trip t : trips) if (from.contains(t.startLat(), t.startLon()) && to.contains(t.endLat(), t.endLon())) out.add(t);
        out.sort((x, y) -> Long.compare(x.startMs(), y.startMs()));
        return out;
    }

    /** Local weekday number (Calendar.SUNDAY..) of a time; used by tests and the panel. */
    public static int dayOfWeek(long ms, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz, Locale.US);
        c.setTimeInMillis(ms);
        return c.get(Calendar.DAY_OF_WEEK);
    }
}
