package com.strickland.jeepdash.core;

import java.util.Arrays;
import java.util.Collections;
import java.util.TimeZone;

/** Trans temp, overheat guard, socket volts, code history and charging check (Jeep only, reads only). */
public class JeepWatchesTest {

    // ---------- trans temp ----------

    public static void transTempDecodesLikeCoolantAndLogsItsRawByte() throws Exception {
        Param p = Catalog.byId("trans_temp");
        T.ok(p != null && !p.tablet && !p.slow(), "a Jeep-line value");
        T.eq("°F", p.unit, "shown in F");
        T.eq(0x9b, p.sciIds[0], "SCI id 9b");
        T.near(177.8, p.decode(Source.SCI, Hex.bytes("9b 91")), 0.1, "same decode as coolant (unverified)");
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("trans_temp");
        r.steps(3);
        T.near(Catalog.byId("coolant").decode(Source.SCI, Hex.bytes("16 95")), r.values.get("trans_temp", 0), 0.001, "decoded");
        T.near(0x95, r.values.get("trans_temp_raw", 0), 0.001, "raw byte kept for the drive log");
        T.ok(Catalog.byId("trans_temp_raw").tablet, "raw byte is never requested");
        T.ok(Catalog.SCREEN_MADE.contains("trans_temp_raw") && Catalog.SCREEN_MADE.contains("socket_v"), "no tablet sensors for them");
    }

    // ---------- overheat guard ----------

    private static void put(LiveValues v, long t, double cool, double rpm, double mph) {
        v.put("coolant", cool, t);
        v.put("rpm", rpm, t);
        v.put("speed", mph, t);
    }

    public static void normalIdleAndDrivingNeverWarns() {
        OverheatGuard g = new OverheatGuard();
        LiveValues v = new LiveValues();
        for (int s = 0; s < 1800; s++) {                   // 30 minutes at 185-196F, fan cycling
            long t = s * 1000L;
            put(v, t, 185 + 11 * (0.5 + 0.5 * Math.sin(s / 60.0)), 720, s % 600 < 300 ? 0 : 45);
            T.eq(null, g.sample(v, t), "no warning at " + s + " s");
        }
        T.eq("", g.line(), "nothing standing");
    }

    public static void slowWarmUpAtIdleIsNotAnEmergency() {
        OverheatGuard g = new OverheatGuard();
        LiveValues v = new LiveValues();
        for (int s = 0; s < 600; s++) {                    // 150F up to 198F in ten minutes at idle
            long t = s * 1000L;
            put(v, t, 150 + 48 * s / 600.0, 720, 0);
            T.eq(null, g.sample(v, t), "no warning while warming");
        }
    }

    public static void overheatAtIdleWarnsOnceWhenClimbingFastThenOnceAtHot() {
        OverheatGuard g = new OverheatGuard();
        LiveValues v = new LiveValues();
        int climb = -1, hot = -1, n = 0;
        // fan fuse blown: 205F at 12F a minute at idle reaches 253F after four minutes
        for (int s = 0; s < 330; s++) {
            long t = s * 1000L;
            put(v, t, Math.min(253, 205 + 12 * s / 60.0), 720, 0);
            OverheatGuard.Alert a = g.sample(v, t);
            if (a == null) continue;
            n++;
            if (a.kind == OverheatGuard.Kind.CLIMBING) climb = s;
            if (a.kind == OverheatGuard.Kind.HOT) hot = s;
            if (a.kind == OverheatGuard.Kind.CLIMBING)
                T.ok(a.message.contains("Coolant climbing fast") && a.message.contains("is the fan running?"), a.message);
        }
        T.ok(climb >= 30 && climb <= 45, "climbing warning once the rise is measured, at " + climb);
        T.ok(hot > 90 && hot < 110, "hot warning when it passes 225F, at " + hot);
        T.eq(2, n, "one alert per event, no nagging while it stays at 253F");
        T.ok(g.line().startsWith("Engine hot"), "the dash line stands: " + g.line());
    }

