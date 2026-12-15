package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Release 5: engine tools. The exact frames, the allow-list, the backup gate, the prompt, and the safeties. */
public class Release5Test {

    // ---------- the frames ----------

    public static void toolFramesAreExactlyTheDecodedOnes() {
        T.eq("61 04 00 02 19 64 01", EngineTools.idleFrame(100), "n = rpm/8: 800 rpm is 0x64");
        T.eq(100, EngineTools.idleN(800), "800 rpm");
        T.eq(75, EngineTools.idleN(600), "600 rpm is the bottom");
        T.eq(137, EngineTools.idleN(1100), "1100 rpm stays at 137 (1096)");
        T.eq("61 04 00 02 23 02 01", EngineTools.byId("reset_trim").frame(), "learned fuel trim");
        T.eq("61 04 00 02 23 03 01", EngineTools.byId("reset_iac").frame(), "idle-air learn");
        T.eq("61 04 00 02 13 0a 01", EngineTools.byId("relay_asd").frame(), "ASD relay");
        String[] coil = {"01", "02", "03", "23", "24"};
        for (int i = 0; i < 5; i++) T.eq("61 04 00 02 13 " + coil[i] + " 01", EngineTools.byId("coil_" + (i + 1)).frame(), "coil " + (i + 1));
        T.eq("61 04 00 02 13 00 01", EngineTools.RELEASE, "stop");
        T.eq(72, EngineTools.frames().size(), "63 set idle + 2 resets + 6 relay + stop");
        T.eq(null, EngineTools.byId("o2_heater"), "25 12 is not offered");
        for (String f : EngineTools.frames()) T.ok(!f.startsWith("61 04 00 03 25"), "no SCI 25 override: " + f);
    }

    public static void idleStepperStaysInRange() {
        T.eq(600, EngineTools.stepIdle(600, -50), "floor");
        T.eq(1100, EngineTools.stepIdle(1100, 50), "ceiling");
        T.eq(850, EngineTools.stepIdle(800, 50), "step");
        for (int rpm = 600; rpm <= 1100; rpm += 50) T.ok(Protocols.allowedTools(Hex.bytes(new EngineTools.Request(EngineTools.byId("idle"), rpm).frame())), "idle " + rpm);
        boolean threw = false;
        try { EngineTools.idleFrame(74); } catch (IllegalArgumentException e) { threw = true; }
        T.ok(threw, "n below 75 refused");
        threw = false;
        try { EngineTools.idleFrame(138); } catch (IllegalArgumentException e) { threw = true; }
        T.ok(threw, "n above 137 refused");
        threw = false;
        try { EngineTools.idleN(1200); } catch (IllegalArgumentException e) { threw = true; }
        T.ok(threw, "rpm above 1100 refused");
    }

    // ---------- the allow-list ----------

    static final String[] NEVER = {
            "61 04 00 02 24 64 01", "61 04 00 03 24 64 00 01", "61 04 00 02 28 01 01", "61 04 00 03 28 01 05 01", "61 04 00 02 29 10 01",
            "61 04 00 03 29 10 ff 01", "61 04 00 02 2c 01 01", "61 04 00 03 2c 12 34 01", "61 04 00 02 23 01 01", "61 04 00 02 23 04 01",
            "61 04 00 02 23 0f 01", "61 04 00 02 23 07 01", "61 04 00 01 23 01", "61 04 00 02 23 00 01", "61 04 00 02 23 13 01"};

