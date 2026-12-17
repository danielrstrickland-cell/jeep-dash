package com.strickland.jeepdash.core;

import java.util.List;

/** Before and after a flash: labels, storage, and what counts as a real difference. Figures here are made up to exercise the rules only. */
public class TuneCompareTest {
    static JeepDriveReport drive(long at, String tune, double idleLtft, double cruiseLtft, double zs, double mpg, int stalls) {
        return new JeepDriveReport(at, 90, 8, 49, idleLtft, 15, 13.8, stalls, 12, 25, Double.NaN, Double.NaN, 195, -2,
                tune, cruiseLtft, zs, Double.NaN, mpg, Double.NaN);
    }

    public static void aDriveKeepsItsTuneAndExtrasThroughStorage() {
        JeepDriveReport r = drive(1000, "Tune 1", -4.5, 0.5, 9.8, 14.2, 0);
        JeepDriveReport b = JeepDriveReport.parse(r.line());
        T.ok(b != null, "parses");
        T.eq("Tune 1", b.tune, "label");
        T.near(9.8, b.zeroSixty, 1e-9, "0-60");
        T.near(14.2, b.mpg, 1e-9, "mpg");
        T.ok(Double.isNaN(b.maxPulled) && Double.isNaN(b.quarter), "a figure not measured stays not measured");
        JeepDriveReport old = JeepDriveReport.parse("j,1,90.00,8.00,49.00,-8.00,15.00,13.80,0,12.00,25.00");
        T.ok(old != null && old.tune.isEmpty() && Double.isNaN(old.cruiseLtft), "an old line still reads, with no tune");
    }

    public static void labelsAreCleaned() {
        T.eq("a b", TuneCompare.clean("  a,\n b  "), "commas and line breaks");
        T.eq(20, TuneCompare.clean("12345678901234567890xyz").length(), "length");
    }

    public static void theTuneStoreKeepsTenPerLabelAndSkipsUnlabelled() {
        String s = "";
        for (int i = 0; i < 14; i++) s = TuneCompare.add(s, drive(1000 + i, "Stock", -9, 0, Double.NaN, 14, 0));
        s = TuneCompare.add(s, drive(5000, "", -9, 0, Double.NaN, 14, 0));
        s = TuneCompare.add(s, drive(6000, "Tune 1", -2, 0, Double.NaN, 15, 0));
        List<JeepDriveReport> all = JeepDriveReport.parseAll(s);
        T.eq(11, all.size(), "ten Stock and one Tune 1");
        T.eq(s, TuneCompare.add(s, drive(6000, "Tune 1", -2, 0, Double.NaN, 15, 0)), "the same drive is not added twice");
    }

    private static List<JeepDriveReport> two(int stock, int tune, double zsStock, double zsTune) {
        java.util.ArrayList<JeepDriveReport> l = new java.util.ArrayList<>();
        for (int i = 0; i < tune; i++) l.add(0, drive(2000 + i, "Tune 1", -3, 0, zsTune, 15, 0));
        for (int i = 0; i < stock; i++) l.add(drive(1000 + i, "Stock", -10, -1, zsStock, 14, 0));
        return l;
    }

    public static void aClearTrimGainIsCalledBetter() {
        List<JeepDriveReport> l = two(3, 3, 9.9, 9.8);
        List<TuneCompare.Group> g = TuneCompare.groups(l);
        List<TuneCompare.Line> lines = TuneCompare.compare(TuneCompare.find(g, "stock"), TuneCompare.find(g, "Tune 1"));
        TuneCompare.Line trim = null, zs = null, mpg = null;
        for (TuneCompare.Line x : lines) {
            if (x.fig == TuneCompare.Fig.IDLE_LTFT) trim = x;
            if (x.fig == TuneCompare.Fig.ZERO_SIXTY) zs = x;
            if (x.fig == TuneCompare.Fig.MPG) mpg = x;
        }
        T.ok(trim != null && trim.verdict == 1, "-10 to -3 is closer to zero: better");
        T.ok(zs != null && zs.verdict == 0 && zs.text.contains("too close"), "0.1 s on a 0-60 is inside the timer's noise");
        T.ok(mpg != null && mpg.verdict == 1, "14 to 15 mpg is better");
    }

    public static void aTimedRunNeedsThreeRunsAndARealGap() {
        List<TuneCompare.Group> g = TuneCompare.groups(two(2, 2, 10.5, 9.5));
        for (TuneCompare.Line x : TuneCompare.compare(TuneCompare.find(g, "Stock"), TuneCompare.find(g, "Tune 1")))
            if (x.fig == TuneCompare.Fig.ZERO_SIXTY) T.ok(x.verdict == 0 && x.text.startsWith("needs 1 more run"), "two runs is not enough: " + x.text);
        g = TuneCompare.groups(two(3, 3, 10.5, 9.5));
        for (TuneCompare.Line x : TuneCompare.compare(TuneCompare.find(g, "Stock"), TuneCompare.find(g, "Tune 1")))
            if (x.fig == TuneCompare.Fig.ZERO_SIXTY) T.ok(x.verdict == 1, "a second faster over three runs: " + x.text);
    }

    public static void aFigureNeitherSideMeasuredIsLeftOutAndOneSidedIsSaid() {
        List<TuneCompare.Group> g = TuneCompare.groups(two(3, 3, Double.NaN, Double.NaN));
        for (TuneCompare.Line x : TuneCompare.compare(TuneCompare.find(g, "Stock"), TuneCompare.find(g, "Tune 1")))
            T.ok(x.fig != TuneCompare.Fig.ZERO_SIXTY && x.fig != TuneCompare.Fig.QUARTER, "no 0-60 or quarter line without a run");
        g = TuneCompare.groups(two(3, 3, 10.0, Double.NaN));
        for (TuneCompare.Line x : TuneCompare.compare(TuneCompare.find(g, "Stock"), TuneCompare.find(g, "Tune 1")))
            if (x.fig == TuneCompare.Fig.ZERO_SIXTY) T.eq("not on both sides yet", x.text, "one-sided");
    }

    public static void theHeadlineCountsBetterAndWorse() {
        String h = TuneCompare.headline(two(3, 3, 9.9, 9.8), "Tune 1", "Stock");
        T.ok(h != null && h.startsWith("Tune 1 vs Stock: "), h);
        T.ok(TuneCompare.headline(two(3, 0, 9.9, 9.8), "Tune 1", "Stock") == null, "no tune drives yet");
    }
}
