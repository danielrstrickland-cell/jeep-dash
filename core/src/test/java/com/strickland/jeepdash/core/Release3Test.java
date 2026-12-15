package com.strickland.jeepdash.core;

import java.util.Arrays;
import java.util.List;

/** Release 3 of the Jeep features: learned trim map, idle control health, timers, parked drain, cranking test, injector duty. */
public class Release3Test {

    // Dan's real ranges: warm idle 673-744 rpm, IAC about 30-57 (168 after a reset), idle MAP 45-49 kPa, LTFT -7 to -13 % at idle,
    // 13.25-14.2 V running, 12.6 V at rest.

    static void feed(LiveValues v, long t, Object... kv) {
        for (int i = 0; i < kv.length; i += 2) v.put((String) kv[i], ((Number) kv[i + 1]).doubleValue(), t);
    }

    // ---------- decodes and the allow-list ----------

    public static void newReadsDecodeAndAreAllowed() {
        T.near(35, Catalog.jeep("iac_cmd").decode(Source.SCI, new byte[]{0x37, 35}), 0, "F4 37 commanded steps");
        T.near(41, Catalog.jeep("iac").decode(Source.SCI, new byte[]{0x3e, 41}), 0, "F4 3e actual steps");
        T.near(7, Catalog.jeep(LearnedTrim.CELL).decode(Source.SCI, new byte[]{0x43, 7}), 0, "F4 43 cell");
        T.near(100 * 0.0535, Catalog.jeep("closed_loop_min").decode(Source.SCI, new byte[]{0x4a, 100}), 1e-9, "F4 4a, A x 0.0535 min");
        T.near(0x0123 * 0.000209, Catalog.jeep("since_start_min").decode(Source.SCI, new byte[]{0x01, 0x4c, 0x23}), 1e-9, "F4 4b 4c, AB x 0.000209 min");
        T.eq(null, Catalog.jeep("since_start_min").decode(Source.SCI, new byte[]{0x01, 0x4d, 0x23}), "wrong second id echo");
        T.near(700, Catalog.jeep("target_idle").decode(Source.SCI, new byte[]{0x15, 0x36, (byte) 0xe0}), 0, "target idle word / 8 (0x15e0 = 5600)");
        for (int id : new int[]{0x37, 0x3e, 0x43, 0x4a, 0x4b, 0x4c, 0x35, 0x36, 0x2b, 0x27, 0x28})
            T.ok(Protocols.allowed(Protocols.sciRequest(id)), "read of F4 " + Integer.toHexString(id));
        T.ok(Protocols.allowed(Hex.bytes(SilveradoProtocol.BATTERY_FRAME)), "60 20 (socket volts) is allowed");
        T.eq("60 20", SilveradoProtocol.BATTERY_FRAME, "the dongle's volts frame");
        T.ok(!Protocols.allowed(Hex.bytes("60 21")), "no other 60 2x");
    }

    // ---------- learned trim map ----------

    public static void trimFilesPerCellAndKeepsLastAndAverage() {
        LearnedTrim t = new LearnedTrim();
        LiveValues v = new LiveValues();
        long now = 1000;
        double[] trims = {-7, -9, -13, -9};
        for (double x : trims) {
            feed(v, now, "rpm", 700, LearnedTrim.CELL, 5, "ltft", x);
            t.sample(v, now);
            now += 1100;
        }
        feed(v, now, "rpm", 2200, LearnedTrim.CELL, 9, "ltft", -2);
        t.sample(v, now);
        LearnedTrim.Cell c5 = t.cell(5), c9 = t.cell(9);
        T.eq(4, c5.n, "four readings in cell 5");
        T.near(-9, c5.last, 1e-9, "last");
        T.near(-9.5, c5.mean, 1e-9, "average of -7 -9 -13 -9");
        T.near(-2, c9.last, 1e-9, "cell 9");
        T.eq(2, t.count(), "two cells seen, none made up");
        T.ok(t.takeDirty() && !t.takeDirty(), "dirty once");
    }