    public static void forbiddenCommandsAreRefusedEverywhere() {
        for (String f : NEVER) {
            byte[] b = Hex.bytes(f);
            T.ok(EngineTools.forbidden(b), f + " forbidden");
            T.ok(!Protocols.allowedTools(b), f + " not a tool frame");
            T.ok(!Protocols.allowed(b), f + " not in live data");
            // the one exception: the code clear the GearWrench app sends ends with 23 01 (SciCodes.CLEAR_ALL), kept on its own list
            T.ok(f.equals(SciCodes.CLEAR_ALL) || !Protocols.allowedWrite(b), f + " not a code clear");
            T.ok(!Protocols.allowedFlashRead(b), f + " not a flash read");
            T.ok(!Protocols.allowedScan(b), f + " not a scan read");
            T.ok(!Protocols.allowedProbe(b), f + " not a probe frame");
            T.ok(!Protocols.allowedGmScan(b), f + " not a GM scan frame");
            T.ok(!Protocols.allowedTruckTest(b), f + " not a truck test frame");
            T.ok(!Protocols.allowedPending(b), f + " not pending");
            T.ok(!ActuatorTests.isTestFrame(b), f + " not an actuator test");
        }
        // every command byte 24, 28, 29, 2c with any one or two parameters, whatever the length byte says
        for (int cmd : new int[]{0x24, 0x28, 0x29, 0x2c}) {
            for (int p = 0; p < 256; p++) {
                byte[] one = Hex.bytes(String.format("61 04 00 02 %02x %02x 01", cmd, p));
                T.ok(EngineTools.forbidden(one) && !Protocols.allowedTools(one) && !Protocols.allowed(one), "cmd " + cmd + " param " + p);
            }
        }
    }

    public static void theCapturedCodeClearIsTheOnlyPlaceA23_01Lives() {
        T.ok(Protocols.allowedWrite(Hex.bytes(SciCodes.CLEAR_ALL)), "the existing clear keeps its second frame");
        T.ok(!Protocols.allowedTools(Hex.bytes(SciCodes.CLEAR_ALL)), "but the tools runner cannot send it");
        T.ok(!Protocols.allowed(Hex.bytes(SciCodes.CLEAR_ALL)), "nor live data");
        T.ok(!EngineTools.frames().contains(SciCodes.CLEAR_ALL), "not in the tools list");
    }

    public static void liveDataAndScansCanNeverSendATool() {
        for (String f : EngineTools.frames()) {
            byte[] b = Hex.bytes(f);
            T.ok(Protocols.allowedTools(b), f + " is on the tools list");
            T.ok(!Protocols.allowed(b), f + " not in live data");
            T.ok(!Protocols.allowedWrite(b), f + " not a code clear");
            T.ok(!Protocols.allowedFlashRead(b), f + " not a flash read");
            T.ok(!Protocols.allowedScan(b), f + " not a scan read");
            T.ok(!Protocols.allowedProbe(b), f + " not a probe frame");
            T.ok(!Protocols.allowedGmScan(b), f + " not a GM scan frame");
            T.ok(!Protocols.allowedTruckTest(b), f + " not a truck test frame");
            if (!f.equals(EngineTools.RELEASE)) T.ok(!ActuatorTests.isTestFrame(b), f + " not an existing test");
        }
        // and the tools list takes nothing that is only a read or a setup
        for (String f : Arrays.asList("61 04 00 02 f4 0a 01", Protocols.SCI_SLOW, Protocols.SCI_FAST, SciCodes.CLEAR, SciCodes.CLEAR_ALL,
                "61 04 00 04 26 00 3a 78 01", "61 04 00 02 19 4a 01", "61 04 00 02 19 8a 01", "61 04 00 02 19 00 01", "61 04 00 02 19 ff 01",
                "61 04 00 03 19 64 00 01", "61 04 00 02 13 0b 01", "61 04 00 02 13 33 01", "61 04 00 02 13 07 01", "61 04 00 03 25 12 01 01",
                "61 04 00 03 25 12 02 01", "61 04 00 02 13 08 01", "61 04 00 02 13 09 01", "61 04 00 02 21 01 01"))
            T.ok(!Protocols.allowedTools(Hex.bytes(f)), f + " is not a tool frame");
    }

    // ---------- the confirm text ----------

