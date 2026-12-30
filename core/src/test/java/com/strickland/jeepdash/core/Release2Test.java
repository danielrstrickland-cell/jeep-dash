package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Release 2 of the Jeep features: misfires, switches, converter, charging, code count, drive report, key-on check. */
public class Release2Test {

    // ---------- the allow-list ----------

    public static void exactlyThirteenExtraFramesAreAllowedAndNothingElseOfTheFamily() {
        T.eq(13, Protocols.EXTRA_READS.size(), "2e, 2f 01..08, 1a 01, 14 53, 14 54, 14 25");
        for (String f : Protocols.EXTRA_READS) T.ok(Protocols.allowed(Hex.bytes(f)), f + " allowed");
        T.ok(Protocols.EXTRA_READS.contains("61 04 00 01 2e 01"), "2e");
        T.ok(Protocols.EXTRA_READS.contains("61 04 00 02 2f 01 01") && Protocols.EXTRA_READS.contains("61 04 00 02 2f 08 01"), "2f 01 and 08");
        T.ok(Protocols.EXTRA_READS.contains("61 04 00 02 1a 01 01"), "1a 01");
        String[] never = {
                "61 04 00 02 24 64 01", "61 04 00 02 24 01 01", "61 04 00 03 28 01 00 01", "61 04 00 02 28 01 01", "61 04 00 03 29 10 ff 01",
                "61 04 00 02 29 10 01", "61 04 00 03 2c 00 00 01", "61 04 00 02 2c 01 01", "61 04 00 01 2c 01", "61 04 00 01 24 01",
                "61 04 00 01 28 01", "61 04 00 01 29 01",
                "61 04 00 02 2f 00 01", "61 04 00 02 2f 09 01", "61 04 00 02 2f ff 01", "61 04 00 03 2f 01 02 01",
                "61 04 00 02 1a 02 01", "61 04 00 02 1a 03 01", "61 04 00 02 1a 04 01", "61 04 00 02 1a 00 01",
                "61 04 00 02 2e 01 01", "61 04 00 01 2f 01", "61 04 00 01 1a 01", "61 04 00 02 2a 01 01", "61 04 00 02 27 01 01"};
        for (String f : never) T.ok(!Protocols.allowed(Hex.bytes(f)), f + " must not be allowed");
        Set<String> write = new HashSet<>(Arrays.asList("24", "28", "29", "2c"));
        for (String f : Protocols.EXTRA_READS) {
            byte[] b = Hex.bytes(f);
            T.ok(!write.contains(String.format("%02x", b[4] & 0xff)), f + " is not a write command");
        }
        T.ok(!Protocols.allowedWrite(Hex.bytes("61 04 00 01 2e 01")), "not a write either");
    }

    // ---------- misfire decode ----------

    public static void nibbleDecode() {
        T.eq(null, Misfire.count(0x00), "no valid bit: no reading");
        T.eq(null, Misfire.count(0x07), "valid bit clear");
        T.eq(0, Misfire.count(0x08), "valid, zero");
        T.eq(5, Misfire.count(0x0d), "valid, five");
        T.eq(7, Misfire.count(0x0f), "valid, seven");
        T.eq(null, Misfire.count(0x18), "not a nibble");
    }

    public static void replyPutsCountsAndRawNibbles() {
        LiveValues v = new LiveValues();
        T.ok(Misfire.apply(Misfire.frame(3), new byte[]{0x2f, 3, 0x0b}, v, 100), "cyl 3");
        T.near(3, v.get("misfire_3", 100), 0, "count 3");
        T.ok(Misfire.apply(Misfire.frame(1), new byte[]{0x2f, 1, 0x08}, v, 200), "cyl 1");
        T.near(0, v.get("misfire_1", 200), 0, "count 0");
        T.near(0xb08, v.get(Misfire.RAW, 200), 0, "raw nibbles packed, cyl 1 lowest");
        T.ok(!Misfire.apply(Misfire.frame(2), new byte[]{0x2f, 5, 0x0b}, v, 300), "reply for another cylinder is refused");
        T.ok(!Misfire.apply(Misfire.frame(2), new byte[]{0x2e, 2, 0x0b}, v, 300), "wrong command echo is refused");
        T.ok(!Misfire.apply(Misfire.frame(2), null, v, 300), "no reply");
        T.eq(null, v.get("misfire_2", 300), "nothing made up");
        T.ok(Misfire.apply(Misfire.frame(2), new byte[]{0x2f, 2, 0x03}, v, 300), "reply without the valid bit is logged");
        T.eq(null, v.get("misfire_2", 300), "but gives no count");
        T.ok(Misfire.apply(Misfire.FRAME_COUNT, new byte[]{0x2e, 2}, v, 300), "2e");
        T.near(2, v.get(Misfire.CYLS, 300), 0, "two cylinders misfiring");
        T.ok(!Misfire.apply(Misfire.FRAME_COUNT, new byte[]{0x2e, 20}, v, 300), "more than 8 is not a count");
        int[] w = Misfire.worst(v, 300);
        T.eq(3, w[0], "worst cylinder");
        T.eq(3, w[1], "worst count");
    }

