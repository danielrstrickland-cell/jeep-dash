package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** The third vehicle: a 2003 Silverado (J1979 over J1850 VPW), its catalog, protocol messages, looks and menu. */
public class SilveradoTest {

    private static byte[] b(String hex) { return Hex.bytes(hex); }

    /** A reply from the engine computer with its CRC added. */
    private static byte[] reply(String hexWithoutCrc) {
        byte[] m = b(hexWithoutCrc);
        byte[] r = Arrays.copyOf(m, m.length + 1);
        r[m.length] = (byte) SilveradoProtocol.crc(m, m.length);
        return r;
    }

    // ---------------- the vehicle choice ----------------

    public static void vehicleIdsAndKeys() {
        T.eq(Vehicle.JEEP, Vehicle.of(null), "default is the Jeep");
        T.eq(Vehicle.JEEP, Vehicle.of("nonsense"), "unknown is the Jeep");
        T.eq(Vehicle.PORSCHE, Vehicle.of("porsche"), "porsche");
        T.eq(Vehicle.SILVERADO, Vehicle.of("silverado"), "silverado");
        T.eq("gearing", Vehicle.JEEP.key("gearing"), "the Jeep's keys are as before");
        T.eq("gearing_p", Vehicle.PORSCHE.key("gearing"), "the Cayenne's");
        T.eq("gearing_s", Vehicle.SILVERADO.key("gearing"), "the Silverado's");
        T.eq("layout_xp", Vehicle.JEEP.layoutKey("xp"), "Jeep layout key unchanged");
        T.eq("layout_p_gt", Vehicle.PORSCHE.layoutKey("p_gt"), "Cayenne layout key unchanged");
        T.eq("layout_xp_s", Vehicle.SILVERADO.layoutKey("xp"), "the Silverado's XP layout is its own");
        T.eq("layout_s_grid", Vehicle.SILVERADO.layoutKey("s_grid"), "its own look");
        T.eq("Chevy Silverado", Vehicle.SILVERADO.menuName, "menu wording");
        T.eq("Silverado Dash", Vehicle.SILVERADO.title, "title");
    }

    public static void catalogFollowsTheChosenVehicle() {
        try {
            Catalog.useVehicle("silverado");
            T.ok(Catalog.silverado() && !Catalog.porsche(), "only the Silverado");
            T.eq(Vehicle.SILVERADO, Catalog.vehicle(), "vehicle()");
            T.eq(SilveradoCatalog.all().size(), Catalog.all().size(), "its whole list");
            T.ok(Catalog.byId("trans_temp") != null && Catalog.byId("map_v") == null && Catalog.byId("oil_temp") == null,
                    "Silverado values only");
            Catalog.useVehicle("porsche");
            T.ok(Catalog.porsche() && !Catalog.silverado(), "only the Porsche");
        } finally {
            Catalog.useVehicle("jeep");
        }
        T.ok(!Catalog.porsche() && !Catalog.silverado() && Catalog.byId("map_v") != null, "back to the Jeep");
    }

    // ---------------- the VPW messages ----------------

    public static void crcMatchesTheKnownSupportedPidsRequest() {
        byte[] m = b("68 6a f1 01 00");
        T.eq(0x17, SilveradoProtocol.crc(m, m.length), "68 6A F1 01 00 has CRC 17");
        T.eq("68 6a f1 01 00 17", SilveradoProtocol.hex(SilveradoProtocol.currentData(0)), "the whole request");
    }

    public static void crcOfTheOtherMessages() {
        T.eq("68 6a f1 03 cd", SilveradoProtocol.hex(SilveradoProtocol.readCodes()), "mode 03");
        T.eq("68 6a f1 04 9e", SilveradoProtocol.hex(SilveradoProtocol.clearCodes()), "mode 04");
        T.eq("68 6a f1 01 0c " + Hex.str(new byte[]{(byte) SilveradoProtocol.crc(b("68 6a f1 01 0c"), 5)}),
                SilveradoProtocol.hex(SilveradoProtocol.currentData(0x0c)), "rpm request");
        T.eq("68 6a f1 22 19 40 " + Hex.str(new byte[]{(byte) SilveradoProtocol.crc(b("68 6a f1 22 19 40"), 6)}),
                SilveradoProtocol.hex(SilveradoProtocol.enhancedRead(0x1940)), "GM request layout in one place");
    }