    public static void aRequestIsOnlySentAfterItsExactPromptWasConfirmed() {
        EngineTools.Request r = new EngineTools.Request(EngineTools.byId("idle"), 850);
        T.ok(r.prompt().startsWith("Send set idle 850 rpm? The computer forgets it at key-off."), r.prompt());
        T.ok(r.prompt().contains("19 6A"), "names the frame: " + r.prompt());
        T.ok(!r.confirmed(), "not yet");
        T.ok(!r.confirm("Send set idle 850 rpm?"), "a different text confirms nothing");
        T.ok(!r.confirm(null), "null either");
        T.ok(!r.confirmed(), "still not");
        T.ok(r.confirm(r.prompt()), "the shown prompt");
        T.ok(r.confirmed(), "now");
        T.ok(new EngineTools.Request(EngineTools.byId("reset_trim"), 0).prompt().contains("no undo"), "reset says no undo");
        T.ok(new EngineTools.Request(EngineTools.byId("reset_trim"), 0).prompt().contains("23 02"), "and names its frame");
        T.ok(new EngineTools.Request(EngineTools.byId("reset_iac"), 0).prompt().contains("23 03"), "the idle-air one");
        T.ok(new EngineTools.Request(EngineTools.byId("relay_asd"), 0).prompt().contains("13 0A"), "relay names its mode");
    }

    // ---------- the gate ----------

    static EngineTools.Request ok(String id, int rpm) {
        EngineTools.Request r = new EngineTools.Request(EngineTools.byId(id), rpm);
        T.ok(r.confirm(r.prompt()), "confirm");
        return r;
    }

    /** A rig with the flash bytes answering, engine off for the check. */
    static PollRunnerTest.Rig rig() {
        PollRunnerTest.Rig r = Release4Test.flashRig(0, 0xc8, -1);
        r.car.coolantRaw = ActuatorTestsTest.WARM;
        return r;
    }

    static PollRunnerTest.Rig unlocked() throws Exception {
        PollRunnerTest.Rig r = rig();
        T.eq(FlashCheck.Outcome.MATCH, r.runner.checkFlash().outcome, "matches");
        T.ok(r.runner.toolGate().open(), "gate open");
        r.car.sent.clear();
        return r;
    }

    static boolean sentAnyTool(List<String> sent) {
        for (String s : sent) if (Protocols.allowedTools(Hex.bytes(s))) return true;
        return false;
    }

    public static void toolsAreLockedUntilTheBackupCheckPasses() throws Exception {
        PollRunnerTest.Rig r = rig();
        T.ok(!r.runner.toolGate().open(), "closed to start with");
        ToolRun run = r.runner.runTool(ok("relay_asd", 0), false, () -> false, null, null);
        T.ok(!run.wasStarted(), "not started");
        T.ok(run.reason().contains("Check computer matches backup"), run.reason());
        T.ok(!sentAnyTool(r.car.sent), "nothing sent");
        T.eq(0, r.car.sent.size(), "not even a read before the gate is checked");
    }

    public static void aMismatchOrIncompleteCheckDoesNotOpenIt() throws Exception {
        PollRunnerTest.Rig m = Release4Test.flashRig(0, 0xc8, 0x2742);
        T.eq(FlashCheck.Outcome.MISMATCH, m.runner.checkFlash().outcome, "one byte differs");
        T.ok(!m.runner.toolGate().open(), "stays shut on a mismatch");
        PollRunnerTest.Rig e = Release4Test.flashRig(0x1680, 0xc8, -1);
        e.runner.checkFlash();
        T.ok(!e.runner.toolGate().open(), "a check that did not run opens nothing");
        PollRunnerTest.Rig u = unlocked();
        u.car.extra.put(Hex.str(FlashCheck.request(0x3A78)), "3a 3a 78 78 00");
        T.eq(FlashCheck.Outcome.MISMATCH, u.runner.checkFlash().outcome, "a later check that fails");
        T.ok(!u.runner.toolGate().open(), "shuts it again");
    }