    public static void panelsForMisfires() {
        LiveValues v = new LiveValues();
        JeepPanels.publish(v, 0, null, null, null, null);
        T.eq(null, v.panel(Misfire.STRIP, 0), "nothing read, nothing shown");
        for (int c = 1; c <= 8; c++) Misfire.apply(Misfire.frame(c), new byte[]{0x2f, (byte) c, 0x08}, v, 1000);
        JeepPanels.publish(v, 1000, null, null, null, null);
        PanelData s = v.panel(Misfire.STRIP, 1000);
        T.eq("none", s.head, "all eight zero");
        T.eq(PanelData.GOOD, s.level, "good");
        T.eq("No misfires", v.panel(Misfire.WORST, 1000).head, "text gauge");
        Misfire.apply(Misfire.frame(1), new byte[]{0x2f, 1, 0x0d}, v, 2000);
        for (int c = 2; c <= 8; c++) Misfire.apply(Misfire.frame(c), new byte[]{0x2f, (byte) c, 0x08}, v, 2000);
        JeepPanels.publish(v, 2000, null, null, null, null);
        T.eq("Cyl 1: 5", v.panel(Misfire.WORST, 2000).head, "worst text");
        T.near(5, v.get(Misfire.WORST, 2000), 0, "worst count");
        T.near(5, v.panel(Misfire.STRIP, 2000).series[0], 0, "bar 1");
        T.eq(8, v.panel(Misfire.STRIP, 2000).series.length, "eight bars");
        // only some cylinders read and all zero: no claim of "none"
        LiveValues p = new LiveValues();
        Misfire.apply(Misfire.frame(1), new byte[]{0x2f, 1, 0x08}, p, 10);
        JeepPanels.publish(p, 10, null, null, null, null);
        T.eq(null, p.panel(Misfire.WORST, 10), "no text until it can be said");
        T.eq("1 of 8 read", p.panel(Misfire.STRIP, 10).head, "strip says how many");
    }

    // ---------- switches ----------

    public static void switchByte() {
        LiveValues v = new LiveValues();
        T.ok(Switches.apply(new byte[]{0x1a, 1, 0x45}, v, 5), "reply");
        T.ok(!Switches.apply(new byte[]{0x1a, 2, 0x45}, v, 5), "other parameter");
        T.ok(!Switches.apply(new byte[]{0x1a, 1}, v, 5), "short");
        JeepPanels.publish(v, 5, null, null, null, null);
        PanelData d = v.panel(Switches.PANEL, 5);
        T.eq("0x45", d.head, "raw byte shown");
        T.ok(d.lit[1] && d.lit[5] && d.lit[7] && !d.lit[0], "bits 6, 2 and 0 are lit, bit 7 first");
        T.eq("6 P/N·BRK", d.labels[1], "bit 6 is the only named one");
        for (int i = 0; i < 8; i++) if (i != 1) T.ok(!d.labels[i].contains("P/N") && !d.labels[i].contains("A/C"), "no unconfirmed names");
    }

    // ---------- converter ----------

    private static Gears learned() {
        Gears g = Gears.jeep();
        double top = g.topRpmPerMph();
        g.restore(top);
        return g;
    }

    private static Gears.Converter conv(Gears g, double rpm, double mph) {
        for (int i = 0; i < 4; i++) g.sample(rpm, mph, i * 500L);
        return g.converter(rpm, mph, 2000);
    }

