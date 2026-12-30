package com.strickland.jeepdash.core;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Trans temp and governor pressure for the drive log (TransLog): when they are read, what they cost, blank when unanswered. */
public class TransLogTest {

    /** What a dash with the usual gauges reads while driving. */
    static final List<String> DASH = Arrays.asList("rpm", "speed", "throttle", "map_kpa", "spark", "coolant", "iat", "batt_v",
            "ltft", "stft", LearnedTrim.CELL, "inj_ms");
    /** Cost of one exchange with its speed change: measured for a live read, and taken a little higher for a slow-speed one. */
    static final long FAST_MS = PollRunner.SCI_READ_MS, SLOW_MS = 350, SILENT_MS = 1100;

    static PollRunnerTest.Rig rig(boolean log, int rpm, boolean answers) {
        List<String> ids = new ArrayList<>(DASH);
        if (log) ids.add(TransLog.WANTED);
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real(ids.toArray(new String[0]));
        r.car.rpmRaw = rpm * 8;
        if (answers) {
            r.car.extra.put(TransLog.FRAME_TEMP, "14 25 8c");
            r.car.extra.put(GovPressure.FRAME_TARGET, "14 53 ca");
            r.car.extra.put(GovPressure.FRAME_ACTUAL, "14 54 78");
        } else for (String f : new String[]{TransLog.FRAME_TEMP, GovPressure.FRAME_TARGET, GovPressure.FRAME_ACTUAL}) r.car.extra.put(f, "00");
        return r;
    }

    /** Runs for this long; returns {rpm reads, longest wait between two rpm reads, log reads}. */
    static long[] drive(PollRunnerTest.Rig r, long ms) throws Exception {
        long end = r.now[0] + ms, last = -1, gap = 0, n = 0, extra = 0;
        while (r.now[0] < end) {
            int from = r.car.sent.size();
            PollScheduler.Kind k = r.runner.step();
            boolean ok = !"00".equals(r.car.extra.get(TransLog.FRAME_TEMP));
            r.now[0] += k == PollScheduler.Kind.READ_EXTRA ? (ok ? SLOW_MS : SILENT_MS) : FAST_MS;
            if (k == PollScheduler.Kind.READ_EXTRA) extra++;
            if (r.car.sent.subList(from, r.car.sent.size()).contains("61 04 00 03 f4 0a 0b 01")) {
                if (last >= 0) gap = Math.max(gap, r.now[0] - last);
                last = r.now[0];
                n++;
            }
        }
        return new long[]{n, gap, extra};
    }

    public static void onlyWantedWithTheEngineRunning() {
        Set<String> ids = new LinkedHashSet<>(Arrays.asList("coolant"));
        T.ok(!TransLog.withInputs(ids, false).contains(TransLog.WANTED), "engine off: nothing added");
        T.ok(TransLog.withInputs(ids, true).contains(TransLog.WANTED), "engine running: asked for");
        T.ok(!StallWatch.idSet().contains(TransLog.WANTED), "the hot stall watch reads only its own values");
        T.eq(null, Catalog.byId(TransLog.WANTED), "not a gauge and not a log column");
    }

    public static void valuesReachTheDriveLogRow() throws Exception {
        PollRunnerTest.Rig r = rig(true, 2000, true);
        List<String> cols = Arrays.asList(TransLog.TEMP, GovPressure.TARGET, GovPressure.ACTUAL);
        for (String c : cols) T.ok(Catalog.jeepAll().stream().anyMatch(p -> p.id.equals(c)), c + " is a drive log column");
        StringWriter w = new StringWriter();
        DriveLogWriter log = new DriveLogWriter(w, cols, Vehicle.JEEP);
        boolean temp = false, target = false, actual = false;
        for (int s = 0; s < 30; s++) {
            drive(r, 1000);
            log.row(r.now[0], r.values);
            temp |= r.values.get(TransLog.TEMP, r.now[0]) != null;
            target |= r.values.get(GovPressure.TARGET, r.now[0]) != null;
            actual |= r.values.get(GovPressure.ACTUAL, r.now[0]) != null;
        }
        T.ok(temp && target && actual, "all three were logged");
        T.ok(w.toString().contains("168.8,") && w.toString().contains(",120.0"), "76 C is 168.8 F, 120 counts: " + w);
        T.ok(r.values.get(GovPressure.ACTUAL, r.now[0] + 4000) == null, "a pressure is not carried on past 3 s");
    }

    public static void noAnswerLeavesThemBlankAndRests() throws Exception {
        PollRunnerTest.Rig r = rig(true, 2000, false);
        long[] d = drive(r, 60_000);
        for (String c : new String[]{TransLog.TEMP, GovPressure.TARGET, GovPressure.ACTUAL, GovPressure.ERROR})
            T.eq(null, r.values.get(c, r.now[0]), c + " stays blank");
        T.ok(d[2] <= 4, "three tries, then a rest: " + d[2]);
        T.ok(r.runner.vehicleAnswering(), "not taken for the key going off");
        T.ok(!TransLog.applyTemp(new byte[]{0x14, 0x25}, r.values, 0), "an echo without a value is no reading");
        T.ok(!TransLog.applyTemp(new byte[]{0x14, 0x26, 1}, r.values, 0), "another id's answer is no reading");
    }

    public static void theOtherReadingsKeepTheirPace() throws Exception {
        for (int rpm : new int[]{700, 2000}) {
            long[] was = drive(rig(false, rpm, true), 120_000), is = drive(rig(true, rpm, true), 120_000);
            System.out.println("  trans log cost at " + rpm + " rpm: rpm reads " + was[0] + " -> " + is[0] + " in 2 min, longest wait "
                    + was[1] + " -> " + is[1] + " ms, log reads " + is[2]);
            T.ok(is[0] >= was[0] * (rpm < 900 ? 0.95 : 0.85), "rpm keeps its pace at " + rpm);
            T.ok(is[1] <= was[1] + SLOW_MS, "never more than one read in between");
            T.ok(is[1] < LiveValues.STALE_MS, "rpm never goes missing");
        }
        PollRunnerTest.Rig idle = rig(true, 700, true);
        drive(idle, 60_000);
        T.ok(!idle.car.sent.contains(GovPressure.FRAME_ACTUAL) && idle.car.sent.contains(TransLog.FRAME_TEMP), "near idle only the temperature");
    }

    public static void crankingAndGaugesOnScreenComeFirst() throws Exception {
        PollRunnerTest.Rig r = rig(true, 2000, true);
        r.runner.setCranking(true);
        drive(r, 10_000);
        T.ok(!r.car.sent.contains(GovPressure.FRAME_ACTUAL) && !r.car.sent.contains(TransLog.FRAME_TEMP), "nothing extra while cranking");
        List<String> ids = new ArrayList<>(DASH);
        ids.addAll(Arrays.asList(TransLog.WANTED, GovPressure.PANEL, TransLog.TEMP));
        r = PollRunnerTest.Rig.real(ids.toArray(new String[0]));
        long[] d = drive(r, 60_000);
        T.ok(d[2] <= 60, "on screen the gauge's own once-a-second read is used, not both: " + d[2]);
    }
}
