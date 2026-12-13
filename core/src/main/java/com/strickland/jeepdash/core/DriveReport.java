package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Cayenne's drive report: one short summary per drive (warm-up times, boost pulls, the two banks' gap at warm idle,
 * distance), kept for the last ten drives so a slow change shows as a trend. Worked out from readings the dash already
 * has; nothing extra is sent to the car. {@link Recorder} watches one drive; {@link #line} and {@link #parse} turn a
 * summary into one text line for storage. Not a diagnosis: the trend notice only says what is worth a look.
 */
public final class DriveReport {
    /** Drives kept. */
    public static final int KEEP = 10;
    /** Warm: coolant and oil temperatures, F, the warm-up times are measured to. */
    public static final double COOLANT_WARM_F = 180, OIL_WARM_F = CayenneWatch.OIL_WARM_F;
    /** A start with coolant under this counts as cold, F. */
    public static final double COLD_START_F = 100;
    /** Bank gap that earns a notice, percentage points, and the rise across the kept drives that does too. */
    public static final double BANK_NOTICE = 4, BANK_RISE = 2;

    public final long startMs;               // wall clock
    public final double startCoolantF, startOilF;
    public final double coolantWarmMin, oilWarmMin;   // minutes from the start, NaN when not reached
    public final double coldTrim;            // mean fuel trim of both banks while the coolant was under 150 F, % (NaN: no data)
    public final int pulls, shortPulls;
    public final double peakBoost;           // psi
    public final double bankGap, camGap;     // at warm idle, % and deg (NaN: no warm idle)
    public final double miles, minutes;

    public DriveReport(long startMs, double startCoolantF, double startOilF, double coolantWarmMin, double oilWarmMin, double coldTrim,
                       int pulls, int shortPulls, double peakBoost, double bankGap, double camGap, double miles, double minutes) {
        this.startMs = startMs; this.startCoolantF = startCoolantF; this.startOilF = startOilF;
        this.coolantWarmMin = coolantWarmMin; this.oilWarmMin = oilWarmMin; this.coldTrim = coldTrim;
        this.pulls = pulls; this.shortPulls = shortPulls; this.peakBoost = peakBoost;
        this.bankGap = bankGap; this.camGap = camGap; this.miles = miles; this.minutes = minutes;
    }

    public boolean coldStart() { return !Double.isNaN(startCoolantF) && startCoolantF < COLD_START_F; }

    /** True when the drive was too short or empty to be worth keeping. */
    public static boolean worthKeeping(double minutes, double miles) { return minutes >= 3 || miles >= 1; }

    // ---------------- storage ----------------

    private static String n(double v) { return Double.isNaN(v) ? "-" : String.format(Locale.US, "%.2f", v); }

    private static double d(String s) { return "-".equals(s) ? Double.NaN : Double.parseDouble(s); }

    public String line() {
        return startMs + "," + n(startCoolantF) + "," + n(startOilF) + "," + n(coolantWarmMin) + "," + n(oilWarmMin) + "," + n(coldTrim)
                + "," + pulls + "," + shortPulls + "," + n(peakBoost) + "," + n(bankGap) + "," + n(camGap) + "," + n(miles) + "," + n(minutes);
    }

    /** A stored line back, or null when it is not one. */
    public static DriveReport parse(String line) {
        try {
            String[] f = line.trim().split(",");
            if (f.length != 13) return null;
            return new DriveReport(Long.parseLong(f[0]), d(f[1]), d(f[2]), d(f[3]), d(f[4]), d(f[5]), Integer.parseInt(f[6]),
                    Integer.parseInt(f[7]), d(f[8]), d(f[9]), d(f[10]), d(f[11]), d(f[12]));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Newest first, at most {@link #KEEP}, from the stored text (one drive per line). */
    public static List<DriveReport> parseAll(String text) {
        List<DriveReport> out = new ArrayList<>();
        if (text == null) return out;
        for (String l : text.split("\n")) {
            DriveReport r = parse(l);
            if (r != null) out.add(r);
        }
        return out;
    }

    /** The stored text after adding a drive: newest first, trimmed to {@link #KEEP}. */
    public static String add(String stored, DriveReport r) {
        List<DriveReport> all = parseAll(stored);
        all.add(0, r);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(KEEP, all.size()); i++) sb.append(all.get(i).line()).append('\n');
        return sb.toString();
    }

    // ---------------- trend ----------------

    /**
     * A sentence about the bank gap across the drives (newest first), or null when there is nothing to say: needs five
     * drives with a reading, and says something only when the newest are over {@link #BANK_NOTICE} or have risen by
     * {@link #BANK_RISE} points from the oldest. A notice to look, never a diagnosis.
     */
    public static String bankTrend(List<DriveReport> newestFirst) {
        List<Double> g = new ArrayList<>();
        for (DriveReport r : newestFirst) if (!Double.isNaN(r.bankGap)) g.add(Math.abs(r.bankGap));
        if (g.size() < 5) return null;
        double recent = (g.get(0) + g.get(1)) / 2, old = (g.get(g.size() - 1) + g.get(g.size() - 2)) / 2;
        if (recent - old >= BANK_RISE || recent >= BANK_NOTICE)
            return String.format(Locale.US, "Bank gap went from %.1f %% to %.1f %% over %d drives: worth checking for a vacuum leak on one side. A notice, not a diagnosis.",
                    old, recent, g.size());
        return null;
    }

    // ---------------- recording ----------------

    /** Watches one drive. Fed about ten times a second; {@link #finish} gives the summary. Not thread safe: one thread. */
    public static final class Recorder {
        private static final double ON_BOOST_PSI = 5, ON_BOOST_RPM = 2800, SHORT_PSI = 3;
        private static final long SHORT_MS = 1500;

        private long startWall = -1, startMono = -1, last = -1;
        private double startCoolant = Double.NaN, startOil = Double.NaN, coolantWarm = Double.NaN, oilWarm = Double.NaN;
        private double trimSum;
        private long trimN;
        private int pulls, shortPulls;
        private boolean inPull, pullShort;
        private long shortSince = -1;
        private double peak = 0, bank = Double.NaN, cam = Double.NaN, miles;

        public boolean started() { return startMono >= 0; }

        /** Reads the latest values (null for any that is missing now). */
        public void tick(long wallMs, long nowMs, Double coolantF, Double oilF, Double rpm, Double mph, Double boost, Double target,
                         Double trim1, Double trim2, Double bankGap, Double camGap) {
            if (startMono < 0) {
                if (rpm == null || rpm < 300) return;           // the drive starts when the engine is turning
                startMono = nowMs;
                startWall = wallMs;
            }
            double dt = last < 0 ? 0 : Math.min(0.5, (nowMs - last) / 1000.0);
            last = nowMs;
            double min = (nowMs - startMono) / 60000.0;
            if (coolantF != null) {
                if (Double.isNaN(startCoolant)) startCoolant = coolantF;
                if (Double.isNaN(coolantWarm) && coolantF >= COOLANT_WARM_F) coolantWarm = min;
                if (coolantF < 150 && trim1 != null && trim2 != null) { trimSum += (trim1 + trim2) / 2; trimN++; }
            }
            if (oilF != null) {
                if (Double.isNaN(startOil)) startOil = oilF;
                if (Double.isNaN(oilWarm) && oilF >= OIL_WARM_F) oilWarm = min;
            }
            if (mph != null) miles += mph * dt / 3600.0;
            boolean on = target != null && boost != null && rpm != null && target > ON_BOOST_PSI && rpm > ON_BOOST_RPM;
            if (boost != null) peak = Math.max(peak, boost);
            if (on) {
                if (!inPull) { inPull = true; pullShort = false; shortSince = -1; }
                if (target - boost > SHORT_PSI) {
                    if (shortSince < 0) shortSince = nowMs;
                    if (nowMs - shortSince >= SHORT_MS) pullShort = true;
                } else shortSince = -1;
            } else if (inPull) {
                inPull = false;
                pulls++;
                if (pullShort) shortPulls++;
            }
            if (bankGap != null) bank = bankGap;
            if (camGap != null) cam = camGap;
        }

        /** The summary, or null when no drive started or it was too short to keep. */
        public DriveReport finish() {
            if (startMono < 0) return null;
            double minutes = (last - startMono) / 60000.0;
            if (!worthKeeping(minutes, miles)) return null;
            return new DriveReport(startWall, startCoolant, startOil, coolantWarm, oilWarm, trimN == 0 ? Double.NaN : trimSum / trimN,
                    pulls + (inPull ? 1 : 0), shortPulls + (inPull && pullShort ? 1 : 0), peak, bank, cam, miles, minutes);
        }
    }
}