    public static void realDriveOverheatTo253WarnsAt225() {
        OverheatGuard g = new OverheatGuard();
        LiveValues v = new LiveValues();
        OverheatGuard.Alert first = null;
        for (int s = 0; s < 120; s++) {                    // 248 -> 253F at about 12F a minute, idling
            long t = s * 1000L;
            put(v, t, Math.min(253, 248 + 12 * s / 60.0), 700, 0);
            OverheatGuard.Alert a = g.sample(v, t);
            if (first == null) first = a;
        }
        T.ok(first != null && first.kind == OverheatGuard.Kind.HOT, "already over 225F: warns");
    }

    public static void fastClimbOnTheMoveOrBelow200DoesNotWarn() {
        OverheatGuard g = new OverheatGuard();
        LiveValues v = new LiveValues();
        for (int s = 0; s < 120; s++) {                    // 205F at 8F a minute, but at 50 mph (a hill, air is flowing)
            long t = s * 1000L;
            put(v, t, 205 + 8 * s / 60.0, 2200, 50);
            T.eq(null, g.sample(v, t), "driving at speed");
        }
    }

    public static void aGlitchedReadingDoesNotWarnAndItRearmsAfterCooling() {
        OverheatGuard g = new OverheatGuard();
        LiveValues v = new LiveValues();
        put(v, 0, 190, 720, 0);
        T.eq(null, g.sample(v, 0), "ok");
        put(v, 1000, 300, 720, 0);                         // one wild byte
        T.eq(null, g.sample(v, 1000), "one reading is held");
        put(v, 2000, 190, 720, 0);
        T.eq(null, g.sample(v, 2000), "gone again");
        int alerts = 0;
        for (int s = 3; s < 20; s++) { put(v, s * 1000L, 230, 720, 0); if (g.sample(v, s * 1000L) != null) alerts++; }
        T.eq(1, alerts, "real overheat warns once");
        for (int s = 20; s < 40; s++) { put(v, s * 1000L, 200, 720, 0); T.eq(null, g.sample(v, s * 1000L), "cooling"); }
        for (int s = 40; s < 50; s++) { put(v, s * 1000L, 230, 720, 0); if (g.sample(v, s * 1000L) != null) alerts++; }
        T.eq(2, alerts, "a new event warns again");
    }

    public static void transTempOver240WarnsOnce() {
        OverheatGuard g = new OverheatGuard();
        LiveValues v = new LiveValues();
        int n = 0;
        for (int s = 0; s < 40; s++) {
            long t = s * 1000L;
            put(v, t, 190, 2000, 40);
            v.put("trans_temp", 200 + 2.5 * s, t);          // crosses 240F at 16 s
            OverheatGuard.Alert a = g.sample(v, t);
            if (a != null) { n++; T.eq(OverheatGuard.Kind.TRANS, a.kind, "trans"); T.ok(a.message.contains("Transmission hot"), a.message); }
        }
        T.eq(1, n, "once");
        T.ok(OverheatGuard.withInputs(Collections.emptySet()).containsAll(Arrays.asList("coolant", "speed", "rpm")), "inputs");
    }

    // ---------- socket volts ----------

    public static void socketVoltsAreReadAboutEveryTwoSecondsBetweenEngineReads() throws Exception {
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("rpm", "socket_v");
        r.car.socketMv = 12613;
        int asked = 0;
        for (int i = 0; i < 40; i++) {
            r.now[0] = i * 250L;                            // 10 s of time passes in quarter seconds
            r.runner.step();
        }
        for (String s : r.car.sent) if (s.equals("60 20")) asked++;
        T.ok(asked >= 4 && asked <= 6, "about every 2 s: " + asked);
        T.near(12.613, r.values.get("socket_v", r.now[0]), 0.0001, "2 bytes big endian, 1 mV a bit");
        T.ok(r.values.get("rpm", r.now[0]) != null, "engine reads carried on between");
    }

    public static void socketVoltsWorkWithTheKeyOffAndWithOnlyThatGaugeOn() throws Exception {
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("socket_v");
        r.car.socketMv = 12100;
        r.car.engineAnswers = false;                        // key off
        T.eq(PollScheduler.Kind.READ_SOCKET, r.runner.step(), "reads at once");
        T.near(12.1, r.values.get("socket_v", 0), 0.0001, "volts with the key off");
        T.eq(PollScheduler.Kind.IDLE, r.runner.step(), "nothing else to do until it is due again");
        r.now[0] = 2100;
        T.eq(PollScheduler.Kind.READ_SOCKET, r.runner.step(), "due again");
    }