    public static void thePassIsStampedAndVoidedAtKeyOffAndDisconnect() throws Exception {
        PollRunnerTest.Rig r = rig();
        r.runner.setWallClock(() -> 1_700_000_000_000L);
        r.runner.checkFlash();
        T.eq(1_700_000_000_000L, r.runner.toolGate().passedAt(), "timestamp kept");
        T.ok(r.runner.toolGate().text().startsWith("Backup check passed at"), r.runner.toolGate().text());
        r.runner.leave();
        T.ok(!r.runner.toolGate().open(), "disconnect voids it");
        T.eq(-1L, r.runner.toolGate().passedAt(), "timestamp gone");
        PollRunnerTest.Rig k = rig();
        k.runner.setActive(Arrays.asList("rpm"));
        k.runner.checkFlash();
        T.ok(k.runner.toolGate().open(), "open");
        k.car.engineAnswers = false;
        k.steps(12);                                    // key off: reads go unanswered
        T.ok(!k.runner.vehicleAnswering(), "key off seen");
        T.ok(!k.runner.toolGate().open(), "key-off voids it");
        T.ok(k.runner.toolGate().why().contains("key"), k.runner.toolGate().why());
    }

    public static void anUnconfirmedRequestSendsNothing() throws Exception {
        PollRunnerTest.Rig r = unlocked();
        EngineTools.Request req = new EngineTools.Request(EngineTools.byId("reset_trim"), 0);
        ToolRun run = r.runner.runTool(req, false, () -> false, null, null);
        T.ok(!run.wasStarted() && run.reason().startsWith("Not confirmed"), run.reason());
        T.ok(!sentAnyTool(r.car.sent), "no tool frame");
    }

    // ---------- set idle ----------

    static PollRunnerTest.Rig idling() throws Exception {
        PollRunnerTest.Rig r = unlocked();
        r.car.rpmRaw = 700 * 8;
        return r;
    }

    static int count(List<String> sent, String hex) { return ActuatorTestsTest.count(sent, hex); }

    public static void setIdleHoldsThenStopsAskingAndSendsNothingElse() throws Exception {
        PollRunnerTest.Rig r = idling();
        EngineTools.Request req = ok("idle", 850);
        ToolRun run = r.runner.runTool(req, true, () -> false, (x, s) -> r.now[0] += 1000, null);
        T.ok(run.wasStarted(), "started: " + run.reason());
        T.ok(ActuatorTests.ranItsTime(run.reason()), "held its 60 s: " + run.reason());
        String frame = "61 04 00 02 19 6a 01";
        T.eq(frame, req.frame(), "850 rpm = 19 6A");
        T.ok(count(r.car.sent, frame) >= 30, "asked again on every pass: " + count(r.car.sent, frame));
        for (String s : r.car.sent) if (Protocols.allowedTools(Hex.bytes(s))) T.eq(frame, s, "only the confirmed frame");
        T.eq(count(r.car.sent, frame), run.sendCount(), "every send is logged");
        T.ok(run.handedBack(), "target back where it began (the fake never moved it)");
        T.ok(r.runner.toolGate().open(), "a good run leaves the gate as it was");
    }

    public static void setIdleNeedsParkAndWarmIdleAndStandstill() throws Exception {
        PollRunnerTest.Rig a = idling();
        ToolRun noPark = a.runner.runTool(ok("idle", 800), false, () -> false, (x, s) -> a.now[0] += 1000, null);
        T.ok(!noPark.wasStarted() && noPark.reason().contains("Park"), noPark.reason());
        T.ok(!sentAnyTool(a.car.sent), "nothing sent without Park");
        PollRunnerTest.Rig cold = idling();
        cold.car.coolantRaw = 0x80;                      // 147 F
        T.ok(cold.runner.runTool(ok("idle", 800), true, () -> false, null, null).reason().contains("Warm"), "cold");
        T.ok(!sentAnyTool(cold.car.sent), "nothing sent cold");
        PollRunnerTest.Rig mov = idling();
        mov.car.speedRaw = 5 * 64;
        T.ok(mov.runner.runTool(ok("idle", 800), true, () -> false, null, null).reason().contains("moving"), "moving");
        T.ok(!sentAnyTool(mov.car.sent), "nothing sent moving");
        PollRunnerTest.Rig off = idling();
        off.car.rpmRaw = 0;
        T.ok(off.runner.runTool(ok("idle", 800), true, () -> false, null, null).reason().contains("not running"), "engine off");
        PollRunnerTest.Rig fast = idling();
        fast.car.rpmRaw = 1500 * 8;
        T.ok(fast.runner.runTool(ok("idle", 800), true, () -> false, null, null).reason().contains("idle"), "revving");
    }

