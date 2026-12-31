package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The drive watch: five readings that say whether the engine is running as it should, each judged against what the
 * Jeep 5.9 itself showed in the owner's own drive logs (Dec 11 to 27, 15 drives, about 7 hours, warm engine, fuel trims on the real
 * scale), by operating condition. Used for the first drives on the Ram computer, and on the 5.9 as the baseline.
 *
 * There is NO knock detection in either computer, and nothing here shows or implies any. The timing row only says the timing is
 * higher than the 5.9 ever held for a few seconds at that load.
 *
 * What the 5.9 showed, warm (coolant 181 to 207 F):
 * - fuel trim, short plus long: idle -26 to +3, moving -26 to +10 (percent, 1 count = 0.26 %).
 * - timing at 85 kPa and up: held above 34 degrees for at most 2 readings in a row (it touches 40 for a moment); 75 to 85 kPa similar.
 * - warm idle: 663 to 740 rpm (target 704), 99.5 % under 984; manifold 42 to 56 kPa; volts 13.2 to 14.1.
 * - trans temp: only 144 to 174 F ever logged, on light drives; the limits here are NOT from the logs (see {@link #TRANS_WARN_F}).
 * Anything that stops arriving shows as "No reading", never the last number.
 */
public final class DriveWatch {
    public enum Level { NO_DATA, OK, WARN, ALERT }

    public static final String TRIM = "trim", SPARK = "spark", COOLANT = "coolant", TRANS = "trans", IDLE = "idle", VOLTS = "volts";
    public static final String[] ROWS = {TRIM, SPARK, COOLANT, TRANS, IDLE, VOLTS};

    // Limits. Source: the 5.9 logs listed above, a margin past the most it showed.
    static final double WARM_F = 170;
    static final double TRIM_IDLE_WARN = 8, TRIM_IDLE_ALERT = 15, TRIM_MOVING_WARN = 14, TRIM_MOVING_ALERT = 20, TRIM_RICH_WARN = -30;
    static final double LOAD_KPA = 85, SPARK_WARN = 34, SPARK_ALERT = 38;
    static final double COOLANT_WARN_F = 212, COOLANT_ALERT_F = 225;
    /** Not from the logs (no hard trans-temp drive was logged; the top was 174 F). A warning well above that; the computer's own protection acts near 250 F. */
    public static final double TRANS_WARN_F = 200, TRANS_ALERT_F = 230;
    static final double IDLE_LOW_WARN = 520, IDLE_LOW_ALERT = 450, IDLE_HIGH_WARN = 1000, IDLE_THROTTLE = 18;
    static final double VOLTS_LOW_WARN = 12.8, VOLTS_LOW_ALERT = 12.0, VOLTS_HIGH_WARN = 14.8, VOLTS_HIGH_ALERT = 15.2;
    /** How long a breach must last before it shows, and how long a shown alert stays after it ends. */
    static final long HOLD_MS = 3000, HOLD_ALERT_MS = 2000, LATCH_MS = 10_000;

    /** One reading each; null means no fresh reading. */
    public static final class Snapshot {
        public Double rpm, speed, throttle, mapKpa, spark, stft, ltft, coolant, trans, volts;
    }

    public static final class Row {
        public final String id, label;
        public Level level = Level.NO_DATA;
        /** The big text ("-12 %", "198 F") or "No reading". */
        public String value = "No reading";
        /** What is wrong, or what it is judged against. */
        public String detail = "";
        /** The worst this watch has seen ("worst +22 %, 2 times"), empty while clean. */
        public String worst = "";
        /** The reading as a number for the range bar (trim: short plus long), or null with no reading. */
        public Double number;
        /** The green zone of the range bar: {axis low, axis high, ok low, ok high}. A reading inside it has no warning; the dot and the bar always agree. */
        public double[] band;
        Row(String id, String label) { this.id = id; this.label = label; this.band = band(id, null, false); }
    }

    private final Row[] rows = new Row[ROWS.length];
    private final long[] breachSince = new long[ROWS.length], lastShown = new long[ROWS.length];
    private final Level[] shownLevel = new Level[ROWS.length];
    private final String[] shownDetail = new String[ROWS.length];
    private final int[] times = new int[ROWS.length];
    private final double[] worstScore = new double[ROWS.length];
    private final Level[] worstLevel = new Level[ROWS.length];
    private String banner = "Waiting for the engine computer";
    private Level overall = Level.NO_DATA;

    public DriveWatch() {
        String[] labels = {"Fuel trim", "Timing", "Coolant", "Trans temp", "Idle", "Battery"};
        for (int i = 0; i < rows.length; i++) { rows[i] = new Row(ROWS[i], labels[i]); reset(i); }
    }

    private void reset(int i) {
        breachSince[i] = -1; lastShown[i] = -1; shownLevel[i] = Level.OK; shownDetail[i] = ""; times[i] = 0; worstScore[i] = 0; worstLevel[i] = Level.OK;
        rows[i].worst = "";
    }

    public Row row(String id) { for (Row r : rows) if (r.id.equals(id)) return r; return null; }
    public List<Row> rows() { List<Row> l = new ArrayList<>(); for (Row r : rows) l.add(r); return l; }
    public Level overall() { return overall; }
    public String banner() { return banner; }

    /** A verdict before holding: the level, the words, and how far past the limit (for the worst-seen line). */
    private static final class V {
        final Level level; final String detail, value; final double score;
        boolean notJudged;
        V nj() { notJudged = true; return this; }
        V(Level level, String value, String detail, double score) { this.level = level; this.value = value; this.detail = detail; this.score = score; }
    }

    private static String f0(double d) { return String.format(Locale.US, "%.0f", d); }
    private static String sgn(double d) { return (d > 0 ? "+" : d < 0 ? "-" : "") + String.format(Locale.US, "%.0f", Math.abs(d)); }

    /** Takes the latest readings; call about once a second or when they change. */
    public void update(Snapshot s, long nowMs) {
        boolean engine = s.rpm != null && s.rpm > 400;
        if (!engine) {
            for (int i = 0; i < rows.length; i++) { rows[i].level = Level.NO_DATA; rows[i].value = "No reading"; rows[i].detail = ""; rows[i].number = null; breachSince[i] = -1; }
            overall = Level.NO_DATA;
            banner = s.rpm == null ? "No engine data" : "Engine off";
            return;
        }
        boolean warm = s.coolant != null && s.coolant >= WARM_F;
        boolean stopped = s.speed != null && s.speed < 1;
        V[] v = new V[rows.length];
        v[0] = trim(s, warm, stopped);
        v[1] = spark(s);
        v[2] = coolant(s);
        v[3] = trans(s);
        v[4] = idle(s, warm, stopped);
        v[5] = volts(s);
        Level worst = Level.OK;
        String first = null;
        for (int i = 0; i < rows.length; i++) {
            Row r = rows[i];
            V x = v[i];
            if (x.level == Level.NO_DATA) {
                r.level = Level.NO_DATA; r.value = "No reading"; r.detail = x.detail; r.number = null; r.band = band(r.id, s, stopped); breachSince[i] = -1;
                continue;
            }
            Level shown = Level.OK;
            if (x.level == Level.WARN || x.level == Level.ALERT) {
                if (breachSince[i] < 0) breachSince[i] = nowMs;
                long hold = x.level == Level.ALERT ? HOLD_ALERT_MS : HOLD_MS;
                if (nowMs - breachSince[i] >= hold) {
                    shown = x.level; lastShown[i] = nowMs; shownLevel[i] = x.level; shownDetail[i] = x.detail;
                    if (countedAt[i] != breachSince[i]) { times[i]++; countedAt[i] = breachSince[i]; }
                    if (x.level.ordinal() > worstLevel[i].ordinal() || (x.level == worstLevel[i] && x.score > worstScore[i])) {
                        worstLevel[i] = x.level; worstScore[i] = x.score; worstValue[i] = x.value;
                    }
                    r.worst = "worst " + worstValue[i] + ", " + times[i] + (times[i] == 1 ? " time" : " times");
                }
            } else {
                breachSince[i] = -1;
            }
            r.value = x.value;
            r.number = x.notJudged ? null : number(i, s);
            r.band = band(r.id, s, stopped);
            if (shown == Level.OK && lastShown[i] >= 0 && nowMs - lastShown[i] < LATCH_MS) {
                r.level = shownLevel[i]; r.detail = shownDetail[i];      // stays up a few seconds so a glance still catches it
            } else {
                r.level = shown; r.detail = x.detail;
            }
            if (r.level.ordinal() > worst.ordinal()) worst = r.level;
            if (r.level == worst && first == null && (r.level == Level.WARN || r.level == Level.ALERT)) first = r.label + ": " + r.detail.split(" · ")[0];
        }
        overall = worst;
        banner = worst == Level.OK ? "In range" : first;
    }

    private final long[] countedAt = {-2, -2, -2, -2, -2, -2};
    private final String[] worstValue = new String[ROWS.length];

    private static Double number(int i, Snapshot s) {
        switch (i) {
            case 0: return s.stft == null || s.ltft == null ? null : s.stft + s.ltft;
            case 1: return s.spark;
            case 2: return s.coolant;
            case 3: return s.trans;
            case 4: return s.speed != null && s.speed < 1 ? s.rpm : null;
            default: return s.volts;
        }
    }

    /**
     * The green zone of a row's bar: {axis low, axis high, ok low, ok high}, the warning limits as they stand now (they follow the load
     * and whether the Jeep is stopped). A reading inside it has no warning. {@code s} may be null (before any reading).
     */
    static double[] band(String id, Snapshot s, boolean stopped) {
        switch (id) {
            case TRIM: return new double[]{-40, 30, TRIM_RICH_WARN, stopped ? TRIM_IDLE_WARN : TRIM_MOVING_WARN};
            case SPARK: return new double[]{0, 42, 0, s != null && s.mapKpa != null && s.mapKpa >= LOAD_KPA ? SPARK_WARN : 42};
            case COOLANT: return new double[]{140, 240, 140, COOLANT_WARN_F};
            case TRANS: return new double[]{100, 260, 100, TRANS_WARN_F};
            case IDLE: return new double[]{400, 1100, IDLE_LOW_WARN, IDLE_HIGH_WARN};
            default: return new double[]{11, 16, VOLTS_LOW_WARN, VOLTS_HIGH_WARN};
        }
    }

    private static V nodata(String why) { return new V(Level.NO_DATA, "No reading", why, 0); }

    private static V trim(Snapshot s, boolean warm, boolean stopped) {
        if (s.stft == null || s.ltft == null) return nodata("short or long trim not arriving");
        double t = s.stft + s.ltft;
        String val = sgn(t) + " %";
        String parts = "short " + sgn(s.stft) + ", long " + sgn(s.ltft);
        if (!warm) return new V(Level.OK, val, "judged once warm · " + parts, 0).nj();
        boolean idleNow = stopped;
        double w = idleNow ? TRIM_IDLE_WARN : TRIM_MOVING_WARN, a = idleNow ? TRIM_IDLE_ALERT : TRIM_MOVING_ALERT;
        if (t > a) return new V(Level.ALERT, val, "lean: computer adding " + f0(t) + " % fuel · " + parts, t);
        if (t > w) return new V(Level.WARN, val, "running lean · " + parts, t);
        if (t < TRIM_RICH_WARN) return new V(Level.WARN, val, "very rich · " + parts, -t);
        return new V(Level.OK, val, parts, 0);
    }

    private static V spark(Snapshot s) {
        if (s.spark == null) return nodata("timing not arriving");
        String val = f0(s.spark) + "°";
        if (s.mapKpa == null) return new V(Level.OK, val, "load not arriving, not judged", 0).nj();
        if (s.mapKpa >= LOAD_KPA) {
            if (s.spark > SPARK_ALERT) return new V(Level.ALERT, val, "timing high for this load (" + f0(s.mapKpa) + " kPa)", s.spark);
            if (s.spark > SPARK_WARN) return new V(Level.WARN, val, "timing high for this load (" + f0(s.mapKpa) + " kPa)", s.spark);
        }
        return new V(Level.OK, val, f0(s.mapKpa) + " kPa · checked at 85 kPa and up", 0);
    }

    private static V coolant(Snapshot s) {
        if (s.coolant == null) return nodata("coolant not arriving");
        String val = f0(s.coolant) + " °F";
        if (s.coolant >= COOLANT_ALERT_F) return new V(Level.ALERT, val, "overheating", s.coolant);
        if (s.coolant >= COOLANT_WARN_F) return new V(Level.WARN, val, "hotter than the 5.9 ever ran (top 207)", s.coolant);
        return new V(Level.OK, val, s.coolant < WARM_F ? "warming up" : "5.9 logs: 181 to 207", 0);
    }

    private static V trans(Snapshot s) {
        if (s.trans == null) return nodata("trans temp not arriving");
        String val = f0(s.trans) + " °F";
        if (s.trans >= TRANS_ALERT_F) return new V(Level.ALERT, val, "transmission very hot", s.trans);
        if (s.trans >= TRANS_WARN_F) return new V(Level.WARN, val, "transmission hot (5.9 logs topped at 174)", s.trans);
        return new V(Level.OK, val, "5.9 logs: 144 to 174", 0);
    }

    private static V idle(Snapshot s, boolean warm, boolean stopped) {
        if (s.rpm == null) return nodata("rpm not arriving");
        String val = f0(s.rpm) + " rpm";
        if (s.speed == null) return nodata("speed not arriving, idle not judged");
        if (s.speed >= 1) return new V(Level.OK, "Driving", "judged when stopped", 0).nj();
        if (!stopped || !warm) return new V(Level.OK, val, stopped ? "judged once warm" : "judged when stopped", 0).nj();
        if (s.throttle != null && s.throttle >= IDLE_THROTTLE) return new V(Level.OK, val, "foot on the pedal", 0).nj();
        if (s.rpm < IDLE_LOW_ALERT) return new V(Level.ALERT, val, "idle very low, near stalling", 1000 - s.rpm);
        if (s.rpm < IDLE_LOW_WARN) return new V(Level.WARN, val, "idle low (5.9: 663 to 740)", 1000 - s.rpm);
        if (s.rpm > IDLE_HIGH_WARN) return new V(Level.WARN, val, "idle high (5.9: 663 to 740)", s.rpm);
        return new V(Level.OK, val, "5.9: 663 to 740", 0);
    }

    private static V volts(Snapshot s) {
        if (s.volts == null) return nodata("battery volts not arriving");
        String val = String.format(Locale.US, "%.1f V", s.volts);
        if (s.volts < VOLTS_LOW_ALERT) return new V(Level.ALERT, val, "battery very low", 15 - s.volts);
        if (s.volts > VOLTS_HIGH_ALERT) return new V(Level.ALERT, val, "charging too high", s.volts);
        if (s.volts < VOLTS_LOW_WARN) return new V(Level.WARN, val, "not charging well", 15 - s.volts);
        if (s.volts > VOLTS_HIGH_WARN) return new V(Level.WARN, val, "charging high", s.volts);
        return new V(Level.OK, val, "5.9: 13.2 to 14.1", 0);
    }
}