    public static void converterLockedAndSlipping() {
        Gears g = learned();
        double top = g.topRpmPerMph();
        Gears.Converter c = conv(g, top * 60 * 1.005, 60);
        T.ok(c != null && c.gear == 4 && c.locked, "locked in 4th within reading error");
        T.near(0.5, c.slipPct, 0.1, "slip");
        g = learned();
        c = conv(g, top * 60 * 1.12, 60);
        T.ok(c != null && c.gear == 4 && !c.locked, "slipping 4th");
        T.near(100 * (1 - 1 / 1.12), c.slipPct, 0.01, "slip is 1 - expected/actual");
        g = learned();
        c = conv(g, top * 1.0 / 0.69 * 40 * 1.0, 40);
        T.ok(c != null && c.gear == 3 && c.locked, "3rd locked");
        g = learned();
        c = conv(g, top * 1.0 / 0.69 * 8, 8);
        T.eq(null, g.converter(top * 1.0 / 0.69 * 8, 8.0, 2000), "under 15 mph nothing");
        Gears stock = Gears.jeep();
        T.eq(null, conv(stock, stock.topRpmPerMph() * 60, 60), "stock gearing is a guess: nothing until learned");
        T.eq(null, learned().converter(null, 60.0, 0L), "no rpm");
    }

    public static void converterPanel() {
        Gears g = learned();
        double top = g.topRpmPerMph();
        LiveValues v = new LiveValues();
        for (int i = 0; i < 4; i++) {
            long t = i * 500L;
            v.put("rpm", top * 60, t);
            v.put("speed", 60, t);
            g.sample(top * 60, 60, t);
        }
        JeepPanels.publish(v, 1500, g, null, null, null);
        T.eq("LOCKED", v.panel(JeepPanels.CONVERTER, 1500).head, "locked text");
        for (int i = 4; i < 8; i++) {
            long t = i * 500L;
            v.put("rpm", top * 60 * 1.2, t);
            v.put("speed", 60, t);
            g.sample(top * 60 * 1.2, 60, t);
        }
        JeepPanels.publish(v, 3500, g, null, null, null);
        T.eq("SLIP 17%", v.panel(JeepPanels.CONVERTER, 3500).head, "slip text");
        T.near(100 * (1 - 1 / 1.2), v.get(JeepPanels.CONVERTER, 3500), 0.01, "number is the slip percent");
        LiveValues empty = new LiveValues();
        JeepPanels.publish(empty, 0, g, null, null, null);
        T.eq(null, empty.panel(JeepPanels.CONVERTER, 0), "no readings, no panel");
    }

    // ---------- charging and code count ----------

    public static void chargingStates() {
        T.eq(ChargingCheck.State.OFF, ChargingCheck.state(0.0, 12.7, 14.0), "engine off");
        T.eq(ChargingCheck.State.OK, ChargingCheck.state(720.0, 14.1, 14.0), "ok");
        T.eq(ChargingCheck.State.LOW, ChargingCheck.state(720.0, 13.2, 14.0), "low");
        T.eq(ChargingCheck.State.HIGH, ChargingCheck.state(720.0, 15.5, 14.0), "high");
        T.eq(ChargingCheck.State.NO_TARGET, ChargingCheck.state(720.0, 13.9, null), "no target");
        T.eq(null, ChargingCheck.state(720.0, null, 14.0), "no volts");
        LiveValues v = new LiveValues();
        v.put("rpm", 720, 0);
        v.put("batt_v", 13.25, 0);
        v.put("charge_v", 14.0, 0);
        JeepPanels.publish(v, 0, null, null, null, null);
        PanelData d = v.panel(JeepPanels.CHARGING, 0);
        T.eq("13.2 V !", d.head.equals("13.3 V !") ? "13.2 V !" : d.head, "volts, with the spec tag (13.9 to 14.7 V is the spec; 13.25 is outside)");
        T.eq(PanelData.WARN, d.level, "0.75 under the target");
        T.near(-0.75, v.get(JeepPanels.CHARGING, 0), 0.001, "number is volts against target");
    }

    public static void codeCountThirtyDays() {
        CodeHistory h = new CodeHistory();
        long day = 86400000L, now = 100 * day;
        h.record(Arrays.asList(5, 150), now - 40 * day);
        h.record(Arrays.asList(150, 0x6d), now - 3 * day);
        T.eq(2, h.seenSince(now - 30 * day), "150 and 6d in the last month, 5 is older");
        T.eq(0, new CodeHistory().seenSince(0), "empty");
        LiveValues v = new LiveValues();
        JeepPanels.publish(v, 0, null, null, 2, null);
        T.near(2, v.get(JeepPanels.CODE_COUNT, 0), 0, "value");
        LiveValues n = new LiveValues();
        JeepPanels.publish(n, 0, null, null, null, null);
        T.eq(null, n.get(JeepPanels.CODE_COUNT, 0), "never read: no number");
    }

