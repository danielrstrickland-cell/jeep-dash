package com.strickland.jeepdash.core;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Which engine computer is on the line, the Ram computer's own requests, and the 5.9's left as they were. */
public class EngineComputerTest {
    static final String[] FLASH_ZJ = {"61 04 00 04 26 00 27 41 01", "61 04 00 04 26 00 27 42 01"};

    static PollRunnerTest.Rig rig(String part, EngineComputer last, String... ids) {
        EngineComputer.forget();
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real(ids);
        r.car.part = part;
        warmIdle(r.car);
        r.runner.setComputer(EngineComputer.Choice.AUTO, last);
        return r;
    }

    /** A warm idle as the Ram's live page would give it: 700 rpm, 90 C, 35 kPa, 14 V, +10 count trims. */
    static void warmIdle(PollRunnerTest.Car c) {
        int[][] v = {{0x37, 0x15}, {0x38, 0xe0}, {0x79, 0x0a}, {0x7a, 0x00}, {0x41, 0x9a}, {0x45, 0x5e}, {0x28, 0x55}, {0x27, 0x55}, {0x29, 0xf6},
                {0x2c, 0x22}, {0x2d, 0x22}, {0x5a, 0x24}, {0x89, 0x0a}, {0x8b, 0xf6}, {0x39, 0x16}, {0x3a, 0x00}, {0x63, 0x1e}, {0x62, 0x1f},
                {0x58, 0xe0}, {0x57, 0xe2}, {0x47, 0x5e}, {0x50, 0x20}, {0x52, 0x21}, {0x40, 0x40}, {0x44, 0x80}};
        for (int[] x : v) c.f3.put(x[0], x[1]);
    }

    static String[] everyId() {
        List<String> ids = new ArrayList<>();
        for (Param p : Catalog.jeepAll()) if (!p.tablet) ids.add(p.id);
        return ids.toArray(new String[0]);
    }

    public static void theFivePointNineIsReadExactlyAsBefore() throws Exception {
        String[] ids = everyId();
        EngineComputer.forget();
        PollRunnerTest.Rig was = PollRunnerTest.Rig.real(ids);          // no computer set: the link as it was
        PollRunnerTest.Rig is = rig("zj", EngineComputer.ZJ, ids);
        for (PollRunnerTest.Rig r : new PollRunnerTest.Rig[]{was, is}) for (int i = 0; i < 200; i++) { r.runner.step(); r.now[0] += 250; }
        List<String> sent = new ArrayList<>(is.car.sent);
        int at = sent.indexOf(FLASH_ZJ[0]);
        T.eq(Protocols.SCI_SLOW, sent.get(at - 1), "slow speed for the part number");
        T.eq(FLASH_ZJ[1], sent.get(at + 1), "two bytes and no more");
        for (int i = 0; i < 3; i++) sent.remove(at - 1);
        T.eq(was.car.sent, sent, "apart from that one check every frame is the same, in the same order");
        T.eq(EngineComputer.ZJ, is.runner.computer(), "the 5.9");
        for (String id : ids) T.eq(was.values.get(id, was.now[0]), is.values.get(id, is.now[0]), id + " reads the same");
        T.ok(sent.stream().noneMatch(f -> f.contains(" f3 ")), "never the Ram's page");
    }

    public static void theRamIsFoundAndNothingOfItsSnapshotIsShown() throws Exception {
        PollRunnerTest.Rig r = rig("ram", EngineComputer.ZJ, "rpm", "speed", "coolant");
        r.steps(2);                                                      // line set up, first read (f4: a stored snapshot there)
        T.eq(EngineComputer.RAM, r.runner.computer(), "found by its part number");
        T.ok(EngineComputer.ram() && r.runner.computerHow().contains("part number"), "and says so");
        T.eq(null, r.values.get("rpm", r.now[0]), "the first answer is dropped");
        r.steps(12);
        T.near(700, r.values.get("rpm", r.now[0]), 0.01, "rpm from f3 37 38");
        T.near(40, r.values.get("speed", r.now[0]), 0.01, "speed from f3 79 7a");
        T.near(194, r.values.get("coolant", r.now[0]), 0.01, "coolant from f3 41");
        int f4 = 0;
        for (String f : r.car.sent) if (f.startsWith("61 04 00 0") && f.contains(" f4 ")) f4++;
        T.eq(1, f4, "f4 asked once, before it was told");
    }