    public static void trimIgnoresStaleOffEngineAndRepeatedReadings() {
        LearnedTrim t = new LearnedTrim();
        LiveValues v = new LiveValues();
        feed(v, 1000, "rpm", 100, LearnedTrim.CELL, 5, "ltft", -9);
        t.sample(v, 1000);
        T.eq(0, t.count(), "engine not running: nothing filed");
        feed(v, 2000, "rpm", 700, LearnedTrim.CELL, 5);
        feed(v, 2000 + 2000, "ltft", -9);              // two seconds apart: not the same moment
        t.sample(v, 4000);
        T.eq(0, t.count(), "cell and trim not read together");
        feed(v, 5000, "rpm", 700, LearnedTrim.CELL, 5, "ltft", -9);
        t.sample(v, 5000);
        t.sample(v, 5200);
        T.eq(1, t.cell(5).n, "the same pair is not filed twice");
        t.sample(new LiveValues(), 6000);
        T.eq(1, t.count(), "no readings, no change");
    }

    public static void trimStorageAndGauges() {
        LearnedTrim t = new LearnedTrim();
        LiveValues v = new LiveValues();
        long now = 1000;
        int[] cells = {2, 3, 5};
        double[] avg = {-3, -9, -14};
        for (int i = 0; i < cells.length; i++) {
            feed(v, now, "rpm", 700, LearnedTrim.CELL, cells[i], "ltft", avg[i]);
            t.sample(v, now);
            now += 1100;
        }
        LearnedTrim back = LearnedTrim.parse(t.serialize());
        T.eq(3, back.count(), "kept across drives");
        T.near(-9, back.cell(3).mean, 1e-3, "average kept");
        T.eq(0, LearnedTrim.parse("junk\n1,2\nx,y,z,w\n").count(), "damaged storage is skipped");
        feed(v, now, "rpm", 700, LearnedTrim.CELL, 3, "ltft", -9);
        PanelData d = back.strip(v, now);
        T.eq(PanelData.Kind.HEAT, d.kind, "heat strip");
        T.eq(3, d.series.length, "one square per cell seen");
        T.eq("3", d.labels[1], "labelled by cell number");
        T.eq(1, d.mark, "current cell highlighted");
        T.eq(PanelData.GOOD, d.levels[0], "-3 % is fine");
        T.eq(PanelData.WARN, d.levels[1], "-9 % is worth a look");
        T.eq(PanelData.BAD, d.levels[2], "-14 % is far out");
        PanelData tx = back.text(v, now);
        T.eq("Trim cell 3: -9 %", tx.head, "text gauge");
        T.ok(tx.lines.get(1).contains("average here -9.0 %"), "average line: " + tx.lines);
        T.eq(null, new LearnedTrim().strip(v, now), "no cells, no strip");
        LiveValues empty = new LiveValues();
        T.eq(null, back.text(empty, now), "no cell reading, no text");
        java.util.function.IntFunction<String> stock = LearnedTrim.rangeLabel;
        LearnedTrim.rangeLabel = id -> id == 3 ? "1500-2000 rpm, 40-50 kPa" : null;
        try {
            T.ok(back.text(v, now).lines.get(0).contains("covers 1500-2000 rpm"), "range hook used once decoded");
        } finally {
            LearnedTrim.rangeLabel = stock;
        }
    }

    // ---------- idle control health ----------

    static LiveValues idle(long t, double rpm, double target, double iac) {
        LiveValues v = new LiveValues();
        feed(v, t, "rpm", rpm, "speed", 0, "coolant", 195, "target_idle", target, "iac", iac, "iac_cmd", iac);
        return v;
    }

