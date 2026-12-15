package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * "Ways to save time", said only from his own data. Nothing at all until 5 commute trips ("Needs about a week of drives"); a
 * departure-time tip needs at least 3 trips on each side of it; a faster way is said as measured only when he has driven it on
 * at least 3 trips, otherwise it is plainly marked an estimate (and needs a bigger gain); the slowest stretch needs 3 timings.
 */
public final class CommuteTips {
    private CommuteTips() { }

    public static final int MIN_TRIPS = 5;
    public static final double MIN_GAIN_MIN = 1.0, MIN_GAIN_ESTIMATE_MIN = 1.5, MIN_SLOW_DELAY_S = 30;

    public enum Kind { NEEDS_DATA, DEPART, FASTER, SLOWEST }

    public static final class Tip {
        public final Kind kind;
        public final String text;
        public final double minutes;
        public final CommuteAlt.Way way;
        Tip(Kind k, String t, double m, CommuteAlt.Way w) { kind = k; text = t; minutes = m; way = w; }
    }

    public static List<Tip> tips(CommuteStats.Analysis a, List<CommuteAlt.Way> ways) {
        List<Tip> out = new ArrayList<>();
        if (a.tripCount() < MIN_TRIPS) {
            out.add(new Tip(Kind.NEEDS_DATA, "Needs about a week of drives: " + a.tripCount() + " of " + MIN_TRIPS + " commute trips so far.", 0, null));
            return out;
        }
        Tip d = departure(a);
        if (d != null) out.add(d);
        Tip m = null, e = null;
        if (ways != null) for (CommuteAlt.Way w : ways) {
            if (w.usual) continue;
            if (w.estimate) {
                if (w.savingMin >= MIN_GAIN_ESTIMATE_MIN && (e == null || w.savingMin > e.minutes)) e = faster(w);
            } else if (w.trips >= CommuteStats.MIN_N && w.savingMin >= MIN_GAIN_MIN && (m == null || w.savingMin > m.minutes)) {
                m = faster(w);
            }
        }
        if (m != null) out.add(m);
        if (e != null) out.add(e);
        Tip s = slowest(a);
        if (s != null) out.add(s);
        return out;
    }

    private static Tip faster(CommuteAlt.Way w) {
        String via = w.label.startsWith("Via ") ? w.label.substring(4) : w.label;
        String past = w.past.isEmpty() ? "" : " past " + w.past;
        String t;
        if (w.estimate)
            t = String.format(Locale.US, "Take %s%s: about %s min faster (estimate: %d%% of it from speed limits, none of your drives there).", via, past, CommuteStats.min1(w.savingMin), Math.round(w.estShare * 100));
        else
            t = String.format(Locale.US, "Take %s%s: %s min faster on your times (%d trips).", via, past, CommuteStats.min1(w.savingMin), w.trips);
        return new Tip(Kind.FASTER, t, w.savingMin, w);
    }

    /** Leave by a time: the cut that gives the biggest gain with at least 3 trips each side. */
    static Tip departure(CommuteStats.Analysis a) {
        java.util.TreeSet<Integer> buckets = new java.util.TreeSet<>();
        for (CommuteStats.TripRun r : a.runs) buckets.add(r.bucket(a.tz));
        double bestGain = 0;
        int bestCut = -1, bestE = 0, bestL = 0, bestMin = 0;
        for (int c : buckets) {
            List<Double> early = new ArrayList<>(), late = new ArrayList<>();
            for (CommuteStats.TripRun r : a.runs) (r.bucket(a.tz) < c ? early : late).add(r.minutes());
            if (early.size() < CommuteStats.MIN_N || late.size() < CommuteStats.MIN_N) continue;
            double gain = CommuteStats.median(late) - CommuteStats.median(early);
            int small = Math.min(early.size(), late.size());
            if (gain > bestGain + 0.05 || bestCut >= 0 && gain > bestGain - 0.05 && small > bestMin) {
                bestGain = Math.max(gain, bestGain);
                bestCut = c;
                bestE = early.size();
                bestL = late.size();
                bestMin = small;
            }
        }
        if (bestCut < 0 || bestGain < MIN_GAIN_MIN) return null;
        return new Tip(Kind.DEPART, String.format(Locale.US, "Leave by %s: your trips then took %s min less (%d vs %d trips).",
                CommuteStats.clockShort(bestCut), CommuteStats.min1(bestGain), bestE, bestL), bestGain, null);
    }

    /** The stretch on the usual way that loses the most time against its own best, with the quarter hour it is worst. */
    static Tip slowest(CommuteStats.Analysis a) {
        CommuteStats.StretchStat worst = null;
        for (int id : a.usual.ids) {
            CommuteStats.StretchStat s = a.stat(id);
            if (s == null || s.n() < CommuteStats.MIN_N || s.delayS() < MIN_SLOW_DELAY_S) continue;
            if (worst == null || s.delayS() > worst.delayS()) worst = s;
        }
        if (worst == null) return null;
        int wb = -1;
        double wm = 0;
        for (int b : worst.byBucket.keySet()) if (worst.nIn(b) >= CommuteStats.MIN_N && worst.medianIn(b) > wm) { wm = worst.medianIn(b); wb = b; }
        String when = wb >= 0 && wm - worst.bestS() >= MIN_SLOW_DELAY_S ? " between " + CommuteStats.clockShort(wb) + " and " + CommuteStats.clockShort(wb + CommuteStats.BUCKET_MIN) : "";
        double med = wb >= 0 && !when.isEmpty() ? wm : worst.medianS();
        return new Tip(Kind.SLOWEST, String.format(Locale.US, "Slowest stretch: %s, median %s min for %.1f mi%s.", worst.canon.label(), CommuteStats.min1(med / 60), worst.canon.lengthM / 1609.344, when),
                worst.delayS() / 60, null);
    }
}
