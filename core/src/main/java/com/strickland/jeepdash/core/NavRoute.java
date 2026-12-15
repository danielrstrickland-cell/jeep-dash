package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A route to follow: the line (every point the router or the breadcrumb gave), the running distance and, when known, the running
 * time along it, and the steps (each maneuver, ending with the arrival). Made from the offline router's voice hints
 * ({@link #fromHints}) or from this drive's recorded path turned around ({@link #fromBreadcrumb}). Nothing here is invented:
 * a step has a street name only when the map tiles on the tablet named the road.
 */
public final class NavRoute {
    public enum Turn {
        CONTINUE("Continue straight", "↑"), LEFT("Turn left", "↰"), SLIGHT_LEFT("Bear left", "↖"), SHARP_LEFT("Sharp left", "↰"),
        RIGHT("Turn right", "↱"), SLIGHT_RIGHT("Bear right", "↗"), SHARP_RIGHT("Sharp right", "↱"),
        KEEP_LEFT("Keep left", "↖"), KEEP_RIGHT("Keep right", "↗"), UTURN("Make a U-turn", "↶"),
        ROUNDABOUT("Roundabout", "⟳"), EXIT_LEFT("Exit left", "↖"), EXIT_RIGHT("Exit right", "↗"), ARRIVE("Arrive", "⚑");

        public final String label, arrow;
        Turn(String label, String arrow) { this.label = label; this.arrow = arrow; }
    }

    /** Who made the route. */
    public enum Kind {
        CAR("Car"), JEEP("Jeep 4WD"), BACK("Way back");
        public final String label;
        Kind(String label) { this.label = label; }
    }

    public static final class Step {
        /** The point of the line where the maneuver happens. */
        public final int index;
        public final Turn turn;
        /** Which exit to take at a roundabout (1 = first), 0 otherwise. */
        public final int exit;
        /** Metres from the start of the route to the maneuver. */
        public final double atM;
        /** The road the maneuver leads onto, or null when the map did not name it. */
        public String street;

        public Step(int index, Turn turn, int exit, double atM) {
            this.index = index;
            this.turn = turn;
            this.exit = exit;
            this.atM = atM;
        }

        /** "Turn left onto Okeechobee Boulevard", "Roundabout: 2nd exit". */
        public String text() {
            String t = turn == Turn.ROUNDABOUT && exit > 0 ? "Roundabout: " + ordinal(exit) + " exit" : turn.label;
            if (turn == Turn.ARRIVE) return street == null || street.isEmpty() ? "Arrive" : "Arrive at " + street;
            return street == null || street.isEmpty() ? t : t + (turn == Turn.CONTINUE || turn == Turn.KEEP_LEFT || turn == Turn.KEEP_RIGHT ? " on " : " onto ") + street;
        }
    }

    public final Kind kind;
    public final double[] lat, lon;
    /** Metres from the start to each point. */
    public final double[] distM;
    /** Seconds from the start to each point, or null when the source gave no times. */
    public final double[] timeS;
    public final List<Step> steps;
    public final double destLat, destLon;
    public final String destName;

    private NavRoute(Kind kind, double[] lat, double[] lon, double[] timeS, List<Step> steps, String destName) {
        this.kind = kind;
        this.lat = lat;
        this.lon = lon;
        this.timeS = timeS;
        this.distM = running(lat, lon);
        this.steps = Collections.unmodifiableList(steps);
        this.destLat = lat[lat.length - 1];
        this.destLon = lon[lon.length - 1];
        this.destName = destName == null ? "" : destName;
    }

    public int size() { return lat.length; }
    public double totalM() { return distM[distM.length - 1]; }
    /** Seconds for the whole route, NaN when unknown. */
    public double totalS() { return timeS == null ? Double.NaN : timeS[timeS.length - 1]; }

    static double[] running(double[] lat, double[] lon) {
        double[] d = new double[lat.length];
        for (int i = 1; i < d.length; i++) d[i] = d[i - 1] + TrailLog.metres(lat[i - 1], lon[i - 1], lat[i], lon[i]);
        return d;
    }

    public static String ordinal(int n) {
        if (n % 100 >= 11 && n % 100 <= 13) return n + "th";
        switch (n % 10) {
            case 1: return n + "st";
            case 2: return n + "nd";
            case 3: return n + "rd";
            default: return n + "th";
        }
    }

    // ---------------- from the router ----------------

    /** The router's own command numbers (BRouter voice hints, as its JSON output numbers them). */
    public static Turn turnOf(int cmd) {
        switch (cmd) {
            case 1: return Turn.CONTINUE;
            case 2: return Turn.LEFT;
            case 3: return Turn.SLIGHT_LEFT;
            case 4: return Turn.SHARP_LEFT;
            case 5: return Turn.RIGHT;
            case 6: return Turn.SLIGHT_RIGHT;
            case 7: return Turn.SHARP_RIGHT;
            case 8: return Turn.KEEP_LEFT;
            case 9: return Turn.KEEP_RIGHT;
            case 10: case 11: case 15: return Turn.UTURN;
            case 13: case 14: return Turn.ROUNDABOUT;
            case 17: return Turn.EXIT_LEFT;
            case 18: return Turn.EXIT_RIGHT;
            default: return null;          // 12 off route, 16 beeline: nothing to say
        }
    }

    /**
     * A route from the router's track and voice hints. hintIndex is the track point of each hint, hintCmd its command number
     * and hintExit the roundabout exit (0 when not one). Hints out of range, out of order or with an unknown command are dropped;
     * the arrival is always the last step. timeS may be null. Null when the track has under two points.
     */
    public static NavRoute fromHints(Kind kind, double[] lat, double[] lon, double[] timeS, int[] hintIndex, int[] hintCmd, int[] hintExit, String destName) {
        if (lat == null || lon == null || lat.length < 2 || lat.length != lon.length) return null;
        if (timeS != null && timeS.length != lat.length) timeS = null;
        double[] d = running(lat, lon);
        List<Step> steps = new ArrayList<>();
        int last = -1;
        int n = hintIndex == null ? 0 : Math.min(hintIndex.length, hintCmd.length);
        for (int i = 0; i < n; i++) {
            int at = hintIndex[i];
            Turn t = turnOf(hintCmd[i]);
            if (t == null || at <= last || at < 0 || at >= lat.length - 1) continue;
            int exit = t == Turn.ROUNDABOUT && hintExit != null && i < hintExit.length ? Math.abs(hintExit[i]) : 0;
            steps.add(new Step(at, t, exit, d[at]));
            last = at;
        }
        Step end = new Step(lat.length - 1, Turn.ARRIVE, 0, d[d.length - 1]);
        end.street = destName == null || destName.isEmpty() ? null : destName;
        steps.add(end);
        return new NavRoute(kind, lat.clone(), lon.clone(), timeS == null ? null : timeS.clone(), steps, destName);
    }

    /**
     * Two routes end to end (a route through a waypoint is two legs): the first leg's arrival becomes a plain continue, the second
     * leg's steps follow with their distances moved on. Times carry on when both legs have them. Null when a leg is missing.
     */
    public static NavRoute join(NavRoute a, NavRoute b, String destName) {
        if (a == null || b == null) return null;
        int na = a.size(), nb = b.size();
        double[] lat = new double[na + nb - 1], lon = new double[na + nb - 1];
        System.arraycopy(a.lat, 0, lat, 0, na);
        System.arraycopy(a.lon, 0, lon, 0, na);
        System.arraycopy(b.lat, 1, lat, na, nb - 1);
        System.arraycopy(b.lon, 1, lon, na, nb - 1);
        double[] t = null;
        if (a.timeS != null && b.timeS != null) {
            t = new double[lat.length];
            System.arraycopy(a.timeS, 0, t, 0, na);
            for (int i = 1; i < nb; i++) t[na - 1 + i] = a.timeS[na - 1] + b.timeS[i] - b.timeS[0];
        }
        List<Step> steps = new ArrayList<>();
        for (Step s : a.steps) if (s.turn != Turn.ARRIVE) steps.add(s);
        double off = a.totalM();
        for (Step s : b.steps) {
            if (s.index == 0) continue;                      // a maneuver at the waypoint itself is the waypoint
            Step n = new Step(s.index + na - 1, s.turn, s.exit, s.atM + off);
            n.street = s.street;
            steps.add(n);
        }
        if (steps.isEmpty() || steps.get(steps.size() - 1).turn != Turn.ARRIVE) {
            Step end = new Step(lat.length - 1, Turn.ARRIVE, 0, running(lat, lon)[lat.length - 1]);
            end.street = destName == null || destName.isEmpty() ? null : destName;
            steps.add(end);
        }
        return new NavRoute(a.kind, lat, lon, t, steps, destName);
    }

    // ---------------- the way back ----------------

    /** Turns under this many degrees are the road bending, not a turn. */
    static final double BACK_MIN_TURN_DEG = 35;
    /** The heading before and after a point is taken over this many metres of path, so GPS wobble does not make turns. */
    static final double BACK_ARM_M = 28;
    /** Two turns of the way back are at least this far apart. */
    static final double BACK_MIN_GAP_M = 35;
    /** Recorded points are thinned to this before the turns are looked for. */
    static final double BACK_SIMPLIFY_M = 4;
    /** A stop on the way out is not counted into the way back's time: every stretch is taken at no slower than this (m/s). */
    static final double BACK_MIN_SPEED_MPS = 2.2;

    /** What a bearing change is called (negative = left). */
    public static Turn turnOfAngle(double deg) {
        double a = Math.abs(deg);
        if (a < BACK_MIN_TURN_DEG) return null;
        boolean left = deg < 0;
        if (a >= 155) return Turn.UTURN;
        if (a >= 115) return left ? Turn.SHARP_LEFT : Turn.SHARP_RIGHT;
        if (a >= 60) return left ? Turn.LEFT : Turn.RIGHT;
        return left ? Turn.SLIGHT_LEFT : Turn.SLIGHT_RIGHT;
    }

    /**
     * "Route back the way I came": this drive's recorded path (oldest point first, as recorded) turned around, with the turns read from
     * where the path's heading changes. wallMs (may be null) are the recording times; the time back is the time out without the stops.
     * No routing engine and no map data are needed. Null with under two points or under 30 m of path.
     */
    public static NavRoute fromBreadcrumb(double[] recLat, double[] recLon, long[] wallMs, String destName) {
        if (recLat == null || recLon == null || recLat.length < 2 || recLat.length != recLon.length) return null;
        int n = recLat.length;
        int[] keep = LineSimplify.indices(recLat, recLon, n, BACK_SIMPLIFY_M);
        int m = keep.length;
        if (m < 2) return null;
        double[] lat = new double[m], lon = new double[m];
        double[] t = wallMs != null && wallMs.length == n ? new double[m] : null;
        for (int i = 0; i < m; i++) {                // reversed: the newest recorded point is the start
            int src = keep[m - 1 - i];
            lat[i] = recLat[src];
            lon[i] = recLon[src];
        }
        double[] d = running(lat, lon);
        if (d[m - 1] < 30) return null;
        if (t != null) {
            // the time out, point to recorded point, with every stretch taken at no slower than BACK_MIN_SPEED_MPS (a stop is not driven again)
            double[] ct = new double[n];
            for (int j = 1; j < n; j++) {
                double dt = Math.abs(wallMs[j] - wallMs[j - 1]) / 1000.0;
                ct[j] = ct[j - 1] + Math.min(dt, TrailLog.metres(recLat[j - 1], recLon[j - 1], recLat[j], recLon[j]) / BACK_MIN_SPEED_MPS);
            }
            for (int i = 0; i < m; i++) t[i] = ct[n - 1] - ct[keep[m - 1 - i]];
        }
        List<Step> steps = new ArrayList<>();
        double lastAt = -1e9;
        Step lastStep = null;
        double lastMag = 0;
        for (int i = 1; i < m - 1; i++) {
            double[] before = along(lat, lon, d, i, -BACK_ARM_M), after = along(lat, lon, d, i, BACK_ARM_M);
            double in = LineSimplify.bearing(before[0], before[1], lat[i], lon[i]), out = LineSimplify.bearing(lat[i], lon[i], after[0], after[1]);
            double ang = LineSimplify.turn(in, out);
            Turn turn = turnOfAngle(ang);
            if (turn == null) continue;
            if (d[i] - lastAt < BACK_MIN_GAP_M && lastStep != null) {       // the same corner seen from two neighbouring points: keep the sharper
                if (Math.abs(ang) > lastMag) {
                    steps.set(steps.size() - 1, lastStep = new Step(i, turn, 0, d[i]));
                    lastMag = Math.abs(ang);
                    lastAt = d[i];
                }
                continue;
            }
            steps.add(lastStep = new Step(i, turn, 0, d[i]));
            lastMag = Math.abs(ang);
            lastAt = d[i];
        }
        Step end = new Step(m - 1, Turn.ARRIVE, 0, d[m - 1]);
        end.street = destName == null || destName.isEmpty() ? null : destName;
        steps.add(end);
        return new NavRoute(Kind.BACK, lat, lon, t, steps, destName);
    }

    /** The place offM metres along the line from point i (negative = back toward the start), clamped to the ends: {lat, lon}. */
    static double[] along(double[] lat, double[] lon, double[] d, int i, double offM) {
        double want = Math.max(0, Math.min(d[d.length - 1], d[i] + offM));
        int k = i;
        if (offM < 0) { while (k > 0 && d[k - 1] > want) k--; k = Math.max(1, k); }
        else { while (k < d.length - 1 && d[k] < want) k++; k = Math.max(1, k); }
        double seg = d[k] - d[k - 1], f = seg <= 0 ? 0 : (want - d[k - 1]) / seg;
        f = Math.max(0, Math.min(1, f));
        return new double[]{lat[k - 1] + (lat[k] - lat[k - 1]) * f, lon[k - 1] + (lon[k] - lon[k - 1]) * f};
    }

    /** The place this many metres from the start: {lat, lon}. */
    public double[] pointAt(double m) { return along(lat, lon, distM, 0, m); }
}