    public static void idleLowWarnsAfterTenSecondsOnceAndRearms() {
        IdleHealth h = new IdleHealth();
        String warn = null;
        for (long t = 0; t <= 9000; t += 1000) T.eq(null, h.sample(idle(t, 560, 700, 40), t), "not yet at " + t);
        warn = h.sample(idle(10000, 560, 700, 40), 10000);
        T.ok(warn != null && warn.contains("560") && warn.contains("700") && warn.contains("vacuum leak"), "warns: " + warn);
        T.ok(h.line().contains("Idle low"), "standing line");
        T.eq(null, h.sample(idle(11000, 560, 700, 40), 11000), "once");
        T.eq(null, h.sample(idle(12000, 700, 700, 40), 12000), "back to target");
        T.eq("", h.line(), "line gone");
        for (long t = 13000; t < 23000; t += 1000) h.sample(idle(t, 560, 700, 40), t);
        T.ok(h.sample(idle(23000, 560, 700, 40), 23000) != null, "armed again after recovery");
    }

    public static void idleNormalRangesAndOtherStatesAreQuiet() {
        IdleHealth h = new IdleHealth();
        double[] rpm = {673, 700, 744, 690};
        for (long t = 0; t < 60000; t += 1000) {
            LiveValues v = idle(t, rpm[(int) (t / 1000) % 4], 700, 168);          // 168 is normal after a reset
            T.eq(null, h.sample(v, t), "no warning in Dan's real idle at " + t);
        }
        for (long t = 100000; t < 150000; t += 1000) {                          // cold engine: 560 rpm is fine
            LiveValues v = new LiveValues();
            feed(v, t, "rpm", 560, "speed", 0, "coolant", 120, "target_idle", 900, "iac", 210);
            T.eq(null, h.sample(v, t), "cold: no judgement");
        }
        for (long t = 200000; t < 250000; t += 1000) {                          // driving: not idle
            LiveValues v = new LiveValues();
            feed(v, t, "rpm", 1100, "speed", 30, "coolant", 195, "target_idle", 1500, "iac", 3);
            T.eq(null, h.sample(v, t), "driving: no judgement");
        }
        T.ok(!IdleHealth.warmIdle(new LiveValues(), 0), "no readings is not idle");
    }

    public static void iacPeggedWarnsAfterThirtySeconds() {
        IdleHealth h = new IdleHealth();
        for (long t = 0; t < 30000; t += 1000) T.eq(null, h.sample(idle(t, 700, 700, 205), t), "not yet at " + t);
        String w = h.sample(idle(30000, 700, 700, 205), 30000);
        T.ok(w != null && w.contains("pegged") && w.contains("205") && w.contains("idle air motor / vacuum leak?"), "high peg: " + w);
        IdleHealth lo = new IdleHealth();
        String got = null;
        for (long t = 0; t <= 30000; t += 1000) { String x = lo.sample(idle(t, 700, 700, 4), t); if (x != null) got = x; }
        T.ok(got != null && got.contains("pegged"), "low peg: " + got);
        IdleHealth blip = new IdleHealth();
        for (long t = 0; t <= 60000; t += 1000) T.eq(null, blip.sample(idle(t, 700, 700, t % 20000 == 0 ? 210 : 45), t), "a blip is not a peg");
    }

    public static void idleGauges() {
        LiveValues v = idle(1000, 690, 700, 41);
        feed(v, 1000, "iac_cmd", 35);
        PanelData t = IdleHealth.targetPanel(v, 1000);
        T.eq("690 / 700 rpm", t.head, "actual / target");
        T.eq(PanelData.GOOD, t.level, "within 100 of target at warm idle");
        PanelData i = IdleHealth.iacPanel(v, 1000);
        T.eq("41 / 35 steps", i.head, "actual / commanded");
        T.ok(i.lines.get(1).contains("6 steps past the command"), i.lines.toString());
        LiveValues low = idle(1000, 560, 700, 205);
        T.eq(PanelData.WARN, IdleHealth.targetPanel(low, 1000).level, "low at idle");
        T.eq(PanelData.WARN, IdleHealth.iacPanel(low, 1000).level, "pegged at idle");
        T.eq(null, IdleHealth.targetPanel(new LiveValues(), 0), "nothing read: no gauge");
        T.ok(IdleHealth.withInputs(new java.util.HashSet<>(), true).contains("iac_cmd"), "reads the idle values at idle");
        T.ok(!IdleHealth.withInputs(new java.util.HashSet<>(), false).contains("iac_cmd"), "not away from idle");
    }

