package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Alert pins the owner drops himself (police, speed trap, crash, hazard, road closed). Nothing is fetched and nothing is a detector: the app only
 * remembers what he reported. Repeats are learned by place (reports within CLUSTER_M count as one spot) and by time of day and day of week:
 * a police or speed-trap spot reported before at about this hour on this weekday (or about this hour on any day, three or more times) is
 * "usual" and warned about again; any report is warned about while it is fresh. Warnings come with a distance that grows with speed, and
 * a bigger "earlier" distance on request.
 */
public final class AlertPins {
    private AlertPins() { }

    public enum Type {
        POLICE("Police", 2L * 3600_000, true), SPEED_TRAP("Speed trap", 2L * 3600_000, true), CRASH("Crash", 3L * 3600_000, false),
        HAZARD("Hazard", 24L * 3600_000, false), CLOSED("Road closed", 72L * 3600_000, false);
        public final String label;
        /** How long a single report counts as "still there". */
        public final long freshMs;
        /** True for things that come back at the same time (learned by hour and weekday). */
        public final boolean learns;
        Type(String l, long f, boolean learns) { label = l; freshMs = f; this.learns = learns; }
        public static Type of(String s) { for (Type t : values()) if (t.name().equalsIgnoreCase(s)) return t; return HAZARD; }
    }

    public static final double CLUSTER_M = 200;
    public static final double HOUR_WINDOW_MIN = 90;

    /** One place with all its reports (times in ms). */
    public static final class Spot {
        public final String id;
        public final Type type;
        public double lat, lon;
        public final List<Long> reports = new ArrayList<>();
        public Spot(String id, Type type, double lat, double lon) { this.id = id; this.type = type; this.lat = lat; this.lon = lon; }
        public long last() { long m = 0; for (long r : reports) m = Math.max(m, r); return m; }
    }

    /** A new report: joins the spot of the same type within CLUSTER_M, else starts a new one. Returns that spot. */
    public static Spot report(List<Spot> all, Type type, double lat, double lon, long nowMs, String newId) {
        Spot best = null;
        double bd = CLUSTER_M;
        for (Spot s : all) {
            if (s.type != type) continue;
            double d = TrailLog.metres(s.lat, s.lon, lat, lon);
            if (d <= bd) { bd = d; best = s; }
        }
        if (best == null) { best = new Spot(newId, type, lat, lon); all.add(best); }
        else { int n = best.reports.size(); best.lat = (best.lat * n + lat) / (n + 1); best.lon = (best.lon * n + lon) / (n + 1); }
        best.reports.add(nowMs);
        return best;
    }

