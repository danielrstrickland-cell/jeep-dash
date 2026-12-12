package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** The Silverado fixes after the first drive: key-off only on silence, volts from the dongle, trims, polled ids, the Terminal look. */
public class SilveradoFixesTest {
    private static byte[] b(String hex) { return Hex.bytes(hex); }

    private static byte[] withCrc(String hex) {
        byte[] m = b(hex);
        byte[] r = Arrays.copyOf(m, m.length + 1);
        r[m.length] = (byte) SilveradoProtocol.crc(m, m.length);
        return r;
    }

    static final String SUPPORTED = "48 6b 10 41 00 bf bf b9 94 2b";

    /** A truck that answers the bitmap, and everything else as the test says. */
    static class Truck implements SilveradoProbe.Transport {
        final List<String> sent = new ArrayList<>();
        final List<Integer> pids = new ArrayList<>();
        final List<Integer> gmPids = new ArrayList<>();
        String mode = "good";            // good | silent | wrongPid
        byte[] volts = b("31 45");       // 60 20 answer
        boolean line;

        @Override
        public DongleSession.Result send(byte[] inner, boolean wantReply, int timeoutMs) {
            String hex = Hex.str(inner);
            sent.add(hex);
            DongleSession.Result r = new DongleSession.Result();
            r.acked = true;
            if (hex.equals("60 05 03 01")) line = true;
            if (!wantReply) return r;
            if (hex.equals("60 20")) { r.data = volts; if (volts == null) r.noResponse = true; return r; }
            if (!line) { r.noResponse = true; return r; }
            byte[] msg = Arrays.copyOfRange(inner, 4, inner.length - 1);
            int pid = msg.length > 4 ? msg[4] & 0xff : -1;
            if (msg[3] == 0x01 && pid == 0x00) { r.data = b(SUPPORTED); return r; }
            if (msg[3] == 0x22 && msg[0] == 0x6c && msg.length == 8 && msg[6] == 0x01) {      // GM mode 22, rate byte form
                int gm = ((msg[4] & 0xff) << 8) | (msg[5] & 0xff);
                gmPids.add(gm);
                r.data = withCrc(String.format("6c f1 10 62 %02x %02x 40 40", gm >> 8, gm & 0xff));
                return r;
            }
            if (msg[3] != 0x01) { r.noResponse = true; return r; }
            pids.add(pid);
            if (mode.equals("silent")) { r.noResponse = true; return r; }
            if (mode.equals("wrongPid")) { r.data = withCrc("48 6b 10 41 0d 30"); return r; }   // a late speed reply
            int len = SilveradoProtocol.pidLength(pid);
            StringBuilder sb = new StringBuilder(String.format("48 6b 10 41 %02x", pid));
            for (int i = 0; i < len; i++) sb.append(" 40");
            r.data = withCrc(sb.toString());
            return r;
        }
    }

    private static SilveradoRunner runner(Truck t, LiveValues v, long[] clock, Trace trace) {
        SilveradoRunner r = new SilveradoRunner(t, v, () -> clock[0], SilveradoProtocol.Link.parse("03A"));
        r.setTimeouts(50, 50);
        if (trace != null) r.setTrace(trace);
        return r;
    }

    // ---------------- decoding ----------------

    public static void realRepliesAndTheO2AndLoadPids() {
        T.near(710.25, SilveradoCatalog.value("rpm").decodeLoose(b("48 6b 10 41 0c 0b 19 e5")), 1e-9, "real rpm reply");
        T.eq("bf bf b9 94", Hex.str(SilveradoProtocol.pidData(b("48 6b 10 41 00 bf bf b9 94 2b"), 0)), "real bitmap, crc dropped");
        // O2 PIDs 14, 15, 18, 19: two data bytes, volts = A / 200, B is the trim
        for (int pid : new int[]{0x14, 0x15, 0x18, 0x19}) {
            String id = pid == 0x14 ? "o2_b1s1" : pid == 0x15 ? "o2_b1s2" : pid == 0x18 ? "o2_b2s1" : "o2_b2s2";
            byte[] reply = withCrc(String.format("48 6b 10 41 %02x b4 80", pid));
            T.near(180 / 200.0, SilveradoCatalog.value(id).decodeLoose(reply), 1e-9, id + " = A/200 V from a framed reply");
            T.near(0.9, SilveradoCatalog.value(id).decode(reply), 1e-9, id + " strict decode agrees");
        }
        // load (04): A * 100 / 255 from the byte right after the PID, not the CRC or the PID byte
        byte[] load = withCrc("48 6b 10 41 04 33");
        T.near(20.0, SilveradoCatalog.value("load").decodeLoose(load), 1e-9, "load 0x33 = 20 %");
        T.near(20.0, SilveradoCatalog.value("load").decode(load), 1e-9, "load strict");
        T.near(2.3529411764705883, SilveradoCatalog.value("load").decodeLoose(withCrc("48 6b 10 41 04 06")), 1e-9, "6 -> 2.35 % is the byte the truck sent");
        // maf (10): (A*256+B)/100
        T.near(4.57, SilveradoCatalog.value("maf").decodeLoose(withCrc("48 6b 10 41 10 01 c9")), 1e-9, "maf 457 -> 4.57 g/s");
        T.eq(null, SilveradoCatalog.value("load").decodeLoose(withCrc("48 6b 10 41 0d 30")), "another PID's reply is not a load");
    }