    // ---------- timers ----------

    public static void timersAreReadableAsGauges() {
        Param c = Catalog.jeep("closed_loop_min"), s = Catalog.jeep("since_start_min");
        T.ok(c != null && s != null && !c.tablet && !s.tablet, "both are real reads");
        T.eq("min", c.unit, "minutes");
        T.near(255 * 0.0535, c.decode(Source.SCI, new byte[]{0x4a, (byte) 255}), 1e-9, "closed-loop timer full scale");
    }

    // ---------- parked drain ----------

    public static void parkedFilesEveryFiveMinutesOnlyWhenSilent() {
        ParkedDrain p = new ParkedDrain();
        long t0 = 1_000_000_000L;
        T.eq(null, p.sample(false, 12.6, t0), "engine answering: not parked");
        T.eq(0, p.count(), "nothing filed");
        p.sample(true, 12.6, t0);
        p.sample(true, 12.6, t0 + 60_000);
        T.eq(1, p.count(), "not again inside five minutes");
        p.sample(true, 12.59, t0 + 5 * 60_000);
        T.eq(2, p.count(), "next at five minutes");
        T.eq(null, p.sample(true, null, t0 + 10 * 60_000), "no volts, no reading");
        T.eq(2, p.count(), "none made up");
    }

    static ParkedDrain overnight(double startV, double vPerHour, double hours) {
        ParkedDrain p = new ParkedDrain();
        long t0 = 1_000_000_000L;
        int n = (int) (hours * 12);
        for (int i = 0; i <= n; i++) {
            double h = i / 12.0;
            p.sample(true, startV - vPerHour * Math.max(0, h - 1), t0 + i * ParkedDrain.EVERY_MS);   // settled from 1 h on
        }
        return p;
    }

    public static void parkedWarnsOnFastDropOrLowVolts() {
        ParkedDrain ok = new ParkedDrain();
        long t0 = 1_000_000_000L;
        String any = null;
        for (int i = 0; i <= 12 * 10; i++) {
            double v = 12.62 - 0.005 * (i / 12.0);
            String w = ok.sample(true, v, t0 + i * ParkedDrain.EVERY_MS);
            if (w != null) any = w;
        }
        T.eq(null, any, "a slow drain (0.005 V/h) is normal");
        T.eq("", ok.line(), "no standing warning");

        ParkedDrain bad = new ParkedDrain();
        String warn = null;
        for (int i = 0; i <= 25; i++) {
            double h = i / 12.0;
            double v = 12.7 - 0.32 * Math.max(0, h - 1);
            String w = bad.sample(true, v, t0 + i * ParkedDrain.EVERY_MS);
            if (w != null && warn == null) warn = w;
        }
        T.ok(warn != null && warn.contains("draining") && warn.contains("0.32"), "fast drain warns: " + warn);
        T.ok(bad.line().contains("draining"), "standing line");

        ParkedDrain low = new ParkedDrain();
        String w2 = null;
        for (int i = 0; i <= 12 * 3; i++) { String x = low.sample(true, 12.1, t0 + i * ParkedDrain.EVERY_MS); if (x != null && w2 == null) w2 = x; }
        T.ok(w2 != null && w2.contains("12.10 V") && w2.contains("low"), "under 12.2 V warns once settled: " + w2);

        ParkedDrain fresh = new ParkedDrain();      // right after the drive the volts come down fast: not judged in the first hour
        for (int i = 0; i < 12; i++) T.eq(null, fresh.sample(true, 13.4 - 0.1 * i, t0 + i * ParkedDrain.EVERY_MS), "settling at " + i);
    }