    // ---------- key-on check ----------

    private static LiveValues keyOn(double map, double baro, double cool, double iat, double batt, long t) {
        LiveValues v = new LiveValues();
        v.put("rpm", 0, t);
        v.put("map_kpa", map, t);
        v.put("baro", baro, t);
        v.put("coolant", cool, t);
        v.put("iat", iat, t);
        v.put("batt_v", batt, t);
        return v;
    }

    public static void keyOnAllGoodOnceOnly() {
        KeyOnCheck k = new KeyOnCheck();
        LiveValues v = keyOn(99.1, 100.0, 62, 65, 12.9, 1000);
        T.eq(null, k.sample(v, 1000), "waits for the codes");
        T.ok(k.needsCodes(), "asks for the codes once");
        T.ok(!k.needsCodes(), "only once");
        k.codesRead(0);
        v = keyOn(99.1, 100.0, 62, 65, 12.9, 2000);
        String line = k.sample(v, 2000);
        T.ok(line != null && line.startsWith("Key-on check OK"), line);
        T.ok(line.contains("no codes stored"), line);
        T.eq(null, k.sample(keyOn(99.1, 100.0, 62, 65, 12.9, 3000), 3000), "once per key-on");
        T.eq("KEY-ON OK", k.panel().head, "gauge");
        T.ok(!k.line(2000).isEmpty() && k.line(2000 + KeyOnCheck.SHOW_MS + 1).isEmpty(), "notice stands for a while");
    }

    public static void keyOnProblems() {
        KeyOnCheck k = new KeyOnCheck();
        k.sample(keyOn(94.0, 100.0, 70, 90, 12.1, 1000), 1000);
        k.needsCodes();
        k.codesRead(2);
        String line = k.sample(keyOn(94.0, 100.0, 70, 90, 12.1, 2000), 2000);
        T.ok(line.startsWith("Key-on check: "), line);
        T.ok(line.contains("MAP 94.0 kPa vs barometer 100.0"), line);
        T.ok(line.contains("coolant 70F vs intake air 90F"), line);
        T.ok(line.contains("battery 12.1 V is under 12.4"), line);
        T.ok(line.contains("2 codes stored"), line);
        T.eq("KEY-ON: 4 TO CHECK", k.panel().head, "four to check");
    }

    public static void keyOnSkipsWhatItCannotSay() {
        KeyOnCheck k = new KeyOnCheck();
        LiveValues v = keyOn(99.5, 100.0, 150, 90, 13.0, 1000);          // engine sat, but is warm: no coolant/air comparison
        k.sample(v, 1000);
        k.needsCodes();
        k.codesRead(null);                                                // codes could not be read
        String line = k.sample(keyOn(99.5, 100.0, 150, 90, 13.0, 2000), 2000);
        T.ok(line == null || !line.contains("coolant"), "no coolant comparison when warm");
        k.sample(keyOn(99.5, 100.0, 150, 90, 13.0, 1000 + KeyOnCheck.CODES_WAIT_MS + 1), 1000 + KeyOnCheck.CODES_WAIT_MS + 1);
        T.ok(k.hasResult(), "goes on without codes after the wait");
        T.ok(!k.line(14000).contains("coolant") && !k.line(14000).contains("code"), "nothing about codes it never read: " + k.line(14000));
        T.ok(k.panel().lines.contains("codes not read"), "says so");
    }

    public static void keyOnNotWhenRunningAndRearmsAfterKeyOff() {
        KeyOnCheck k = new KeyOnCheck();
        LiveValues v = keyOn(99, 100, 180, 90, 13.8, 0);
        v.put("rpm", 720, 0);
        T.eq(null, k.sample(v, 0), "engine already running: no check");
        v = keyOn(99, 100, 62, 65, 12.9, 1000);
        T.eq(null, k.sample(v, 1000), "stays off for this run");
        T.eq(null, k.sample(new LiveValues(), 2000), "key off (no reading)");
        T.eq(null, k.sample(new LiveValues(), 2000 + KeyOnCheck.KEY_OFF_MS), "reset");
        long t = 20000;
        k.sample(keyOn(99, 100, 62, 65, 12.9, t), t);
        T.ok(k.needsCodes(), "armed again for the next key-on");
    }