    public static void ramScalesAndBlanks() throws Exception {
        PollRunnerTest.Rig r = rig("ram", EngineComputer.ZJ, everyId());
        for (int i = 0; i < 120; i++) { r.runner.step(); r.now[0] += 50; }
        Object[][] want = {{"map_kpa", 35.02}, {"map_v", 1.667}, {"baro", 101.35}, {"spark", 18.0}, {"stft", 2.604}, {"ltft", -2.604}, {"iat", 86.0},
                {"throttle", 13.33}, {"target_idle", 704.0}, {"iac", 30.0}, {"iac_cmd", 31.0}, {"batt_v", 14.0}, {"charge_v", 14.125},
                {"batt_temp", 86.0}, {"o2_front", 0.627}, {"o2_rear", 0.647}};
        for (Object[] w : want) T.near((Double) w[1], r.values.get((String) w[0], r.now[0]), 0.01, (String) w[0]);
        for (String id : new String[]{"load", "inj_ms", "fuel_v", "knock_v", "closed_loop_min", "since_start_min", LearnedTrim.CELL}) {
            T.eq(null, r.values.get(id, r.now[0]), id + " is not traced: blank");
            T.eq("not mapped on the Ram computer", CenterRows.source(id), id + " says why");
        }
        T.ok(!r.runner.onGenericLine(), "a blank value does not send the link to the generic line");
        T.eq("SCI F3 37 38; generic mode 01 PID 0C", CenterRows.source("rpm"), "the Jeep Center names the Ram's ids");
        for (String f : r.car.sent) T.ok(Protocols.allowed(Hex.bytes(f)) || Protocols.allowedFlashRead(Hex.bytes(f)), "reads only: " + f);
        T.ok(!Protocols.allowed(Protocols.pageRequest(0xf3, 0x01)), "an unmapped id of the Ram's page is refused");
        T.ok(!Protocols.allowed(Protocols.pageRequest(0xf2, 0x37)), "and every other page");
    }

    public static void stallCatcherWorksOnTheRam() throws Exception {
        PollRunnerTest.Rig r = rig("ram", EngineComputer.ZJ, StallWatch.IDS.toArray(new String[0]));
        for (int i = 0; i < 30; i++) { r.runner.step(); r.now[0] += 200; }
        for (String id : StallWatch.IDS) T.ok(r.values.get(id, r.now[0]) != null, id + " is read for the stall catcher");
        r.car.f3.put(0x37, 0); r.car.f3.put(0x38, 0);                    // the engine stops, key still on
        for (int i = 0; i < 20; i++) { r.runner.step(); r.now[0] += 200; }
        T.near(0, r.values.get("rpm", r.now[0]), 0.001, "a stall is seen as 0 rpm");
        T.ok(r.runner.vehicleAnswering(), "with the computer still answering, so not a key-off");
    }

    public static void transLogKeepsGoingAndFivePointNineExtrasStayOff() throws Exception {
        PollRunnerTest.Rig r = rig("ram", EngineComputer.ZJ, "rpm", TransLog.WANTED, Misfire.STRIP, Switches.PANEL);
        r.car.f3.put(0x37, 0x3e);                                        // 2000 rpm
        r.car.extra.put(TransLog.FRAME_TEMP, "14 25 8c");
        r.car.extra.put(GovPressure.FRAME_TARGET, "14 53 ca");
        r.car.extra.put(GovPressure.FRAME_ACTUAL, "14 54 78");
        for (int i = 0; i < 70; i++) { r.runner.step(); r.now[0] += 250; }
        T.near(168.8, r.values.get(TransLog.TEMP, r.now[0]), 0.01, "trans temp: command 14 is the same on both");
        for (String f : r.car.sent) T.ok(!f.startsWith("61 04 00 02 2f") && !f.startsWith("61 04 00 01 2e") && !f.equals(Switches.FRAME), "not sent to the Ram: " + f);
    }

    public static void codesClearsTestsAndScansAreRefusedOnTheRam() throws Exception {
        PollRunnerTest.Rig r = rig("ram", EngineComputer.ZJ, "rpm");
        T.eq(null, r.runner.readCodes(), "no codes rather than wrong ones, even as the first thing asked");
        T.eq(EngineComputer.RAM, r.runner.computer(), "told while reading codes");
        r.car.sent.clear();
        T.eq(SciCodes.Outcome.NOT_ANSWERING, r.runner.clearCodes().outcome, "no clear");
        T.ok(SciCodes.say(SciCodes.Outcome.NOT_ANSWERING).contains("Ram") && SciCodes.listing(null).contains("Ram"), "and the screen says why");
        T.eq(null, r.runner.scanRead(0x0a), "no scan of its snapshot page");
        PollRunnerTest.Rig u = rig("ram", EngineComputer.ZJ, "rpm");     // a test asked for before anything was read
        ActuatorRun run = u.runner.runTest(ActuatorTests.all().get(0), true, () -> false, null);
        T.eq(EngineComputer.NOT_ON_RAM, run.reason(), "no test");
        for (PollRunnerTest.Rig x : new PollRunnerTest.Rig[]{r, u}) for (String f : x.car.sent)
            T.ok(Protocols.allowed(Hex.bytes(f)) || Protocols.allowedFlashRead(Hex.bytes(f)), "nothing but reads went out: " + f);
    }