    public static void parkedGaugeShowsOvernightDropAndSurvivesStorage() {
        ParkedDrain p = overnight(12.62, 0.01, 9);
        PanelData d = p.panel();
        T.eq(PanelData.Kind.TREND, d.kind, "volts timeline");
        T.eq("12.54 V", d.head, "latest volts");
        T.ok(d.series.length <= 24 && d.series.length > 3, "downsampled: " + d.series.length);
        T.ok(d.lines.get(0).startsWith("parked 9 h 0 min"), d.lines.toString());
        T.ok(d.lines.get(1).contains("down 0.08 V") && d.lines.get(1).contains("0.01 V/h"), d.lines.toString());
        ParkedDrain back = ParkedDrain.parse(p.serialize());
        T.eq(p.count(), back.count(), "timeline kept across restarts");
        T.eq(d.head, back.panel().head, "same gauge after a restart");
        T.eq(null, new ParkedDrain().panel(), "nothing parked yet: no gauge");
        ParkedDrain gap = new ParkedDrain();
        gap.sample(true, 12.6, 1_000_000_000L);
        gap.sample(true, 12.5, 1_000_000_000L + 6 * 3_600_000L);     // the tablet was off for six hours: a new spell, not a drain
        T.ok(gap.panel().lines.get(0).contains("1 reading"), gap.panel().lines.toString());
    }

    public static void parkedWakeCheck() {
        ParkedDrain p = new ParkedDrain();
        p.parkBegins();
        T.ok(!p.wakeCheck(12.62), "first reading is the resting level");
        T.ok(!p.wakeCheck(12.60), "steady");
        T.ok(!p.wakeCheck(12.55), "slow sag");
        T.ok(p.wakeCheck(12.30), "key on: a load pulls it down");
        T.ok(new ParkedDrain().wakeCheck(13.8), "alternator charging: engine started");
    }

    public static void parkedRunnerAsksNothingOfTheEngineComputer() throws Exception {
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("rpm");
        r.car.socketMv = 12620;
        r.runner.setParked(true);
        r.now[0] = 1000;
        T.eq(PollScheduler.Kind.READ_SOCKET, r.runner.step(), "volts first");
        T.near(12.62, r.values.get(Catalog.SOCKET_V, 1000), 1e-9, "volts read");
        T.eq(PollScheduler.Kind.IDLE, r.runner.step(), "then nothing");
        r.now[0] += 1000;
        T.eq(PollScheduler.Kind.IDLE, r.runner.step(), "nothing sooner than the watch interval");
        r.now[0] += PollRunner.PARKED_EVERY_MS;
        T.eq(PollScheduler.Kind.READ_SOCKET, r.runner.step(), "again at the interval");
        T.eq(Arrays.asList("60 20", "60 20"), r.car.sent, "only 60 20 went to the dongle: no setup, no SCI read, no keep-alive");
        r.runner.setParked(false);
        r.car.sent.clear();
        r.runner.step();
        T.ok(r.car.sent.contains("60 05 19 01"), "leaving parked sets the Jeep line up again: " + r.car.sent);
    }

    public static void crankingReadsTheSocketVoltsBetweenEveryEngineRead() throws Exception {
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("rpm", "coolant");
        r.car.socketMv = 10400;
        r.runner.step();                         // line setup
        r.runner.setCranking(true);
        r.car.sent.clear();
        int socket = 0, engine = 0;
        for (int i = 0; i < 10; i++) {
            r.now[0] += 10;
            PollScheduler.Kind k = r.runner.step();
            if (k == PollScheduler.Kind.READ_SOCKET) socket++;
            else if (k == PollScheduler.Kind.READ_SCI) engine++;
        }
        T.eq(5, socket, "volts on every other step");
        T.eq(5, engine, "engine reads keep going between them");
        T.near(10.4, r.values.get(Catalog.SOCKET_V, r.now[0]), 1e-9, "volts read");
        for (String s : r.car.sent) T.ok(Protocols.allowed(Hex.bytes(s)), "allowed: " + s);
        r.runner.setCranking(false);
        r.car.sent.clear();
        r.now[0] += 10;
        r.runner.step();
        T.ok(!r.car.sent.contains("60 20"), "back to normal");
    }