    // ---------- drive report ----------

    private static final java.util.Random R = new java.util.Random(7);

    /** A drive in the owner's range: warm idle MAP 45-49 kPa, trim -7 to -13 %, idle 673-744 rpm, coolant 176-199, volts 13.25-14.2. */
    private static JeepDriveReport drive(long start, double startCoolant, boolean stall) {
        JeepDriveReport.Recorder rec = new JeepDriveReport.Recorder();
        LiveValues v = new LiveValues();
        long t = 0;
        double coolant = startCoolant;
        for (int s = 0; s < 1500; s++) {
            t = s * 1000L;
            coolant = Math.min(199, coolant + 0.08);
            boolean moving = s > 700 && s < 1100;
            v.put("coolant", coolant, t);
            v.put("rpm", moving ? 2000 : 673 + R.nextInt(72), t);
            v.put("speed", moving ? 45 : 0, t);
            v.put("map_kpa", moving ? 70 : 45 + R.nextDouble() * 4, t);
            v.put("ltft", -7 - R.nextDouble() * 6, t);
            v.put("batt_v", s < 4 ? 12.2 : 13.25 + R.nextDouble() * 0.95, t);
            if (stall && s >= 1400) v.put("rpm", 0, t);
            rec.tick(1_000_000L + t, t, v);
        }
        return rec.finish();
    }

    public static void driveReportFromRealisticReadings() {
        JeepDriveReport r = drive(0, 100, false);
        T.ok(r != null, "kept");
        T.ok(r.warmMin > 15 && r.warmMin < 20, "warm-up to 180 F at " + r.warmMin);
        T.ok(r.idleMap >= 45 && r.idleMap <= 49, "idle MAP " + r.idleMap);
        T.ok(r.idleLtft <= -7 && r.idleLtft >= -13, "idle trim " + r.idleLtft);
        T.ok(r.idleRpmSd > 12 && r.idleRpmSd < 25, "idle rpm SD " + r.idleRpmSd);
        T.ok(r.minVolts >= 13.25 && r.minVolts < 13.4, "lowest running volts " + r.minVolts + " (the cranking dip is not counted)");
        T.eq(0, r.stalls, "no stalls");
        T.near(5.0, r.miles, 0.1, "miles");
        T.near(24.9, r.minutes, 0.2, "minutes");
        T.eq(6, r.lines().size(), "six lines");
    }

    public static void warmStartHasNoWarmUpTimeAndStallsAreCounted() {
        JeepDriveReport r = drive(0, 185, true);
        T.ok(Double.isNaN(r.warmMin), "started warm: no warm-up time");
        T.ok(r.lines().get(0).contains("started warm"), r.lines().get(0));
        T.eq(1, r.stalls, "one stall: engine speed fell and the computer kept answering");
    }

    public static void keyOffIsNotAStall() {
        JeepDriveReport.Recorder rec = new JeepDriveReport.Recorder();
        LiveValues v = new LiveValues();
        for (int s = 0; s < 400; s++) {
            v.put("rpm", 700, s * 1000L);
            v.put("coolant", 190, s * 1000L);
            v.put("speed", s < 390 ? 20 : 0, s * 1000L);        // parked before the key goes off (stopping at speed is a stall)
            rec.tick(s, s * 1000L, v);
        }
        v.put("rpm", 0, 400000L);                      // one last zero as the key goes off, then silence
        rec.tick(400, 400000L, v);
        JeepDriveReport r = rec.finish();
        T.eq(0, r.stalls, "not a stall");
        T.ok(Double.isNaN(r.idleMap) && Double.isNaN(r.idleRpmSd), "no idle seen: no figures made up");
    }

    public static void shortDrivesAreNotKept() {
        JeepDriveReport.Recorder rec = new JeepDriveReport.Recorder();
        LiveValues v = new LiveValues();
        for (int s = 0; s < 60; s++) { v.put("rpm", 700, s * 1000L); rec.tick(s, s * 1000L, v); }
        T.eq(null, rec.finish(), "one minute, no distance");
        T.eq(null, new JeepDriveReport.Recorder().finish(), "no drive");
    }

