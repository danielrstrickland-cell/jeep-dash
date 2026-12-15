package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Brake test (reads only, calculation from real readings): from at least 30 mph to a stop. Peak and average deceleration
 * in g come from the tablet's accelerometer (the size of its linear acceleration, so it does not matter which way the tablet
 * faces, while the braking is straight), the stopping distance from adding up the road speed over time (speed x time,
 * trapezoid rule) from the moment braking begins to the stop. The average is also worked out from the speed alone
 * (speed lost over the time it took) as a cross-check. It is a test of the car's road speed and the tablet's sensors,
 * not a calibrated brake tester: the result card says so.
 */
public final class BrakeTest {
    public static final String LAST = "brake_last";
    public static final double MIN_MPH = 30, STOPPED_MPH = 1.0, BRAKE_G = 0.15;
    static final double MPH_TO_MPS = 0.44704, G = 9.80665, FT_PER_M = 3.28084;
    /** Lifting off the brake (speed rising this much from its lowest) ends a run as abandoned. */
    static final double RELEASE_MPH = 3;
    static final long GAP_MS = 2000, MAX_MS = 30_000, PRE_MS = 1500;

    public enum State { OFF, WAITING, BRAKING, DONE, ABORTED }

    public static final class Result {
        public final double entryMph, peakG, avgG, avgGSpeed, feet, seconds;
        public final long wallMs;
        public final List<double[]> rows;     // t s, mph, accel g (NaN)
        Result(double entry, double peak, double avg, double avgSpeed, double feet, double seconds, long wallMs, List<double[]> rows) {
            this.entryMph = entry; this.peakG = peak; this.avgG = avg; this.avgGSpeed = avgSpeed; this.feet = feet; this.seconds = seconds;
            this.wallMs = wallMs; this.rows = rows;
        }

        public String head() { return String.format(Locale.US, "%.2f g peak, %.0f ft", peakG, feet); }

        public List<String> lines() {
            List<String> l = new ArrayList<>();
            l.add(String.format(Locale.US, "from %.0f mph to 0 in %.1f s, %.0f ft", entryMph, seconds, feet));
            l.add(String.format(Locale.US, "peak %.2f g, average %.2f g (tablet accelerometer)", peakG, avgG));
            l.add(String.format(Locale.US, "average from speed alone: %.2f g", avgGSpeed));
            if (peakG < 0.3) l.add("a gentle stop: brake hard for the top figure");
            l.add("a road-speed and tablet test, not a calibrated brake tester");
            return l;
        }

        public String line() {
            return String.format(Locale.US, "%d|%.1f|%.3f|%.3f|%.3f|%.1f|%.2f", wallMs, entryMph, peakG, avgG, avgGSpeed, feet, seconds);
        }

        public static Result parse(String s) {
            try {
                String[] f = s.trim().split("\\|");
                if (f.length != 7) return null;
                return new Result(Double.parseDouble(f[1]), Double.parseDouble(f[2]), Double.parseDouble(f[3]), Double.parseDouble(f[4]),
                        Double.parseDouble(f[5]), Double.parseDouble(f[6]), Long.parseLong(f[0]), new ArrayList<double[]>());
            } catch (RuntimeException e) {
                return null;
            }
        }

        public PanelData panel() {
            PanelData d = new PanelData(PanelData.Kind.TEXT).head(head());
            d.level = PanelData.GOOD;
            for (String l : lines()) d.line(l);
            return d;
        }

        public String csv(Vehicle v) {
            StringBuilder sb = new StringBuilder();
            sb.append("# brake test: ").append(String.format(Locale.US, "from %.1f mph, peak %.3f g, avg %.3f g (accelerometer), avg %.3f g (speed), %.1f ft, %.2f s",
                    entryMph, peakG, avgG, avgGSpeed, feet, seconds)).append('\n');
            sb.append("time_s,vehicle,mph,accel_g\n");
            for (double[] r : rows)
                sb.append(String.format(Locale.US, "%.2f,%s,%.2f,%s\n", r[0], v.logTag(), r[1], Double.isNaN(r[2]) ? "" : String.format(Locale.US, "%.3f", r[2])));
            return sb.toString();
        }
    }

    private State state = State.OFF;
    private final List<Double> mphs = new ArrayList<>(), gs = new ArrayList<>();
    private final List<Long> times = new ArrayList<>();
    private boolean seenFast;
    private long brakeIdx = -1;
    private double lowest;
    private String why = "";
    private Result last;
    private long wallStart;

    public synchronized State state() { return state; }
    public synchronized Result last() { return last; }
    public synchronized void setLast(Result r) { last = r; }
    public synchronized String why() { return why; }

    public synchronized void arm() { state = State.WAITING; clear(); why = ""; }

    public synchronized void cancel() { state = State.OFF; clear(); }

    private void clear() { mphs.clear(); gs.clear(); times.clear(); seenFast = false; brakeIdx = -1; }