    // ---------- cranking test ----------

    static void crankTick(CrankTest c, LiveValues v, long t, Double rpm, Double sock, Double batt, List<CrankTest.Result> out) {
        if (rpm != null) v.put("rpm", rpm, t);
        if (sock != null) v.put(Catalog.SOCKET_V, sock, t);
        if (batt != null) v.put("batt_v", batt, t);
        CrankTest.Result r = c.feed(v, t, 5_000_000 + t);
        if (r != null) out.add(r);
    }

    public static void crankRecordsLowestVoltsAndTimeToRun() {
        CrankTest c = new CrankTest();
        LiveValues v = new LiveValues();
        List<CrankTest.Result> out = new java.util.ArrayList<>();
        crankTick(c, v, 0, 0.0, 12.6, 12.5, out);
        crankTick(c, v, 2000, 0.0, 12.6, null, out);
        T.ok(!c.cranking(), "key on, engine stopped");
        crankTick(c, v, 3000, 150.0, 10.9, null, out);
        T.ok(c.cranking(), "rpm 1 to 400: cranking");
        crankTick(c, v, 3300, 180.0, 10.4, null, out);
        crankTick(c, v, 3700, 210.0, 10.7, 10.8, out);
        crankTick(c, v, 4000, 320.0, 11.1, null, out);
        T.eq(0, out.size(), "not finished yet");
        crankTick(c, v, 4200, 720.0, 12.9, null, out);
        T.eq(1, out.size(), "finished at the first rpm over 500");
        CrankTest.Result r = out.get(0);
        T.near(10.4, r.lowVolts, 1e-9, "lowest volts");
        T.near(1.2, r.secs, 1e-9, "from the first crank reading (3.0 s) to 720 rpm (4.2 s)");
        T.eq("Last start: 10.4 V, 1.2 s", r.text(), "the text gauge");
        T.eq("Last start: 10.4 V, 1.2 s", c.panel().head, "panel head");
        T.eq(PanelData.GOOD, c.panel().level, "10.4 V is a good crank");
        T.ok(!c.cranking(), "done");
        CrankTest.Result back = CrankTest.parse(r.line());
        T.near(10.4, back.lowVolts, 1e-9, "stored and read back");
        T.near(1.2, back.secs, 1e-9, "stored secs");
        // the engine keeps running: not another crank
        crankTick(c, v, 5000, 700.0, 13.9, null, out);
        crankTick(c, v, 6000, 340.0, 13.9, null, out);
        T.ok(!c.cranking(), "a running engine's rpm is not a crank");
    }

    public static void crankNoStartAndStallAreTold() {
        CrankTest c = new CrankTest();
        LiveValues v = new LiveValues();
        List<CrankTest.Result> out = new java.util.ArrayList<>();
        crankTick(c, v, 0, 0.0, 12.6, null, out);
        crankTick(c, v, 1000, 120.0, 9.5, null, out);
        crankTick(c, v, 1500, 150.0, 9.9, null, out);
        crankTick(c, v, 8000, 0.0, 12.4, null, out);
        T.eq(1, out.size(), "no start after the quiet time");
        T.ok(!out.get(0).started(), "no start");
        T.eq("Last start: 9.5 V, no start", out.get(0).text(), "text");
        T.eq(PanelData.BAD, c.panel().level, "bad");
        // a stall decays through the same rpm range: not a crank
        CrankTest s = new CrankTest();
        LiveValues sv = new LiveValues();
        List<CrankTest.Result> so = new java.util.ArrayList<>();
        crankTick(s, sv, 0, 700.0, 13.9, null, so);
        crankTick(s, sv, 1000, 350.0, 13.9, null, so);
        crankTick(s, sv, 1500, 120.0, 13.9, null, so);
        T.ok(!s.cranking() && so.isEmpty(), "engine dying is not cranking");
        crankTick(s, sv, 3000, 0.0, 13.0, null, so);
        crankTick(s, sv, 6000, 140.0, 10.2, null, so);
        T.ok(s.cranking(), "a restart after the stall is");
    }