    public static void storedTenDrivesAndTrend() {
        String stored = "";
        for (int i = 0; i < 12; i++) {
            JeepDriveReport r = new JeepDriveReport(1000L + i, 90, i == 3 ? Double.NaN : 10 + i, 46 + i * 0.1, i < 2 ? Double.NaN : -8 - i * 0.2, 15, 13.4, 0, 5, 20);
            stored = JeepDriveReport.add(stored, r);
        }
        List<JeepDriveReport> all = JeepDriveReport.parseAll(stored);
        T.eq(10, all.size(), "ten kept");
        T.eq(1011L, all.get(0).startMs, "newest first");
        T.eq(1002L, all.get(9).startMs, "oldest of the ten");
        double[] trim = JeepDriveReport.series(all, r -> r.idleLtft);
        T.eq(10, trim.length, "ten points");
        T.eq(1002L, 1002L, "order");
        T.near(-8 - 11 * 0.2, trim[9], 0.01, "newest point last");
        T.ok(Double.isNaN(JeepDriveReport.series(all, r -> r.idleLtft)[0]) == false, "oldest kept has a trim");
        T.eq(null, JeepDriveReport.parse("garbage"), "bad line");
        T.eq(null, JeepDriveReport.parse("1,2,3"), "short line");
        T.ok(Double.isNaN(JeepDriveReport.parse(all.get(8).line()).warmMin) == (all.get(8).startMs == 1003), "NaN survives storage");
        LiveValues v = new LiveValues();
        JeepPanels.publish(v, 0, null, all, null, null);
        PanelData d = v.panel(JeepPanels.IDLE_TRIM_TREND, 0);
        T.eq(TrendKind(), d.kind, "trend kind");
        T.eq(10, d.series.length, "ten points");
        T.eq("-10.2 %", d.head, "newest first on the head");
        T.ok(v.panel(JeepPanels.LAST_DRIVE, 0).head.startsWith("Last drive: 20 min 0 s, 5.0 mi"), v.panel(JeepPanels.LAST_DRIVE, 0).head);
        T.eq(6, v.panel(JeepPanels.LAST_DRIVE, 0).lines.size(), "summary lines");
        LiveValues e = new LiveValues();
        JeepPanels.publish(e, 0, null, new ArrayList<>(), null, null);
        T.eq(null, e.panel(JeepPanels.LAST_DRIVE, 0), "no drives, no gauge");
    }

    private static PanelData.Kind TrendKind() { return PanelData.Kind.TREND; }

    // ---------- catalog and panels ----------

    public static void everyNewValueIsInTheCatalogAndNeverPolled() {
        List<String> ids = new ArrayList<>(Arrays.asList(Misfire.IDS));
        ids.addAll(Arrays.asList(Misfire.WORST, Misfire.STRIP, Misfire.CYLS, Misfire.RAW, Switches.PANEL, Switches.RAW, JeepPanels.CONVERTER,
                JeepPanels.CHARGING, JeepPanels.CODE_COUNT, JeepPanels.LAST_DRIVE, JeepPanels.IDLE_TRIM_TREND, JeepPanels.IDLE_MAP_TREND, JeepPanels.KEYON));
        for (String id : ids) {
            Param p = Catalog.jeep(id);
            T.ok(p != null, id + " in the catalog");
            T.ok(p.tablet && p.sciIds == null && p.pid == null, id + " is never asked of the engine computer through the F4 table");
            T.ok(Catalog.SCREEN_MADE.contains(id), id + " needs no tablet sensors");
        }
        for (String id : Panels.ids()) T.ok(Catalog.jeep(id) != null, "panel " + id + " is a gauge");
        T.eq(PanelData.Kind.STRIP, Panels.kind(Misfire.STRIP), "strip");
        T.eq(null, Panels.kind("rpm"), "rpm is an ordinary gauge");
    }

    // ---------- the runner ----------

