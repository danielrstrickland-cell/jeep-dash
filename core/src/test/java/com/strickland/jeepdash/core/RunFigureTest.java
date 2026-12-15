package com.strickland.jeepdash.core;


/** The Reports screen's per-run result, read from the first line of a saved power run or brake test. */
public class RunFigureTest {
    public static void aPowerRunHeaderGivesItsTime() {
        PowerRun.Result r = PowerRun.Result.parse("1|4180|20|60|150.3|45.2|3100|120.4|7.31|140.0|0.5|0");
        T.ok(r != null, "the saved line parses");
        String head = r.csv(Vehicle.JEEP).split("\n")[0];
        RunFigure f = RunFigure.parse(CenterLogs.Kind.POWER, head);
        T.ok(f != null, "parsed");
        T.eq("7.3 s", f.big, "the run time");
        T.eq("peak 150 whp at 45 mph", f.small, "the peak");
    }

    public static void aBrakeTestHeaderGivesItsDistance() {
        BrakeTest.Result r = BrakeTest.Result.parse("1|61.3|0.812|0.640|0.600|168.4|4.20");
        T.ok(r != null, "the saved line parses");
        RunFigure f = RunFigure.parse(CenterLogs.Kind.BRAKE, r.csv(Vehicle.JEEP).split("\n")[0]);
        T.ok(f != null, "parsed");
        T.eq("168 ft", f.big, "the distance");
        T.eq("0.81 g peak from 61 mph", f.small, "the peak and entry speed");
    }

    public static void nothingIsInventedWhenTheLineIsMissing() {
        T.ok(RunFigure.parse(CenterLogs.Kind.POWER, null) == null, "no line");
        T.ok(RunFigure.parse(CenterLogs.Kind.POWER, "time_s,vehicle,mph") == null, "not the header");
        T.ok(RunFigure.parse(CenterLogs.Kind.TRAIL, "# power run: mass 4180 lb, peak 1.0 whp at 2.0 mph, avg 1 whp, 7.31 s") == null, "wrong kind");
        T.ok(RunFigure.parse(CenterLogs.Kind.BRAKE, "# brake test: from x mph") == null, "damaged");
    }
}