    public static void socketVoltsNeverAskedWithoutTheGaugeAndMisreadsAreDropped() throws Exception {
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("rpm");
        r.car.socketMv = 12000;
        r.steps(10);
        T.ok(!r.car.sent.contains("60 20"), "not asked");
        PollRunnerTest.Rig w = PollRunnerTest.Rig.real("socket_v");
        w.car.socketMv = 65000;
        w.steps(1);
        T.eq(null, w.values.get("socket_v", 0), "65 V is a misread");
    }

    public static void theJeepLineAllowsExactlyTheDongleVoltsFrame() {
        T.ok(Protocols.allowed(Hex.bytes("60 20")), "60 20 is on the Jeep line's list");
        for (String bad : new String[]{"60 21", "60 20 00", "60 22", "60 01 20", "60 c8", "60 ca", "60 fe", "60 1f"})
            T.ok(!Protocols.allowed(Hex.bytes(bad)), bad + " is not");
        T.eq("60 20", SilveradoProtocol.BATTERY_FRAME, "the same frame the Silverado reads");
        T.ok(Catalog.byId("socket_v").tablet && Catalog.byId("socket_v").sciIds == null, "never a Jeep-line read");
        PollScheduler s = new PollScheduler(60000, Catalog::byId);
        s.setActive(Arrays.asList("rpm", "socket_v"));
        T.eq(Source.SCI, s.primary(), "it does not make the scheduler visit the generic line");
    }

    // ---------- code history ----------

    public static void codeHistoryCountsReadsAndKeepsFirstAndLastSeen() {
        CodeHistory h = new CodeHistory();
        h.record(Arrays.asList(0x0e), 1000);
        h.record(Arrays.asList(0x0e, 0x21), 5000);
        h.record(Collections.emptyList(), 6000);            // clean read: nothing to count
        h.record(null, 7000);                               // no answer: nothing either
        h.record(Arrays.asList(0x21, 0x21), 9000);          // listed twice counts as one read
        CodeHistory.Entry a = null, b = null;
        for (CodeHistory.Entry e : h.entries()) { if (e.code == 0x0e) a = e; else b = e; }
        T.eq(2, a.reads, "first code in two reads");
        T.eq(1000L, a.firstMs, "first seen");
        T.eq(5000L, a.lastMs, "last seen");
        T.eq(2, b.reads, "second code in two reads");
        T.eq(5000L, b.firstMs, "first seen");
        T.eq(9000L, b.lastMs, "last seen");
        T.eq(0x21, h.entries().get(0).code, "most recent first");
    }

    public static void codeHistorySurvivesSavingAndClearingCodesDoesNotEraseIt() {
        CodeHistory h = new CodeHistory();
        h.record(Arrays.asList(0x0e, 0x21), 1_700_000_000_000L);
        CodeHistory back = CodeHistory.parse(h.toText());
        T.eq(h.toText(), back.toText(), "round trip");
        back.record(Collections.emptyList(), 1_700_000_100_000L);   // after a clear the list is empty
        T.eq(2, back.entries().size(), "history stays");
        T.eq(1, back.entries().get(0).reads, "reads unchanged by an empty read");
        T.ok(CodeHistory.parse("garbage").isEmpty() && CodeHistory.parse(null).isEmpty(), "bad text gives an empty history");
        CodeHistory damaged = CodeHistory.parse("code-history 1\n14 1 2 3\nnope\n15 x 2 3\n");
        T.eq(1, damaged.entries().size(), "damaged lines skipped");
        java.util.List<String> lines = back.lines(TimeZone.getTimeZone("UTC"));
        T.eq(2, lines.size(), "one block per code");
        T.ok(lines.get(0).contains("first Tue Nov 14") && lines.get(0).contains("in 1 read"), lines.get(0));
    }