    public static void setIdleStopsOnMovementStallOverheatOrSilence() throws Exception {
        PollRunnerTest.Rig a = idling();
        ToolRun mv = a.runner.runTool(ok("idle", 900), true, () -> false, (x, s) -> {
            a.now[0] += 1000;
            if (s.phase == ActuatorRun.Phase.DURING) a.car.speedRaw = 3 * 64;
        }, null);
        T.ok(mv.reason().contains("moved"), mv.reason());
        PollRunnerTest.Rig b = idling();
        ToolRun fall = b.runner.runTool(ok("idle", 900), true, () -> false, (x, s) -> {
            b.now[0] += 1000;
            if (s.phase == ActuatorRun.Phase.DURING) b.car.rpmRaw = 450 * 8;
        }, null);
        T.ok(fall.reason().contains("fell"), fall.reason());
        PollRunnerTest.Rig c = idling();
        ToolRun hot = c.runner.runTool(ok("idle", 900), true, () -> false, (x, s) -> {
            c.now[0] += 1000;
            if (s.phase == ActuatorRun.Phase.DURING) c.car.coolantRaw = 0xb4;          // 116 C = 240 F
        }, null);
        T.ok(hot.reason().contains("Coolant"), hot.reason());
        PollRunnerTest.Rig d = idling();
        d.car.silentTools = true;
        ToolRun quiet = d.runner.runTool(ok("idle", 900), true, () -> false, (x, s) -> d.now[0] += 1000, null);
        T.ok(!quiet.wasStarted(), "an unanswered first send is not a hold: " + quiet.reason());
        PollRunnerTest.Rig e = idling();
        ToolRun miss = e.runner.runTool(ok("idle", 900), true, () -> false, (x, s) -> {
            e.now[0] += 1000;
            if (s.phase == ActuatorRun.Phase.DURING) e.car.silentTools = true;
        }, null);
        T.ok(miss.reason().contains("Replies"), miss.reason());
        T.ok(!e.runner.toolGate().open(), "missed replies shut the gate");
        PollRunnerTest.Rig f = idling();
        ToolRun dead = f.runner.runTool(ok("idle", 900), true, () -> false, (x, s) -> {
            f.now[0] += 1000;
            if (s.phase == ActuatorRun.Phase.DURING) f.car.engineAnswers = false;
        }, null);
        T.ok(dead.reason().contains("Readings") || dead.reason().contains("Replies"), dead.reason());   // both go quiet together
        T.ok(!f.runner.toolGate().open(), "missed readings shut the gate");
    }

    public static void giveBackStopsTheRepeatsAtOnce() throws Exception {
        PollRunnerTest.Rig r = idling();
        boolean[] stop = {false};
        ToolRun run = r.runner.runTool(ok("idle", 800), true, () -> stop[0], (x, s) -> {
            r.now[0] += 1000;
            if (s.phase == ActuatorRun.Phase.DURING) stop[0] = true;
        }, null);
        T.eq("Given back.", run.reason(), "owner gave it back");
        int after = count(r.car.sent, "61 04 00 02 19 64 01");
        T.ok(after <= 3, "asked only a few times: " + after);
        T.eq(after, run.sendCount(), "all logged");
    }

    // ---------- resets ----------

