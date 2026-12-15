package com.strickland.jeepdash.core;

import java.util.Arrays;
import java.util.List;

public class CodeSnapshotsTest {
    private static CodeSnapshots.Sample s(long ms, double rpm, double coolant) {
        double[] v = new double[CodeSnapshots.IDS.length];
        Arrays.fill(v, Double.NaN);
        v[CodeSnapshots.RPM] = rpm;
        v[CodeSnapshots.COOLANT] = coolant;
        return new CodeSnapshots.Sample(ms, v);
    }

    public static void ringKeepsAMinuteAtOneHertzAndSkipsEmpty() {
        CodeSnapshots.Ring r = new CodeSnapshots.Ring();
        for (int i = 0; i < 100; i++) r.add(s(i * 1000L, 800 + i, 190));
        T.eq(CodeSnapshots.WINDOW_S, r.size(), "capped at 60");
        T.ok(!r.add(s(99_100, 1, 1)), "too soon is skipped");
        T.ok(!r.add(s(200_000, Double.NaN, Double.NaN)), "empty sample is not kept");
        List<CodeSnapshots.Sample> w = r.before(99_000, 10_000);
        T.eq(11, w.size(), "ten seconds before, inclusive");
        T.eq(899.0, w.get(w.size() - 1).v[CodeSnapshots.RPM], "newest last");
    }

    public static void logRoundTripsKeepsTwentyAndNaNStaysNaN() {
        CodeSnapshots.Log log = new CodeSnapshots.Log();
        for (int i = 0; i < 25; i++) log.add(new CodeSnapshots.Snap(i, 1000L + i, s(1000L + i, 750, 195), Arrays.asList(s(i, 700, Double.NaN))));
        T.eq(20, log.size(), "bounded");
        T.ok(log.latest(0) == null && log.latest(24) != null, "oldest dropped");
        CodeSnapshots.Log back = CodeSnapshots.Log.parse(log.toText());
        T.eq(log.toText(), back.toText(), "round trip");
        CodeSnapshots.Snap x = back.latest(24);
        T.eq(750.0, x.value(CodeSnapshots.RPM), "rpm");
        T.ok(Double.isNaN(x.value(CodeSnapshots.LTFT)), "no long trim reading stays NaN");
        T.ok(CodeSnapshots.Log.parse("junk").size() == 0 && CodeSnapshots.Log.parse(null).size() == 0, "bad text is empty");
        CodeSnapshots.Log damaged = CodeSnapshots.Log.parse("code-snapshots 1\nS,5,10\nA,10,x,1\nB,9,700.0,-,-,-,-,-,-,-\nnope\n");
        T.eq(1, damaged.size(), "damaged lines skipped");
        T.eq(1, damaged.latest(5).before.size(), "good row kept");
        log.add(new CodeSnapshots.Snap(99, 5, s(5, Double.NaN, Double.NaN), Arrays.<CodeSnapshots.Sample>asList()));
        T.ok(log.latest(99) == null, "a snapshot with no real value is not kept");
    }

    public static void newlySetOnlyListsCodesNotInThePreviousRead() {
        T.eq(Arrays.asList(5, 6), CodeSnapshots.newlySet(null, Arrays.asList(5, 6, 5)), "first read: all new");
        T.eq(Arrays.asList(6), CodeSnapshots.newlySet(Arrays.asList(5), Arrays.asList(5, 6)), "only the new one");
        T.eq(0, CodeSnapshots.newlySet(Arrays.asList(5), null).size(), "no answer: none");
    }

    public static void driveDeltaNeedsTwoDrivesAndUsesUpToFivePrevious() {
        T.ok(DriveDelta.warmUp(new double[]{4.0}) == null, "one drive: nothing");
        T.ok(DriveDelta.warmUp(new double[]{Double.NaN, 4.0}) == null, "latest has no figure");
        T.ok(DriveDelta.warmUp(new double[]{4.0, Double.NaN}) == null, "no earlier figure");
        T.eq("Warm-up faster by 0:20 vs the last drive", DriveDelta.warmUp(new double[]{4.0, 4.0 + 20 / 60.0}), "one earlier");
        T.eq("Warm-up slower by 1:00 vs the last 2 drives", DriveDelta.warmUp(new double[]{5.0, 4.0, Double.NaN, 4.0}), "NaN skipped");
        T.eq("Warm-up about the same vs the last 5 drives", DriveDelta.warmUp(new double[]{4, 4, 4, 4, 4, 4, 100}), "only five used");
    }

    public static void trimMapAndVoltsCompareWithEarlierDrives() {
        T.ok(DriveDelta.trim(new double[]{2.0}) == null, "one drive: nothing");
        T.ok(DriveDelta.trim(new double[]{Double.NaN, 2.0}) == null, "latest has no figure");
        T.ok(DriveDelta.idleMap(new double[]{34, Double.NaN}) == null, "no earlier figure");
        T.eq("about the same vs the last drive", DriveDelta.trim(new double[]{2.5, 3.0}), "within a point");
        T.eq("higher by 3.0 points vs the last 2 drives", DriveDelta.trim(new double[]{5.0, 2.0, Double.NaN, 2.0}), "trim up");
        T.eq("lower by 3 kPa vs the last drive", DriveDelta.idleMap(new double[]{31, 34}), "MAP down");
        T.eq("about the same vs the last drive", DriveDelta.idleMap(new double[]{35, 34}), "MAP within 2");
        T.eq("lower by 0.4 V vs the last 3 drives", DriveDelta.volts(new double[]{13.6, 14.0, 14.0, 14.0}), "volts down");
        T.eq("about the same vs the last 5 drives", DriveDelta.volts(new double[]{14, 14.1, 14, 14, 14, 14, 9}), "only five used");
    }
}