    public static void noAnswerToThePartNumberTakesTheLastOne() throws Exception {
        PollRunnerTest.Rig r = rig(null, EngineComputer.ZJ, "rpm");
        r.steps(5);
        T.eq(EngineComputer.ZJ, r.runner.computer(), "never told before: the 5.9");
        T.near(720, r.values.get("rpm", 0), 0.001, "and its readings show");
        r = rig(null, EngineComputer.RAM, "rpm");
        r.steps(3);
        T.eq(null, r.values.get("rpm", 0), "nothing shown while it is open");
        r.steps(3);
        T.eq(EngineComputer.RAM, r.runner.computer(), "last time it was the Ram");
        T.near(700, r.values.get("rpm", 0), 0.001, "so its readings show");
        r = rig("other", EngineComputer.RAM, "rpm");
        r.steps(3);
        T.eq(EngineComputer.ZJ, r.runner.computer(), "another part number: as before this existed");
        T.ok(r.runner.computerHow().contains("not known"), "and says so");
    }

    public static void aSwapIsNoticedAndAShortSilenceIsNot() throws Exception {
        PollRunnerTest.Rig r = rig("zj", EngineComputer.ZJ, "rpm");
        r.steps(3);
        r.car.engineAnswers = false;
        for (int i = 0; i < 10; i++) { r.runner.step(); r.now[0] += 1000; }
        r.car.engineAnswers = true;
        r.car.sent.clear();
        for (int i = 0; i < 6; i++) { r.runner.step(); r.now[0] += 250; }
        T.ok(!r.car.sent.contains(FLASH_ZJ[0]), "a 10 s silence (a stall, a restart) costs no check");
        r.car.engineAnswers = false;
        for (int i = 0; i < 90; i++) { r.runner.step(); r.now[0] += 1000; }
        r.car.engineAnswers = true;
        r.car.part = "ram";
        for (int i = 0; i < 20; i++) { r.runner.step(); r.now[0] += 250; }
        T.eq(EngineComputer.RAM, r.runner.computer(), "swapped with the key off");
        T.near(700, r.values.get("rpm", r.now[0]), 0.001, "and read the right way");
        r.car.engineAnswers = false;
        for (int i = 0; i < 90; i++) { r.runner.step(); r.now[0] += 1000; }
        r.car.engineAnswers = true;
        r.car.part = "zj";
        for (int i = 0; i < 20; i++) { r.runner.step(); r.now[0] += 250; }
        T.eq(EngineComputer.ZJ, r.runner.computer(), "and back");
        T.near(720, r.values.get("rpm", r.now[0]), 0.001, "with the 5.9's readings");
    }

    public static void theOwnersChoiceWinsAndTheLogNamesIt() throws Exception {
        PollRunnerTest.Rig r = rig("zj", EngineComputer.ZJ, "rpm");
        StringWriter w = new StringWriter();
        DriveLogWriter log = new DriveLogWriter(w, Arrays.asList("rpm"), Vehicle.JEEP);
        log.row(0, r.values);
        r.runner.setComputer(EngineComputer.Choice.RAM, EngineComputer.ZJ);
        r.steps(3);
        T.near(700, r.values.get("rpm", 0), 0.001, "Ram chosen: read as the Ram");
        T.ok(!r.car.sent.contains(FLASH_ZJ[0]), "without a check");
        log.row(1, r.values);
        T.eq("time_ms,vehicle,rpm,computer\n0,Jeep,,\n1,Jeep,700.0,56040273\n", w.toString(), "the drive log ends with the part number");
        r.runner.setComputer(EngineComputer.Choice.ZJ, EngineComputer.RAM);
        r.steps(2);
        T.near(720, r.values.get("rpm", 0), 0.001, "5.9 chosen: read as the 5.9");
        EngineComputer.forget();
    }
}
