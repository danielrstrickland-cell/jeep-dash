package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One drive log boiled down to the trip card: distance (from the GPS positions), time, stops, and average mpg ONLY when the log's own fuel-used
 * column (the dash's fuel counter: injector pulse width, rpm and speed, calibrated by fill-ups) is complete to the end of the drive. Old logs without
 * positions give no trip. Nothing is estimated: a missing figure is "--".
 */
public final class TripSummary {
    public static final String FUEL_COL = "fuel_used", SPEED_COL = "speed";
    public static final double STOP_RADIUS_M = 25, MIN_STOP_S = 60, MIN_MILES_FOR_MPG = 0.5, MIN_GAL_FOR_MPG = 0.05, TAIL_SHARE = 0.1;

    public final double miles, gallons, mpg, maxMph;
    public final long durationMs, movingMs;
    public final int stops;
    public final long startMs;
    public final List<double[]> stopPoints = new ArrayList<>();       // {lat, lon, seconds}

    private TripSummary(double miles, long durationMs, long movingMs, int stops, double gallons, double mpg, double maxMph, long startMs) {
        this.miles = miles; this.durationMs = durationMs; this.movingMs = movingMs; this.stops = stops; this.gallons = gallons; this.mpg = mpg; this.maxMph = maxMph; this.startMs = startMs;
    }

    /** The columns to ask DrivePositions.Parser for. */
    public static List<String> columns() { List<String> c = new ArrayList<>(); c.add(FUEL_COL); c.add(SPEED_COL); return c; }

    /** Null when the track has fewer than two points or no clock. */
    public static TripSummary of(DrivePositions.Track t) {
        int n = t.size();
        if (n < 2) return null;
        double t0 = t.timeMs(0), t1 = t.timeMs(n - 1);
        if (Double.isNaN(t0) || Double.isNaN(t1) || t1 <= t0) return null;
        double[] dist = t.distances();
        double miles = dist[n - 1] / 1609.344;
        double[] speed = t.column(SPEED_COL);
        double maxMph = Double.NaN;
        for (double s : speed) if (!Double.isNaN(s) && (Double.isNaN(maxMph) || s > maxMph)) maxMph = s;
        // stops: the Jeep stays within STOP_RADIUS_M of where it stopped for at least MIN_STOP_S
        List<double[]> stops = new ArrayList<>();
        int i = 0;
        double stoppedMs = 0;
        while (i < n) {
            int j = i + 1;
            while (j < n && TrailLog.metres(t.lat(i), t.lon(i), t.lat(j), t.lon(j)) <= STOP_RADIUS_M) j++;
            double secs = (t.timeMs(j - 1) - t.timeMs(i)) / 1000.0;
            if (j - 1 > i && secs >= MIN_STOP_S && i > 0 && j < n) { stops.add(new double[]{t.lat(i), t.lon(i), secs}); stoppedMs += secs * 1000; }
            i = Math.max(j, i + 1);
        }
        // fuel: complete only when the counter still had a value at the end of the drive
        double gal = Double.NaN, mpg = Double.NaN;
        double[] f = t.column(FUEL_COL);
        int tail = Math.max(1, (int) Math.round(n * TAIL_SHARE));
        boolean tailOk = false;
        for (int k = n - tail; k < n; k++) if (!Double.isNaN(f[k])) { tailOk = true; gal = f[k]; }
        if (tailOk && gal >= MIN_GAL_FOR_MPG && miles >= MIN_MILES_FOR_MPG) mpg = miles / gal;
        else gal = tailOk ? gal : Double.NaN;
        TripSummary s = new TripSummary(miles, (long) (t1 - t0), (long) (t1 - t0 - stoppedMs), stops.size(), gal, mpg, maxMph, (long) t0);
        s.stopPoints.addAll(stops);
        return s;
    }

    public String line() {
        StringBuilder sb = new StringBuilder(String.format(Locale.US, "%.1f mi · %s · %d stop%s", miles, NavTracker.durationText(durationMs / 1000.0), stops, stops == 1 ? "" : "s"));
        if (!Double.isNaN(mpg)) sb.append(String.format(Locale.US, " · %.1f mpg (%.2f gal logged)", mpg, gal()));
        else sb.append(" · mpg --");
        return sb.toString();
    }

    private double gal() { return gallons; }

    /** Replay: the position at a fraction 0..1 of the drive's time, interpolated between the two fixes around it. {lat, lon, bearing}. */
    public static double[] at(DrivePositions.Track t, double fraction) {
        int n = t.size();
        double want = t.timeMs(0) + (t.timeMs(n - 1) - t.timeMs(0)) * Math.max(0, Math.min(1, fraction));
        int i = 1;
        while (i < n - 1 && t.timeMs(i) < want) i++;
        double a = t.timeMs(i - 1), b = t.timeMs(i), u = b > a ? Math.max(0, Math.min(1, (want - a) / (b - a))) : 0;
        double la = t.lat(i - 1) + (t.lat(i) - t.lat(i - 1)) * u, lo = t.lon(i - 1) + (t.lon(i) - t.lon(i - 1)) * u;
        return new double[]{la, lo, OffRoad.bearing(t.lat(i - 1), t.lon(i - 1), t.lat(i), t.lon(i))};
    }
}