    public static void wrappedLikeTheJeepsGenericRead() {
        T.eq("61 04 00 06 68 6a f1 01 00 17 01", Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0))),
                "dongle frame (assumed shape)");
    }

    public static void theLinkWaitsForTheProbeAndSavedSettingParses() {
        T.ok(!SilveradoProtocol.linkReady(null) && !SilveradoProtocol.linkReady("") && !SilveradoProtocol.linkReady("01A"),
                "nothing saved, or a known other line: not ready");
        T.ok(SilveradoProtocol.linkReady("04B"), "saved");
        T.eq("04B", SilveradoProtocol.Link.parse("04b").toPref(), "round trip");
        T.eq("Silverado link: run Diagnostics \u203a Find truck link", SilveradoProtocol.WAITING_STATUS, "the status line");
    }

    public static void repliesAreCheckedByHeaderModeAndCrc() {
        byte[] ok = reply("48 6b 10 41 0c 1a f8");
        T.eq(Arrays.asList(0x0c, 0x1a, 0xf8), asList(SilveradoProtocol.replyData(ok, 1)), "data after the mode byte");
        byte[] bad = ok.clone();
        bad[bad.length - 1] ^= 1;
        T.eq(null, SilveradoProtocol.replyData(bad, 1), "wrong CRC");
        T.eq(null, SilveradoProtocol.replyData(ok, 3), "wrong mode");
        T.eq(null, SilveradoProtocol.replyData(reply("48 6b 11 41 0c 1a f8"), 1), "not from the engine computer");
    }

    private static List<Integer> asList(byte[] d) {
        List<Integer> out = new ArrayList<>();
        if (d != null) for (byte x : d) out.add(x & 0xff);
        return out;
    }

    public static void readingCodesFromMode03Replies() {
        T.eq(new ArrayList<Integer>(), SilveradoProtocol.parseCodes(Arrays.asList(reply("48 6b 10 43 00 00 00 00 00 00"))),
                "no codes");
        List<Integer> codes = SilveradoProtocol.parseCodes(Arrays.asList(
                reply("48 6b 10 43 03 01 01 71 00 00"), reply("48 6b 10 43 03 00 00 00 00 00")));
        T.eq(Arrays.asList(0x0301, 0x0171, 0x0300), codes, "two replies, padding dropped");
        T.eq(null, SilveradoProtocol.parseCodes(Arrays.asList(b("48 6b 10 43 03 01 00 00 00 00 00"))), "unsound");
        T.eq("P0301", SilveradoCodes.label(0x0301), "P code label");
        T.eq("P0171", SilveradoCodes.label(0x0171), "P code label, other");
        T.ok(SilveradoCodes.searchQuery(0x0301).contains("Silverado"), "search words name the truck");
        T.ok(MisfireCodes.first(Arrays.asList(0x0171, 0x0302), Vehicle.SILVERADO).equals("P0302"), "misfire picked out");
    }

    public static void clearAnswer() {
        T.ok(SilveradoProtocol.cleared(reply("48 6b 10 44")), "positive answer");
        T.ok(!SilveradoProtocol.cleared(reply("48 6b 10 7f 04 22")), "a refusal is not a clear");
    }

    // ---------------- the read-only list ----------------

    public static void onlyModeOneAndThreeReadsPassTheReadOnlyList() {
        T.ok(Protocols.allowed(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x0c))), "mode 01 rpm");
        T.ok(Protocols.allowed(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x00))), "mode 01 supported PIDs");
        T.ok(Protocols.allowed(SilveradoProtocol.wrap(SilveradoProtocol.readCodes())), "mode 03");
        T.ok(!Protocols.allowed(SilveradoProtocol.wrap(SilveradoProtocol.clearCodes())), "mode 04 is not a read");
        T.ok(!Protocols.allowed(SilveradoProtocol.wrap(SilveradoProtocol.enhancedRead(0x1940))), "GM mode 22 is not allowed yet");
        T.ok(!Protocols.allowed(SilveradoProtocol.wrap(SilveradoProtocol.message(0x08, 0x01))), "mode 08 control");
        T.ok(!Protocols.allowed(SilveradoProtocol.wrap(SilveradoProtocol.message(0x01, 0x0c, 0x0d))), "two PIDs");
        T.ok(!Protocols.allowed(SilveradoProtocol.wrap(SilveradoProtocol.message(0x03, 0x00))), "mode 03 with data");
        byte[] wrongCrc = SilveradoProtocol.wrap(SilveradoProtocol.readCodes());
        wrongCrc[wrongCrc.length - 2] ^= 0x55;
        T.ok(!Protocols.allowed(wrongCrc), "mode 03 with a wrong CRC");
        T.ok(!Protocols.allowed(Hex.bytes("61 04 00 05 68 6a f1 04 9e 01")), "mode 04 by hand");
        T.ok(!Protocols.allowed(Hex.bytes("61 04 00 05 68 6a f1 03 cd 02")), "wrong trailing flag");
    }

    public static void theJeepsOwnReadsAreStillAllowed() {
        T.ok(Protocols.allowed(Protocols.genericRequest(0x0c)), "ISO sum read");
        T.ok(!Protocols.allowed(Hex.bytes("61 04 00 06 68 6a f1 04 00 c7 01")), "mode 04 still refused");
    }

    public static void onlyTheModeFourClearIsAWrite() {
        T.ok(Protocols.allowedWrite(SilveradoProtocol.wrap(SilveradoProtocol.clearCodes())), "mode 04 clear");
        T.ok(!Protocols.allowedWrite(SilveradoProtocol.wrap(SilveradoProtocol.readCodes())), "a read is no write");
        T.ok(!Protocols.allowedWrite(SilveradoProtocol.wrap(SilveradoProtocol.message(0x04, 0x01))), "mode 04 with data");
        T.ok(!Protocols.allowedWrite(SilveradoProtocol.wrap(SilveradoProtocol.enhancedRead(0x1940))), "mode 22");
        T.ok(Protocols.allowedWrite(Hex.bytes(KwpCodes.CLEAR)), "Cayenne's clear still there");
    }

    // ---------------- the catalog ----------------

    public static void standardValuesDecodeFromRepliesInUsUnits() {
        Param rpm = SilveradoCatalog.byId("rpm");
        T.near(1812, rpm.decode(Source.GENERIC, reply("48 6b 10 41 0c 1c 50")), 0.01, "rpm (A*256+B)/4");
        T.near(75 * 0.621371, SilveradoCatalog.byId("speed").decode(Source.GENERIC, reply("48 6b 10 41 0d 4b")), 1e-9, "75 km/h in mph");
        T.near(154.4, SilveradoCatalog.byId("coolant").decode(Source.GENERIC, reply("48 6b 10 41 05 6c")), 0.01, "108 - 40 = 68 C = 154.4 F");
    }

    public static void valueDecodeChecksTheEchoedPid() {
        SilveradoCatalog.Value v = SilveradoCatalog.value("maf");
        T.near(9.8, v.decode(reply("48 6b 10 41 10 03 d4")), 1e-9, "MAF (A*256+B)/100 g/s");
        T.eq(null, v.decode(reply("48 6b 10 41 11 03 d4")), "another PID's reply");
        T.eq(null, v.decode(null), "nothing");
        T.near(-3.125, SilveradoCatalog.value("ltft_b1").decode(reply("48 6b 10 41 07 7c")), 1e-9, "trim (A-128)*100/128");
        T.near(24, SilveradoCatalog.value("spark").decode(reply("48 6b 10 41 0e b0")), 1e-9, "timing A/2-64");
        T.near(0.72, SilveradoCatalog.value("o2_b1s1").decode(reply("48 6b 10 41 14 90 ff")), 1e-9, "O2 volts A*0.005");
        T.near(14.2, SilveradoCatalog.value("batt_v").decode(reply("48 6b 10 41 42 37 78")), 1e-9, "module volts (A*256+B)/1000");
        T.near(11.2, SilveradoCatalog.value("map").decode(reply("48 6b 10 41 0b 4d")) , 0.05, "MAP kPa as psi");
    }

    public static void allTheRequestedStandardPidsAreThere() {
        int[] pids = {0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0b, 0x0c, 0x0d, 0x0e, 0x0f, 0x10, 0x11, 0x14, 0x15, 0x18, 0x19, 0x1f, 0x42};
        Set<Integer> have = new LinkedHashSet<>();
        for (SilveradoCatalog.Value v : SilveradoCatalog.values()) if (v.mode == 1) have.add(v.pid);
        for (int p : pids) T.ok(have.contains(p), "PID " + Integer.toHexString(p));
        T.ok(SilveradoCatalog.value("batt_v").optional, "module voltage may be missing on a 2003 truck");
        T.ok(!SilveradoCatalog.value("rpm").optional, "rpm is standard");
    }

    public static void gmReadingsAreConfirmedAndPolledWithTheRateByteRequest() {
        String[] ids = {"trans_temp", "knock_retard", "ign_volts", "oil_press", "gear_gm", "fuel_level", "run_time_gm", "target_afr", "baro_gm",
                "inj_pw_r", "maf_hz", "iac_desired", "loop_status", "ltft_b1_gm", "ltft_b2_gm"};
        int[] pids = {0x1940, 0x11a6, 0x1141, 0x115c, 0x199a, 0x132a, 0x11a1, 0x119e, 0x119d, 0x125b, 0x1250, 0x12f7, 0x1105, 0x120b, 0x123a};
        for (int i = 0; i < ids.length; i++) {
            SilveradoCatalog.Value v = SilveradoCatalog.value(ids[i]);
            T.ok(!SilveradoCatalog.unconfirmed(ids[i]), ids[i] + " is confirmed");
            T.eq(SilveradoProtocol.ENHANCED_MODE, v.mode, ids[i] + " is a mode 22 read");
            T.eq(pids[i], v.pid, ids[i] + " PID");
            byte[] req = SilveradoProtocol.wrap(v.request());
            T.eq(13, req.length, ids[i] + " request is the wrapped rate-byte form");
            T.ok(Protocols.allowed(req), ids[i] + " may be sent on the live link");
        }
        T.eq("61 04 00 08 6c 10 f1 22 19 40 01 ec 01", Hex.str(SilveradoProtocol.wrap(SilveradoCatalog.value("trans_temp").request())), "the real request of the log");
        T.eq("61 04 00 08 6c 10 f1 22 11 a6 01 03 01", Hex.str(SilveradoProtocol.wrap(SilveradoCatalog.value("knock_retard").request())), "knock, as logged");
        T.ok(SilveradoCatalog.value("tcc_slip_gm") == null && SilveradoCatalog.value("batt_v_gm") == null, "the placeholders are gone");
        T.ok(SilveradoCatalog.value("cam_retard") == null, "no cam retard (115E did not answer)");
        T.ok(SilveradoCatalog.byId(Gears.SLIP).tablet, "TCC slip stays the computed one");
        Set<String> wanted = new LinkedHashSet<>(Arrays.asList("speed", "rpm", "trans_temp", "fuel_level", "knock_retard", "mpg", "gear"));
        T.eq(new LinkedHashSet<>(Arrays.asList("speed", "rpm", "trans_temp", "fuel_level", "knock_retard", "gear_gm")), SilveradoCatalog.pollable(wanted),
                "confirmed values are polled, the Gear tile also reads the computer's gear; screen-made ones are not read");
        T.eq(0L, SilveradoCatalog.value("knock_retard").everyMs, "knock every round");
        T.eq(0L, SilveradoCatalog.value("gear_gm").everyMs, "gear every round");
        T.eq(1000L, SilveradoCatalog.value("trans_temp").everyMs, "trans temp about every second");
        for (String slow : new String[]{"run_time_gm", "baro_gm", "maf_hz", "loop_status", "fuel_level", "oil_press", "ign_volts"})
            T.ok(SilveradoCatalog.value(slow).everyMs >= 2000, slow + " is a slow one");
    }

    /** The owner's real replies of the 2026-12-11 full test. */
    public static void gmRepliesFromTheRealTruckDecode() {
        T.near(180, SilveradoCatalog.value("trans_temp").decode(b("6c f1 10 62 19 40 7a 67")), 0.5, "trans temp 7a = 82 C = 179.6, 180 F on the tile");
        T.near(0, SilveradoCatalog.value("knock_retard").decode(b("6c f1 10 62 11 a6 00 03")), 1e-9, "knock 0");
        T.near(13.7, SilveradoCatalog.value("ign_volts").decode(b("6c f1 10 62 11 41 89 7f")), 1e-9, "ignition volts 13.7");
        T.near(19.76, SilveradoCatalog.value("oil_press").decode(b("6c f1 10 62 11 5c 39 9c")), 0.05, "oil pressure 19.8 psi");
        T.near(1, SilveradoCatalog.value("gear_gm").decode(b("6c f1 10 62 19 9a 01 a4")), 1e-9, "gear 1");
        T.near(63.0, SilveradoCatalog.value("fuel_level").decode(b("6c f1 10 62 13 2a 18 9b 3b")), 0.01, "fuel 63 %");
        T.near(14, SilveradoCatalog.value("run_time_gm").decode(b("6c f1 10 62 11 a1 03 47 02")), 0.05, "run time 14 min");
        T.near(14.6, SilveradoCatalog.value("target_afr").decode(b("6c f1 10 62 11 9e 92 49")), 1e-9, "target AFR 14.6");
        T.near(101.8, SilveradoCatalog.value("baro_gm").decode(b("6c f1 10 62 11 9d f8 db")), 0.05, "baro 101.8 kPa");
        T.near(4.06, SilveradoCatalog.value("inj_pw_r").decode(b("6c f1 10 62 12 5b 01 0a 35")), 0.01, "injector pulse 4.1 ms");
        T.near(2419, SilveradoCatalog.value("maf_hz").decode(b("6c f1 10 62 12 50 13 5b 5a")), 0.5, "MAF 2419 Hz");
        T.near(30, SilveradoCatalog.value("iac_desired").decode(b("6c f1 10 62 12 f7 1e f6")), 1e-9, "IAC 30");
        T.near(1, SilveradoCatalog.value("loop_status").decode(b("6c f1 10 62 11 05 3f 9a")), 1e-9, "loop status 3f: closed");
        T.near(0, SilveradoCatalog.value("loop_status").decode(withCrc6c("62 11 05 3e")), 1e-9, "bit 0 clear: open");
        T.near(14.84, SilveradoCatalog.value("ltft_b1_gm").decode(b("6c f1 10 62 12 0b 93 c4")), 0.01, "GM long trim B1 14.8");
        T.near(10.16, SilveradoCatalog.value("ltft_b2_gm").decode(b("6c f1 10 62 12 3a 8d 22")), 0.01, "GM long trim B2 10.2");
        // the real frames carry a valid CRC; a bad CRC, another PID's answer, a refusal, and a broadcast are not readings
        T.eq(null, SilveradoCatalog.value("trans_temp").decode(b("6c f1 10 62 19 40 7a 68")), "bad CRC");
        T.eq(null, SilveradoCatalog.value("trans_temp").decode(b("6c f1 10 62 11 a6 00 03")), "another PID's answer");
        T.eq(null, SilveradoCatalog.value("trans_temp").decode(b("88 25 29 07 00 97")), "a broadcast frame");
        T.eq(null, SilveradoCatalog.value("trans_temp").decode(withCrc6c("7f 22 12")), "a refusal");
        T.eq("CLOSED", SilveradoFace.figure("loop_status", 1.0, false), "loop status text");
        T.eq("OPEN", SilveradoFace.figure("loop_status", 0.0, false), "loop status text");
        T.eq("0.0", SilveradoFace.figure("knock_retard", 0.0, false), "knock figure");
    }

    private static byte[] withCrc6c(String tail) { return reply("6c f1 10 " + tail); }

    public static void everyStandardValueHasItsPidInItsParamSoParamDecodeWorks() {
        for (SilveradoCatalog.Value v : SilveradoCatalog.values())
            if (v.mode == 1) T.eq(Integer.valueOf(v.pid), v.param.pid, v.param.id);
    }

    public static void derivedFuelAndGearValuesAreInTheCatalog() {
        for (String id : new String[]{"mpg", "mpg_avg", "fuel_used", "fuel_gph", "gear", Gears.SLIP, "normal", "gps_mph", "zero_sixty"}) {
            T.ok(SilveradoCatalog.byId(id) != null && SilveradoCatalog.byId(id).tablet, id + " is worked out by the screen");
        }
        T.eq("mph", SilveradoCatalog.byId("speed").unit, "US units");
        T.eq("°F", SilveradoCatalog.byId("coolant").unit, "US units");
        T.eq("psi", SilveradoCatalog.byId("map").unit, "US units");
    }

    // ---------------- fuel, gears, warm idle ----------------

    public static void fuelFromAirFlow() {
        FuelUse f = new FuelUse();
        double mafForTenGph = 10 * 6.17 * 14.7 * 453.59237 / 3600;       // g/s of air for 10 gal/h at 14.7:1
        f.silverado(mafForTenGph, 60.0, 1000);
        T.near(10, f.gph(1000), 1e-9, "air / 14.7 / 6.17 lb a gallon");
        T.near(6, f.mpgNow(1000), 1e-9, "60 mph on 10 gal/h");
        f.silverado(null, 60.0, 1100);
        T.eq(null, f.gph(1100), "no MAF, no fuel reading");
        T.eq(Arrays.asList("maf", "speed"), FuelUse.inputs(Vehicle.SILVERADO), "its inputs");
        Set<String> got = FuelUse.withInputs(new LinkedHashSet<>(Arrays.asList("rpm")), Arrays.asList("mpg"), Vehicle.SILVERADO, false);
        T.ok(got.contains("maf") && got.contains("speed"), "MAF and speed read for the fuel gauges");
        T.eq(FuelUse.inputs(true), FuelUse.inputs(Vehicle.PORSCHE), "Cayenne unchanged");
        T.eq(FuelUse.inputs(false), FuelUse.inputs(Vehicle.JEEP), "Jeep unchanged");
    }

    public static void silveradoGearsAreTheFourSpeed() {
        Gears g = Gears.silverado();
        T.eq(4, g.count(), "four speeds");
        long t = 0;
        for (int gear = 1; gear <= 4; gear++) {
            double k = g.topRpmPerMph() * g.ratio(gear) / g.ratio(4);
            for (int i = 0; i < 3; i++) { t += 250; g.sample(k * (20 + 8 * gear), 20 + 8 * gear, t); }
            T.eq((double) gear, g.gear(t), "gear " + gear);
        }
    }

    public static void warmIdleAndNormalReadingsForTheSilverado() {
        T.ok(NormalReadings.watched(Vehicle.SILVERADO) != NormalReadings.watched(Vehicle.JEEP), "its own list");
        T.eq(NormalReadings.watched(false), NormalReadings.watched(Vehicle.JEEP), "Jeep list unchanged");
        T.eq(NormalReadings.watched(true), NormalReadings.watched(Vehicle.PORSCHE), "Cayenne list unchanged");
        T.eq("normal_readings_s", NormalReadings.storeKey(Vehicle.SILVERADO), "its own memory");
        T.eq("normal_readings", NormalReadings.storeKey(Vehicle.JEEP), "Jeep's as before");
        T.eq("normal_readings_p", NormalReadings.storeKey(Vehicle.PORSCHE), "Cayenne's as before");
        NormalReadings n = new NormalReadings(Vehicle.SILVERADO);
        NormalReadings back = NormalReadings.restore(n.save(), Vehicle.SILVERADO);
        T.eq(Vehicle.SILVERADO, back.vehicle(), "round trip");
        T.eq(Vehicle.JEEP, NormalReadings.restore(n.save(), Vehicle.JEEP).vehicle(), "another car's memory is not taken");
        Set<String> ids = NormalReadings.withInputs(new LinkedHashSet<>(Arrays.asList("speed")), Vehicle.SILVERADO, false, true);
        T.ok(ids.contains("o2_b1s1") && ids.contains("ltft_b1") && ids.contains("coolant"), "idle values asked for");
        for (NormalReadings.Watch w : NormalReadings.watched(Vehicle.SILVERADO))
            T.ok(SilveradoCatalog.byId(w.source) != null, "watch source exists: " + w.source);
    }

    public static void jeepOnlyThingsAreOffForTheSilverado() {
        Set<String> base = new LinkedHashSet<>(Arrays.asList(TimingPulled.GAUGE));
        T.eq(base, TimingPulled.withInputs(base, base, Vehicle.SILVERADO), "no timing pulled");
        T.ok(TimingPulled.withInputs(base, base, Vehicle.JEEP).size() > 1, "Jeep keeps it");
        T.ok(!TabletWatch.wanted(Vehicle.SILVERADO) && !TabletWatch.wanted(Vehicle.PORSCHE) && TabletWatch.wanted(Vehicle.JEEP),
                "tablet heat watch is the Jeep's");
    }

    // ---------------- looks, tiles, menu ----------------

    public static void looksPerVehicle() {
        T.eq(Arrays.asList("xp", "jeep", "retro", "holo"), Arrays.asList(HoloFace.looks(Vehicle.JEEP)), "Jeep");
        T.eq(Arrays.asList("p_retro", "p_gt", "p_watch"), Arrays.asList(HoloFace.looks(Vehicle.PORSCHE)), "Cayenne");
        T.eq(Arrays.asList("s_tgrid", "s_tlist", "s_grid", "s_list", "xp", "retro"), Arrays.asList(HoloFace.looks(Vehicle.SILVERADO)), "Silverado: Terminal first, the teal Grid and List stay");
        for (String look : HoloFace.looks(Vehicle.SILVERADO)) T.ok(!HoloFace.isHolo(look), "no Holo for the Silverado");
        T.eq(Arrays.asList(HoloFace.looks(false)), Arrays.asList(HoloFace.looks(Vehicle.JEEP)), "boolean form unchanged");
    }

    public static void theGridIsTwentyTilesInTheAskedOrderFillingTheScreen() {
        try {
            Catalog.useVehicle("silverado");
            Layout l = LayoutCodec.defaultFor("s_grid", 891, 411);
            T.eq(20, l.gauges.size(), "20 tiles");
            List<String> ids = new ArrayList<>();
            for (GaugeSpec g : l.gauges) ids.add(g.paramId);
            T.eq(Arrays.asList("speed", "rpm", "gear", "trans_temp", "coolant", "mpg", "oil_press", "batt_v", "fuel_level", "iat",
                    "ltft_b1", "stft_b1", "spark", "knock_retard", "map", "load", "throttle", "maf", "target_afr", "ign_volts"), ids, "order");
            for (GaugeSpec g : l.gauges) T.ok(Catalog.byId(g.paramId) != null, "in the catalog: " + g.paramId);
            GaugeSpec first = l.gauges.get(0), last = l.gauges.get(19);
            T.ok(first.x < 10 && first.y < 10, "starts at the corner");
            T.ok(last.x + last.w > 891 - 10, "reaches the right edge");
            T.ok(last.y + last.h <= 411 - SilveradoFace.stripHeight(411) + 0.01, "leaves room for the status strip");
            T.ok(411 - (last.y + last.h) < SilveradoFace.stripHeight(411) + 1, "and no more than that");
            T.ok(first.h > 70 && first.w > 150, "big tiles");
            Layout again = LayoutCodec.decode(LayoutCodec.encode(l), "s_grid", 891, 411);
            T.eq(l.gauges.get(7), again.gauges.get(7), "survives saving");
            T.eq(20, again.gauges.size(), "all tiles survive saving at the low minimum size");
        } finally {
            Catalog.useVehicle("jeep");
        }
    }

    public static void theListIsTwoColumnsOfTenRows() {
        try {
            Catalog.useVehicle("silverado");
            Layout l = LayoutCodec.defaultFor("s_list", 891, 411);
            T.eq(20, l.gauges.size(), "20 rows");
            float leftX = l.gauges.get(0).x;
            int left = 0, right = 0;
            for (GaugeSpec g : l.gauges) {
                if (g.x == leftX) left++; else right++;
                T.ok(Catalog.byId(g.paramId) != null, "in the catalog: " + g.paramId);
            }
            T.eq(10, left, "left column");
            T.eq(10, right, "right column");
            T.eq("speed", l.gauges.get(0).paramId, "Speed first");
            T.eq("ltft_b1", l.gauges.get(10).paramId, "right column starts with the long trim");
            Layout again = LayoutCodec.decode(LayoutCodec.encode(l), "s_list", 891, 411);
            T.eq(20, again.gauges.size(), "rows survive saving");
        } finally {
            Catalog.useVehicle("jeep");
        }
    }

    public static void xpAndRetroStayAvailableWithTheTruckOwnMapPressure() {
        try {
            Catalog.useVehicle("silverado");
            for (String look : new String[]{"xp", "retro"})
                for (GaugeSpec g : LayoutCodec.defaultFor(look, 1280, 800).gauges)
                    T.ok(Catalog.byId(g.paramId) != null, look + " gauge exists on the Silverado: " + g.paramId);
        } finally {
            Catalog.useVehicle("jeep");
        }
        T.ok(LayoutCodec.defaultFor("xp", 1280, 800).activeParamIds().contains("map_kpa"), "the Jeep's XP layout is unchanged");
    }

    public static void tileFiguresReadLikeTheMockup() {
        T.eq("47", SilveradoFace.figure("speed", 47.2, false), "speed");
        T.eq("1,812", SilveradoFace.figure("rpm", 1812.0, false), "rpm with a thousands comma");
        T.eq("812", SilveradoFace.figure("rpm", 812.0, false), "rpm under 1,000");
        T.eq("19.4", SilveradoFace.figure("mpg", 19.43, false), "mpg");
        T.eq("0.72", SilveradoFace.figure("o2_b1s1", 0.72, false), "O2 volts");
        T.eq("--", SilveradoFace.figure("trans_temp", null, false), "unread GM extra shows --");
        T.eq("+3/+2", SilveradoFace.tileText("ltft_b1", 3.1, 2.3, true), "long trims on one tile");
        T.eq("−1/0", SilveradoFace.tileText("stft_b1", -0.8, 0.0, true), "short trims, zero without a sign");
        T.eq("+3/--", SilveradoFace.tileText("ltft_b1", 3.1, null, true), "a missing partner");
        T.eq("47 mph", SilveradoFace.rowText("speed", 47.0, null, false, "mph"), "list row");
        T.eq("+3.1 / +2.3 %", SilveradoFace.rowText("ltft_b1", 3.1, 2.3, true, "%"), "list pair");
        T.eq("19.4 / 16.8", SilveradoFace.rowText("mpg", 19.4, 16.8, true, "mpg"), "list mpg pair has no unit");
        T.eq("24.0 °", SilveradoFace.rowText("spark", 24.0, null, false, "°"), "list timing");
        T.eq("--", SilveradoFace.rowText("trans_temp", null, null, false, "°F"), "list: nothing read");
        T.eq("SPEED", SilveradoFace.tileName("speed", "Speed"), "caps label");
        T.eq("LTFT B1/B2", SilveradoFace.tileName("ltft_b1", "x"), "pair label");
        T.eq("O2 B1S2", SilveradoFace.tileName("o2_b1s2", "O2 B1S2"), "swapped-in reading");
        T.eq("RUN TIME", SilveradoFace.tileName("run_time", "Run time"), "run time");
        T.eq("ltft_b2", SilveradoFace.partner("s_grid", "ltft_b1"), "grid pairs the trims");
        T.eq(null, SilveradoFace.partner("s_grid", "mpg"), "grid has MPG now and trip apart");
        T.eq("mpg_avg", SilveradoFace.partner("s_list", "mpg"), "list pairs MPG now / trip");
        T.ok(SilveradoFace.withPartners("s_grid", new LinkedHashSet<>(Arrays.asList("stft_b1"))).contains("stft_b2"), "partners are read too");
    }

    public static void menuForTheSilverado() {
        DashMenu.State s = new DashMenu.State();
        s.vehicle = Vehicle.SILVERADO;
        s.look = "s_grid";
        s.linked = true;
        s.codes = true;
        s.fastAvailable = true;
        s.stallAvailable = true;
        List<String> ids = new ArrayList<>(), labels = new ArrayList<>();
        for (DashMenu.Group g : DashMenu.build(s)) for (DashMenu.Entry e : g.entries) { ids.add(e.id); labels.add(e.label); }
        T.ok(labels.contains("Vehicle: Chevy Silverado"), "the menu entry");
        for (String off : new String[]{DashMenu.FAST, DashMenu.STALL_WATCH, DashMenu.TESTS, DashMenu.SCAN, DashMenu.SOUND,
                DashMenu.PLAYER, DashMenu.LISTEN, DashMenu.PROBE, DashMenu.SERVICE, DashMenu.TRUCK})
            T.ok(!ids.contains(off), "off for the Silverado: " + off);
        for (String on : new String[]{DashMenu.CODES, DashMenu.LOGS, DashMenu.FUEL, DashMenu.NORMAL, DashMenu.TUNE_LOG,
                DashMenu.RECORD_ALL, DashMenu.SPEED_CORRECTION, DashMenu.MUSIC_BUTTON, DashMenu.VISUALIZER, DashMenu.AUTO_START,
                DashMenu.SCAN_GM, DashMenu.FULL_TEST, DashMenu.SWITCH_LOOK})
            T.ok(ids.contains(on), "carried over: " + on);
        // the Jeep still has what it had
        DashMenu.State j = new DashMenu.State();
        j.linked = true;
        j.fastAvailable = true;
        List<String> jids = new ArrayList<>();
        for (DashMenu.Group g : DashMenu.build(j)) for (DashMenu.Entry e : g.entries) jids.add(e.id);
        T.ok(jids.contains(DashMenu.FAST) && jids.contains(DashMenu.SOUND) && jids.contains(DashMenu.TESTS) && jids.contains(DashMenu.LISTEN)
                && !jids.contains(DashMenu.SCAN_GM) && !jids.contains(DashMenu.FULL_TEST), "Jeep menu unchanged");
        int full = ids.indexOf(DashMenu.FULL_TEST);
        T.ok(full >= 0 && full < ids.indexOf(DashMenu.FIND_LINK) && full < ids.indexOf(DashMenu.SCAN_GM) && full + 1 == ids.indexOf(DashMenu.FIND_LINK) && full < ids.indexOf(DashMenu.CODES), "Full truck test sits above the old items");
    }
}