    public synchronized String status() {
        switch (state) {
            case WAITING: return (seenFast ? "Brake test armed: brake hard to a stop" : String.format(Locale.US, "Brake test armed: get over %.0f mph on a clear, straight road", MIN_MPH))
                    + (why.isEmpty() ? "" : " (last try stopped: " + why + ")");
            case BRAKING: return "Brake test: keep braking to a stop";
            case ABORTED: return "Brake test stopped: " + why;
            default: return "";
        }
    }

    /**
     * One road-speed reading (mph) with the accelerometer's size at that moment in g (null when the tablet has none). Returns
     * the finished Result when the Jeep has stopped after a real stop from {@link #MIN_MPH} or more, else null.
     */
    public synchronized Result sample(long ms, long wallMs, double mph, Double accelG) {
        if (state != State.WAITING && state != State.BRAKING) return null;
        if (!times.isEmpty()) {
            long gap = ms - times.get(times.size() - 1);
            if (gap > GAP_MS) { abort("the speed readings stopped for " + gap / 1000 + " s"); return null; }
            if (ms <= times.get(times.size() - 1)) return null;
        }
        times.add(ms);
        mphs.add(mph);
        gs.add(accelG == null ? Double.NaN : accelG);
        while (state == State.WAITING && !times.isEmpty() && ms - times.get(0) > PRE_MS + 500) { times.remove(0); mphs.remove(0); gs.remove(0); }
        int n = times.size();
        if (state == State.WAITING) {
            if (mph >= MIN_MPH) seenFast = true;
            if (!seenFast) return null;
            // braking begins when the speed has been falling at over BRAKE_G for two readings in a row
            if (n >= 3) {
                double d1 = decel(n - 2, n - 1), d2 = decel(n - 3, n - 2);
                if (d1 > BRAKE_G && d2 > BRAKE_G * 0.5) {
                    // the entry speed is the best speed just before the fall began
                    int start = n - 3;
                    while (start > 0 && decel(start - 1, start) > 0.03) start--;
                    double entry = mphs.get(start);
                    for (int i = Math.max(0, start - 1); i <= start; i++) entry = Math.max(entry, mphs.get(i));
                    if (entry < MIN_MPH) { clear(); return null; }   // braking from too slow: not this test
                    state = State.BRAKING;
                    brakeIdx = start;
                    lowest = mph;
                    wallStart = wallMs;
                }
            }
            return null;
        }
        // BRAKING
        lowest = Math.min(lowest, mph);
        if (mph > lowest + RELEASE_MPH) { abort("the brake was released before the stop"); return null; }
        if (ms - times.get((int) brakeIdx) > MAX_MS) { abort("it took more than " + MAX_MS / 1000 + " s to stop"); return null; }
        if (mph <= STOPPED_MPH) return finish();
        return null;
    }

    /** Speed loss in g between readings i and j, positive when slowing. */
    private double decel(int i, int j) {
        double dt = (times.get(j) - times.get(i)) / 1000.0;
        return dt <= 0 ? 0 : (mphs.get(i) - mphs.get(j)) * MPH_TO_MPS / G / dt;
    }

    /** A try that fails (brake released, readings gone, too slow) goes back to waiting: the test stays armed and says why. */
    private void abort(String reason) { state = State.WAITING; why = reason; clear(); }

    private Result finish() {
        int b = (int) brakeIdx, e = times.size() - 1;
        double entry = mphs.get(b);
        for (int i = b; i <= e; i++) entry = Math.max(entry, mphs.get(i));
        double secs = (times.get(e) - times.get(b)) / 1000.0;
        double metres = 0;
        for (int i = b + 1; i <= e; i++) {
            double dt = (times.get(i) - times.get(i - 1)) / 1000.0;
            metres += (mphs.get(i) + mphs.get(i - 1)) / 2 * MPH_TO_MPS * dt;
        }
        // from the last reading at the entry speed: the speed lost over the time it took
        double avgSpeed = secs <= 0 ? 0 : entry * MPH_TO_MPS / G / secs;
        double peak = 0, sum = 0;
        int n = 0;
        for (int i = b; i <= e; i++) {
            double g = gs.get(i);
            if (Double.isNaN(g)) continue;
            peak = Math.max(peak, g);
            sum += g;
            n++;
        }
        if (n < 2) {                                    // no accelerometer: speed alone gives an average and a peak between readings
            double pk = 0;
            for (int i = b + 1; i <= e; i++) pk = Math.max(pk, decel(i - 1, i));
            peak = pk;
            sum = avgSpeed * 1;
            n = 1;
        }
        List<double[]> rows = new ArrayList<>();
        long t0 = times.get(0);
        for (int i = 0; i < times.size(); i++) rows.add(new double[]{(times.get(i) - t0) / 1000.0, mphs.get(i), gs.get(i)});
        state = State.DONE;
        last = new Result(entry, peak, sum / n, avgSpeed, metres * FT_PER_M, secs, wallStart, rows);
        clear();
        return last;
    }
}
