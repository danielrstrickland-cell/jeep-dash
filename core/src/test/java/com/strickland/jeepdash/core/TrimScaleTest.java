package com.strickland.jeepdash.core;

import java.io.IOException;
import java.io.StringReader;
import java.util.Arrays;
import java.util.List;

public final class TrimScaleTest {
    public static void everyOldReadingIsPutRightOnceAndNoRightOneIsTouched() {
        for (int c = -128; c <= 127; c++) {
            double right = c * 100 / 384.0;
            T.near(right, TrimScale.pct(c & 0xff), 1e-12, "count " + c);
            for (double old : new double[]{c * 0.196, (float) (c * 0.196), Double.parseDouble(String.format(java.util.Locale.US, "%.4f", c * 0.196))}) {
                T.near(right, TrimScale.reading(old), 1e-9, "old reading of count " + c);
                T.near(right, TrimScale.reading(TrimScale.reading(old)), 1e-9, "twice is the same as once, count " + c);
            }
            for (double ok : new double[]{right, (float) right, Double.parseDouble(String.format(java.util.Locale.US, "%.4f", right))})
                T.near(ok, TrimScale.reading(ok), 0, "a right reading stays, count " + c);
            if (c != 0) T.near((c * 100) / 128.0, TrimScale.reading((c * 100) / 128.0), 0, "a generic OBD reading stays, " + c);
        }
        T.ok(Double.isNaN(TrimScale.reading(Double.NaN)), "missing stays missing");
    }

    /** Three rows as Dan's Dec 2026 logs have them (ltft -11.76 and -9.016 are counts -60 and -46). */
    public static void oldLogsReplayAndMapOnTheRightScale() throws IOException {
        String log = "time_ms,vehicle,rpm,stft,ltft,gps_lat,gps_lon\n0,Jeep,700.0,1.568,-11.76,26.7,-80.1\n1000,Jeep,700.0,,-9.016,26.7001,-80.1\n";
        LiveValues v = new LiveValues();
        Replay r = Replay.parse(new StringReader(log));
        r.fill(v, 0, 0);
        T.near(-15.625, v.get("ltft", 0), 1e-9, "replayed long trim");
        T.near(8 * TrimScale.PCT, v.get("stft", 0), 1e-9, "replayed short trim");
        T.near(700, v.get("rpm", 0), 0, "nothing else moves");
        double[] map = DrivePositions.parse(log, Arrays.asList("stft", "rpm")).column("stft");
        T.near(8 * TrimScale.PCT, map[0], 1e-9, "map colour value");
        T.ok(Double.isNaN(map[1]), "an empty cell stays empty");
    }

    public static void storedDrivesConvertOnceAndCompare() {
        String old = "j,1700000000000,150.00,-,48.00,-9.00,12.00,13.25,0,3.00,12.00,10.40,1.20,199.00,2.00,Stock,-4.00,-,-,15.00,-\n"
                + "j,1600000000000,150.00,-,48.00,-,12.00,13.25,0,3.00,12.00\n";
        T.ok(TrimScale.oldText(old), "seen as old");
        List<JeepDriveReport> all = JeepDriveReport.parseAll(old);
        T.near(-9 * TrimScale.FIX, all.get(0).idleLtft, 1e-9, "idle long trim");
        T.near(2 * TrimScale.FIX, all.get(0).idleStft, 1e-9, "idle short trim");
        T.near(-4 * TrimScale.FIX, all.get(0).cruiseLtft, 1e-9, "cruise long trim");
        T.near(48, all.get(0).idleMap, 0, "MAP stays");
        T.near(15, all.get(0).mpg, 0, "mpg stays");
        T.ok(Double.isNaN(all.get(1).idleLtft), "no reading stays none");
        String now = all.get(0).line() + "\n" + all.get(1).line() + "\n";
        T.ok(!TrimScale.oldText(now), "written back as right");
        for (int i = 0; i < 3; i++) now = JeepDriveReport.parseAll(now).get(0).line() + "\n";
        T.near(-11.96, JeepDriveReport.parse(now.trim()).idleLtft, 0.001, "read and written again: the same");
        // a new drive on top of an old list: both on the right scale, each converted once
        JeepDriveReport fresh = new JeepDriveReport(1800000000000L, 90, 8, 49, -12, 15, 13.8, 0, 12, 25);
        List<JeepDriveReport> mixed = JeepDriveReport.parseAll(JeepDriveReport.add(old, fresh));
        T.near(-12, mixed.get(0).idleLtft, 0, "the new drive as measured");
        T.near(-11.96, mixed.get(1).idleLtft, 0.001, "the old one converted");
        T.near(-5.31, JeepDriveReport.parseAll(TuneCompare.add(TuneCompare.add("", all.get(0)), all.get(1))).get(0).cruiseLtft, 0.001, "tune list");
    }