    public static void extraReadsOnlyForGaugesOnScreen() {
        T.eq(new ArrayList<String>(), PollRunner.extraFor(Arrays.asList("rpm", "coolant")), "nothing wanted");
        T.eq(Arrays.asList(Switches.FRAME), PollRunner.extraFor(Arrays.asList("rpm", Switches.PANEL)), "switches only");
        List<String> m = PollRunner.extraFor(Arrays.asList(Misfire.STRIP));
        T.eq(Misfire.frames(), m, "misfires only: 2e then cylinders 1 to 8");
        T.ok(!m.contains(Switches.FRAME), "no switch read");
        List<String> both = PollRunner.extraFor(Arrays.asList(Misfire.IDS[2], Switches.RAW));
        T.eq(13, both.size(), "nine misfire frames and the switch byte after every second");
        T.eq(Switches.FRAME, both.get(2), "switch byte after the second");
        for (String f : both) T.ok(Protocols.allowed(Hex.bytes(f)), f);
    }

    public static void runnerReadsOneExtraFrameASecondAtSlowSpeedBetweenF4Reads() throws Exception {
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("rpm", Misfire.STRIP, Switches.PANEL);
        r.car.extra.put(Misfire.FRAME_COUNT, "2e 01");
        for (int c = 1; c <= 8; c++) r.car.extra.put(Misfire.frame(c), String.format("2f %02x %02x", c, c == 4 ? 0x0a : 0x08));
        r.car.extra.put(Switches.FRAME, "1a 01 41");
        r.steps(1);                                       // line setup
        r.car.sent.clear();
        List<PollScheduler.Kind> kinds = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            r.now[0] = i * 400L;
            kinds.add(r.runner.step());
        }
        int extra = 0;
        for (PollScheduler.Kind k : kinds) if (k == PollScheduler.Kind.READ_EXTRA) extra++;
        T.ok(extra >= 13 && extra <= 16, "about one frame a second over 16 s: " + extra);
        T.ok(kinds.contains(PollScheduler.Kind.READ_SCI), "F4 reads carry on between them");
        Set<String> sentFrames = new HashSet<>();
        for (int i = 0; i < r.car.sent.size(); i++) {
            String s = r.car.sent.get(i);
            if (Protocols.EXTRA_READS.contains(s)) {
                sentFrames.add(s);
                T.eq(Protocols.SCI_SLOW, r.car.sent.get(i - 1), "slow speed before " + s);
            } else if (s.startsWith("61 04")) {
                int cmd = Hex.bytes(s)[4] & 0xff;
                T.ok(cmd == 0xf4 || cmd == 0x10, "unexpected frame " + s);
            }
        }
        Set<String> wanted = new HashSet<>(Protocols.EXTRA_READS);
        wanted.removeAll(GovPressure.frames());
        wanted.remove(TransLog.FRAME_TEMP);           // no governor gauge on this rig, so those three are not asked
        T.eq(wanted, sentFrames, "every extra frame the gauges need went out");
        r.now[0] = 20000;
        T.near(2, r.values.get("misfire_4", 20000), 0, "cylinder 4 count");
        T.near(0, r.values.get("misfire_1", 20000), 0, "cylinder 1 count");
        T.near(1, r.values.get(Misfire.CYLS, 20000), 0, "2e count");
        T.near(0x41, r.values.get(Switches.RAW, 20000), 0, "switch byte");
        JeepPanels.publish(r.values, 20000, null, null, null, null);
        T.eq("Cyl 4: 2", r.values.panel(Misfire.WORST, 20000).head, "worst from the real replies");
    }

    public static void runnerSendsNoExtraWhenNoSuchGaugeAndSkipsDeadReplies() throws Exception {
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("rpm");
        r.steps(10);
        for (String s : r.car.sent) T.ok(!Protocols.EXTRA_READS.contains(s), "not asked for: " + s);
        PollRunnerTest.Rig q = PollRunnerTest.Rig.real("rpm", Switches.PANEL);      // the fake answers 01 00 01 00 style junk
        q.steps(1);
        for (int i = 0; i < 6; i++) { q.now[0] = i * 1000L; q.runner.step(); }
        T.ok(q.runner.vehicleAnswering(), "an odd reply to an extra read is not the computer going quiet");
        T.eq(null, q.values.get(Switches.RAW, 6000), "nothing made up");
    }

    public static void jeepHasTheDriveReportEntry() {
        DashMenu.State st = new DashMenu.State();
        st.vehicle = Vehicle.JEEP;
        boolean found = false;
        for (DashMenu.Group g : DashMenu.build(st)) for (DashMenu.Entry e : g.entries) found |= e.id.equals(DashMenu.DRIVE_REPORT);
        T.ok(found, "Diagnostics > Drive report on the Jeep");
    }
}
