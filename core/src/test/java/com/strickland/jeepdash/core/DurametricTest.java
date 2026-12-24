package com.strickland.jeepdash.core;

import java.util.List;
import java.util.Map;

/** The cable's values and codes, checked against the Dec 24 capture and Dan's photos of Durametric's screen. */
public final class DurametricTest {
    private static byte[] h(String s) {
        String[] p = s.split(" ");
        byte[] b = new byte[p.length];
        for (int i = 0; i < p.length; i++) b[i] = (byte) Integer.parseInt(p[i], 16);
        return b;
    }

    public static void clusterValuesMatchThePhoto() {
        // replies as captured at 2:03 (photo: coolant 75.0 C, oil 68.0 C, odometer 195720 km, boost 0.00 bar)
        Map<String, Double> g3 = DurametricMap.decode(DurametricMap.CLUSTER, 3, h("1b 82 61 03 05 0a af 25 00 c2 05 0a a8 25 00 00 25 02 09 25 01 f7 25 01 ef 25 01 f1"));
        T.near(167.0, g3.get("dm_cl_coolant"), 0.01, "75.0 C is 167 F");
        T.near(154.4, g3.get("dm_cl_oil_temp"), 0.01, "68.0 C is 154.4 F");
        Map<String, Double> g2 = DurametricMap.decode(DurametricMap.CLUSTER, 2, h("12 82 61 02 24 4c 74 13 64 1e 25 00 00 05 0a 7e 25 00 00"));
        T.near(195720 * 0.621371, g2.get("dm_cl_odometer"), 0.01, "odometer 195720 km");
        Map<String, Double> g4 = DurametricMap.decode(DurametricMap.CLUSTER, 4, h("1b 82 61 04 06 64 8a 25 00 00 25 00 00 25 00 00 25 01 f3 25 01 f5 25 01 f9 25 01 a0"));
        T.near(13.8, g4.get("dm_cl_batt_v"), 0.001, "battery 13.8 V");
        Map<String, Double> g33 = DurametricMap.decode(DurametricMap.CLUSTER, 0x33, h("06 82 61 33 53 00 0d"));
        T.near(13 * 0.045 * 14.5038, g33.get("dm_cl_boost"), 0.001, "13 counts = 0.585 bar");
        T.near(0, DurametricMap.decode(DurametricMap.CLUSTER, 0x33, h("06 82 61 33 53 00 00")).get("dm_cl_boost"), 1e-9, "0.00 bar");
    }

    public static void transmissionValuesMatchThePhoto() {
        // photo 2:06: engine speed signal 660, ATF 56 C, lockup 0.200 A, ATF sensor 1.5 V, torque request 100.0 %
        T.near(660, DurametricMap.decode(DurametricMap.TIPTRONIC, 1, h("0f 82 61 01 01 96 16 01 96 15 01 96 00 11 30 20")).get("dm_tr_rpm"), 1e-9, "660 rpm");
        Map<String, Double> g6 = DurametricMap.decode(DurametricMap.TIPTRONIC, 6, h("0f 82 61 06 1a 32 6a 18 0a 14 11 20 30 94 28 82"));
        T.near(56 * 1.8 + 32, g6.get("dm_tr_atf_temp"), 0.01, "ATF 56 C");
        T.near(0.2, g6.get("dm_tr_lockup_a"), 1e-9, "0.200 A");
        T.near(1.52, DurametricMap.decode(DurametricMap.TIPTRONIC, 0x0a, h("0f 82 61 0a 1a 32 6a 06 14 4c 25 00 00 06 64 86")).get("dm_tr_atf_v"), 1e-9, "1.52 V");
        T.near(100, DurametricMap.decode(DurametricMap.TIPTRONIC, 0x0c, h("0f 82 61 0c 11 50 20 25 00 00 11 30 20 21 fe fe")).get("dm_tr_torque_req"), 1e-9, "100.0 %");
    }