    public static void crankSeenFromAVoltsDipAlone() {
        CrankTest c = new CrankTest();
        LiveValues v = new LiveValues();
        List<CrankTest.Result> out = new java.util.ArrayList<>();
        crankTick(c, v, 0, null, 12.6, null, out);
        crankTick(c, v, 2000, null, 12.6, null, out);
        crankTick(c, v, 3000, null, 10.1, null, out);
        T.ok(c.cranking(), "volts fell 2.5 V to under 11.5 with the engine not running");
        crankTick(c, v, 3300, 200.0, 9.9, null, out);
        crankTick(c, v, 4000, 650.0, 12.5, null, out);
        T.near(9.9, out.get(0).lowVolts, 1e-9, "lowest");
        T.near(1.0, out.get(0).secs, 1e-9, "from the dip");
    }

    public static void driveReportCarriesTheStart() {
        JeepDriveReport.Recorder rec = new JeepDriveReport.Recorder();
        rec.crank(new CrankTest.Result(0, 10.4, 1.2));
        LiveValues v = new LiveValues();
        long t = 0;
        for (int i = 0; i < 400; i++) {
            t += 1000;
            feed(v, t, "rpm", 720, "speed", 20, "coolant", 150 + i * 0.1);
            rec.tick(1_700_000_000_000L + t, t, v);
        }
        JeepDriveReport r = rec.finish();
        T.near(10.4, r.crankVolts, 1e-9, "volts");
        T.near(1.2, r.crankSecs, 1e-9, "secs");
        T.ok(r.lines().contains("Start: 10.4 V lowest, 1.2 s to run"), r.lines().toString());
        JeepDriveReport back = JeepDriveReport.parse(r.line());
        T.near(10.4, back.crankVolts, 1e-9, "stored");
        T.near(r.minutes, back.minutes, 0.01, "rest of the report kept");
        JeepDriveReport old = JeepDriveReport.parse("j,1700000000000,150.00,-,48.00,-9.00,12.00,13.25,0,3.00,12.00");
        T.ok(old != null && Double.isNaN(old.crankVolts), "an old stored report still reads");
        T.ok(!old.lines().toString().contains("Start:"), "and shows no start it never measured");
        JeepDriveReport none = new JeepDriveReport.Recorder().finish();
        T.eq(null, none, "no drive");
        JeepDriveReport.Recorder nostart = new JeepDriveReport.Recorder();
        nostart.crank(new CrankTest.Result(0, 9.0, Double.NaN));
        for (int i = 0; i < 400; i++) { t += 1000; feed(v, t, "rpm", 720, "speed", 20, "coolant", 150); nostart.tick(1_700_000_000_000L + t, t, v); }
        T.ok(Double.isNaN(nostart.finish().crankVolts), "a no-start is not this drive's start");
    }

    // ---------- injector duty and fuel flow ----------