    public static void codeHistoryIsCapped() {
        CodeHistory h = new CodeHistory();
        for (int i = 0; i < CodeHistory.MAX_CODES + 20; i++) h.record(Collections.singletonList(i), 1000L + i);
        T.eq(CodeHistory.MAX_CODES, h.entries().size(), "capped");
        T.eq(CodeHistory.MAX_CODES + 19, h.entries().get(0).code, "newest kept");
    }

    // ---------- charging check ----------

    private static void charge(LiveValues v, long t, double rpm, double batt, double target) {
        v.put("rpm", rpm, t);
        v.put("batt_v", batt, t);
        v.put("charge_v", target, t);
    }

    public static void normalChargingNeverWarns() {
        ChargingCheck c = new ChargingCheck();
        LiveValues v = new LiveValues();
        for (int s = 0; s < 1200; s++) {                   // batt 13.2-14.2 V, target 13.7, for 20 minutes
            long t = s * 1000L;
            charge(v, t, 720 + (s % 50), 13.7 + 0.5 * Math.sin(s / 20.0), 13.7);
            T.eq(null, c.sample(v, t), "no warning at " + s);
        }
        T.eq("", c.line(), "nothing standing");
    }

    public static void lowChargingWarnsOnceAfterRunningOverAMinuteAndTheDipLasts30s() {
        ChargingCheck c = new ChargingCheck();
        LiveValues v = new LiveValues();
        int first = -1, n = 0;
        for (int s = 0; s < 400; s++) {
            long t = s * 1000L;
            charge(v, t, 720, s < 20 ? 13.7 : 12.6, 13.7);     // dips 1.1 V under target from 20 s on
            String a = c.sample(v, t);
            if (a != null) { n++; if (first < 0) first = s; T.ok(a.startsWith("Charging low: alternator, belt or battery cables"), a); }
        }
        T.eq(1, n, "one alert");
        T.ok(first >= 60 && first <= 62, "not before the engine has run a minute: " + first);
        T.ok(c.line().startsWith("Charging low"), "stands on the dash");
    }

    public static void aShortDipOrJustStartedDoesNotWarnButOverVoltageDoes() {
        ChargingCheck c = new ChargingCheck();
        LiveValues v = new LiveValues();
        for (int s = 0; s < 200; s++) {
            long t = s * 1000L;
            boolean dip = s >= 100 && s < 120;                 // 20 s low: under the 30 s
            charge(v, t, 720, dip ? 12.4 : 13.9, 13.7);
            T.eq(null, c.sample(v, t), "short dip at " + s);
        }
        ChargingCheck d = new ChargingCheck();
        LiveValues w = new LiveValues();
        for (int s = 0; s < 30; s++) { charge(w, s * 1000L, 720, 12.0, 13.7); T.eq(null, d.sample(w, s * 1000L), "engine just started"); }
        ChargingCheck e = new ChargingCheck();
        LiveValues x = new LiveValues();
        int n = 0;
        for (int s = 0; s < 120; s++) { charge(x, s * 1000L, 2000, s < 70 ? 14.2 : 15.6, 14.0); if (e.sample(x, s * 1000L) != null) n++; }
        T.eq(1, n, "15.6 V warns once");
        T.ok(e.line().startsWith("Charging too high"), e.line());
    }

    public static void chargingRearmsOnceVoltsRecoverAndKeyOffClearsIt() {
        ChargingCheck c = new ChargingCheck();
        LiveValues v = new LiveValues();
        int n = 0;
        for (int s = 0; s < 400; s++) {
            long t = s * 1000L;
            boolean low = s < 150 || s >= 250 && s < 330;
            charge(v, t, 720, low ? 12.5 : 13.9, 13.7);
            if (c.sample(v, t) != null) n++;
        }
        T.eq(2, n, "a second event after recovery warns again");
        charge(v, 500_000, 0, 12.5, 13.7);
        c.sample(v, 500_000);
        T.eq("", c.line(), "engine off clears it");
        T.ok(ChargingCheck.withInputs(Collections.emptySet()).containsAll(Arrays.asList("rpm", "batt_v", "charge_v")), "inputs");
    }
}