    // ---------------- key off only on silence ----------------

    public static void aReplyThatDoesNotDecodeIsNotAMissAndIsLoggedOncePerMinute() throws IOException {
        Truck t = new Truck();
        LiveValues v = new LiveValues();
        long[] clock = {1000};
        Trace trace = new Trace(500);
        SilveradoRunner r = runner(t, v, clock, trace);
        r.setActive(Arrays.asList("rpm", "speed", "coolant"));
        r.poll();
        for (int i = 0; i < 20; i++) { clock[0] += 50; r.poll(); }          // good replies first
        t.mode = "wrongPid";
        int good = r.goodReads();
        for (int i = 0; i < 60; i++) { clock[0] += 50; T.ok(r.poll(), "still working"); }
        T.ok(r.vehicleAnswering(), "the truck is talking: not a key-off");
        T.ok(r.goodReads() >= good, "nothing lost");
        String log = trace.snapshot();
        int logged = 0;
        for (String line : log.split("\n")) if (line.contains("did not decode")) logged++;
        T.ok(logged >= 1 && logged <= 3, "logged once per PID (rpm, coolant, and speed decodes the wrong-pid reply): " + logged);
        T.ok(log.contains("48 6b 10 41 0d 30"), "with the raw hex");
        clock[0] += 61_000;
        for (int i = 0; i < 6; i++) { clock[0] += 50; r.poll(); }
        int again = 0;
        for (String line : trace.snapshot().split("\n")) if (line.contains("did not decode")) again++;
        T.ok(again > logged, "logged again after a minute");
    }

    public static void onlyFiveSilentReadsMeanKeyOffAndTheValuesAreNotWiped() throws IOException {
        T.eq(5, SilveradoRunner.MISSES_BEFORE_KEY_OFF, "five");
        Truck t = new Truck();
        LiveValues v = new LiveValues();
        long[] clock = {1000};
        SilveradoRunner r = runner(t, v, clock, null);
        r.setActive(Arrays.asList("rpm", "speed", "coolant"));
        r.poll();
        for (int i = 0; i < 9; i++) { clock[0] += 20; r.poll(); }
        T.ok(v.get("rpm", clock[0]) != null, "rpm is in");
        t.mode = "silent";
        for (int i = 0; i < 4; i++) { clock[0] += 20; r.poll(); }
        T.ok(r.vehicleAnswering(), "four misses: still up");
        clock[0] += 20;
        r.poll();
        T.ok(!r.vehicleAnswering(), "the fifth is a key off");
        T.ok(v.get("rpm", clock[0]) != null, "the last reading is left to go stale, not wiped");
        // the first set-up retry is after 1 s, the next after 4 s
        int before = t.sent.size();
        clock[0] += 500;
        T.ok(!r.poll(), "too early (500 ms)");
        T.eq(before, t.sent.size(), "nothing sent");
        clock[0] += 600;
        T.ok(r.poll(), "1 s after the key-off: set up again");
        T.ok(t.sent.size() > before, "set-up frames sent");
        clock[0] += 4000;
        T.ok(v.get("rpm", clock[0]) == null, "greyed by the normal stale time in the end");
    }

    public static void staleTimeFollowsTheMeasuredReadTime() {
        T.eq(3000L, SilveradoRunner.staleFor(10, 50), "short cycle: never under 3 s");
        T.eq(3000L, SilveradoRunner.staleFor(29, 30), "29 reads at 30 ms is 2.6 s: still 3 s");
        T.eq(Math.round(3 * 29 * 100.0), SilveradoRunner.staleFor(29, 100), "29 reads at 100 ms: 3 cycles = 8.7 s");
    }

    // ---------------- volts from the dongle ----------------

