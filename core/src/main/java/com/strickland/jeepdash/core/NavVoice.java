package com.strickland.jeepdash.core;

/**
 * What the voice says and when. Each step is announced up to three times: far out (about half a mile), near (about 500 feet) and
 * at the turn. The three distances grow with speed so there is always time to hear and act: on the highway "near" comes at about a
 * quarter mile. A step first seen already close is announced once, at the nearest stage that fits, not three times in a row.
 */
public final class NavVoice {
    public static final int NONE = 0, FAR = 1, NEAR = 2, NOW = 3;
    /** The base distances (metres): half a mile, 500 feet, and the turn itself. */
    public static final double FAR_M = 804.7, NEAR_M = 152.4, NOW_M = 25;
    /** Seconds of warning each stage keeps at speed. */
    public static final double FAR_S = 38, NEAR_S = 12, NOW_S = 3.2;
    /** A stage is skipped when the Jeep is already within this share of the next stage's distance. */
    static final double SKIP_FACTOR = 1.5;
    /** "then turn right" is added when the step after is within this many metres of the turn. */
    public static final double THEN_M = 160;

    private int stepIndex = -1, said = NONE;

    /** The distance (metres) at which a stage is announced at a speed (m/s; NaN = standing). */
    public static double threshold(int stage, double speedMps) {
        double v = Double.isNaN(speedMps) ? 0 : Math.max(0, speedMps);
        switch (stage) {
            case FAR: return Math.max(FAR_M, v * FAR_S);
            case NEAR: return Math.max(NEAR_M, v * NEAR_S);
            case NOW: return Math.max(NOW_M, v * NOW_S);
            default: return Double.MAX_VALUE;
        }
    }

    /** The stage a distance falls in at a speed. */
    public static int stageFor(double toNextM, double speedMps) {
        if (toNextM <= threshold(NOW, speedMps)) return NOW;
        if (toNextM <= threshold(NEAR, speedMps)) return NEAR;
        if (toNextM <= threshold(FAR, speedMps)) return FAR;
        return NONE;
    }

    /**
     * Call on every fix with the tracker's next step. Returns the stage to announce now (FAR, NEAR or NOW) or NONE.
     * Each stage is returned once per step.
     */
    public int due(int nextStepIndex, double toNextM, double speedMps) {
        if (nextStepIndex != stepIndex) {
            stepIndex = nextStepIndex;
            said = NONE;
        }
        int stage = stageFor(toNextM, speedMps);
        if (stage <= said) return NONE;
        // about to reach the next stage anyway: wait for it instead of talking twice
        if (stage == FAR && toNextM <= threshold(NEAR, speedMps) * SKIP_FACTOR) return NONE;
        if (stage == NEAR && toNextM <= threshold(NOW, speedMps) * SKIP_FACTOR) return NONE;
        said = stage;
        return stage;
    }

    /** Forget what was said (a new route). */
    public void reset() { stepIndex = -1; said = NONE; }

    // ---------------- words ----------------

    /** A distance the way a person says it: "half a mile", "500 feet", "2 miles". */
    public static String spokenDistance(double m) {
        double mi = m / 1609.344, ft = m * 3.28084;
        if (mi >= 9.5) return Math.round(mi) + " miles";
        if (mi >= 1.75) {
            double half = Math.round(mi * 2) / 2.0;
            return half == Math.rint(half) ? (long) half + " miles" : (long) Math.floor(half) + " and a half miles";
        }
        if (mi >= 1.25) return "one and a half miles";
        if (mi >= 0.875) return "one mile";
        if (mi >= 0.625) return "three quarters of a mile";
        if (mi >= 0.375) return "half a mile";
        if (mi >= 0.19) return "a quarter mile";
        long r = ft >= 300 ? Math.round(ft / 100) * 100 : Math.max(50, Math.round(ft / 50) * 50);
        return r + " feet";
    }

    /** The maneuver as said: "turn left", "at the roundabout, take the 2nd exit". */
    public static String spokenTurn(NavRoute.Step s) {
        switch (s.turn) {
            case CONTINUE: return "continue straight";
            case LEFT: return "turn left";
            case SLIGHT_LEFT: return "bear left";
            case SHARP_LEFT: return "turn sharp left";
            case RIGHT: return "turn right";
            case SLIGHT_RIGHT: return "bear right";
            case SHARP_RIGHT: return "turn sharp right";
            case KEEP_LEFT: return "keep left";
            case KEEP_RIGHT: return "keep right";
            case UTURN: return "make a U-turn";
            case ROUNDABOUT: return s.exit > 0 ? "at the roundabout, take the " + NavRoute.ordinal(s.exit) + " exit" : "enter the roundabout";
            case EXIT_LEFT: return "take the exit on the left";
            case EXIT_RIGHT: return "take the exit on the right";
            default: return "you have arrived";
        }
    }

    private static String onto(NavRoute.Step s) {
        if (s.street == null || s.street.isEmpty() || s.turn == NavRoute.Turn.ARRIVE) return "";
        return (s.turn == NavRoute.Turn.CONTINUE || s.turn == NavRoute.Turn.KEEP_LEFT || s.turn == NavRoute.Turn.KEEP_RIGHT ? " on " : " onto ") + s.street;
    }

    private static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    /**
     * The sentence for a stage. after is the step that follows (or null) and gapM the metres between the two: when they are close
     * the turn-now sentence ends with "then ...".
     */
    public static String phrase(int stage, NavRoute.Step s, double toNextM, NavRoute.Step after, double gapM) {
        boolean arrive = s.turn == NavRoute.Turn.ARRIVE;
        String name = arrive && s.street != null && !s.street.isEmpty() ? s.street : "your destination";
        if (stage == NOW) {
            if (arrive) return "You have arrived at " + name + ".";
            String t = cap(spokenTurn(s)) + onto(s);
            if (after != null && gapM <= THEN_M) t += after.turn == NavRoute.Turn.ARRIVE ? ", then you will arrive" : ", then " + spokenTurn(after);
            return t + ".";
        }
        if (arrive) return "In " + spokenDistance(toNextM) + ", you will arrive at " + name + ".";
        return "In " + spokenDistance(toNextM) + ", " + spokenTurn(s) + onto(s) + ".";
    }

    /** The first sentence of a route: "Route to Publix, 4.2 miles, about 11 minutes." */
    public static String startPhrase(NavRoute r) {
        String to = r.kind == NavRoute.Kind.BACK ? "Route back the way you came" : "Route" + (r.destName.isEmpty() ? "" : " to " + r.destName);
        String t = to + ", " + spokenDistance(r.totalM());
        if (!Double.isNaN(r.totalS())) {
            long min = Math.max(1, Math.round(r.totalS() / 60));
            t += ", about " + (min >= 60 ? (min / 60) + " hour" + (min / 60 > 1 ? "s" : "") + (min % 60 > 0 ? " " + (min % 60) + " minutes" : "") : min + " minute" + (min > 1 ? "s" : ""));
        }
        return t + ".";
    }

    public static final String OFF_ROUTE = "Off route. Finding a new way.";
    public static final String OFF_TRAIL = "You have left the way back.";
}
