package com.strickland.jeepdash.core;

/**
 * The sentences of the Butler voice: the same events {@link NavVoice} speaks, said as a polite butler would ("Right turn in five hundred
 * feet, sir. Onto Okeechobee Boulevard."), with numbers as words so the voice reads them naturally. Pure text; Standard mode never calls it.
 */
public final class ButlerPhrases {
    private ButlerPhrases() { }

    private static final String[] ONES = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven",
            "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"};
    private static final String[] TENS = {"", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"};

    /** A whole number as words, 0 to 9999 ("five hundred", "one thousand two hundred"); larger numbers as digits. */
    public static String words(long n) {
        if (n < 0 || n > 9999) return Long.toString(n);
        if (n < 20) return ONES[(int) n];
        if (n < 100) return TENS[(int) (n / 10)] + (n % 10 == 0 ? "" : "-" + ONES[(int) (n % 10)]);
        if (n < 1000) return ONES[(int) (n / 100)] + " hundred" + (n % 100 == 0 ? "" : " and " + words(n % 100));
        return ONES[(int) (n / 1000)] + " thousand" + (n % 1000 == 0 ? "" : n % 1000 < 100 ? " and " + words(n % 1000) : " " + words(n % 1000));
    }

    /** A distance as a person says it: "five hundred feet", "a quarter mile", "half a mile", "two miles". */
    public static String distance(double m) {
        double mi = m / 1609.344, ft = m * 3.28084;
        if (mi >= 9.5) return words(Math.round(mi)) + " miles";
        if (mi >= 1.75) {
            double half = Math.round(mi * 2) / 2.0;
            return half == Math.rint(half) ? words((long) half) + " miles" : words((long) Math.floor(half)) + " and a half miles";
        }
        if (mi >= 1.25) return "one and a half miles";
        if (mi >= 0.875) return "one mile";
        if (mi >= 0.625) return "three quarters of a mile";
        if (mi >= 0.375) return "half a mile";
        if (mi >= 0.19) return "a quarter mile";
        long r = ft >= 300 ? Math.round(ft / 100) * 100 : Math.max(50, Math.round(ft / 50) * 50);
        return words(r) + " feet";
    }

    /** "twelve minutes", "one hour and five minutes". */
    public static String duration(double seconds) {
        long min = Math.max(1, Math.round(seconds / 60));
        if (min < 60) return words(min) + (min == 1 ? " minute" : " minutes");
        long h = min / 60, mm = min % 60;
        return words(h) + (h == 1 ? " hour" : " hours") + (mm > 0 ? " and " + words(mm) + (mm == 1 ? " minute" : " minutes") : "");
    }

    /** The maneuver as a noun phrase: "right turn", "slight left", "exit on the right". */
    static String maneuver(NavRoute.Step s) {
        switch (s.turn) {
            case CONTINUE: return "straight on";
            case LEFT: return "left turn";
            case SLIGHT_LEFT: return "slight left";
            case SHARP_LEFT: return "sharp left turn";
            case RIGHT: return "right turn";
            case SLIGHT_RIGHT: return "slight right";
            case SHARP_RIGHT: return "sharp right turn";
            case KEEP_LEFT: return "keep left";
            case KEEP_RIGHT: return "keep right";
            case UTURN: return "U-turn";
            case ROUNDABOUT: return s.exit > 0 ? "roundabout, taking the " + exitWord(s.exit) + " exit" : "roundabout";
            case EXIT_LEFT: return "exit on the left";
            case EXIT_RIGHT: return "exit on the right";
            default: return "arrival";
        }
    }

    private static final String[] EXITS = {"", "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth"};

    private static String exitWord(int n) { return n > 0 && n < EXITS.length ? EXITS[n] : NavRoute.ordinal(n); }

    private static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    private static String onto(NavRoute.Step s) {
        if (s.street == null || s.street.isEmpty() || s.turn == NavRoute.Turn.ARRIVE) return "";
        boolean on = s.turn == NavRoute.Turn.CONTINUE || s.turn == NavRoute.Turn.KEEP_LEFT || s.turn == NavRoute.Turn.KEEP_RIGHT;
        return " " + (on ? "On " : "Onto ") + s.street + ".";
    }

    /** The sentence for a stage ({@link NavVoice#FAR}, NEAR, NOW); arguments as for {@link NavVoice#phrase}. */
    public static String phrase(int stage, NavRoute.Step s, double toNextM, NavRoute.Step after, double gapM) {
        boolean arrive = s.turn == NavRoute.Turn.ARRIVE;
        String name = arrive && s.street != null && !s.street.isEmpty() ? s.street : "";
        if (arrive) {
            if (stage == NavVoice.NOW) return "You have arrived" + (name.isEmpty() ? "" : " at " + name) + ", sir. Shall I save this spot?";
            return (name.isEmpty() ? "Your destination" : name) + " is in " + distance(toNextM) + ", sir.";
        }
        String m = cap(maneuver(s));
        String head = stage == NavVoice.NOW ? m + " now, sir." : m + " in " + distance(toNextM) + ", sir.";
        String t = head + onto(s);
        if (stage == NavVoice.NOW && after != null && gapM <= NavVoice.THEN_M)
            t += after.turn == NavRoute.Turn.ARRIVE ? " Then you will have arrived." : " Then a " + maneuver(after) + ".";
        return t;
    }

    /** The first sentence of a route: "Very good, sir. Route to Publix, four miles, about eleven minutes." */
    public static String start(NavRoute r) {
        String to = r.kind == NavRoute.Kind.BACK ? "We shall retrace the way you came" : "Route" + (r.destName.isEmpty() ? "" : " to " + r.destName);
        String t = "Very good, sir. " + to + ", " + distance(r.totalM());
        if (!Double.isNaN(r.totalS())) t += ", about " + duration(r.totalS());
        return t + ".";
    }

    public static final String OFF_ROUTE = "Recalculating, sir.";
    public static final String OFF_TRAIL = "We appear to have left the way back, sir.";

    /** The coolant warning: "Coolant is at 220 degrees, sir. I would suggest easing off." */
    public static String coolant(double f, boolean climbing) {
        long d = Math.round(f);
        return climbing ? "Coolant is climbing rapidly, sir, now at " + d + " degrees. I would suggest easing off."
                : "Coolant is at " + d + " degrees, sir. I would suggest easing off.";
    }

    /** A short line to confirm the chosen voice. */
    public static String sample() { return ButlerVoice.SAMPLE_TEXT; }
}
