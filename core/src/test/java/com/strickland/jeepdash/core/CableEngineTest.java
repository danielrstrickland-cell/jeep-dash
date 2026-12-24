package com.strickland.jeepdash.core;

import java.util.Arrays;

/** The engine computer over the cable, replayed with the engine answers captured on Dec 23 (idle, engine running). */
public final class CableEngineTest {
    private static final String G0A = "1b 82 61 0a 01 c8 17 15 46 c6 07 7d 00 14 64 7e 05 32 69 19 62 07 05 32 94 21 85 1e";
    private static final String G0B = "1b 82 61 0b 21 ff 0b 05 0a 8e 05 0a 7c 1b 4b 93 14 40 80 21 ff 1e 3c 2b b2 3e 64 04";
    private static final String G16 = "1b 82 61 16 0f 29 03 19 bf 04 01 32 52 12 fa 28 12 7d c8 19 02 03 1a 3c 88 21 85 1b";

    private static CableTestTest.Replay engine() {
        CableTestTest.Replay r = CableTestTest.captured();
        r.answers.put("03 82 21 0a", G0A);
        r.answers.put("03 82 21 0b", G0B);
        r.answers.put("03 82 21 16", G16);
        r.answers.put("03 82 21 14", "04 82 7f 21 31");
        return r;
    }

    public static void readsTheEngineValuesLikeTheDongleDoes() throws Exception {
        CableTestTest.Replay r = engine();
        LiveValues v = new LiveValues();
        long[] clock = {1000};
        CableEngine e = new CableEngine(new CableSession(r), v, () -> clock[0]);
        e.setActive(Arrays.asList("rpm", "coolant", "baro", "dm_cl_coolant"), 0);
        T.ok(e.connect(), "engine connects on the cable");
        for (int i = 0; i < 6; i++) { T.ok(e.step() == CableEngine.Step.READ, "a read"); clock[0] += 80; }
        T.near(0xc8 * 0x17 * 0.2, v.get("rpm", clock[0]), 0.5, "engine speed from group 0a (same slot as the dongle)");
        T.ok(v.get("coolant", clock[0]) != null && v.get("baro", clock[0]) != null, "coolant and outside air pressure read");
        T.ok(v.get("dm_cl_coolant", clock[0]) == null, "cluster values are not an engine group");
        T.ok(e.goodReads() >= 3, "reads counted");
        for (String s : r.sent) T.ok(CableTest.allowed(CableTestTest.hexBytes(s)), "only allowed frames: " + s);
        T.ok(!r.sent.contains("01 41") && !r.sent.contains("06 06 00 f0 01 08 01"), "never the licence block or the setup");
    }

    public static void aRefusedGroupIsNotSilence() throws Exception {
        CableTestTest.Replay r = engine();
        LiveValues v = new LiveValues();
        CableEngine e = new CableEngine(new CableSession(r), v, () -> 1000L);
        e.setActive(Arrays.asList("cam_r"), 0);        // group 14 is refused in this replay
        T.ok(e.connect(), "connects");
        for (int i = 0; i < 8; i++) T.ok(e.step() != CableEngine.Step.SILENT, "a refusal is not the key being off");
    }

    public static void silenceMeansTheEngineIsGone() throws Exception {
        CableTestTest.Replay r = engine();
        LiveValues v = new LiveValues();
        CableEngine e = new CableEngine(new CableSession(r), v, () -> 1000L);
        e.setActive(Arrays.asList("rpm"), 0);
        T.ok(e.connect(), "connects");
        r.answers.remove("03 82 21 0a");
        CableEngine.Step s = CableEngine.Step.READ;
        for (int i = 0; i < 4 && s != CableEngine.Step.SILENT; i++) s = e.step();
        T.ok(s == CableEngine.Step.SILENT && !e.up(), "three silent reads in a row: the engine is gone");
        T.ok(v.get("rpm", 1000L) == null, "old readings are taken off the screen");
    }

    public static void silentEngineDoesNotConnect() throws Exception {
        CableTestTest.Replay r = engine();
        r.answers.remove(CableTest.MODULES[0][1]);
        CableEngine e = new CableEngine(new CableSession(r), new LiveValues(), () -> 1000L);
        T.ok(!e.connect(), "no answer to the connect message: the dongle stays the source");
    }

    public static void lookAndScanReadsComeBackInTheDongleShape() throws Exception {
        CableTestTest.Replay r = engine();
        CableEngine e = new CableEngine(new CableSession(r), new LiveValues(), () -> 1000L);
        T.ok(e.connect(), "connects");
        byte[] f = e.groupAsDongleFrame(0x0a);
        KwpBlocks.Block b = KwpBlocks.parse(0x0a, f);
        T.ok(b != null, "KwpBlocks reads it as a dongle answer");
        T.near(0xc8 * 0x17 * 0.2, b.v(0, KwpBlocks.RPM), 0.5, "same engine speed");
        T.ok(e.groupAsDongleFrame(0x51) == null && !r.sent.contains("03 82 21 51"), "the vehicle-number group is not asked");
        T.ok(e.groupAsDongleFrame(0x14) != null, "a refusal comes back as a frame too (the scan records it)");
    }

    public static void engineCodesComeBackAsTheAppsNumbers() throws Exception {
        CableTestTest.Replay r = engine();
        r.answers.put(CableTest.DTC_READ, "12 82 58 05 46 0d 64 46 05 21 45 fb 28 42 7e 21 46 02 68");
        r.answers.put(CableTest.DTC_NEXT, "05 84 58 00 00 00");
        CableEngine e = new CableEngine(new CableSession(r), new LiveValues(), () -> 1000L);
        T.ok(e.connect(), "connects");
        java.util.List<Integer> codes = e.readCodes();
        T.ok(codes != null && codes.contains(0x1525) && codes.contains(0x0638) && codes.contains(0x1514) && codes.size() == 5, "P1525, P0638, P1514 among 5: " + codes);
    }
}
