package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Diagnostic tests: the exact frames, the dash's own checks, and the runner always handing the output back.
 * Frames and answers follow the disassembly of the owner's engine computer (docs/actuator-tests.md).
 */
public class ActuatorTestsTest {

    static final int WARM = 0x9a;          // 154 - 64 = 90 C = 194 F
    static final int IDLE = 700 * 8;

    public static void framesAreExactlyTheVerifiedOnes() {
        T.eq("61 04 00 03 25 05 02 01", ActuatorTests.byId("cyl1_off").start(), "cylinder 1 off = override item 05, value 02");
        T.eq("61 04 00 03 25 0c 02 01", ActuatorTests.byId("cyl8_off").start(), "cylinder 8 = item 0c");
        T.eq("61 04 00 03 25 05 00 01", ActuatorTests.byId("cyl1_off").release(), "value 00 hands it back");
        T.eq("61 04 00 03 25 01 02 01", ActuatorTests.byId("purge_off").start(), "purge shut");
        T.eq("61 04 00 03 25 01 01 01", ActuatorTests.byId("purge_open").start(), "purge open");
        T.eq("61 04 00 02 13 0b 01", ActuatorTests.byId("koeo_purge").start(), "engine-off purge test = mode 0b");
        T.eq("61 04 00 02 13 00 01", ActuatorTests.byId("koeo_pump").release(), "13 00 stops any engine-off test");
    }

    public static void nothingElseCountsAsATestFrame() {
        T.ok(ActuatorTests.isTestFrame(Hex.bytes("61 04 00 03 25 08 02 01")), "cylinder 4 off");
        T.ok(!ActuatorTests.isTestFrame(Hex.bytes("61 04 00 03 25 0f 01 01")), "other override items are not on the list");
        T.ok(!ActuatorTests.isTestFrame(Hex.bytes("61 04 00 02 13 0a 01")), "ASD relay test is not on the list");
        T.ok(!ActuatorTests.isTestFrame(Hex.bytes("61 04 00 02 23 02 01")), "resetting learned values is not a test");
        T.ok(!ActuatorTests.isTestFrame(Hex.bytes(SciCodes.CLEAR)), "clearing codes is not a test");
        T.ok(!Protocols.allowed(Hex.bytes(ActuatorTests.byId("cyl1_off").start())), "live data can never send a test");
        T.ok(!Protocols.allowedWrite(Hex.bytes(ActuatorTests.byId("cyl1_off").start())), "nor can the code clear");
    }

    public static void answersAreRead() {
        ActuatorTests.Test cyl = ActuatorTests.byId("cyl3_off"), koeo = ActuatorTests.byId("koeo_iac");
        T.eq(ActuatorTests.Answer.RUNNING, ActuatorTests.answer(cyl, false, Hex.bytes("25 07 02 02")), "taken");
        T.eq(ActuatorTests.Answer.REFUSED, ActuatorTests.answer(cyl, false, Hex.bytes("25 07 02 fd")), "complement = refused");
        T.eq(ActuatorTests.Answer.RELEASED, ActuatorTests.answer(cyl, true, Hex.bytes("25 07 00 00")), "handed back");
        T.eq(ActuatorTests.Answer.NO_ANSWER, ActuatorTests.answer(cyl, false, null), "silence");
        ActuatorTests.Test c1 = ActuatorTests.byId("cyl1_off");
        T.eq(ActuatorTests.Answer.RUNNING, ActuatorTests.answer(c1, false, Hex.bytes("05 02 02 02")), "real reply, no 25 in front");
        T.eq(ActuatorTests.Answer.RELEASED, ActuatorTests.answer(c1, true, Hex.bytes("05 00 00 00")), "real release reply");
        T.eq(ActuatorTests.Answer.REFUSED, ActuatorTests.answer(c1, false, Hex.bytes("05 02 02 fd")), "real format, complement refused");
        T.eq(ActuatorTests.Answer.NO_ANSWER, ActuatorTests.answer(c1, false, Hex.bytes("06 02 02 02")), "real format, other item");
        T.eq(ActuatorTests.Answer.NO_ANSWER, ActuatorTests.answer(cyl, false, Hex.bytes("25 05 02 02")), "another item's answer");
        T.eq(ActuatorTests.Answer.RUNNING, ActuatorTests.answer(koeo, false, Hex.bytes("13 07 07")), "engine-off test running");
        T.eq(ActuatorTests.Answer.REFUSED, ActuatorTests.answer(koeo, false, Hex.bytes("13 07 00")), "mode not available");
        T.eq(ActuatorTests.Answer.RELEASED, ActuatorTests.answer(koeo, true, Hex.bytes("13 00 00")), "stopped");
    }

