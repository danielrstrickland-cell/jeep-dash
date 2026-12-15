package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Power run (reads only, calculation from real readings): on a flat road, from a roll (default 20 to 60 mph in second or
 * drive), wheel horsepower is mass x acceleration x speed. The speed is the dash's road speed (with the owner's speed
 * correction); the acceleration is the slope of a straight line through the speed readings in a short window, so one noisy
 * reading cannot spike it. GPS speed, when there is enough of it, gives a second figure as a cross-check. Aero drag and
 * rolling resistance are optional and off by default (they need a drag figure that is only an estimate), so the default
 * is the horsepower that accelerates the mass: it reads low by what the air and tyres take. The mass is the owner's setting
 * ({@link #DEFAULT_LB}, the ZJ 5.9 with a driver). Not for a hill: the run notes the average grade when the GPS has one.
 */
public final class PowerRun {
    public static final String LAST = "power_last";
    /** ZJ 5.9 curb weight about 4,000 lb, and a driver; the owner sets the real figure (fuel, passengers, cargo). */
    public static final double DEFAULT_LB = 4180, DEFAULT_START_MPH = 20, DEFAULT_END_MPH = 60;
    static final double MPH_TO_MPS = 0.44704, LB_TO_KG = 0.45359237, W_PER_HP = 745.7, G = 9.80665;
    /** Window for the acceleration slope, seconds each side of a reading, and the fewest readings it needs. */
    static final double WINDOW_S = 0.7;
    static final int MIN_POINTS = 3;
    /** Optional resistance, estimates for a ZJ: air density kg/m3, drag area m2 (Cd x frontal area), rolling coefficient. */
    public static final double AIR_RHO = 1.2, CDA_M2 = 1.1, CRR = 0.012;
    /** A run is abandoned when the speed falls this far below its best (a lift or a gear change that failed), the readings gap this long, or it runs this long. */
    static final double LIFT_MPH = 2.0;
    static final long GAP_MS = 1500, MAX_MS = 45_000;
    /** More than this average grade (percent) makes the run "not flat". */
    public static final double FLAT_PCT = 1.5;

    /** ABORTED is kept for callers that name it; a failed try now returns to WAITING with {@link #why()}. */
    public enum State { OFF, WAITING, RUNNING, DONE, ABORTED }

    /** One reading of the run. */
    public static final class Point {
        public final long ms;
        public final double mph, rpm, gpsMph;       // NaN when not read
        public double whp = Double.NaN, accel = Double.NaN;
        Point(long ms, double mph, double rpm, double gpsMph) { this.ms = ms; this.mph = mph; this.rpm = rpm; this.gpsMph = gpsMph; }
    }

    public static final class Result {
        public final double massLb, startMph, endMph;
        public final double peakWhp, peakAtMph, peakAtRpm, avgWhp, seconds, gpsPeakWhp, gradePct;
        public final boolean aero;
        public final long wallMs;
        public final List<Point> points;

        Result(double massLb, double startMph, double endMph, double peak, double atMph, double atRpm, double avg, double seconds,
               double gpsPeak, double grade, boolean aero, long wallMs, List<Point> points) {
            this.massLb = massLb; this.startMph = startMph; this.endMph = endMph; this.peakWhp = peak; this.peakAtMph = atMph;
            this.peakAtRpm = atRpm; this.avgWhp = avg; this.seconds = seconds; this.gpsPeakWhp = gpsPeak; this.gradePct = grade;
            this.aero = aero; this.wallMs = wallMs; this.points = points;
        }

        public boolean notFlat() { return !Double.isNaN(gradePct) && Math.abs(gradePct) > FLAT_PCT; }

        /** The big line of the result card. */
        public String head() { return String.format(Locale.US, "%.0f whp peak", peakWhp); }

        public List<String> lines() {
            List<String> l = new ArrayList<>();
            l.add(String.format(Locale.US, "%.0f to %.0f mph in %.1f s, average %.0f whp", startMph, endMph, seconds, avgWhp));
            l.add(String.format(Locale.US, "peak at %.0f mph%s", peakAtMph, Double.isNaN(peakAtRpm) ? "" : String.format(Locale.US, ", %.0f rpm", peakAtRpm)));
            l.add(String.format(Locale.US, "mass %.0f lb%s", massLb, aero ? ", with air and rolling drag added (estimates)" : ", no drag added: reads low by what air and tyres take"));
            if (!Double.isNaN(gpsPeakWhp)) l.add(String.format(Locale.US, "GPS speed check: %.0f whp peak", gpsPeakWhp));
            if (notFlat()) l.add(String.format(Locale.US, "NOT FLAT: average grade %+.1f %%; a climb reads low, a descent high", gradePct));
            return l;
        }

        /** One saved line: wall ms, mass, start, end, peak, at mph, at rpm, avg, seconds, gps peak, grade, aero. */
        public String line() {
            return String.format(Locale.US, "%d|%.0f|%.0f|%.0f|%.1f|%.1f|%.0f|%.1f|%.2f|%.1f|%.2f|%d", wallMs, massLb, startMph, endMph,
                    peakWhp, peakAtMph, peakAtRpm, avgWhp, seconds, gpsPeakWhp, gradePct, aero ? 1 : 0);
        }

        /** The Result back from {@link #line} (without the points), or null. */
        public static Result parse(String s) {
            try {
                String[] f = s.trim().split("\\|");
                if (f.length != 12) return null;
                return new Result(Double.parseDouble(f[1]), Double.parseDouble(f[2]), Double.parseDouble(f[3]), Double.parseDouble(f[4]),
                        Double.parseDouble(f[5]), Double.parseDouble(f[6]), Double.parseDouble(f[7]), Double.parseDouble(f[8]),
                        Double.parseDouble(f[9]), Double.parseDouble(f[10]), f[11].equals("1"), Long.parseLong(f[0]), new ArrayList<Point>());
            } catch (RuntimeException e) {
                return null;
            }
        }

        /** The gauge "Last power run". */
        public PanelData panel() {
            PanelData d = new PanelData(PanelData.Kind.TEXT).head(head());
            d.level = notFlat() ? PanelData.WARN : PanelData.GOOD;
            for (String l : lines()) d.line(l);
            return d;
        }

        /** The run as a CSV with a vehicle column. */
        public String csv(Vehicle v) {
            StringBuilder sb = new StringBuilder();
            sb.append("# power run: ").append(String.format(Locale.US, "mass %.0f lb, peak %.1f whp at %.1f mph, avg %.1f whp, %.2f s, aero %s, range %.0f-%.0f mph",
                    massLb, peakWhp, peakAtMph, avgWhp, seconds, aero ? "on" : "off", startMph, endMph)).append('\n');
            sb.append("time_s,vehicle,mph,gps_mph,rpm,accel_mps2,whp\n");
            long t0 = points.isEmpty() ? 0 : points.get(0).ms;
            for (Point p : points)
                sb.append(String.format(Locale.US, "%.2f,%s,%s,%s,%s,%s,%s\n", (p.ms - t0) / 1000.0, v.logTag(), num(p.mph, "%.2f"), num(p.gpsMph, "%.2f"),
                        num(p.rpm, "%.0f"), num(p.accel, "%.3f"), num(p.whp, "%.1f")));
            return sb.toString();
        }
    }

    private static String num(double d, String fmt) { return Double.isNaN(d) ? "" : String.format(Locale.US, fmt, d); }

    private double massLb = DEFAULT_LB, startMph = DEFAULT_START_MPH, endMph = DEFAULT_END_MPH;
    private boolean aero;
    private State state = State.OFF;
    private final List<Point> pts = new ArrayList<>();
    private double best;
    private long startedWall;
    private double gradeSum;
    private int gradeN;
    private Result last;
    private String why = "";

    public synchronized void setMassLb(double lb) { massLb = Math.max(2000, Math.min(12000, lb)); }
    public synchronized double massLb() { return massLb; }
    public synchronized void setRange(double from, double to) {
        if (to > from + 10 && from >= 5) { startMph = from; endMph = to; }
    }
    public synchronized void setAero(boolean on) { aero = on; }
    public synchronized boolean aero() { return aero; }
    public synchronized State state() { return state; }
    public synchronized Result last() { return last; }
    public synchronized void setLast(Result r) { last = r; }
    /** Why the last run was abandoned ("" otherwise). */
    public synchronized String why() { return why; }
    public synchronized double startMph() { return startMph; }
    public synchronized double endMph() { return endMph; }

    /** Waits for a run: starts when the speed climbs through the start speed. */
    public synchronized void arm() { state = State.WAITING; pts.clear(); why = ""; }

    public synchronized void cancel() { state = State.OFF; pts.clear(); }

    /** What the screen shows while it waits or runs. */
    public synchronized String status() {
        switch (state) {
            case WAITING: return String.format(Locale.US, "Power run armed: roll up to %.0f mph on a flat road, then floor it to %.0f", startMph, endMph)
                    + (why.isEmpty() ? "" : " (last try stopped: " + why + ")");
            case RUNNING: return "Power run: go, go, go";
            case ABORTED: return "Power run stopped: " + why;
            default: return "";
        }
    }

    /**
     * Feeds one new road-speed reading (mph), with engine rpm and GPS speed when there are some (null otherwise), and the
     * road's grade in percent when the GPS has it. Returns the finished Result the moment the run ends well, else null.
     */
    public synchronized Result sample(long ms, long wallMs, double mph, Double rpm, Double gpsMph, Double gradePct) {
        if (state == State.WAITING) {
            if (mph >= startMph - 3 && mph < endMph) {
                state = State.RUNNING;
                pts.clear();
                best = mph;
                gradeSum = 0;
                gradeN = 0;
                startedWall = wallMs;
            } else return null;
        }
        if (state != State.RUNNING) return null;
        if (!pts.isEmpty()) {
            long gap = ms - pts.get(pts.size() - 1).ms;
            if (gap > GAP_MS) return abort("the speed readings stopped for " + gap / 1000 + " s");
            if (ms <= pts.get(pts.size() - 1).ms) return null;
        }
        if (!pts.isEmpty() && ms - pts.get(0).ms > MAX_MS) return abort("it took more than " + MAX_MS / 1000 + " s");
        pts.add(new Point(ms, mph, rpm == null ? Double.NaN : rpm, gpsMph == null ? Double.NaN : gpsMph));
        if (gradePct != null) { gradeSum += gradePct; gradeN++; }
        best = Math.max(best, mph);
        if (mph < best - LIFT_MPH) return abort("the speed fell: you lifted or the gear changed");
        if (mph >= endMph) return finish();
        return null;
    }

    /** A try that fails (a lift, a gap, too slow a pull) goes back to waiting: the run stays armed and says why. */
    private Result abort(String reason) {
        state = State.WAITING;
        why = reason;
        pts.clear();
        return null;
    }

    private Result finish() {
        state = State.DONE;
        double m = massLb * LB_TO_KG;
        fill(pts, false, m);
        double peak = 0, atMph = 0, atRpm = Double.NaN, sum = 0;
        int n = 0;
        double t0 = Double.NaN, t1 = Double.NaN;
        for (Point p : pts) {
            if (Double.isNaN(p.whp) || p.mph < startMph || p.mph > endMph) continue;
            if (Double.isNaN(t0)) t0 = p.ms;
            t1 = p.ms;
            sum += p.whp;
            n++;
            if (p.whp > peak) { peak = p.whp; atMph = p.mph; atRpm = p.rpm; }
        }
        if (n < 3) {
            why = "too few speed readings between " + startMph + " and " + endMph + " mph";
            state = State.WAITING;
            pts.clear();
            return null;
        }
        double seconds = secondsBetween(startMph, endMph);
        // GPS cross-check: the same calculation on GPS speed, only when it has enough fixes
        List<Point> g = new ArrayList<>();
        for (Point p : pts) if (!Double.isNaN(p.gpsMph)) g.add(new Point(p.ms, p.gpsMph, p.rpm, p.gpsMph));
        double gpsPeak = Double.NaN;
        if (g.size() >= 6 && distinctTimes(g)) {
            fill(g, true, m);
            double gp = 0;
            int gn = 0;
            for (Point p : g) if (!Double.isNaN(p.whp) && p.mph >= startMph && p.mph <= endMph) { gp = Math.max(gp, p.whp); gn++; }
            if (gn >= 3) gpsPeak = gp;
        }
        double grade = gradeN == 0 ? Double.NaN : gradeSum / gradeN;
        last = new Result(massLb, startMph, endMph, peak, atMph, atRpm, sum / n, seconds, gpsPeak, grade, aero, startedWall, new ArrayList<>(pts));
        return last;
    }

    private static boolean distinctTimes(List<Point> g) {
        int n = 0;
        for (int i = 1; i < g.size(); i++) if (g.get(i).mph != g.get(i - 1).mph) n++;
        return n >= 4;       // a GPS speed that repeats the same number is a fix seen twice, not new data
    }

    /** Seconds from the first reading at or over {@code from} to the first at or over {@code to}, interpolated. */
    private double secondsBetween(double from, double to) {
        double ta = Double.NaN, tb = Double.NaN;
        for (int i = 1; i < pts.size(); i++) {
            Point a = pts.get(i - 1), b = pts.get(i);
            if (Double.isNaN(ta) && a.mph < from && b.mph >= from) ta = a.ms + (b.ms - a.ms) * (from - a.mph) / (b.mph - a.mph);
            if (Double.isNaN(tb) && a.mph < to && b.mph >= to) tb = a.ms + (b.ms - a.ms) * (to - a.mph) / (b.mph - a.mph);
        }
        if (Double.isNaN(ta)) ta = pts.get(0).ms;
        if (Double.isNaN(tb)) tb = pts.get(pts.size() - 1).ms;
        return (tb - ta) / 1000.0;
    }

    /** Sets accel and whp on each point: slope of speed over +-WINDOW_S, times mass and speed (and drag when on). */
    private void fill(List<Point> list, boolean gps, double massKg) {
        for (int i = 0; i < list.size(); i++) {
            Point c = list.get(i);
            double sx = 0, sy = 0, sxx = 0, sxy = 0;
            int n = 0;
            for (int j = i; j >= 0 && (c.ms - list.get(j).ms) / 1000.0 <= WINDOW_S; j--) { double[] a = acc(list.get(j), c); sx += a[0]; sy += a[1]; sxx += a[0] * a[0]; sxy += a[0] * a[1]; n++; }
            for (int j = i + 1; j < list.size() && (list.get(j).ms - c.ms) / 1000.0 <= WINDOW_S; j++) { double[] a = acc(list.get(j), c); sx += a[0]; sy += a[1]; sxx += a[0] * a[0]; sxy += a[0] * a[1]; n++; }
            double den = n * sxx - sx * sx;
            if (n < MIN_POINTS || Math.abs(den) < 1e-9) continue;
            double slope = (n * sxy - sx * sy) / den;           // m/s per s
            double v = c.mph * MPH_TO_MPS;
            double p = massKg * slope * v;
            if (aero) p += (0.5 * AIR_RHO * CDA_M2 * v * v + CRR * massKg * G) * v;
            c.accel = slope;
            c.whp = Math.max(0, p / W_PER_HP);
        }
    }

    private static double[] acc(Point p, Point centre) { return new double[]{(p.ms - centre.ms) / 1000.0, p.mph * MPH_TO_MPS}; }
}
