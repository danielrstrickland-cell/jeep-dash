package com.strickland.jeepdash.core;

public final class DriveWatchTest {
    private static DriveWatch.Snapshot idle() {
        DriveWatch.Snapshot s = new DriveWatch.Snapshot();
        s.rpm = 705.0; s.speed = 0.0; s.throttle = 14.0; s.mapKpa = 48.0; s.spark = 12.0; s.stft = 1.0; s.ltft = -12.0;
        s.coolant = 192.0; s.trans = 160.0; s.volts = 13.6;
        return s;
    }

    private static void run(DriveWatch w, DriveWatch.Snapshot s, long from, long to) { for (long t = from; t <= to; t += 1000) w.update(s, t); }

    public static void theFiveNineAtWarmIdleIsAllInRange() {
        DriveWatch w = new DriveWatch();
        run(w, idle(), 0, 10_000);
        T.eq(DriveWatch.Level.OK, w.overall(), "overall");
        T.eq("In range", w.banner(), "banner");
        for (DriveWatch.Row r : w.rows()) T.eq(DriveWatch.Level.OK, r.level, r.id);
    }

    public static void leanTrimAtIdleWarnsOnlyAfterItHolds() {
        DriveWatch w = new DriveWatch();
        DriveWatch.Snapshot s = idle(); s.ltft = 10.0;     // +11 total at idle: past the 5.9's +3
        w.update(s, 0); w.update(s, 1000);
        T.eq(DriveWatch.Level.OK, w.row("trim").level, "not yet");
        run(w, s, 2000, 4000);
        T.eq(DriveWatch.Level.WARN, w.row("trim").level, "held 3 s");
        s.ltft = 20.0;
        run(w, s, 5000, 7000);
        T.eq(DriveWatch.Level.ALERT, w.row("trim").level, "alert");
        T.ok(w.banner().startsWith("Fuel trim: lean"), w.banner());
    }

    public static void aWarningStaysUpAfterItClears() {
        DriveWatch w = new DriveWatch();
        DriveWatch.Snapshot s = idle(); s.coolant = 214.0;
        run(w, s, 0, 6000);
        T.eq(DriveWatch.Level.WARN, w.row("coolant").level, "warn");
        s.coolant = 200.0;
        w.update(s, 9000);
        T.eq(DriveWatch.Level.WARN, w.row("coolant").level, "still up 3 s after");
        w.update(s, 20_000);
        T.eq(DriveWatch.Level.OK, w.row("coolant").level, "gone after 10 s");
        T.ok(w.row("coolant").worst.contains("214"), w.row("coolant").worst);
    }

    public static void aMissingReadingIsShownAsMissingNeverTheOldNumber() {
        DriveWatch w = new DriveWatch();
        DriveWatch.Snapshot s = idle(); s.trans = null;
        run(w, s, 0, 5000);
        T.eq(DriveWatch.Level.NO_DATA, w.row("trans").level, "trans");
        T.eq("No reading", w.row("trans").value, "value");
        T.eq(DriveWatch.Level.OK, w.row("coolant").level, "others unaffected");
        DriveWatch.Snapshot none = new DriveWatch.Snapshot();
        w.update(none, 6000);
        T.eq("No engine data", w.banner(), "no rpm");
    }

    public static void timingIsOnlyJudgedUnderLoad() {
        DriveWatch w = new DriveWatch();
        DriveWatch.Snapshot s = idle(); s.mapKpa = 50.0; s.spark = 40.0;     // the 5.9 does this at cruise
        run(w, s, 0, 6000);
        T.eq(DriveWatch.Level.OK, w.row("spark").level, "cruise 40");
        s.mapKpa = 92.0; s.speed = 40.0;
        run(w, s, 7000, 11_000);
        T.eq(DriveWatch.Level.ALERT, w.row("spark").level, "40 degrees at 92 kPa held");
    }

    public static void idleIsOnlyJudgedWhenStoppedAndWarm() {
        DriveWatch w = new DriveWatch();
        DriveWatch.Snapshot s = idle(); s.rpm = 430.0;
        run(w, s, 0, 4000);
        T.eq(DriveWatch.Level.ALERT, w.row("idle").level, "near stall");
        s.speed = 30.0;
        DriveWatch w2 = new DriveWatch();
        run(w2, s, 0, 4000);
        T.eq(DriveWatch.Level.OK, w2.row("idle").level, "moving, not judged");
        T.eq("Driving", w2.row("idle").value, "moving value");
    }
}
