package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Before and after a flash: every drive is stamped with the tune label the driver set ({@link JeepDriveReport#tune}), the
 * drives of each label are kept apart from the ten-drive report list, and a tune is set against the baseline (Stock) one figure
 * at a time. Only real stored figures are compared. A figure a drive did not measure is left out (never filled in), a label
 * needs {@link #MIN_DRIVES} drives that measured it before it is judged, and a difference smaller than the figure's
 * noise reads as "about the same" (a 0-60 or quarter mile needs three runs and a gap over its timer's accuracy).
 * Reads only: nothing here talks to the car.
 */
public final class TuneCompare {
    private TuneCompare() { }

    public static final String STOCK = "Stock";
    /** Drives kept per label, labels kept, and the drives a figure needs on each side before it is judged. */
    public static final int KEEP_PER_TUNE = 10, KEEP_TUNES = 8, MIN_DRIVES = 2, MIN_RUNS = 3;
    public static final int MAX_LABEL = 20;

    /** A label as stored: trimmed, one line, no commas, at most {@link #MAX_LABEL} characters. */
    public static String clean(String label) {
        if (label == null) return "";
        String s = label.replace(',', ' ').replace('\n', ' ').replace('\r', ' ').trim().replaceAll("\\s+", " ");
        return s.length() > MAX_LABEL ? s.substring(0, MAX_LABEL).trim() : s;
    }

    // ---------------- storage ----------------

    /** The stored text after adding a drive: only drives with a label, newest first, {@link #KEEP_PER_TUNE} per label. */
    public static String add(String stored, JeepDriveReport r) {
        if (r == null || r.tune.isEmpty()) return stored == null ? "" : stored;
        List<JeepDriveReport> all = JeepDriveReport.parseAll(stored);
        for (JeepDriveReport x : all) if (x.startMs == r.startMs) return stored == null ? "" : stored;
        all.add(0, r);
        Map<String, Integer> seen = new LinkedHashMap<>();
        StringBuilder sb = new StringBuilder();
        for (JeepDriveReport x : all) {
            Integer n = seen.get(x.tune);
            if (n == null) {
                if (seen.size() >= KEEP_TUNES) continue;     // the label whose newest drive is oldest falls off
                n = 0;
            }
            if (n >= KEEP_PER_TUNE) continue;
            seen.put(x.tune, n + 1);
            sb.append(x.line()).append('\n');
        }
        return sb.toString();
    }

    // ---------------- the figures ----------------

    /** One compared figure: how it is read, how big a gap counts, and which way is better (0 = neither, 1 = higher, -1 = lower, 2 = nearer zero). */
    public enum Fig {
        IDLE_LTFT("Idle fuel trim", "%+.1f", " %", 1.0, 2, false),
        CRUISE_LTFT("Cruise fuel trim", "%+.1f", " %", 1.0, 2, false),
        IDLE_MAP("Idle MAP", "%.0f", " kPa", 2.0, 0, false),
        IDLE_STEADY("Idle steadiness", "%.0f", " rpm SD", 5.0, -1, false),
        ZERO_SIXTY("0-60", "%.2f", " s", 0.3, -1, true),
        QUARTER("Quarter mile", "%.2f", " s", 0.3, -1, true),
        PULLED("Most timing pulled", "%.1f", " deg", 1.5, -1, false),
        MPG("Fuel economy", "%.1f", " mpg", 0.5, 1, false),
        STALLS("Stalls per drive", "%.2f", "", 0.2, -1, false);

        public final String title, fmt, unit;
        public final double same;
        public final int better;
        /** A timed run: the group's best run is used, not the mean, and it needs {@link TuneCompare#MIN_RUNS} runs. */
        public final boolean run;

        Fig(String title, String fmt, String unit, double same, int better, boolean run) {
            this.title = title; this.fmt = fmt; this.unit = unit; this.same = same; this.better = better; this.run = run;
        }

        double of(JeepDriveReport r) {
            switch (this) {
                case IDLE_LTFT: return r.idleLtft;
                case CRUISE_LTFT: return r.cruiseLtft;
                case IDLE_MAP: return r.idleMap;
                case IDLE_STEADY: return r.idleRpmSd;
                case ZERO_SIXTY: return r.zeroSixty;
                case QUARTER: return r.quarter;
                case PULLED: return r.maxPulled;
                case MPG: return r.mpg;
                default: return r.stalls;
            }
        }
    }

    /** The drives of one label. */
    public static final class Group {
        public final String label;
        public final List<JeepDriveReport> drives = new ArrayList<>();
        Group(String label) { this.label = label; }

        /** Drives that measured the figure. */
        public int count(Fig f) {
            int n = 0;
            for (JeepDriveReport r : drives) if (!Double.isNaN(f.of(r))) n++;
            return n;
        }

        /** The mean (best, for a timed run) of the drives that measured it; NaN when none did. */
        public double value(Fig f) {
            double sum = 0, best = Double.NaN;
            int n = 0;
            for (JeepDriveReport r : drives) {
                double v = f.of(r);
                if (Double.isNaN(v)) continue;
                sum += v;
                n++;
                if (Double.isNaN(best) || v < best) best = v;
            }
            if (n == 0) return Double.NaN;
            return f.run ? best : sum / n;
        }
    }

    /** One line of the compare: the figure on each side, the difference and the call. */
    public static final class Line {
        public final Fig fig;
        public final String base, now, text;
        /** -1 worse, 0 about the same or not enough drives, 1 better. */
        public final int verdict;
        Line(Fig fig, String base, String now, String text, int verdict) {
            this.fig = fig; this.base = base; this.now = now; this.text = text; this.verdict = verdict;
        }
    }

    /** The groups of the stored drives, labels in order of their newest drive. */
    public static List<Group> groups(List<JeepDriveReport> newestFirst) {
        Map<String, Group> m = new LinkedHashMap<>();
        for (JeepDriveReport r : newestFirst) {
            if (r.tune.isEmpty()) continue;
            Group g = m.get(r.tune);
            if (g == null) { g = new Group(r.tune); m.put(r.tune, g); }
            g.drives.add(r);
        }
        return new ArrayList<>(m.values());
    }

    /** The group with this label (case ignored), or null. */
    public static Group find(List<Group> groups, String label) {
        for (Group g : groups) if (g.label.equalsIgnoreCase(label)) return g;
        return null;
    }

    private static String fmt(Fig f, double v) { return String.format(Locale.US, f.fmt, v) + f.unit; }

    /** {@code tune} set against {@code base}, one line per figure both sides have; figures neither side measured are left out. */
    public static List<Line> compare(Group base, Group tune) {
        List<Line> out = new ArrayList<>();
        for (Fig f : Fig.values()) {
            int nb = base.count(f), nt = tune.count(f);
            if (nb == 0 && nt == 0) continue;
            String b = nb == 0 ? "no reading" : fmt(f, base.value(f)), t = nt == 0 ? "no reading" : fmt(f, tune.value(f));
            int need = f.run ? MIN_RUNS : MIN_DRIVES;
            if (nb == 0 || nt == 0) { out.add(new Line(f, b, t, "not on both sides yet", 0)); continue; }
            if (nb < need || nt < need) {
                int more = Math.max(need - nb, need - nt);
                out.add(new Line(f, b, t, "needs " + more + " more " + (f.run ? "run" : "drive") + (more == 1 ? "" : "s"), 0));
                continue;
            }
            double vb = base.value(f), vt = tune.value(f);
            double gap = f.better == 2 ? Math.abs(vt) - Math.abs(vb) : vt - vb;
            if (Math.abs(gap) < f.same) { out.add(new Line(f, b, t, f.run ? "too close to call" : "about the same", 0)); continue; }
            int verdict;
            if (f.better == 0) verdict = 0;
            else if (f.better == 1) verdict = gap > 0 ? 1 : -1;
            else verdict = gap < 0 ? 1 : -1;
            String move = f.better == 2 ? (gap < 0 ? "closer to zero" : "further from zero") : String.format(Locale.US, "%+" + f.fmt.replace("%+", "").replace("%", ""), vt - vb) + f.unit.replace(" %", " pts");
            String word = verdict == 0 ? "changed" : verdict > 0 ? "better" : "worse";
            out.add(new Line(f, b, t, move + ", " + word, verdict));
        }
        return out;
    }

    /** One short sentence for the drive report: how the newest tune is doing against Stock. Null when there is nothing to compare. */
    public static String headline(List<JeepDriveReport> stored, String current, String baseline) {
        List<Group> gs = groups(stored);
        Group b = find(gs, baseline), t = find(gs, current);
        if (b == null || t == null || b == t) return null;
        int better = 0, worse = 0;
        for (Line l : compare(b, t)) { if (l.verdict > 0) better++; else if (l.verdict < 0) worse++; }
        if (better == 0 && worse == 0) return current + " vs " + baseline + ": nothing clear yet (" + t.drives.size() + (t.drives.size() == 1 ? " drive)" : " drives)");
        return current + " vs " + baseline + ": " + better + " better, " + worse + " worse";
    }
}
