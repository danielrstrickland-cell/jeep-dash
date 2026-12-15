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

    public static void aPowerRunHeaderCarriesItsSpeedRange() {
        PowerRun.Result r = PowerRun.Result.parse("1|4180|20|60|150.3|45.2|3100|120.4|7.31|140.0|0.5|0");
        RunFigure f = RunFigure.parse(CenterLogs.Kind.POWER, r.csv(Vehicle.JEEP));      // whole file: only the first line counts
        T.eq("20-60 mph", f.label, "the range");
        T.eq("7.3 s", f.big, "the time");
    }

    public static void anOldPowerRunHeaderStillParsesWithoutARange() {
        RunFigure f = RunFigure.parse(CenterLogs.Kind.POWER, "# power run: mass 4180 lb, peak 150.3 whp at 45.2 mph, avg 120.4 whp, 7.31 s, aero off");
        T.ok(f != null && f.label == null, "old header: time only");
        T.eq("7.3 s", f.big, "time");
    }

    public static void aBrakeTestShowsItsStartSpeed() {
        RunFigure f = RunFigure.parse(CenterLogs.Kind.BRAKE, "# brake test: from 61.3 mph, peak 0.812 g, avg 0.640 g (accelerometer), avg 0.600 g (speed), 168.4 ft, 4.20 s");
        T.eq("from 61 mph", f.label, "start speed");
    }

    public static void aTrailLogCarriesMilesAndDuration() {
        TrailLog t = new TrailLog();
        t.fix(1_000_000L, 28.0, -81.0, Double.NaN, 5, 10, Double.NaN, Double.NaN);
        t.fix(1_000_000L + 2_520_000L, 28.05, -81.0, Double.NaN, 5, 10, Double.NaN, Double.NaN);
        String gpx = t.gpx(Vehicle.JEEP, "trail-x");
        T.ok(gpx != null && gpx.contains("duration_s=2520"), "duration written: " + gpx);
        RunFigure f = RunFigure.parse(CenterLogs.Kind.TRAIL, gpx.substring(0, Math.min(1500, gpx.length())));
        T.ok(f != null, "parsed");
        T.eq("42 min", f.small, "duration");
        T.ok(f.big.endsWith(" mi"), "miles: " + f.big);
        T.eq("3.5 mi", RunFigure.parse(CenterLogs.Kind.TRAIL, "<desc>vehicle=Jeep; distance_m=5632; duration_s=4000; x").big, "metres to miles");
        T.eq("1 h 07 min", RunFigure.parse(CenterLogs.Kind.TRAIL, "distance_m=5632; duration_s=4000").small, "long duration");
    }

    public static void anOldTrailLogGivesNothing() {
        T.ok(RunFigure.parse(CenterLogs.Kind.TRAIL, "<?xml version=\"1.0\"?><gpx><metadata><desc>vehicle=Jeep; grade is smoothed</desc>") == null, "no figures: date and size");
    }
}