    static int minuteOfDay(long ms, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz, Locale.US);
        c.setTimeInMillis(ms);
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
    }

    static int weekday(long ms, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz, Locale.US);
        c.setTimeInMillis(ms);
        return c.get(Calendar.DAY_OF_WEEK);
    }

    static int minuteGap(int a, int b) { int d = Math.abs(a - b); return Math.min(d, 1440 - d); }

    /** What makes a spot worth a warning now: FRESH (reported lately), USUAL (learned repeat for this time), or NONE. */
    public enum Why { NONE, FRESH, USUAL }

    public static Why why(Spot s, long nowMs, TimeZone tz) {
        if (nowMs - s.last() <= s.type.freshMs) return Why.FRESH;
        if (!s.type.learns) return Why.NONE;
        int nowMin = minuteOfDay(nowMs, tz), nowDay = weekday(nowMs, tz);
        int sameDay = 0, anyDay = 0;
        for (long r : s.reports) {
            if (nowMs - r < 12L * 3600_000) continue;          // today's own reports are the fresh case, not a repeat
            if (minuteGap(minuteOfDay(r, tz), nowMin) > HOUR_WINDOW_MIN) continue;
            anyDay++;
            if (weekday(r, tz) == nowDay) sameDay++;
        }
        return sameDay >= 2 || anyDay >= 3 ? Why.USUAL : Why.NONE;
    }

    /** "Usually reported here on Tuesdays around 8 AM (3 reports)" for the info text; "" when there is nothing to say. */
    public static String learnedText(Spot s, TimeZone tz) {
        if (!s.type.learns || s.reports.size() < 2) return s.reports.size() == 1 ? "Reported once" : "";
        int[] day = new int[8];
        long sum = 0;
        for (long r : s.reports) { day[weekday(r, tz)]++; sum += minuteOfDay(r, tz); }
        int bestDay = 1;
        for (int d = 1; d <= 7; d++) if (day[d] > day[bestDay]) bestDay = d;
        int avg = (int) (sum / s.reports.size());
        String[] names = {"", "Sundays", "Mondays", "Tuesdays", "Wednesdays", "Thursdays", "Fridays", "Saturdays"};
        String when = day[bestDay] >= 2 ? names[bestDay] : "different days";
        return String.format(Locale.US, "Reported %d times, mostly %s around %d:%02d %s", s.reports.size(), when, avg / 60 % 12 == 0 ? 12 : avg / 60 % 12, avg % 60, avg / 60 < 12 ? "AM" : "PM");
    }

    // ---------------- approaching ----------------

    /** Metres ahead to warn at: seconds of driving at this speed (12 s, 25 s when earlier), at least 250 m (500 m earlier). */
    public static double warnDistanceM(double mph, boolean earlier) {
        double mps = Double.isNaN(mph) ? 0 : mph / 2.23694;
        return Math.max(earlier ? 500 : 250, mps * (earlier ? 25 : 12));
    }

    /** True when the spot is ahead of the heading (within 60 degrees); with no heading any direction counts. */
    public static boolean ahead(double lat, double lon, double heading, Spot s) {
        if (Double.isNaN(heading)) return true;
        double b = OffRoad.bearing(lat, lon, s.lat, s.lon);
        return Math.abs(OffRoad.relativeBearing(b, heading)) <= 60;
    }

    /** The spot to warn about now: the nearest relevant one ahead inside the warn distance, or null. */
    public static Spot approaching(List<Spot> all, double lat, double lon, double heading, double mph, boolean earlier, long nowMs, TimeZone tz) {
        double lim = warnDistanceM(mph, earlier);
        Spot best = null;
        double bd = Double.MAX_VALUE;
        for (Spot s : all) {
            double d = TrailLog.metres(lat, lon, s.lat, s.lon);
            if (d > lim || d >= bd || d < 15) continue;
            if (!ahead(lat, lon, heading, s) || why(s, nowMs, tz) == Why.NONE) continue;
            bd = d;
            best = s;
        }
        return best;
    }

    public static String phrase(Spot s, double distM, Why why) {
        String d = distM >= 800 ? String.format(Locale.US, "%.1f miles", distM / 1609.344) : distM >= 400 ? "a quarter mile" : Math.round(distM * 3.28084 / 100) * 100 + " feet";
        String t = s.type.label.toLowerCase(Locale.US);
        return (why == Why.USUAL ? "Usual spot for " + t : s.type == Type.CLOSED ? "Road closed reported" : "Reported " + t) + " ahead, " + d + ".";
    }

    /** Says each spot once per approach: forgets it when the Jeep is farther than 1.2 km. */
    public static final class Said {
        private final java.util.Set<String> ids = new java.util.HashSet<>();
        public boolean first(Spot s) { return ids.add(s.id); }
        public void far(List<Spot> all, double lat, double lon) {
            for (Spot s : all) if (TrailLog.metres(lat, lon, s.lat, s.lon) > 1200) ids.remove(s.id);
        }
    }

    // ---------------- routing ----------------

    public static final double AVOID_RADIUS_M = 120, AVOID_COST = 300;

    /** BRouter no-go entries {lat, lon, radiusM, weight}: weight NaN = never through (crash, road closed), else a cost (police, speed trap, hazard). Only spots that matter now. */
    public static List<double[]> nogos(List<Spot> all, long nowMs, TimeZone tz) {
        List<double[]> out = new ArrayList<>();
        for (Spot s : all) {
            if (why(s, nowMs, tz) == Why.NONE) continue;
            boolean hard = s.type == Type.CLOSED || s.type == Type.CRASH;
            out.add(new double[]{s.lat, s.lon, hard ? AVOID_RADIUS_M : AVOID_RADIUS_M * 1.5, hard ? Double.NaN : AVOID_COST});
        }
        return out;
    }

    // ---------------- saved text ----------------

    public static String encode(List<Spot> all) {
        StringBuilder sb = new StringBuilder();
        for (Spot s : all) {
            sb.append(s.id).append('\t').append(s.type.name()).append('\t').append(String.format(Locale.US, "%.7f\t%.7f", s.lat, s.lon)).append('\t');
            for (int i = 0; i < s.reports.size(); i++) sb.append(i == 0 ? "" : ",").append(s.reports.get(i));
            sb.append('\n');
        }
        return sb.toString();
    }

    public static List<Spot> decode(String text) {
        List<Spot> out = new ArrayList<>();
        if (text == null) return out;
        for (String l : text.split("\n")) {
            String[] f = l.split("\t", -1);
            if (f.length < 5) continue;
            try {
                Spot s = new Spot(f[0], Type.of(f[1]), Double.parseDouble(f[2]), Double.parseDouble(f[3]));
                for (String r : f[4].split(",")) if (!r.isEmpty()) s.reports.add(Long.parseLong(r));
                if (!s.reports.isEmpty()) out.add(s);
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    public static String geoJson(List<Spot> all) {
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        boolean first = true;
        for (Spot s : all) {
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"type\":\"Feature\",\"properties\":{\"id\":\"").append(TrailNotes.json(s.id)).append("\",\"a\":\"").append(s.type.name()).append("\",\"t\":\"")
                    .append(TrailNotes.json(s.type.label)).append("\"},\"geometry\":{\"type\":\"Point\",\"coordinates\":[").append(String.format(Locale.US, "%.6f,%.6f", s.lon, s.lat)).append("]}}");
        }
        return sb.append("]}").toString();
    }
}
