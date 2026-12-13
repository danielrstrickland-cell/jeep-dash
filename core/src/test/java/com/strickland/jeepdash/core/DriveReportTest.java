package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;

public class DriveReportTest {
    private static DriveReport r(long t, double bank) {
        return new DriveReport(t, 41, 45, 6.2, 11.7, 3.1, 6, 1, 8.9, bank, 1.5, 12.3, 25);
    }

    public static void aSummaryRoundTripsThroughItsStoredLine() {
        DriveReport a = r(1000, 2);
        DriveReport b = DriveReport.parse(a.line());
        T.ok(b != null, "parses");
        T.eq(a.line(), b.line(), "same line back");
        DriveReport nan = new DriveReport(5, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, 0, 0, 0, Double.NaN, Double.NaN, 0, 4);
        T.ok(Double.isNaN(DriveReport.parse(nan.line()).bankGap), "missing figures stay missing");
        T.eq(null, DriveReport.parse("junk"), "junk is no drive");
    }

    public static void onlyTheLastTenDrivesAreKept() {
        String s = "";
        for (int i = 0; i < 13; i++) s = DriveReport.add(s, r(i, 2));
        List<DriveReport> all = DriveReport.parseAll(s);
        T.eq(10, all.size(), "ten");
        T.eq(12L, all.get(0).startMs, "newest first");
    }

    public static void theBankTrendSpeaksOnlyWhenItRisesOrIsHigh() {
        List<DriveReport> steady = new ArrayList<>();
        for (int i = 0; i < 8; i++) steady.add(r(i, 2));
        T.eq(null, DriveReport.bankTrend(steady), "steady is quiet");
        List<DriveReport> rising = new ArrayList<>();       // newest first
        double[] g = {4.8, 4.2, 3.1, 3.5, 2.8, 2.2, 3.0, 2.0, 2.5, 2.0};
        for (int i = 0; i < g.length; i++) rising.add(r(i, g[i]));
        T.ok(DriveReport.bankTrend(rising).contains("to 4.5 %"), "rising gets a notice");
        T.eq(null, DriveReport.bankTrend(rising.subList(0, 3)), "too few drives to say");
    }

    public static void theRecorderTimesTheWarmUpAndCountsBoostPulls() {
        DriveReport.Recorder rec = new DriveReport.Recorder();
        long t = 0;
        double coolant = 41;
        for (int i = 0; i < 6000; i++) {                    // ten minutes at ten ticks a second
            t = i * 100L;
            coolant = Math.min(190, 41 + i * 0.03);
            boolean pull = i > 3000 && i < 3040 || i > 4000 && i < 4040;
            rec.tick(1_000_000 + t, t, coolant, 100.0, 3000.0, 30.0, pull ? 4.0 : 0.0, pull ? 10.0 : 0.0, 1.0, 1.0, null, null);
        }
        DriveReport d = rec.finish();
        T.ok(d != null, "a drive");
        T.eq(2, d.pulls, "two pulls");
        T.eq(2, d.shortPulls, "both fell 6 psi short for more than 1.5 s");
        T.ok(d.coolantWarmMin > 7.5 && d.coolantWarmMin < 8, "coolant reached 180 F in about " + d.coolantWarmMin + " minutes");
        T.ok(d.coldStart(), "cold start");
        T.ok(Math.abs(d.coldTrim - 1.0) < 0.01, "cold trim");
        T.ok(d.miles > 4.9 && d.miles < 5.1, "5 miles in 10 minutes at 30 mph");
        T.eq(null, new DriveReport.Recorder().finish(), "no drive no report");
    }
}