    public static void voltsComeFromTheDongleEveryTwoSecondsWhenThereIsNoPid42() throws IOException {
        Truck t = new Truck();
        LiveValues v = new LiveValues();
        long[] clock = {1000};
        SilveradoRunner r = runner(t, v, clock, null);
        r.setActive(Arrays.asList("rpm", "batt_v"));
        r.poll();
        T.ok(!r.supported().contains(0x42), "the truck has no PID 42");
        for (int i = 0; i < 4; i++) { clock[0] += 100; r.poll(); }
        T.near(12.613, v.get("batt_v", clock[0]), 1e-9, "12613 mV");
        int n = Collections_count(t.sent, "60 20");
        T.eq(1, n, "once so far");
        for (int i = 0; i < 40; i++) { clock[0] += 100; r.poll(); }            // 4 s
        int m = Collections_count(t.sent, "60 20");
        T.ok(m >= 2 && m <= 3, "about every 2 s: " + m);
        for (String s : t.sent) T.ok(!s.contains("f1 01 42 "), "PID 42 never asked");
        t.volts = b("00 31 45");                                              // a leading status byte: the last two bytes
        clock[0] += 2100;
        for (int i = 0; i < 3; i++) { clock[0] += 10; r.poll(); }
        T.near(12.613, v.get("batt_v", clock[0]), 1e-9, "status byte ignored");
        t.volts = b("00 05");                                                 // 5 mV: not a battery
        clock[0] += 2100;
        for (int i = 0; i < 3; i++) { clock[0] += 10; r.poll(); }
        T.near(12.613, v.get("batt_v", clock[0]), 1e-9, "out of 6-20 V is ignored, the old value stays");
        t.volts = b("ff ff");                                                 // 65.5 V
        clock[0] += 2100;
        for (int i = 0; i < 3; i++) { clock[0] += 10; r.poll(); }
        T.near(12.613, v.get("batt_v", clock[0]), 1e-9, "65 V is ignored");
        T.ok(Protocols.allowed(b("60 20")), "on the live list");
    }

    private static int Collections_count(List<String> l, String s) {
        int n = 0;
        for (String x : l) if (x.equals(s)) n++;
        return n;
    }

    public static void noVoltsTileNoVoltsRead() throws IOException {
        Truck t = new Truck();
        LiveValues v = new LiveValues();
        long[] clock = {1000};
        SilveradoRunner r = runner(t, v, clock, null);
        r.setActive(Arrays.asList("rpm", "speed"));
        r.poll();
        for (int i = 0; i < 30; i++) { clock[0] += 100; r.poll(); }
        T.eq(0, Collections_count(t.sent, "60 20"), "never asked without a VOLTS tile");
    }

    // ---------------- what is polled for the default tiles ----------------

    public static void everySupportedTileAndItsPartnerIsPolled() throws IOException {
        Catalog.useVehicle("silverado");
        try {
            for (String look : new String[]{SilveradoFace.GRID, SilveradoFace.TERM_GRID, SilveradoFace.LIST, SilveradoFace.TERM_LIST}) {
                Layout l = LayoutCodec.defaultFor(look, 891, 411);
                Set<String> ids = SilveradoFace.withPartners(look, l.activeParamIds());
                T.ok(ids.contains("ltft_b2") && ids.contains("stft_b2"), look + ": B2 trims are wanted with B1");
                if (SilveradoFace.isList(look)) T.ok(ids.contains("mpg_avg"), look + ": list partners");
                Truck t = new Truck();
                LiveValues v = new LiveValues();
                long[] clock = {1000};
                SilveradoRunner r = runner(t, v, clock, null);
                r.setActive(FuelUse.withInputs(ids, ids, Vehicle.SILVERADO, false));
                r.poll();
                for (int i = 0; i < 120; i++) { clock[0] += 20; r.poll(); }
                Set<Integer> got = new TreeSet<>(t.pids);
                got.remove(0x00);
                Set<Integer> want = new TreeSet<>(Arrays.asList(0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0b, 0x0c, 0x0d, 0x0e, 0x0f, 0x10, 0x11));
                T.eq(want, got, look + ": polled PIDs (rpm, load, maf, both banks' trims...)");
                Set<Integer> gm = new TreeSet<>(Arrays.asList(0x1940, 0x11a6, 0x199a, 0x132a, 0x115c, 0x119e, 0x1141));
                T.eq(gm, new TreeSet<>(t.gmPids), look + ": polled GM PIDs: trans temp, knock, gear, fuel, oil pressure, target AFR, ign volts");
                for (String id : ids) {
                    SilveradoCatalog.Value val = SilveradoCatalog.value(id);
                    if (val == null || val.unconfirmed || !val.hasRequest() || val.pid == 0x42) continue;
                    T.ok(v.get(id, clock[0]) != null, look + ": " + id + " has a reading");
                }
                T.ok(v.get("ltft_b2", clock[0]) != null && v.get("stft_b2", clock[0]) != null, look + ": B2 trims read");
                T.ok(v.get("batt_v", clock[0]) != null, look + ": volts through the dongle");
                T.ok(v.get("trans_temp", clock[0]) != null && v.get("oil_press", clock[0]) != null, look + ": GM readings are polled now");
                T.ok(v.get("baro_gm", clock[0]) == null, "a GM reading not on screen is not read");
            }
        } finally {
            Catalog.useVehicle("jeep");
        }
    }

