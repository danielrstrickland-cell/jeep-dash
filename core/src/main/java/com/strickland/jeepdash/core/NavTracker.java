package com.strickland.jeepdash.core;

/**
 * Following a route: each GPS fix is matched to the route line (the nearest place on it, looking a little behind and well ahead of
 * the last match first so a road that doubles back is not jumped), which gives how far along the Jeep is, how far it is off
 * the line, the next step and the distance to it, what is left and when it should arrive. Off route means more than
 * {@link #OFF_ROUTE_M} from the line for {@link #OFF_ROUTE_MS} without a break; arriving means being within {@link #ARRIVE_M}
 * of the end (measured along the route).
 */
public final class NavTracker {
    public static final double OFF_ROUTE_M = 40;
    public static final long OFF_ROUTE_MS = 5000;
    public static final double ARRIVE_M = 30;
    /** A fix worse than this (metres of GPS accuracy) is not used to call the Jeep off route. */
    public static final double MAX_ACCURACY_M = 35;
    /** The match looks this far behind and ahead of the last one before it looks at the whole route. */
    static final double WINDOW_BACK_M = 60, WINDOW_AHEAD_M = 400;
    /** A step counts as done once the Jeep is this far past it. */
    static final double STEP_PAST_M = 12;

    private final NavRoute route;
    private int seg;                       // the matched segment: points seg and seg+1
    private double alongM, offM = Double.NaN;
    private boolean matched, offRoute, arrived;
    private long offSinceMs = -1;
    private int stepIndex;
    private double speedMps = Double.NaN;  // smoothed, for the ETA of a route with no times
    private long lastFixMs = -1;

    public NavTracker(NavRoute route) { this.route = route; }

    public NavRoute route() { return route; }

    /**
     * One fix on any steady clock (ms). speedMps and accuracyM may be NaN. Returns true when the Jeep has just been found off
     * route (once per time it leaves; the caller asks for a new route).
     */
    public boolean update(long nowMs, double lat, double lon, double speedMps, double accuracyM) {
        if (Double.isNaN(lat) || Double.isNaN(lon)) return false;
        lastFixMs = nowMs;
        if (!Double.isNaN(speedMps)) this.speedMps = Double.isNaN(this.speedMps) ? speedMps : this.speedMps + (speedMps - this.speedMps) * 0.2;
        double[] d = route.distM;
        int n = route.size();
        int best = -1;
        double bestOff = Double.MAX_VALUE, bestT = 0;
        if (matched) {
            int from = seg, to = seg;
            while (from > 0 && alongM - d[from] < WINDOW_BACK_M) from--;
            while (to < n - 2 && d[to + 1] - alongM < WINDOW_AHEAD_M) to++;
            for (int i = from; i <= to; i++) {
                double[] r = LineSimplify.nearest(lat, lon, route.lat[i], route.lon[i], route.lat[i + 1], route.lon[i + 1]);
                if (r[0] < bestOff - 0.5 || best < 0) { bestOff = r[0]; best = i; bestT = r[1]; }
            }
        }
        if (best < 0 || bestOff > OFF_ROUTE_M) {            // first fix, or lost in the window: look at the whole line
            int wBest = best;
            double wOff = bestOff, wT = bestT;
            best = -1;
            bestOff = Double.MAX_VALUE;
            for (int i = 0; i < n - 1; i++) {
                double[] r = LineSimplify.nearest(lat, lon, route.lat[i], route.lon[i], route.lat[i + 1], route.lon[i + 1]);
                if (r[0] < bestOff) { bestOff = r[0]; best = i; bestT = r[1]; }
            }
            // somewhere else on the route is only taken when the Jeep is really on it there; otherwise stay with the window's answer
            if (wBest >= 0 && bestOff > OFF_ROUTE_M / 2) { best = wBest; bestOff = wOff; bestT = wT; }
        }
        seg = best;
        offM = bestOff;
        alongM = d[seg] + (d[seg + 1] - d[seg]) * bestT;
        matched = true;

        while (stepIndex < route.steps.size() - 1 && alongM > route.steps.get(stepIndex).atM + STEP_PAST_M) stepIndex++;
        if (!arrived && route.totalM() - alongM <= ARRIVE_M && offM <= OFF_ROUTE_M) arrived = true;

        boolean trusted = Double.isNaN(accuracyM) || accuracyM <= MAX_ACCURACY_M;
        if (offM > OFF_ROUTE_M && !arrived) {
            if (!trusted) return false;                     // a poor fix neither starts nor ends the count
            if (offSinceMs < 0) offSinceMs = nowMs;
            if (!offRoute && nowMs - offSinceMs >= OFF_ROUTE_MS) {
                offRoute = true;
                return true;
            }
        } else {
            offSinceMs = -1;
            offRoute = false;
        }
        return false;
    }

    public boolean matched() { return matched; }
    public boolean offRoute() { return offRoute; }
    public boolean arrived() { return arrived; }
    /** Metres from the route line, NaN before the first fix. */
    public double offM() { return offM; }
    /** Metres driven along the route. */
    public double alongM() { return alongM; }
    public double remainingM() { return Math.max(0, route.totalM() - alongM); }
    public int segment() { return seg; }

    /** The step coming up (the arrival at the end). */
    public NavRoute.Step next() { return route.steps.get(stepIndex); }
    public int nextIndex() { return stepIndex; }
    /** The step after the next, or null. */
    public NavRoute.Step after() { return stepIndex + 1 < route.steps.size() ? route.steps.get(stepIndex + 1) : null; }
    public double toNextM() { return Math.max(0, next().atM - alongM); }

    /**
     * Seconds left. With the router's times: the route's own time for what is left. Without: what is left at the Jeep's
     * recent speed (NaN while standing or with no speed, because that would be a guess).
     */
    public double remainingS() {
        if (route.timeS != null) {
            double[] d = route.distM, t = route.timeS;
            double segLen = d[seg + 1] - d[seg], f = segLen <= 0 ? 0 : (alongM - d[seg]) / segLen;
            double at = t[seg] + (t[seg + 1] - t[seg]) * Math.max(0, Math.min(1, f));
            return Math.max(0, t[t.length - 1] - at);
        }
        if (Double.isNaN(speedMps) || speedMps < 2) return Double.NaN;
        return remainingM() / speedMps;
    }

    /** "12 min", "1 h 05 min", "--" when unknown. */
    public static String durationText(double seconds) {
        if (Double.isNaN(seconds)) return "--";
        long min = Math.max(1, Math.round(seconds / 60));
        if (min < 60) return min + " min";
        return (min / 60) + " h " + String.format(java.util.Locale.US, "%02d", min % 60) + " min";
    }

    /** The clock time of arrival ("3:42 PM") from the wall clock now and the seconds left; "--" when unknown. */
    public static String arrivalText(long wallMs, double seconds, java.util.TimeZone zone) {
        if (Double.isNaN(seconds)) return "--";
        java.util.Calendar c = java.util.Calendar.getInstance(zone, java.util.Locale.US);
        c.setTimeInMillis(wallMs + Math.round(seconds * 1000));
        int h = c.get(java.util.Calendar.HOUR);
        return (h == 0 ? 12 : h) + ":" + String.format(java.util.Locale.US, "%02d", c.get(java.util.Calendar.MINUTE)) + (c.get(java.util.Calendar.AM_PM) == java.util.Calendar.AM ? " AM" : " PM");
    }
}