    public static void trimMapNormalsAndSnapshotsConvertOnce() {
        String cells = "7,120,-9.016,-8.500\n";
        T.ok(TrimScale.oldText(cells), "old map");
        LearnedTrim t = LearnedTrim.parse(cells);
        T.near(-8.5 * TrimScale.FIX, t.cell(7).mean, 1e-9, "map average");
        T.ok(!TrimScale.oldText(t.serialize()), "map written back as right");
        T.near(t.cell(7).mean, LearnedTrim.parse(LearnedTrim.parse(t.serialize()).serialize()).cell(7).mean, 0.001, "map read again: the same");
        T.eq("", new LearnedTrim().serialize(), "an empty map");

        String normals = "normal-readings 1 " + Vehicle.JEEP.id + "\nlearned true\nfirst 1\nnormal ltft -9.0 1.0 5\nnormal map_kpa 48.0 1.0 5\n"
                + "drive 10 40000 ltft=-10.0 map_kpa=49.0\n";
        T.ok(TrimScale.oldText(normals), "old normals");
        String once = NormalReadings.restore(normals, Vehicle.JEEP).save(), twice = NormalReadings.restore(once, Vehicle.JEEP).save();
        T.ok(!TrimScale.oldText(once), "normals written back as right");
        T.eq(once, twice, "normals read again: the same");
        for (NormalReadings.Row r : NormalReadings.restore(once, Vehicle.JEEP).rows()) {
            if (r.watch.id.equals("ltft")) {
                T.near(-9 * TrimScale.FIX, r.median, 1e-9, "normal");
                T.near(-10 * TrimScale.FIX, r.latest, 1e-9, "drive");
                T.ok(r.status == NormalReadings.Status.NORMAL, "the change of scale raises no alert");
            }
            if (r.watch.id.equals("map_kpa")) T.near(48, r.median, 0, "MAP stays");
        }
        String truck = "normal-readings 1 " + Vehicle.SILVERADO.id + "\nlearned true\nfirst 1\nnormal ltft_b1 3.0 1.0 5\ndrive 10 40000 ltft_b1=3.0\n";
        T.ok(!TrimScale.oldText(truck), "the truck's trims were never wrong");
        T.eq(truck, NormalReadings.restore(truck, Vehicle.SILVERADO).save(), "and are not touched");

        String snap = "code-snapshots 1\nS,300,10\nA,10,700.0,190.0,0.0,-11.8,48.0,13.5,0.0,0.1\n";
        CodeSnapshots.Log l = CodeSnapshots.Log.parse(snap);
        T.near(-11.8 * TrimScale.FIX, l.latest(300).value(CodeSnapshots.LTFT), 1e-9, "snapshot");
        T.ok(TrimScale.oldText(snap) && !TrimScale.oldText(l.toText()), "snapshot written back as right");
        T.near(-15.7, CodeSnapshots.Log.parse(l.toText()).latest(300).value(CodeSnapshots.LTFT), 1e-9, "snapshot read again: the same");
        T.ok(!TrimScale.oldText(null) && !TrimScale.oldText(""), "nothing stored");
    }
}