    public static void aDifferentUnitOrModuleGivesNothing() {
        T.ok(DurametricMap.decode(DurametricMap.CLUSTER, 3, h("1b 82 61 03 06 0a af 25 00 c2 05 0a a8 25 00 00 25 02 09 25 01 f7 25 01 ef 25 01 f1")).get("dm_cl_coolant") == null, "kind changed: left out");
        T.ok(DurametricMap.decode(DurametricMap.TIPTRONIC, 3, h("1b 82 61 03 05 0a af 25 00 c2 05 0a a8 25 00 00 25 02 09 25 01 f7 25 01 ef 25 01 f1")).isEmpty(), "other module: nothing");
        T.ok(DurametricMap.decode(DurametricMap.CLUSTER, 3, null).isEmpty(), "no reply: nothing");
        for (DurametricMap.Spec s : DurametricMap.specs()) T.ok(PorscheCatalog.byId(s.id) != null && PorscheCatalog.byId(s.id).tablet, "catalog has " + s.id + " as a cable-fed value (never polled on the dongle)");
    }

    public static void codesUseDurametricWordingOnlyForPhotographedOnes() {
        DurametricCodes.Code a = DurametricCodes.make(DurametricCodes.ELECTRICAL, 0x03, 0xc7, 0x2e);
        T.ok(a.number == 967 && a.text.startsWith("Left direction indicator"), a.toString());
        DurametricCodes.Code b = DurametricCodes.make(DurametricCodes.ELECTRICAL, 0x05, 0x13, 0x2d);
        T.ok(b.number == 1299 && b.text == null && b.toString().startsWith("1299 (no wording yet)"), b.toString());
        DurametricCodes.Code c = DurametricCodes.make(DurametricMap.TIPTRONIC, 0x04, 0x15, 0xa8);
        T.ok(c.number == 1045 && c.lightOn(), c.toString());
        T.ok(!a.lightOn(), "2e: no warning light");
        T.ok(DurametricCodes.make(DurametricMap.TIPTRONIC, 0x03, 0xc7, 0x2e).text == null, "wording is per module");
    }

    public static void sessionReadsCodesAndGroupsThroughTheAllowlist() throws java.io.IOException {
        CableTestTest.Replay r = CableTestTest.captured();
        r.answers.put(CableTest.DTC_READ, "06 82 58 0b 03 c7 2e");
        r.answers.put(CableTest.DTC_NEXT, "05 84 58 05 d6 2a");
        CableSession s = new CableSession(r);
        T.ok(s.identity(), "cable identity");
        T.ok(s.connect("Vehicle Electrical System (955-ElecSys, part 650.303.130.31)"), "connect electrical");
        List<DurametricCodes.Code> codes = s.codes(DurametricCodes.ELECTRICAL);
        T.ok(codes != null && codes.size() == 11, "eleven records asked for: " + codes);
        T.ok(codes.get(0).number == 967 && codes.get(1).number == 1494, "first two codes");
        s.close();
        for (String f : r.sent) T.ok(CableTest.allowed(CableTestTest.hexBytes(f)), "sent only allowed: " + f);
    }

    public static void engineCodesShowTheirConvertedPCode() {
        String eng = CableTest.MODULES[0][0];
        T.ok(DurametricCodes.make(eng, 0x46, 0x0d, 0x64).toString().contains("P1525 (converted"), "17933 is P1525");
        T.ok(DurametricCodes.make(eng, 0x46, 0x05, 0x21).toString().contains("P1517"), "17925 is P1517");
        T.ok(DurametricCodes.make(eng, 0x45, 0xfb, 0x28).toString().contains("P1507"), "17915 is P1507");
        T.ok(DurametricCodes.make(eng, 0x42, 0x7e, 0x21).toString().contains("P0638"), "17022 is P0638");
        T.ok(DurametricCodes.make(eng, 0x46, 0x02, 0x68).toString().contains("P1514"), "17922 is P1514");
        T.ok(!DurametricCodes.make("Tiptronic", 0x46, 0x0d, 0x64).toString().contains("P1525"), "other modules are not converted");
    }
}