    static ActuatorTests.Snapshot snap(Double rpm, Double f, Double mph) { return new ActuatorTests.Snapshot(rpm, f, mph); }

    public static void theDashsOwnChecksComeFirst() {
        ActuatorTests.Test cyl = ActuatorTests.byId("cyl1_off"), koeo = ActuatorTests.byId("koeo_pump");
        T.eq(null, ActuatorTests.blocker(cyl, snap(700.0, 195.0, 0.0), true), "warm idle in Park: go");
        T.ok(ActuatorTests.blocker(cyl, snap(700.0, 195.0, 0.0), false).contains("Park"), "Park must be confirmed");
        T.ok(ActuatorTests.blocker(cyl, snap(0.0, 195.0, 0.0), true).contains("not running"), "engine off");
        T.ok(ActuatorTests.blocker(cyl, snap(1800.0, 195.0, 0.0), true).contains("idle"), "revving");
        T.ok(ActuatorTests.blocker(cyl, snap(700.0, 150.0, 0.0), true).contains("Warm"), "cold");
        T.ok(ActuatorTests.blocker(cyl, snap(700.0, 240.0, 0.0), true).contains("cool"), "hot");
        T.ok(ActuatorTests.blocker(cyl, snap(700.0, 195.0, 5.0), true).contains("moving"), "moving");
        T.ok(ActuatorTests.blocker(cyl, snap(700.0, null, 0.0), true) != null, "no coolant reading");
        T.ok(ActuatorTests.blocker(cyl, snap(null, 195.0, 0.0), true) != null, "no answer");
        T.eq(null, ActuatorTests.blocker(koeo, snap(0.0, 80.0, 0.0), false), "engine-off test: key on, engine off is enough");
        T.ok(ActuatorTests.blocker(koeo, snap(650.0, 195.0, 0.0), true).contains("engine off"), "engine-off test with it running");
    }

    public static void aRunningTestStopsOnItsOwn() {
        ActuatorTests.Test cyl = ActuatorTests.byId("cyl2_off");
        T.eq(null, ActuatorTests.abort(cyl, snap(650.0, 196.0, 0.0), 3000, 0), "carry on");
        T.ok(ActuatorTests.abort(cyl, snap(450.0, 196.0, 0.0), 3000, 0).contains("fell"), "rpm sagging toward a stall");
        T.ok(ActuatorTests.ranItsTime(ActuatorTests.abort(cyl, snap(650.0, 196.0, 0.0), 10000, 0)), "10 s limit");
        T.ok(ActuatorTests.abort(cyl, snap(null, null, null), 3000, 2) != null, "two missed readings");
        T.eq(null, ActuatorTests.abort(cyl, snap(null, null, null), 3000, 1), "one miss is tolerated");
        T.ok(ActuatorTests.abort(cyl, snap(650.0, 240.0, 0.0), 3000, 0).contains("Coolant"), "overheating");
        T.ok(ActuatorTests.abort(ActuatorTests.byId("koeo_iac"), snap(200.0, 80.0, 0.0), 1000, 0).contains("turned"), "cranked");
    }

    static PollRunnerTest.Rig warmIdle() {
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("rpm");
        r.car.coolantRaw = WARM;
        r.car.rpmRaw = IDLE;
        return r;
    }

    static int count(List<String> sent, String hex) {
        int n = 0;
        for (String s : sent) if (s.equals(hex)) n++;
        return n;
    }

