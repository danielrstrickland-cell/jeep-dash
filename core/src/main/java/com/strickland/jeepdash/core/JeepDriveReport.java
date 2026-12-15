package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Jeep's drive report: one short summary per drive, kept for the last ten so a slow change shows as a trend.
 * Everything is worked out from readings the dash already has (nothing extra is sent to the car): minutes for the
 * coolant to reach 180 F from a cooler start, and, at warm idle, the manifold pressure, the long-term fuel trim and
 * how steady the idle speed is (standard deviation); the lowest battery volts with the engine running; stalls; and
 * distance. A figure that was never measured on the drive is kept as "no reading" (NaN), never filled in.
 * {@link Recorder} watches one drive; {@link #line} and {@link #parse} turn a summary into one stored text line.
 */
public final class JeepDriveReport {
    public static final int KEEP = 10;
    /** The warm-up is timed to this coolant temperature, F; a drive that starts at or over it has no warm-up time. */
    public static final double WARM_F = 180;
    /** Warm idle: coolant at least this, engine speed in this window, stopped, held this long before it counts. */
    public static final double IDLE_COOLANT_F = 170, IDLE_RPM_MIN = 450, IDLE_RPM_MAX = 1100, IDLE_MPH = 1;
    public static final long IDLE_SETTLE_MS = 15_000;
    /** The fewest idle readings a figure needs before it is kept. */
    public static final int MIN_RPM_SAMPLES = 15, MIN_VALUE_SAMPLES = 5;
    /** Running volts count after the engine has run this long (the cranking dip is not the charging). */
    public static final long RUN_SETTLE_MS = 5_000;
    /** A stall: engine speed under STALL_RPM for this long while the computer still answers, after running over RUN_RPM. */
    public static final double RUN_RPM = 400, STALL_RPM = 200;
    public static final long STALL_CONFIRM_MS = 2_000;

    public final long startMs;
    public final double startCoolantF, warmMin, idleMap, idleLtft, idleRpmSd, minVolts, miles, minutes;
    public final int stalls;
    /** The start that began this drive: lowest volts while cranking and seconds to over 500 rpm (NaN = not measured). */
    public final double crankVolts, crankSecs;
    /** Highest coolant read on the drive, F, and the mean short-term fuel trim at warm idle, % (NaN = not read). */
    public final double maxCoolantF, idleStft;

    public JeepDriveReport(long startMs, double startCoolantF, double warmMin, double idleMap, double idleLtft, double idleRpmSd,
                           double minVolts, int stalls, double miles, double minutes) {
        this(startMs, startCoolantF, warmMin, idleMap, idleLtft, idleRpmSd, minVolts, stalls, miles, minutes, Double.NaN, Double.NaN);
    }

    public JeepDriveReport(long startMs, double startCoolantF, double warmMin, double idleMap, double idleLtft, double idleRpmSd,
                           double minVolts, int stalls, double miles, double minutes, double crankVolts, double crankSecs) {
        this(startMs, startCoolantF, warmMin, idleMap, idleLtft, idleRpmSd, minVolts, stalls, miles, minutes, crankVolts, crankSecs,
                Double.NaN, Double.NaN);
    }

    public JeepDriveReport(long startMs, double startCoolantF, double warmMin, double idleMap, double idleLtft, double idleRpmSd,
                           double minVolts, int stalls, double miles, double minutes, double crankVolts, double crankSecs,
                           double maxCoolantF, double idleStft) {
        this.maxCoolantF = maxCoolantF; this.idleStft = idleStft;
        this.crankVolts = crankVolts; this.crankSecs = crankSecs;
        this.startMs = startMs; this.startCoolantF = startCoolantF; this.warmMin = warmMin; this.idleMap = idleMap;
        this.idleLtft = idleLtft; this.idleRpmSd = idleRpmSd; this.minVolts = minVolts; this.stalls = stalls;
        this.miles = miles; this.minutes = minutes;
    }

    public static boolean worthKeeping(double minutes, double miles) { return minutes >= 3 || miles >= 1; }

    // ---------------- storage ----------------

    private static String n(double v) { return Double.isNaN(v) ? "-" : String.format(Locale.US, "%.2f", v); }

    private static double d(String s) { return "-".equals(s) ? Double.NaN : Double.parseDouble(s); }

    public String line() {
        return "j," + startMs + "," + n(startCoolantF) + "," + n(warmMin) + "," + n(idleMap) + "," + n(idleLtft) + "," + n(idleRpmSd)
                + "," + n(minVolts) + "," + stalls + "," + n(miles) + "," + n(minutes)
                + (Double.isNaN(maxCoolantF) && Double.isNaN(idleStft)
                    ? (Double.isNaN(crankVolts) && Double.isNaN(crankSecs) ? "" : "," + n(crankVolts) + "," + n(crankSecs))
                    : "," + n(crankVolts) + "," + n(crankSecs) + "," + n(maxCoolantF) + "," + n(idleStft));
    }

    /** A stored line back, or null when it is not one. */
    public static JeepDriveReport parse(String line) {
        try {
            String[] f = line.trim().split(",");
            if ((f.length != 11 && f.length != 13 && f.length != 15) || !f[0].equals("j")) return null;
            return new JeepDriveReport(Long.parseLong(f[1]), d(f[2]), d(f[3]), d(f[4]), d(f[5]), d(f[6]), d(f[7]),
                    Integer.parseInt(f[8]), d(f[9]), d(f[10]), f.length >= 13 ? d(f[11]) : Double.NaN, f.length >= 13 ? d(f[12]) : Double.NaN,
                    f.length == 15 ? d(f[13]) : Double.NaN, f.length == 15 ? d(f[14]) : Double.NaN);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Newest first, from the stored text (one drive per line). */
    public static List<JeepDriveReport> parseAll(String text) {
        List<JeepDriveReport> out = new ArrayList<>();
        if (text == null) return out;
        for (String l : text.split("\n")) {
            JeepDriveReport r = parse(l);
            if (r != null) out.add(r);
        }
        return out;
    }

    /** The stored text after adding a drive: newest first, trimmed to {@link #KEEP}. */
    public static String add(String stored, JeepDriveReport r) {
        List<JeepDriveReport> all = parseAll(stored);
        for (JeepDriveReport x : all) if (x.startMs == r.startMs) return stored == null ? "" : stored;     // this drive is already kept
        all.add(0, r);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(KEEP, all.size()); i++) sb.append(all.get(i).line()).append('\n');
        return sb.toString();
    }

    // ---------------- showing ----------------

    /** One figure per kept drive, oldest first, NaN where the drive had none. */
    public static double[] series(List<JeepDriveReport> newestFirst, java.util.function.ToDoubleFunction<JeepDriveReport> f) {
        int n = Math.min(KEEP, newestFirst.size());
        double[] out = new double[n];
        for (int i = 0; i < n; i++) out[i] = f.applyAsDouble(newestFirst.get(n - 1 - i));
        return out;
    }

    private static String min(double m) {
        if (Double.isNaN(m)) return "no reading";
        int s = (int) Math.round(m * 60);
        return s >= 3600 ? (s / 3600) + " h " + (s % 3600) / 60 + " min" : (s / 60) + " min " + (s % 60) + " s";
    }

    private static String num(double v, String fmt, String unit) { return Double.isNaN(v) ? "no reading" : String.format(Locale.US, fmt, v) + unit; }

    /** The report's lines, one fact each (the Last drive gauge and the report screen use the same words). */
    public List<String> lines() {
        List<String> l = new ArrayList<>();
        l.add("Warm-up to 180F: " + (Double.isNaN(warmMin) ? (startCoolantF >= WARM_F ? "started warm" : "not reached") : min(warmMin)));
        l.add("Warm idle MAP: " + num(idleMap, "%.0f", " kPa"));
        l.add("Idle fuel trim: " + num(idleLtft, "%+.1f", " %"));
        l.add("Idle speed steadiness: " + num(idleRpmSd, "%.0f", " rpm SD"));
        l.add("Lowest running volts: " + num(minVolts, "%.1f", " V"));
        l.add("Stalls: " + stalls);
        if (!Double.isNaN(crankVolts) || !Double.isNaN(crankSecs))
            l.add("Start: " + (Double.isNaN(crankVolts) ? "volts not read" : String.format(Locale.US, "%.1f V lowest", crankVolts))
                    + ", " + (Double.isNaN(crankSecs) ? "no start timed" : String.format(Locale.US, "%.1f s to run", crankSecs)));
        return l;
    }

    /** The headline: how long and how far. */
    public String head() {
        return String.format(Locale.US, "%s, %.1f mi", min(minutes), miles);
    }

    // ---------------- recording ----------------

    /** Watches one drive from the live readings; fed about once a second. Not thread safe: one thread. */
    public static final class Recorder {
        private long startWall = -1, startMono = -1, last = -1;
        private double maxCoolant = Double.NaN;
        private int stftN;
        private double stftSum;
        private long lastStftAt = -1;
        private double startCoolant = Double.NaN, warm = Double.NaN, minVolts = Double.NaN, miles;
        private long idleSince = -1, runningSince = -1, belowSince = -1, lastRpmAt = -1, lastMapAt = -1, lastLtftAt = -1, lastVoltAt = -1;
        private boolean ran;
        private int stalls;
        private double crankVolts = Double.NaN, crankSecs = Double.NaN;
        // warm idle: running mean and variance (Welford) of engine speed, means of MAP and trim
        private int rpmN, mapN, ltftN;
        private double rpmMean, rpmM2, mapSum, ltftSum;

        public boolean started() { return startMono >= 0; }

        /** The start that began this drive (see {@link CrankTest}); a no-start is not a drive's start and is left out. */
        public void crank(CrankTest.Result r) {
            if (r == null || !r.started()) return;
            crankVolts = r.lowVolts;
            crankSecs = r.secs;
        }

        private Long freshAt(LiveValues v, String id, long now) { return v.get(id, now) == null ? null : v.timeOf(id); }

        public void tick(long wallMs, long nowMs, LiveValues v) {
            Double rpm = v.get("rpm", nowMs);
            if (startMono < 0) {
                if (rpm == null || rpm < 300) return;          // the drive starts when the engine is turning
                startMono = nowMs;
                startWall = wallMs;
            }
            double dt = last < 0 ? 0 : Math.min(2.0, (nowMs - last) / 1000.0);
            last = nowMs;
            double minutes = (nowMs - startMono) / 60000.0;
            Double coolant = v.get("coolant", nowMs), mph = v.get("speed", nowMs);
            if (coolant != null) {
                if (Double.isNaN(startCoolant)) startCoolant = coolant;
                if (Double.isNaN(maxCoolant) || coolant > maxCoolant) maxCoolant = coolant;
                if (Double.isNaN(warm) && coolant >= WARM_F && startCoolant < WARM_F) warm = minutes;
            }
            if (mph != null) miles += mph * dt / 3600.0;

            Long rpmAt = freshAt(v, "rpm", nowMs);
            if (rpm != null && rpmAt != null && rpmAt != lastRpmAt) {
                lastRpmAt = rpmAt;
                stallStep(rpm, nowMs);
                if (rpm >= RUN_RPM) {
                    if (runningSince < 0) runningSince = nowMs;
                } else {
                    runningSince = -1;
                }
            }
            // warm idle
            boolean idle = rpm != null && rpm >= IDLE_RPM_MIN && rpm <= IDLE_RPM_MAX && mph != null && mph <= IDLE_MPH
                    && coolant != null && coolant >= IDLE_COOLANT_F;
            if (!idle) {
                idleSince = -1;
            } else {
                if (idleSince < 0) idleSince = nowMs;
                if (nowMs - idleSince >= IDLE_SETTLE_MS) idleSamples(v, rpm, rpmAt, nowMs);
            }
            // running volts
            Double volts = v.get("batt_v", nowMs);
            Long voltAt = freshAt(v, "batt_v", nowMs);
            if (volts != null && voltAt != null && voltAt != lastVoltAt) {
                lastVoltAt = voltAt;
                if (runningSince >= 0 && nowMs - runningSince >= RUN_SETTLE_MS && (Double.isNaN(minVolts) || volts < minVolts)) minVolts = volts;
            }
        }

        private void idleSamples(LiveValues v, Double rpm, Long rpmAt, long now) {
            if (rpmAt != null && rpmAt == lastRpmAt && lastRpmAt != lastIdleRpmAt) {
                lastIdleRpmAt = lastRpmAt;
                rpmN++;
                double dx = rpm - rpmMean;
                rpmMean += dx / rpmN;
                rpmM2 += dx * (rpm - rpmMean);
            }
            Double map = v.get("map_kpa", now);
            Long mapAt = freshAt(v, "map_kpa", now);
            if (map != null && mapAt != null && mapAt != lastMapAt) { lastMapAt = mapAt; mapN++; mapSum += map; }
            Double ltft = v.get("ltft", now);
            Long ltftAt = freshAt(v, "ltft", now);
            if (ltft != null && ltftAt != null && ltftAt != lastLtftAt) { lastLtftAt = ltftAt; ltftN++; ltftSum += ltft; }
            Double stft = v.get("stft", now);
            Long stftAt = freshAt(v, "stft", now);
            if (stft != null && stftAt != null && stftAt != lastStftAt) { lastStftAt = stftAt; stftN++; stftSum += stft; }
        }

        private long lastIdleRpmAt = -1;

        /** A stall: the engine was running, then reads under STALL_RPM for STALL_CONFIRM_MS with the computer still answering. */
        private void stallStep(double rpm, long now) {
            if (rpm >= RUN_RPM) { ran = true; belowSince = -1; return; }
            if (!ran) return;
            if (rpm < STALL_RPM) {
                if (belowSince < 0) belowSince = now;
                else if (now - belowSince >= STALL_CONFIRM_MS) { stalls++; ran = false; belowSince = -1; }
            } else {
                belowSince = -1;
            }
        }

        /** The summary, or null when no drive started or it was too short to keep. */
        public JeepDriveReport finish() {
            if (startMono < 0) return null;
            double minutes = (last - startMono) / 60000.0;
            if (!worthKeeping(minutes, miles)) return null;
            double sd = rpmN >= MIN_RPM_SAMPLES ? Math.sqrt(rpmM2 / (rpmN - 1)) : Double.NaN;
            return new JeepDriveReport(startWall, startCoolant, warm, mapN >= MIN_VALUE_SAMPLES ? mapSum / mapN : Double.NaN,
                    ltftN >= MIN_VALUE_SAMPLES ? ltftSum / ltftN : Double.NaN, sd, minVolts, stalls, miles, minutes, crankVolts, crankSecs,
                    maxCoolant, stftN >= MIN_VALUE_SAMPLES ? stftSum / stftN : Double.NaN);
        }
    }
}
