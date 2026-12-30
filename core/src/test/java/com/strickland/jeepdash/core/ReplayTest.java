package com.strickland.jeepdash.core;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.TimeZone;

public class ReplayTest {
    private static final String LOG = "time_ms,vehicle,rpm,coolant,load,\n0,Jeep,765.875,190.4,,\n1000,Jeep,632.0,,,\n"
            + "9000,Jeep,0.0,190.4,,\n10000,Jeep,700.0,190";

    public static void emptyCellsAndGapsStayMissing() throws IOException {
        Replay r = Replay.parse(new StringReader(LOG));
        LiveValues v = new LiveValues();
        r.fill(v, r.rowAt(500), 100);
        T.eq(765.875, v.get("rpm", 100), "the row's value");
        T.eq(null, v.get("load", 100), "never read stays missing");
        r.fill(v, r.rowAt(1500), 200);
        T.eq(null, v.get("coolant", 200), "not carried over from the row before");
        T.eq(632.0, v.get("rpm", 1_000_000), "stays while paused");
        T.eq(-1, r.rowAt(5000), "gap in the log");
        r.fill(v, -1, 300);
        T.eq(null, v.get("rpm", 300), "nothing in a gap");
        T.eq(10000L, r.lengthMs(), "length");
    }

    public static void captureColumnsAndComments() throws IOException {
        Replay r = Replay.parse(new StringReader("# trigger=mark\n# vehicle=Jeep\ntime_ms,rel_s,vehicle,rpm\n3383607,-30.0,Jeep,1212.5\n3383720,-29.9,Jeep,\n"));
        LiveValues v = new LiveValues();
        r.fill(v, r.rowAt(0), 5);
        T.eq(1212.5, v.get("rpm", 5), "starts at zero");
        T.eq(113L, r.lengthMs(), "length from the first row");
    }

    public static void momentsOfADrive() throws IOException {
        T.eq(9000L, Replay.parse(new StringReader(LOG)).engineStops().get(0).atMs, "engine stopped");
        TimeZone tz = TimeZone.getTimeZone("America/New_York");
        String key = Replay.driveKey("Jeep Sun Dec 27 2.11pm, 47 min drive.csv");
        T.eq("Jeep Sun Dec 27 2.11pm", key, "drive key");
        T.ok(Replay.isCodesFile("Jeep codes-20261227-1411.csv", key, tz), "its codes file");
        T.ok(!Replay.isCodesFile("Jeep codes-20261227-1502.csv", key, tz), "another drive's");
        Replay.Moment c = Replay.capture("Jeep Sun Dec 27 2.11pm, end misfire P0300 2.58pm.csv", key);
        T.eq(46 * 60000L, c.atMs, "a minute before 2.58");
        T.eq("Capture: misfire P0300 (about)", c.label, "label");
        T.eq(null, Replay.capture("Jeep Sun Dec 27 2.11pm, 47 min drive.csv", key), "the drive itself");
        List<Replay.Moment> reads = Replay.codeReads("read_time,log_time_s,a,b,reads,count,codes,new_since_previous_read\n"
                + "2026-12-27 14:11:30,11.7,x,1,3,2,P0300 P0301,\n");
        T.eq(11700L, reads.get(0).atMs, "time into the log");
        T.eq("Codes read: P0300 P0301", reads.get(0).label, "codes");
    }
}