    public static void aCylinderTestRunsItsTimeThenHandsBack() throws Exception {
        PollRunnerTest.Rig r = warmIdle();
        ActuatorTests.Test t = ActuatorTests.byId("cyl1_off");
        ActuatorRun run = r.runner.runTest(t, true, () -> false, (x, s) -> r.now[0] += 1000);
        T.ok(run.wasStarted(), "started");
        T.ok(ActuatorTests.ranItsTime(run.reason()), "ran its 10 s: " + run.reason());
        T.ok(run.wasReleased(), "handed back and confirmed");
        T.ok(count(r.car.sent, t.start()) >= 5, "asked again on every pass");
        T.eq(t.release(), lastTestFrame(r.car.sent), "the release is the last test frame");
        T.eq(0, count(r.car.sent, "61 04 00 02 13 00 01"), "no other test frame");
        T.ok(run.summary().startsWith("Cylinder 1 injector off: Time is up."), run.summary());
    }

    static String lastTestFrame(List<String> sent) {
        String last = null;
        for (String s : sent) if (ActuatorTests.isTestFrame(Hex.bytes(s))) last = s;
        return last;
    }

    public static void stopIsHonoredAndStillHandsBack() throws Exception {
        PollRunnerTest.Rig r = warmIdle();
        ActuatorTests.Test t = ActuatorTests.byId("purge_off");
        boolean[] stop = {false};
        ActuatorRun run = r.runner.runTest(t, true, () -> stop[0], (x, s) -> {
            r.now[0] += 1000;
            if (s.phase == ActuatorRun.Phase.DURING) stop[0] = true;
        });
        T.eq("Stopped.", run.reason(), "stopped by the owner");
        T.eq(t.release(), lastTestFrame(r.car.sent), "handed back");
    }

    public static void aStallHandsBackAtOnce() throws Exception {
        PollRunnerTest.Rig r = warmIdle();
        ActuatorTests.Test t = ActuatorTests.byId("cyl5_off");
        ActuatorRun run = r.runner.runTest(t, true, () -> false, (x, s) -> {
            r.now[0] += 1000;
            if (s.phase == ActuatorRun.Phase.DURING) r.car.rpmRaw = 420 * 8;
        });
        T.ok(run.reason().contains("fell"), run.reason());
        T.eq(t.release(), lastTestFrame(r.car.sent), "handed back");
    }

    public static void nothingIsSentWhenAChecksFails() throws Exception {
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("rpm");
        r.car.rpmRaw = IDLE;                       // coolant 147 F: too cold
        ActuatorRun run = r.runner.runTest(ActuatorTests.byId("cyl1_off"), true, () -> false, (x, s) -> r.now[0] += 1000);
        T.ok(!run.wasStarted(), "not started");
        T.ok(run.reason().contains("Warm"), run.reason());
        T.eq(null, lastTestFrame(r.car.sent), "no test frame went out");
    }

    public static void aRefusalIsReportedAndNothingIsHeld() throws Exception {
        PollRunnerTest.Rig r = warmIdle();
        r.car.refuseTests = true;
        ActuatorRun run = r.runner.runTest(ActuatorTests.byId("cyl1_off"), true, () -> false, (x, s) -> r.now[0] += 1000);
        T.ok(!run.wasStarted(), "not started");
        T.ok(run.reason().contains("refused"), run.reason());
    }

    public static void anUnansweredStartIsReleasedAnyway() throws Exception {
        PollRunnerTest.Rig r = warmIdle();
        r.car.silentTests = true;
        ActuatorTests.Test t = ActuatorTests.byId("cyl1_off");
        ActuatorRun run = r.runner.runTest(t, true, () -> false, (x, s) -> r.now[0] += 1000);
        T.ok(!run.wasStarted(), "not started");
        T.ok(count(r.car.sent, t.release()) >= 1, "release sent in case it started unheard");
    }

    public static void anEngineOffTestNeedsTheEngineOff() throws Exception {
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("rpm");
        r.car.rpmRaw = 0;
        ActuatorTests.Test t = ActuatorTests.byId("koeo_pump");
        List<ActuatorRun.Phase> phases = new ArrayList<>();
        ActuatorRun run = r.runner.runTest(t, false, () -> false, (x, s) -> { r.now[0] += 1000; phases.add(s.phase); });
        T.ok(run.wasStarted() && run.wasReleased(), "ran and stopped: " + run.reason());
        T.eq("61 04 00 02 13 00 01", lastTestFrame(r.car.sent), "13 00 at the end");
        T.eq(1, count(r.car.sent, t.start()), "an engine-off test is asked once");
        T.ok(!phases.contains(ActuatorRun.Phase.AFTER), "no after readings for an engine-off test");
    }
}