    // ---------------- layout and the Terminal look ----------------

    public static void theDefaultGridHasVoltsOnceAndNoDuplicates() {
        Catalog.useVehicle("silverado");
        try {
            for (String look : new String[]{SilveradoFace.GRID, SilveradoFace.TERM_GRID}) {
                Layout l = LayoutCodec.defaultFor(look, 891, 411);
                List<String> ids = new ArrayList<>();
                for (GaugeSpec g : l.gauges) ids.add(g.paramId);
                T.eq(20, new LinkedHashSet<>(ids).size(), look + ": 20 different readings");
                T.eq("batt_v", ids.get(7), look + ": VOLTS in row 2, middle");
                T.eq("VOLTS", SilveradoFace.tileName("batt_v", "Battery"), "named VOLTS");
            }
            // a saved layout with TRANS TEMP twice and no VOLTS falls back to the default; one with VOLTS is kept
            Layout broken = LayoutCodec.defaultFor(SilveradoFace.GRID, 891, 411);
            broken.gauges.get(7).paramId = "trans_temp";
            Layout fixed = LayoutCodec.decode(LayoutCodec.encode(broken), SilveradoFace.GRID, 891, 411);
            T.eq("batt_v", fixed.gauges.get(7).paramId, "the doubled TRANS TEMP is replaced by the default");
            Layout custom = LayoutCodec.defaultFor(SilveradoFace.GRID, 891, 411);
            custom.gauges.get(0).paramId = "rpm";
            T.eq("rpm", LayoutCodec.decode(LayoutCodec.encode(custom), SilveradoFace.GRID, 891, 411).gauges.get(0).paramId,
                    "a deliberate repeat with VOLTS present is left alone");
        } finally {
            Catalog.useVehicle("jeep");
        }
    }

    public static void terminalIsTheSilveradosFirstLookAndTheTealOnesStay() {
        String[] looks = HoloFace.looks(Vehicle.SILVERADO);
        T.eq("s_tgrid", looks[0], "default for new installs");
        T.ok(Arrays.asList(looks).containsAll(Arrays.asList("s_grid", "s_list", "s_tlist")), "all four");
        for (String l : new String[]{"s_tgrid", "s_tlist"}) T.ok(SilveradoFace.isSilveradoLook(l) && SilveradoFace.isTerminal(l), l);
        T.ok(!SilveradoFace.isTerminal("s_grid"), "teal is not terminal");
        T.eq("s_tlist", SilveradoFace.otherShape("s_tgrid"), "swipe keeps the dress");
        T.eq("s_grid", SilveradoFace.otherShape("s_list"), "teal both ways");
        T.eq("layout_s_tgrid", Vehicle.SILVERADO.layoutKey("s_tgrid"), "its own layout");
        T.eq("ltft_b2", SilveradoFace.partner("s_tgrid", "ltft_b1"), "terminal grid pairs the trims");
        T.eq("o2_b2s1", SilveradoFace.partner("s_tlist", "o2_b1s1"), "terminal list pairs the o2");
    }

    public static void amberRules() {
        T.ok(SilveradoFace.watch("ltft_b1", "%", 12.0) && SilveradoFace.watch("stft_b2", "%", -10.5), "trims beyond 10 %");
        T.ok(!SilveradoFace.watch("ltft_b1", "%", 9.9) && !SilveradoFace.watch("ltft_b1", "%", null), "normal and none");
        T.ok(SilveradoFace.watch("coolant", "°F", 226.0) && !SilveradoFace.watch("coolant", "°F", 200.0), "coolant 225 F");
        T.ok(SilveradoFace.watch("coolant", "°C", 110.0) && !SilveradoFace.watch("coolant", "°C", 100.0), "in Celsius too");
        T.ok(SilveradoFace.watch("trans_temp", "°F", 201.0) && !SilveradoFace.watch("trans_temp", "°F", 180.0), "trans 200 F");
        T.ok(SilveradoFace.watch("batt_v", "V", 12.4) && SilveradoFace.watch("batt_v", "V", 15.1) && !SilveradoFace.watch("batt_v", "V", 14.2), "volts");
        T.ok(!SilveradoFace.watch("rpm", "rpm", 9000.0) && !SilveradoFace.watch(null, "", 1.0), "others never");
    }
}