    public static void aResetSavesTheBeforeValuesSendsOneFrameAndReadsAgain() throws Exception {
        PollRunnerTest.Rig r = unlocked();
        r.car.rpmRaw = 0;
        boolean[] saved = {false};
        ToolRun run = r.runner.runTool(ok("reset_trim", 0), false, () -> false, (x, s) -> r.now[0] += 100, before -> {
            saved[0] = true;
            T.eq(0, count(r.car.sent, "61 04 00 02 23 02 01"), "saved before the frame goes out");
            T.ok(before.csv(Vehicle.JEEP).contains("ltft"), "has the trim column");
            before.comment("trim_map " + "3:5.0:1");
            return true;
        });
        T.ok(saved[0], "before-values saved");
        T.ok(run.wasStarted(), run.reason());
        T.eq(1, count(r.car.sent, "61 04 00 02 23 02 01"), "one reset frame, once");
        T.eq(0, count(r.car.sent, "61 04 00 02 23 03 01"), "not the other one");
        T.eq(0, count(r.car.sent, "61 04 00 02 23 01 01"), "never 23 01");
        T.ok(run.average(ActuatorRun.Phase.AFTER, "ltft") != null, "read again after");
        String csv = run.csv(Vehicle.JEEP);
        T.ok(csv.startsWith("# vehicle=Jeep\n"), csv);
        T.ok(csv.contains("vehicle,tool,ms,kind,phase,frame,reply,answer,"), "header");
        T.ok(csv.contains("Jeep,reset_trim,") && csv.contains(",send,,61 04 00 02 23 02 01,23 02,running,"), csv);
        T.ok(csv.contains("# trim_map 3:5.0:1"), "keeps the trim map");
        T.ok(csv.contains("no undo"), "keeps what was confirmed");
        T.ok(run.summary().contains("Long trim"), run.summary());
    }

    public static void aResetIsRefusedIfTheBeforeFileCannotBeSavedOrTheEngineIsRunning() throws Exception {
        PollRunnerTest.Rig r = unlocked();
        r.car.rpmRaw = 0;
        ToolRun run = r.runner.runTool(ok("reset_iac", 0), false, () -> false, null, before -> false);
        T.ok(!run.wasStarted() && run.reason().contains("could not be saved"), run.reason());
        T.ok(!sentAnyTool(r.car.sent), "nothing sent");
        PollRunnerTest.Rig e = unlocked();
        e.car.rpmRaw = 700 * 8;
        ToolRun on = e.runner.runTool(ok("reset_trim", 0), false, () -> false, null, before -> true);
        T.ok(!on.wasStarted() && on.reason().contains("engine off"), on.reason());
        T.ok(!sentAnyTool(e.car.sent), "nothing sent with the engine running");
        PollRunnerTest.Rig q = unlocked();
        q.car.rpmRaw = 0;
        q.car.silentTools = true;
        ToolRun none = q.runner.runTool(ok("reset_trim", 0), false, () -> false, null, before -> true);
        T.ok(!none.wasStarted() && none.reason().contains("did not answer"), none.reason());
        T.eq(1, count(q.car.sent, "61 04 00 02 23 02 01"), "no repeat of a reset");
    }

    // ---------- relay tests ----------

    public static void relayTestsRunEngineOffAndAlwaysStop() throws Exception {
        for (String id : new String[]{"relay_asd", "coil_1", "coil_2", "coil_3", "coil_4", "coil_5"}) {
            PollRunnerTest.Rig r = unlocked();
            r.car.rpmRaw = 0;
            EngineTools.Tool t = EngineTools.byId(id);
            ToolRun run = r.runner.runTool(ok(id, 0), false, () -> false, (x, s) -> r.now[0] += 1000, null);
            T.ok(run.wasStarted() && ActuatorTests.ranItsTime(run.reason()), id + ": " + run.reason());
            T.ok(t.seconds >= 5 && t.seconds <= 10, id + " 5 to 10 s");
            T.eq(1, count(r.car.sent, t.frame()), id + " asked once");
            T.ok(run.handedBack(), id + " stop confirmed");
            String last = null;
            for (String s : r.car.sent) if (Protocols.allowedTools(Hex.bytes(s))) last = s;
            T.eq(EngineTools.RELEASE, last, id + " ends with 13 00");
        }
    }