    public static void dutyAndFlowFromRealReadings() {
        Double d = InjectorFlow.dutyPct(3.5, 700.0);
        T.near(3.5 * 700 / 1200.0, d, 1e-9, "duty % = ms x rpm / 1200");
        T.near(2.04, d, 0.01, "about 2 % at idle");
        T.near(0.6353, InjectorFlow.gallonsPerHour(d), 0.001, "8 x 24 lb/h x duty / 6.17 lb/gal");
        T.eq(null, InjectorFlow.dutyPct(null, 700.0), "no reading");
        T.eq(null, InjectorFlow.dutyPct(30.0, 6000.0), "over 100 % is a misread");
        T.eq(24.0, InjectorFlow.INJECTOR_LB_H, "factory spec, 24 lb/h at 49 psi");
        FuelUse f = new FuelUse();
        f.jeep(3.5, 700.0, 0.0, 1000);
        f.jeep(3.5, 700.0, 0.0, 1100);
        T.near(InjectorFlow.gallonsPerHour(d), f.gph(1100), 1e-9, "the same sum as the calibrated flow at factor 1");
        f.setFactor(1.25);
        f.jeep(3.5, 700.0, 0.0, 1200);
        T.near(InjectorFlow.gallonsPerHour(d) * 1.25, f.gph(1200), 1e-9, "calibrated flow still follows its factor");
        LiveValues v = new LiveValues();
        feed(v, 1000, "inj_ms", 3.5, "rpm", 700);
        InjectorFlow.publish(v, 1000);
        T.near(d, v.get(InjectorFlow.DUTY, 1000), 1e-9, "duty gauge value");
        T.near(InjectorFlow.gallonsPerHour(d), v.get(InjectorFlow.GPH, 1000), 1e-9, "flow gauge value");
        InjectorFlow.publish(new LiveValues(), 2000);
    }

    // ---------- everything together ----------

    public static void panelsAreRegisteredAndMadeFromTheReadings() {
        for (String id : new String[]{LearnedTrim.MAP, LearnedTrim.TEXT, IdleHealth.TARGET_VS, IdleHealth.IAC_VS, ParkedDrain.PANEL, CrankTest.PANEL,
                InjectorFlow.DUTY, InjectorFlow.GPH, "closed_loop_min", "since_start_min"}) {
            T.ok(Catalog.jeep(id) != null, id + " is in the catalog (selectable under + GAUGE)");
        }
        T.eq(PanelData.Kind.HEAT, Panels.kind(LearnedTrim.MAP), "heat strip");
        T.ok(JeepPanels.owns(InjectorFlow.DUTY) && JeepPanels.owns(IdleHealth.IAC_VS), "worked out by the panel maker");
        LearnedTrim t = new LearnedTrim();
        ParkedDrain p = ParkedDrain.parse("1000000000,12.600,1\n");
        CrankTest c = new CrankTest(new CrankTest.Result(0, 10.4, 1.2));
        LiveValues v = idle(5000, 700, 700, 45);
        feed(v, 5000, LearnedTrim.CELL, 4, "ltft", -9, "inj_ms", 3.5);
        t.sample(v, 5000);
        JeepPanels.publish(v, 5000, null, null, null, null, t, p, c);
        for (String id : new String[]{LearnedTrim.MAP, LearnedTrim.TEXT, IdleHealth.TARGET_VS, IdleHealth.IAC_VS, ParkedDrain.PANEL, CrankTest.PANEL})
            T.ok(v.panel(id, 5000) != null, id + " made");
        T.ok(v.get(InjectorFlow.DUTY, 5000) != null, "duty made");
        java.util.Set<String> in = JeepPanels.inputs(new java.util.HashSet<>(Arrays.asList(LearnedTrim.MAP, InjectorFlow.GPH, CrankTest.PANEL)));
        T.ok(in.containsAll(Arrays.asList(LearnedTrim.CELL, "ltft", "inj_ms", "rpm", Catalog.SOCKET_V, "batt_v")), "the gauges ask for their readings: " + in);
        T.ok(Catalog.SCREEN_MADE.contains(LearnedTrim.MAP) && Catalog.SCREEN_MADE.contains(InjectorFlow.GPH), "no tablet sensors needed");
    }
}