    public static void aRelayTestStopsWhenTheEngineTurnsAndStillStops() throws Exception {
        PollRunnerTest.Rig r = unlocked();
        r.car.rpmRaw = 0;
        ToolRun run = r.runner.runTool(ok("coil_1", 0), false, () -> false, (x, s) -> {
            r.now[0] += 1000;
            if (s.phase == ActuatorRun.Phase.DURING) r.car.rpmRaw = 250 * 8;
        }, null);
        T.ok(run.reason().contains("turned"), run.reason());
        T.ok(count(r.car.sent, EngineTools.RELEASE) >= 1, "13 00 sent");
        PollRunnerTest.Rig run2 = unlocked();
        run2.car.rpmRaw = 700 * 8;
        ToolRun on = run2.runner.runTool(ok("relay_asd", 0), false, () -> false, null, null);
        T.ok(!on.wasStarted() && on.reason().contains("engine off"), on.reason());
        T.ok(!sentAnyTool(run2.car.sent), "nothing with the engine running");
        PollRunnerTest.Rig ref = unlocked();
        ref.car.rpmRaw = 0;
        ref.car.refuseTests = true;
        ToolRun refused = ref.runner.runTool(ok("relay_asd", 0), false, () -> false, (x, s) -> ref.now[0] += 1000, null);
        T.ok(!refused.wasStarted() && refused.reason().contains("refused"), refused.reason());
        PollRunnerTest.Rig quiet = unlocked();
        quiet.car.rpmRaw = 0;
        quiet.car.silentTests = true;
        ToolRun q = quiet.runner.runTool(ok("relay_asd", 0), false, () -> false, (x, s) -> quiet.now[0] += 1000, null);
        T.ok(!q.wasStarted(), "no answer");
        T.ok(count(quiet.car.sent, EngineTools.RELEASE) >= 1, "stop sent in case it started unheard");
    }

    public static void stopGivesBackARelayTest() throws Exception {
        PollRunnerTest.Rig r = unlocked();
        r.car.rpmRaw = 0;
        boolean[] stop = {false};
        ToolRun run = r.runner.runTool(ok("relay_asd", 0), false, () -> stop[0], (x, s) -> {
            r.now[0] += 1000;
            if (s.phase == ActuatorRun.Phase.DURING) stop[0] = true;
        }, null);
        T.eq("Stopped.", run.reason(), "stopped");
        String last = null;
        for (String s : r.car.sent) if (Protocols.allowedTools(Hex.bytes(s))) last = s;
        T.eq(EngineTools.RELEASE, last, "13 00 last");
    }

    // ---------- live data never sends any of it ----------

    public static void liveDataNeverSendsAToolFrame() throws Exception {
        PollRunnerTest.Rig r = unlocked();
        r.runner.setActive(Arrays.asList("rpm", "coolant", "speed", "target_idle", "ltft", "iac", "iac_cmd", "map_kpa", "stft"));
        r.steps(60);
        T.ok(!sentAnyTool(r.car.sent), "live data sent a tool frame");
        Set<String> seen = new HashSet<>(r.car.sent);
        for (String s : seen) T.ok(!EngineTools.forbidden(Hex.bytes(s)), "forbidden frame sent: " + s);
    }

    public static void theLogIsOneCsvWithTheVehicleColumn() throws Exception {
        PollRunnerTest.Rig r = idling();
        ToolRun run = r.runner.runTool(ok("idle", 800), true, () -> false, (x, s) -> r.now[0] += 1000, null);
        String csv = run.csv(Vehicle.JEEP);
        String[] lines = csv.split("\n");
        int hdr = -1;
        for (int i = 0; i < lines.length; i++) if (lines[i].startsWith("vehicle,tool,")) hdr = i;
        T.ok(hdr >= 0, "header present");
        int cols = lines[hdr].split(",", -1).length;
        for (int i = hdr + 1; i < lines.length; i++) {
            T.eq(cols, lines[i].split(",", -1).length, "same columns on row " + i + ": " + lines[i]);
            T.ok(lines[i].startsWith("Jeep,idle,"), "vehicle first on every row: " + lines[i]);
        }
        T.ok(csv.contains(",send,,61 04 00 02 19 64 01,19 64,running,"), "send and reply rows");
        T.ok(csv.contains("# Backup check passed at"), "gate pass time kept: " + csv.substring(0, Math.min(400, csv.length())));
        T.eq("Jeep engine-tool-1.csv", LogNames.named(Vehicle.JEEP, "engine-tool-1.csv"), "file name carries the vehicle");
    }
}
