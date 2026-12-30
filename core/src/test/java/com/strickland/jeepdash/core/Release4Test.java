package com.strickland.jeepdash.core;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Release 4: vehicle on every log, governor pressure, sensor volts, backup spot-check, trim labels, spec tags, power run, brake test, trail log. */
public class Release4Test {

    // ---------- 1. the vehicle on every log ----------

    public static void everyLogWriterSaysWhichVehicle() throws Exception {
        for (Vehicle veh : Vehicle.values()) {
            StringWriter w = new StringWriter();
            DriveLogWriter log = new DriveLogWriter(w, Arrays.asList("rpm"), veh);
            LiveValues v = new LiveValues();
            v.put("rpm", 700, 10);
            log.row(5, 10, v);
            String[] lines = w.toString().split("\n");
            String end = veh == Vehicle.JEEP ? "," : "";         // a Jeep log also names the engine computer
            T.eq("time_ms,vehicle,rpm" + (veh == Vehicle.JEEP ? ",computer" : ""), lines[0], "header column for " + veh);
            T.eq("5," + veh.logTag() + ",700.0" + end, lines[1], "row names " + veh);

            RollingCapture rc = new RollingCapture(Arrays.asList("rpm"), 1000, 1000, veh);
            LiveValues cv = new LiveValues();
            cv.put("rpm", 650, 0);
            rc.sample(0, cv);
            rc.trigger(0, "mark");
            RollingCapture.Capture c = rc.sample(1500, cv);
            T.ok(c != null, "capture finished");
            String csv = c.toCsv();
            T.ok(csv.contains("# vehicle=" + veh.logTag() + "\n"), "capture comment line");
            T.ok(csv.contains("time_ms,rel_s,vehicle,rpm\n"), "capture header");
            T.ok(csv.contains("0,0.0," + veh.logTag() + ",650.0"), "capture row");
        }
        ValueScan s = new ValueScan();
        s.record(1, new byte[]{1, 2}, false);
        T.ok(s.csv(java.util.Collections.<Integer, String>emptyMap(), Vehicle.PORSCHE).startsWith("id,vehicle,known_as,"), "scan header");
        T.ok(s.csv(java.util.Collections.<Integer, String>emptyMap(), Vehicle.PORSCHE).contains("0x01,Cayenne,,"), "scan row");
    }

    public static void vehicleTagsAreStableAndSortApart() {
        Set<String> tags = new HashSet<>();
        for (Vehicle v : Vehicle.values()) tags.add(LogNames.tag(v));
        T.eq(3, tags.size(), "one tag each");
        T.eq("Jeep ", LogNames.tag(null), "no vehicle means the Jeep");
        T.ok(!LogNames.tagged("Jeepers.csv"), "the tag has its space");
    }

    // ---------- 2. governor pressure ----------

    public static void governorFramesAreExactlyTwoAndReadOnly() {
        T.eq(Arrays.asList("61 04 00 02 14 53 01", "61 04 00 02 14 54 01"), GovPressure.frames(), "the two");
        for (String f : GovPressure.frames()) {
            T.ok(Protocols.EXTRA_READS.contains(f), f + " in the extra list");
            T.ok(Protocols.allowed(Hex.bytes(f)), f + " allowed");
        }
        String[] never = {"61 04 00 02 14 51 01", "61 04 00 02 14 55 01", "61 04 00 02 14 01 01", "61 04 00 02 14 52 01", "61 04 00 02 14 24 01", "61 04 00 02 14 26 01", "61 04 00 02 14 46 01",
                "61 04 00 02 14 00 01", "61 04 00 02 14 ff 01", "61 04 00 01 14 01", "61 04 00 03 14 52 53 01", "61 04 00 02 14 52 00",
                "61 04 00 03 14 52 00 01"};
        for (String f : never) T.ok(!Protocols.allowed(Hex.bytes(f)), f + " must not be allowed");
        Set<String> all = new HashSet<>(Protocols.EXTRA_READS);
        Set<String> expect = new HashSet<>(Misfire.frames());
        expect.add(Switches.FRAME);
        expect.addAll(GovPressure.frames());
        expect.add(TransLog.FRAME_TEMP);
        T.eq(expect, all, "nothing else is in the extra list");
        T.eq(13, all.size(), "thirteen");
    }

    public static void governorRepliesDecodeTargetActualAndTheirDifference() {
        LiveValues v = new LiveValues();
        T.ok(GovPressure.apply(GovPressure.FRAME_TARGET, new byte[]{0x14, 0x53, (byte) 0x90}, v, 100), "target");
        T.ok(GovPressure.apply(GovPressure.FRAME_ACTUAL, new byte[]{0x14, 0x54, (byte) 0x8a}, v, 100), "actual");
        T.near(144, v.get(GovPressure.TARGET, 100), 0, "raw target");
        T.near(138, v.get(GovPressure.ACTUAL, 100), 0, "raw actual");
        T.near(6, v.get(GovPressure.ERROR, 100), 0, "target less actual");
        T.ok(GovPressure.apply(GovPressure.FRAME_TARGET, new byte[]{0x14, 0x53, (byte) 0xca}, v, 2000), "target later");
        T.eq(null, v.get(GovPressure.ERROR, 2000), "readings too far apart are not compared");
        T.ok(!GovPressure.apply(GovPressure.FRAME_ACTUAL, new byte[]{0x14, 0x53, 5}, v, 100), "wrong echo");
        T.ok(!GovPressure.apply(GovPressure.FRAME_ACTUAL, new byte[]{0x2f, 0x54, 5}, v, 100), "wrong command");
        T.ok(!GovPressure.apply(GovPressure.FRAME_ACTUAL, null, v, 100), "no reply");
        T.ok(!GovPressure.apply(GovPressure.FRAME_ACTUAL, new byte[]{0x14, 0x54}, v, 100), "short reply");
        PanelData d = GovPressure.panel(v, 100);
        T.eq("138 raw", d.head, "raw counts are the headline");
        T.ok(d.lines.toString().contains("psi slope not known"), "no made-up psi: " + d.lines);
        T.eq(null, GovPressure.psi(138), "no slope, no psi");
        GovPressure.psiPerCount = 0.5;
        GovPressure.zeroCounts = 10;
        try {
            T.near(64, GovPressure.psi(138), 1e-9, "the hook turns counts into psi once set");
            T.ok(GovPressure.panel(v, 100).lines.toString().contains("64 psi"), "panel shows psi once calibrated");
        } finally {
            GovPressure.psiPerCount = Double.NaN;
            GovPressure.zeroCounts = 0;
        }
        T.eq(null, GovPressure.panel(new LiveValues(), 100), "nothing read, no panel");
    }

    public static void governorIsReadSlowlyAndOnlyWhileOnScreen() throws Exception {
        T.eq(new ArrayList<String>(), PollRunner.extraFor(Arrays.asList("rpm", "coolant")), "off screen: nothing");
        T.eq(GovPressure.frames(), PollRunner.extraFor(Arrays.asList(GovPressure.PANEL)), "panel on: the two");
        T.eq(GovPressure.frames(), PollRunner.extraFor(Arrays.asList(GovPressure.ACTUAL)), "one raw gauge on: the two");
        List<String> both = PollRunner.extraFor(Arrays.asList(GovPressure.PANEL, Misfire.STRIP));
        T.eq(11, both.size(), "nine misfire frames then two");
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("rpm", GovPressure.PANEL);
        r.car.extra.put(GovPressure.FRAME_TARGET, "14 53 90");
        r.car.extra.put(GovPressure.FRAME_ACTUAL, "14 54 8a");
        r.steps(1);
        r.car.sent.clear();
        for (int i = 0; i < 12; i++) { r.now[0] = i * 500L; r.runner.step(); }
        int govReads = 0;
        for (int i = 0; i < r.car.sent.size(); i++) {
            String s = r.car.sent.get(i);
            if (GovPressure.frames().contains(s)) {
                govReads++;
                T.eq(Protocols.SCI_SLOW, r.car.sent.get(i - 1), "slow speed before " + s);
            }
        }
        T.ok(govReads >= 3 && govReads <= 7, "one frame a second, not a flood: " + govReads);
        r.now[0] = 6000;
        T.near(144, r.values.get(GovPressure.TARGET, 6000), 0, "target read through the runner");
        T.near(6, r.values.get(GovPressure.ERROR, 6000), 0, "error worked out through the runner");
    }

    public static void governorGaugesAreInTheJeepCatalogAndPanelMaker() {
        T.ok(Catalog.jeep(GovPressure.ACTUAL) != null && Catalog.jeep(GovPressure.PANEL) != null, "in the catalog");
        T.ok(Panels.isPanel(GovPressure.PANEL) && Panels.isPanel(SensorVolts.PANEL), "panels");
        T.ok(JeepPanels.owns(GovPressure.TARGET), "the panel maker owns it");
        T.ok(Catalog.SCREEN_MADE.contains(GovPressure.ERROR), "no tablet sensors needed");
    }

    // ---------- 3. sensor volts ----------

    static void put(LiveValues v, long t, Object... kv) { for (int i = 0; i < kv.length; i += 2) v.put((String) kv[i], ((Number) kv[i + 1]).doubleValue(), t); }

    public static void sensorVoltsUseConfirmedF4IdsAndNoNewFrame() {
        int[] ids = {0x12, 0x13, 0x17, 0x15, 0x1d, 0x1b, 0x48, 0x1f};
        for (int i = 0; i < ids.length; i++) {
            Param p = Catalog.jeep(SensorVolts.IDS[i]);
            T.ok(p != null && p.sciIds.length == 1 && p.sciIds[0] == ids[i], SensorVolts.IDS[i] + " reads F4 " + Integer.toHexString(ids[i]));
            T.near(255 * 5 / 255.0, p.decode(Source.SCI, new byte[]{(byte) ids[i], (byte) 255}), 1e-9, "A x 5/255 V");
            T.near(128 * 5 / 255.0, p.decode(Source.SCI, new byte[]{(byte) ids[i], (byte) 128}), 1e-9, "half scale");
            T.ok(Protocols.allowed(Protocols.sciRequest(ids[i])), "F4 read already allowed");
        }
        Set<String> in = SensorVolts.inputs(new HashSet<>(Arrays.asList(SensorVolts.PANEL)));
        for (String id : SensorVolts.IDS) T.ok(in.contains(id), id + " is read while the panel is on screen");
        T.ok(!SensorVolts.inputs(new HashSet<>(Arrays.asList("rpm"))).contains(SensorVolts.TPS), "not read when the panel is off");
        T.ok(JeepPanels.inputs(new HashSet<>(Arrays.asList(SensorVolts.PANEL))).contains("o2_front"), "the panel maker asks for the inputs");
    }

    public static void sensorVoltsPanelListsWhatItReadsAndTagsTheSpecOnes() {
        LiveValues v = new LiveValues();
        put(v, 1000, "tps_v", 0.52, "map_v", 1.7, "coolant_v", 1.2, "rpm", 720, "speed", 0);
        PanelData d = SensorVolts.panel(v, 1000);
        T.eq(3, d.lines.size(), "three readings, three lines, none made up");
        T.eq("TPS 0.52 V", d.head, "headline is the throttle");
        T.ok(d.lines.get(0).contains("0.52 V") && d.lines.get(0).endsWith(Specs.OK), "TPS in spec at idle: " + d.lines.get(0));
        T.ok(!d.lines.get(1).contains(Specs.OK) && !d.lines.get(1).contains("!"), "MAP has no spec: " + d.lines.get(1));
        T.eq(PanelData.GOOD, d.level, "good");
        put(v, 1000, "tps_v", 1.4);
        d = SensorVolts.panel(v, 1000);
        T.ok(d.lines.get(0).endsWith("!"), "TPS out of spec at idle: " + d.lines.get(0));
        T.eq(PanelData.WARN, d.level, "worth a look");
        T.eq(null, SensorVolts.panel(new LiveValues(), 0), "no readings, no panel");
        JeepPanels.publish(v, 1000, null, null, null, null);
        T.ok(v.panel(SensorVolts.PANEL, 1000) != null, "published with the other panels");
    }

    // ---------- 6. spec tags ----------

    public static void specTagsOnlyWhenTheSpecApplies() {
        LiveValues v = new LiveValues();
        put(v, 1000, "tps_v", 0.5, "rpm", 3000, "speed", 40);
        T.eq(null, Specs.tag("tps_v", v, 1000), "closed-throttle spec means nothing while driving");
        put(v, 1000, "rpm", 700, "speed", 0);
        T.eq(Specs.OK, Specs.tag("tps_v", v, 1000), "0.5 V closed");
        put(v, 1000, "tps_v", 0.35);
        T.eq(Specs.OK, Specs.tag("tps_v", v, 1000), "bottom of the band");
        put(v, 1000, "tps_v", 1.0);
        T.eq(Specs.OK, Specs.tag("tps_v", v, 1000), "top of the band");
        put(v, 1000, "tps_v", 0.2);
        T.eq(Specs.CHECK, Specs.tag("tps_v", v, 1000), "under the band");
        put(v, 1000, "tps_v", 1.1);
        T.eq(Specs.CHECK, Specs.tag("tps_v", v, 1000), "over the band");
        put(v, 1000, "batt_v", 14.2, "rpm", 1500);
        T.eq(Specs.OK, Specs.tag("batt_v", v, 1000), "charging in spec");
        put(v, 1000, "batt_v", 13.2);
        T.eq(Specs.CHECK, Specs.tag("batt_v", v, 1000), "charging low");
        put(v, 1000, "batt_v", 15.0);
        T.eq(Specs.CHECK, Specs.tag("batt_v", v, 1000), "charging high");
        put(v, 1000, "rpm", 0, "batt_v", 12.4);
        T.eq(null, Specs.tag("batt_v", v, 1000), "engine off: no charging spec");
        put(v, 1000, "coolant", 120);
        T.eq(null, Specs.tag("coolant", v, 1000), "warming up: no tag");
        put(v, 1000, "coolant", 196);
        T.eq(Specs.OK, Specs.tag("coolant", v, 1000), "at the thermostat");
        put(v, 1000, "coolant", 230);
        T.eq(Specs.CHECK, Specs.tag("coolant", v, 1000), "hot");
        T.eq(null, Specs.tag("map_kpa", v, 1000), "no spec for it");
        T.eq(null, Specs.tag("nothing", v, 1000), "no reading");
        T.eq(195.0, Specs.THERMOSTAT_F, "thermostat 195 F");
        T.eq(49.0, Specs.FUEL_PSI, "fuel pressure 49 psi");
    }

    public static void keyOnCheckGetsTheThrottleItemWhenItIsRead() {
        KeyOnCheck k = new KeyOnCheck();
        LiveValues v = new LiveValues();
        long t = 1000;
        put(v, t, "rpm", 0, "map_kpa", 99, "baro", 99, "coolant", 70, "iat", 70, "batt_v", 12.6, SensorVolts.TPS, 0.5);
        k.sample(v, t);
        k.codesRead(0);
        t += 2000;
        put(v, t, "rpm", 0, "map_kpa", 99, "baro", 99, "coolant", 70, "iat", 70, "batt_v", 12.6, SensorVolts.TPS, 0.5);
        k.sample(v, t);
        String line = k.sample(v, t + 100);
        boolean found = false;
        for (KeyOnCheck.Item i : k.items()) if (i.name.equals("Throttle")) { found = true; T.ok(i.ok && i.text.contains(Specs.OK), i.text); }
        T.ok(found, "throttle item present: " + k.items().size());
        T.ok(KeyOnCheck.withInputs(new HashSet<String>(), false).contains(SensorVolts.TPS), "throttle volts read at key-on");
        T.ok(!KeyOnCheck.withInputs(new HashSet<String>(), true).contains(SensorVolts.TPS), "not read while driving");
    }

    // ---------- 4. backup spot-check ----------

    public static void flashCheckFrameShapeAndGate() {
        T.eq("61 04 00 04 26 00 3a 78 01", Hex.str(FlashCheck.request(0x3A78)), "26 bank hi lo, the Jeep Tune shape");
        T.eq("61 04 00 04 26 01 5a 31 01", Hex.str(FlashCheck.request(0x15A31)), "bank 1");
        T.eq("61 04 00 04 26 03 ff ff 01", Hex.str(FlashCheck.request(0x3FFFF)), "last byte of flash");
        boolean threw = false;
        try { FlashCheck.request(0x40000); } catch (IllegalArgumentException e) { threw = true; }
        T.ok(threw, "past the flash is refused");
        for (FlashCheck.Item it : FlashCheck.TABLE) {
            T.ok(Protocols.allowedFlashRead(FlashCheck.request(it.addr)), "the check's own reads pass " + it.addrText());
            T.ok(!Protocols.allowed(FlashCheck.request(it.addr)), "live data cannot send " + it.addrText());
        }
        String[] no = {"61 04 00 04 26 0f 80 00 01", "61 04 00 04 26 04 00 00 01", "61 04 00 03 26 00 00 01", "61 04 00 05 26 00 00 00 00 01",
                "61 04 00 04 27 00 00 00 01", "61 04 00 04 24 00 00 00 01", "61 04 00 04 28 00 00 00 01", "61 04 00 04 2c 00 00 00 01",
                "61 04 00 04 26 00 00 00 00", "61 04 00 05 26 00 00 00 01 01", "61 04 00 04 36 00 00 00 01", "61 04 00 04 35 01 00 00 01"};
        for (String f : no) T.ok(!Protocols.allowedFlashRead(Hex.bytes(f)), f + " must not pass");
        T.ok(!Protocols.allowedFlashRead(null), "null");
        T.ok(!Protocols.allowedWrite(FlashCheck.request(0x3A78)), "not a write either");
    }

    public static void flashCheckTableIsTheFewKnownBytes() {
        T.ok(FlashCheck.TABLE.size() >= 14 && FlashCheck.TABLE.size() <= 20, "a handful, not an image: " + FlashCheck.TABLE.size());
        boolean rev = false, sum = false;
        Set<Integer> seen = new HashSet<>();
        for (FlashCheck.Item it : FlashCheck.TABLE) {
            T.ok(seen.add(it.addr), "no repeat " + it.addrText());
            T.ok(it.addr >= 0 && it.addr <= 0x3FFFF && it.value >= 0 && it.value <= 255, "in range");
            if (it.addr == 0x3A78) { rev = true; T.eq(0xA5, it.value, "rev limit high byte"); }
            if (it.addr == 0x3A79) T.eq(0xA0, it.value, "rev limit low byte");
            if (it.addr == 0x2742) { sum = true; T.eq(0x19, it.value, "checksum byte"); }
        }
        T.ok(rev && sum, "rev limit and checksum are in");
    }

    static final java.util.Map<Integer, Integer> STOCK = new java.util.HashMap<>();
    static {
        for (FlashCheck.Item it : FlashCheck.TABLE) STOCK.put(it.addr, it.value);
    }

    public static void flashCheckReportsMatchAndMismatchPerAddress() throws Exception {
        FlashCheck.Result ok = FlashCheck.run(a -> STOCK.get(a), 12.6);
        T.eq(FlashCheck.Outcome.MATCH, ok.outcome, "all match");
        T.eq(FlashCheck.TABLE.size(), ok.matched(), "every byte");
        T.ok(ok.summary().startsWith("All "), ok.summary());
        FlashCheck.Result bad = FlashCheck.run(a -> a == 0x3A79 ? 0xB0 : STOCK.get(a), 12.6);
        T.eq(FlashCheck.Outcome.MISMATCH, bad.outcome, "one differs");
        T.eq(1, bad.mismatched(), "exactly one");
        String rep = bad.report();
        T.ok(rep.startsWith("# vehicle=Jeep\n"), "vehicle first line");
        T.ok(rep.contains("03A79  rev limit word, low byte: read B0, backup has A0  MISMATCH"), rep);
        T.ok(rep.contains("02742  checksum byte: 19 matches"), rep);
        int[] calls = {0};
        FlashCheck.Result flaky = FlashCheck.run(a -> (calls[0]++ % 2 == 0) ? -1 : STOCK.get(a), 12.6);
        T.eq(FlashCheck.Outcome.MATCH, flaky.outcome, "a byte that answers on the second ask counts");
        FlashCheck.Result dead = FlashCheck.run(a -> -1, 12.6);
        T.eq(FlashCheck.Outcome.INCOMPLETE, dead.outcome, "no answers is not a match");
        T.eq(0, dead.matched(), "none matched");
        T.ok(dead.report().contains("no answer"), "says so");
        int[] asked = {0};
        FlashCheck.run(a -> { asked[0]++; return -1; }, 12.6);
        T.ok(asked[0] <= FlashCheck.MAX_SILENT * FlashCheck.TRIES, "stops after a few silent bytes: " + asked[0]);
    }

    public static void flashAnswersAreAcceptedOnlyForTheAddressAsked() {
        T.eq(0xA5, FlashCheck.value(Hex.bytes("3a 3a 78 78 a5"), 0x3A78), "shape C, as seen on the car");
        T.eq(0xA5, FlashCheck.value(Hex.bytes("26 00 3a 78 a5"), 0x3A78), "shape A, 26 echo");
        T.eq(0xA5, FlashCheck.value(Hex.bytes("00 3a 78 a5"), 0x3A78), "shape B");
        T.eq(-1, FlashCheck.value(Hex.bytes("3a 3a 78 79 a5"), 0x3A78), "wrong address");
        T.eq(-1, FlashCheck.value(Hex.bytes("26 01 3a 78 a5"), 0x3A78), "wrong bank");
        T.eq(-1, FlashCheck.value(Hex.bytes("a5"), 0x3A78), "too short");
        T.eq(-1, FlashCheck.value(null, 0x3A78), "no answer");
    }

    static PollRunnerTest.Rig flashRig(int rpmRaw, int battRaw, int flip) {
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("rpm");
        r.car.rpmRaw = rpmRaw;
        r.car.extra.put("61 04 00 02 f4 0f 01", String.format("0f %02x", battRaw));
        for (FlashCheck.Item it : FlashCheck.TABLE) {
            int val = it.addr == flip ? it.value ^ 0xff : it.value;
            r.car.extra.put(Hex.str(FlashCheck.request(it.addr)), String.format("%02x %02x %02x %02x %02x", (it.addr >> 8) & 0xff, (it.addr >> 8) & 0xff, it.addr & 0xff, it.addr & 0xff, val));
        }
        return r;
    }

    public static void runnerChecksFlashWithTheEngineOffAndGatesIt() throws Exception {
        PollRunnerTest.Rig r = flashRig(0, 0xc8, -1);              // 0 rpm, 12.5 V
        FlashCheck.Result res = r.runner.checkFlash();
        T.eq(FlashCheck.Outcome.MATCH, res.outcome, res.summary());
        int flash = 0, firstFlash = -1;
        for (int i = 0; i < r.car.sent.size(); i++) {
            String s = r.car.sent.get(i);
            if (s.startsWith("61 04 00 04 26")) {
                if (firstFlash < 0) { firstFlash = i; T.eq(Protocols.SCI_SLOW, r.car.sent.get(i - 1), "slow speed set before the first flash read"); }
                flash++;
                T.ok(Protocols.allowedFlashRead(Hex.bytes(s)), s);
            } else if (firstFlash >= 0) T.ok(false, "only flash reads while checking: " + s);
        }
        T.eq(FlashCheck.TABLE.size(), flash, "one read per table entry");
        PollRunnerTest.Rig m = flashRig(0, 0xc8, 0x2742);
        FlashCheck.Result mm = m.runner.checkFlash();
        T.eq(FlashCheck.Outcome.MISMATCH, mm.outcome, "a changed checksum byte is caught");
        T.eq(1, mm.mismatched(), "just that one");
        PollRunnerTest.Rig run = flashRig(0x1680, 0xc8, -1);
        T.eq(FlashCheck.Outcome.ENGINE_RUNNING, run.runner.checkFlash().outcome, "engine turning: refused");
        for (String s : run.car.sent) T.ok(!s.startsWith("61 04 00 04 26"), "no flash read sent with the engine running");
        PollRunnerTest.Rig low = flashRig(0, 0xb0, -1);               // 11.0 V
        T.eq(FlashCheck.Outcome.LOW_BATTERY, low.runner.checkFlash().outcome, "low battery: refused");
        for (String s : low.car.sent) T.ok(!s.startsWith("61 04 00 04 26"), "no flash read sent on a weak battery");
    }

    public static void liveDataNeverSendsAFlashRead() throws Exception {
        PollRunnerTest.Rig r = flashRig(0, 0xc8, -1);
        r.steps(30);
        for (String s : r.car.sent) T.ok(!s.startsWith("61 04 00 04 26"), "live data sent " + s);
    }

    // ---------- 5. trim cell labels ----------

    public static void trimCellsAreLabelledFromTheStockBreakpoints() {
        T.eq("MAP under 36 kPa, under 1340 rpm", LearnedTrim.stockRange(0), "cell 0");
        T.eq("MAP under 36 kPa, 1340 to 1790 rpm", LearnedTrim.stockRange(1), "cell 1");
        T.eq("MAP under 36 kPa, over 1790 rpm", LearnedTrim.stockRange(2), "cell 2");
        T.eq("MAP 36 to 48 kPa, under 1340 rpm", LearnedTrim.stockRange(3), "cell 3 is row 1, column 0");
        T.eq("MAP 60 to 72 kPa, 1340 to 1790 rpm", LearnedTrim.stockRange(10), "cell 10: row 3, column 1");
        T.eq("MAP over 84 kPa, over 1790 rpm", LearnedTrim.stockRange(17), "last cell");
        T.eq(null, LearnedTrim.stockRange(18), "past the grid");
        T.eq(null, LearnedTrim.stockRange(-1), "negative");
        T.eq("48 to 60 kPa", LearnedTrim.mapBand(6), "row 2");
        T.eq("72 to 84 kPa", LearnedTrim.mapBand(12), "row 4");
        T.eq(6, LearnedTrim.ROWS, "six MAP rows");
        T.eq(3, LearnedTrim.COLS, "three rpm columns");
        LiveValues v = new LiveValues();
        put(v, 1000, "rpm", 700, LearnedTrim.CELL, 7, "ltft", -9);
        PanelData tx = new LearnedTrim().text(v, 1000);
        T.eq("cell 7 covers MAP 48 to 60 kPa, 1340 to 1790 rpm", tx.lines.get(0), "the trim gauge says what the cell covers");
    }

    // ---------- 7. power run ----------

    /** Constant acceleration a (m/s2) from v0 to v1 mph, readings every dtMs. */
    static PowerRun.Result drive(PowerRun p, double v0Mph, double a, long dtMs, double noiseMph, boolean gps) {
        PowerRun.Result res = null;
        double v = v0Mph * 0.44704;
        long t = 0;
        java.util.Random rnd = new java.util.Random(7);
        while (res == null && t < 40000) {
            double mph = v / 0.44704 + (noiseMph == 0 ? 0 : rnd.nextGaussian() * noiseMph);
            res = p.sample(t, 1_000_000 + t, mph, 3000.0, gps ? v / 0.44704 : null, 0.2);
            v += a * dtMs / 1000.0;
            t += dtMs;
        }
        return res;
    }

    public static void powerRunMatchesMassTimesAccelerationTimesSpeed() {
        PowerRun p = new PowerRun();
        p.setMassLb(4000);
        p.arm();
        T.eq(PowerRun.State.WAITING, p.state(), "armed");
        PowerRun.Result r = drive(p, 10, 2.5, 100, 0, false);
        T.ok(r != null, "finished: " + p.status());
        double expectAt60 = 4000 * 0.45359237 * 2.5 * (60 * 0.44704) / 745.7;       // m a v at the end
        T.near(expectAt60, r.peakWhp, expectAt60 * 0.03, "peak whp at 60 mph is m a v");
        T.near(60, r.peakAtMph, 3, "constant pull peaks at the top speed");
        T.near(3000, r.peakAtRpm, 0, "rpm at the peak carried through");
        T.ok(r.avgWhp < r.peakWhp && r.avgWhp > 0.4 * r.peakWhp, "average under the peak");
        T.near((60 - 20) * 0.44704 / 2.5, r.seconds, 0.3, "20 to 60 time");
        T.eq(PowerRun.State.DONE, p.state(), "done");
        T.ok(r.points.size() > 20, "kept the readings for the CSV");
        T.ok(r.csv(Vehicle.JEEP).startsWith("# power run:") && r.csv(Vehicle.JEEP).contains("time_s,vehicle,mph,gps_mph,rpm,accel_mps2,whp\n"), "csv header");
        T.ok(r.csv(Vehicle.JEEP).split("\n")[2].contains(",Jeep,"), "csv rows name the vehicle");
        T.ok(!r.notFlat(), "0.2 percent grade is flat");
    }

    public static void powerRunIsSteadyUnderNoiseAndChecksGps() {
        PowerRun p = new PowerRun();
        p.setMassLb(4180);
        p.arm();
        PowerRun.Result r = drive(p, 15, 2.2, 100, 0.15, true);
        T.ok(r != null, "finished");
        double expect = 4180 * 0.45359237 * 2.2 * (60 * 0.44704) / 745.7;
        T.near(expect, r.peakWhp, expect * 0.25, "noisy readings: within a quarter (the slope smooths them)");
        T.ok(!Double.isNaN(r.gpsPeakWhp), "GPS cross-check present");
        T.near(expect, r.gpsPeakWhp, expect * 0.15, "GPS figure agrees");
    }

    public static void powerRunHeavierMeansMoreAndDragIsOptional() {
        PowerRun a = new PowerRun(), b = new PowerRun(), c = new PowerRun();
        a.setMassLb(4000); b.setMassLb(5000); c.setMassLb(4000); c.setAero(true);
        a.arm(); b.arm(); c.arm();
        PowerRun.Result ra = drive(a, 15, 2.0, 100, 0, false), rb = drive(b, 15, 2.0, 100, 0, false), rc = drive(c, 15, 2.0, 100, 0, false);
        T.near(1.25, rb.peakWhp / ra.peakWhp, 0.02, "mass is proportional");
        T.ok(rc.peakWhp > ra.peakWhp + 10, "drag adds power when switched on: " + rc.peakWhp + " vs " + ra.peakWhp);
        T.ok(!ra.lines().toString().contains("estimates"), "default is off");
        T.ok(rc.lines().toString().contains("estimates"), "drag is labelled an estimate");
        T.eq(4180.0, PowerRun.DEFAULT_LB, "default ZJ 5.9 about 4,000 lb plus a driver");
    }

    public static void powerRunAbortsOnALiftAGapOrAHill() {
        PowerRun p = new PowerRun();
        p.arm();
        for (int i = 0; i < 20; i++) p.sample(i * 100L, i * 100L, 18 + i * 0.5, 2500.0, null, null);
        T.eq(PowerRun.State.RUNNING, p.state(), "running");
        T.eq(null, p.sample(2100, 2100, 24.0, 2500.0, null, null), "lifted");
        T.eq(PowerRun.State.WAITING, p.state(), "a failed try goes back to waiting, still armed");
        T.ok(p.status().contains("lifted"), p.status());
        p.arm();
        p.sample(0, 0, 25, null, null, null);
        p.sample(5000, 5000, 30, null, null, null);
        T.eq(PowerRun.State.WAITING, p.state(), "a gap in the speed readings abandons the try");
        PowerRun h = new PowerRun();
        h.arm();
        PowerRun.Result r = null;
        double v = 10;
        for (long t = 0; r == null && t < 30000; t += 100) { r = h.sample(t, t, v, null, null, 6.0); v += 0.2; }
        T.ok(r != null && r.notFlat(), "an average 6 percent grade is flagged");
        T.ok(r.lines().toString().contains("NOT FLAT"), "and says so");
        PowerRun.Result back = PowerRun.Result.parse(r.line());
        T.ok(back != null, "line parses");
        T.near(r.peakWhp, back.peakWhp, 0.1, "peak kept");
        T.eq(null, PowerRun.Result.parse("garbage"), "bad line");
        T.eq(PanelData.WARN, back.panel().level, "panel warns about a hill");
    }

    // ---------- 8. brake test ----------

    /** From mph at a constant decel g with the accelerometer reading that g (plus a little noise), readings each dtMs. */
    static BrakeTest.Result stop(BrakeTest b, double cruiseMph, double g, long dtMs, boolean accel) {
        BrakeTest.Result res = null;
        long t = 0;
        double v = cruiseMph * 0.44704;
        for (int i = 0; i < 20; i++, t += dtMs) res = b.sample(t, t, cruiseMph, accel ? 0.02 : null);      // cruising first
        while (res == null && t < 60000 && b.state() != BrakeTest.State.ABORTED) {
            v = Math.max(0, v - g * 9.80665 * dtMs / 1000.0);
            res = b.sample(t, t, v / 0.44704, accel ? g + (t % 200 == 0 ? 0.05 : 0) : null);
            t += dtMs;
        }
        return res;
    }

    public static void brakeTestGivesPeakAverageAndDistance() {
        BrakeTest b = new BrakeTest();
        b.arm();
        BrakeTest.Result r = stop(b, 40, 0.6, 100, true);
        T.ok(r != null, "finished: " + b.status());
        double v = 40 * 0.44704, d = v * v / (2 * 0.6 * 9.80665) * 3.28084;
        T.near(d, r.feet, d * 0.08, "stopping distance v squared over 2 a");
        T.near(40, r.entryMph, 1.5, "entry speed");
        T.near(0.65, r.peakG, 0.02, "peak from the accelerometer");
        T.near(0.6, r.avgGSpeed, 0.06, "average from the speed alone");
        T.near(0.6, r.avgG, 0.08, "average from the accelerometer");
        T.near(v / (0.6 * 9.80665), r.seconds, 0.4, "stopping time");
        T.ok(r.lines().toString().contains("not a calibrated brake tester"), "honest about what it is");
        T.ok(r.csv(Vehicle.JEEP).contains("time_s,vehicle,mph,accel_g\n"), "csv header");
        BrakeTest.Result back = BrakeTest.Result.parse(r.line());
        T.near(r.feet, back.feet, 0.1, "line round trip");
        T.eq(BrakeTest.State.DONE, b.state(), "done");
    }

    public static void brakeTestWorksFromSpeedAloneAndIgnoresSlowStopsAndReleases() {
        BrakeTest b = new BrakeTest();
        b.arm();
        BrakeTest.Result r = stop(b, 35, 0.4, 100, false);
        T.ok(r != null, "no accelerometer still gives a result");
        T.near(0.4, r.avgG, 0.05, "average from speed");
        BrakeTest s = new BrakeTest();
        s.arm();
        T.eq(null, stop(s, 20, 0.5, 100, true), "from 20 mph is not a brake test");
        T.eq(BrakeTest.State.WAITING, s.state(), "still waiting");
        BrakeTest rel = new BrakeTest();
        rel.arm();
        for (int i = 0; i < 20; i++) rel.sample(i * 100L, i * 100L, 40, 0.01);
        double v = 40;
        long t = 2000;
        for (int i = 0; i < 10; i++, t += 100) { v -= 1.5; rel.sample(t, t, v, 0.5); }
        for (int i = 0; i < 10; i++, t += 100) { v += 1.0; rel.sample(t, t, v, 0.0); }
        T.eq(BrakeTest.State.WAITING, rel.state(), "released the brake: waiting again");
        T.ok(rel.status().contains("released"), rel.status());
    }

    // ---------- 9. trail log ----------

    public static void trailGradeComesFromAltitudeOverDistance() {
        TrailLog t = new TrailLog();
        double lat = 40, lon = -105, alt = 1600;
        long wall = 1_700_000_000_000L;
        for (int i = 0; i < 40; i++) {
            lat += 10.0 / 111195.0;                         // 10 m north a second
            alt += 0.5;                                     // 5 percent
            t.fix(wall + i * 1000L, lat, lon, alt, 5, 10, 2.0, -1.0);
        }
        T.ok(t.size() > 30, "points kept: " + t.size());
        T.near(5.0, t.grade(), 0.5, "five percent climb");
        T.near(alt * 3.28084, t.altitudeFt(), 20, "altitude in feet (smoothed, a few feet behind)");
        T.near(390, t.distanceM(), 10, "distance walked");
        LiveValues v = new LiveValues();
        t.publish(v, 100);
        T.near(5.0, v.get(TrailLog.GRADE, 100), 0.5, "grade gauge");
        T.ok(v.get(TrailLog.ALTITUDE, 100) > 5000, "altitude gauge in feet");
    }

    public static void trailSmoothsNoisyAltitudeAndSkipsBadFixes() {
        TrailLog t = new TrailLog();
        double lat = 40;
        java.util.Random rnd = new java.util.Random(3);
        for (int i = 0; i < 80; i++) {
            lat += 10.0 / 111195.0;
            t.fix(i * 1000L, lat, -105, 1600 + rnd.nextGaussian() * 3, 5, 10, Double.NaN, Double.NaN);
        }
        T.ok(Math.abs(t.grade()) < 3, "a flat road with GPS altitude noise reads flat: " + t.grade());
        int n = t.size();
        T.ok(!t.fix(90000, lat + 0.001, -105, 1600, 80, 10, 0, 0), "an inaccurate fix is ignored");
        T.ok(!t.fix(91000, 95, -105, 1600, 5, 10, 0, 0), "an impossible latitude is ignored");
        T.ok(!t.fix(92000, lat, -105, 1600, 5, 10, 0, 0), "no movement, no new point");
        T.eq(n, t.size(), "nothing added");
        T.eq(null, new TrailLog().gpx(Vehicle.JEEP, "x"), "no points, no file");
        T.ok(Double.isNaN(new TrailLog().grade()), "no grade yet");
    }

    public static void trailGpxIsWellFormedWithRollPitchExtensions() throws Exception {
        TrailLog t = new TrailLog();
        double lat = 40;
        for (int i = 0; i < 12; i++) { lat += 8.0 / 111195.0; t.fix(1_700_000_000_000L + i * 1000L, lat, -105, 1600 + i * 0.4, 4, 5, 3.5, -2.0); }
        String gpx = t.gpx(Vehicle.JEEP, "Jeep trail & test");
        javax.xml.parsers.DocumentBuilderFactory f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        org.w3c.dom.Document doc = f.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(gpx.getBytes("UTF-8")));
        org.w3c.dom.NodeList pts = doc.getElementsByTagNameNS("http://www.topografix.com/GPX/1/1", "trkpt");
        T.eq(t.size(), pts.getLength(), "one trkpt per point");
        T.eq("1.1", doc.getDocumentElement().getAttribute("version"), "GPX 1.1");
        T.ok(gpx.contains("<jd:roll>3.5</jd:roll>") && gpx.contains("<jd:pitch>-2.0</jd:pitch>"), "roll and pitch in extensions");
        T.ok(gpx.contains("<jd:vehicle>Jeep</jd:vehicle>") && gpx.contains("vehicle=Jeep"), "vehicle named");
        T.ok(gpx.contains("<ele>1600.0</ele>") && gpx.contains("<time>2023-11-14T"), "elevation and time");
        T.ok(gpx.contains("Jeep trail &amp; test"), "name escaped");
        T.ok(gpx.contains("<jd:grade>") || t.grade() != t.grade(), "grade once there is enough track");
    }

    // ---------- the gauges ----------

    public static void releaseFourGaugesPublishFromTheirResults() {
        LiveValues v = new LiveValues();
        JeepPanels.publishRelease4(v, 100, null, null, null);
        T.eq(null, v.panel(PowerRun.LAST, 100), "no run yet, no panel");
        PowerRun p = new PowerRun();
        p.arm();
        PowerRun.Result r = drive(p, 10, 2.5, 100, 0, false);
        BrakeTest b = new BrakeTest();
        b.arm();
        BrakeTest.Result br = stop(b, 40, 0.6, 100, true);
        TrailLog trail = new TrailLog();
        double lat = 40;
        for (int i = 0; i < 20; i++) { lat += 10.0 / 111195.0; trail.fix(i * 1000L, lat, -105, 1600 + i * 0.5, 4, 10, 0, 0); }
        JeepPanels.publishRelease4(v, 200, r, br, trail);
        T.ok(v.panel(PowerRun.LAST, 200).head.endsWith("whp peak"), "last power run card: " + v.panel(PowerRun.LAST, 200).head);
        T.ok(v.panel(BrakeTest.LAST, 200).head.contains("g peak"), "last brake test card");
        T.ok(v.get(TrailLog.GRADE, 200) != null && v.get(TrailLog.ALTITUDE, 200) != null, "grade and altitude gauges");
        T.ok(Catalog.jeep(PowerRun.LAST) != null && Catalog.jeep(BrakeTest.LAST) != null && Catalog.jeep(TrailLog.GRADE) != null
                && Catalog.jeep(TrailLog.ALTITUDE) != null, "all four are in the catalog");
        T.eq("ft", Catalog.jeep(TrailLog.ALTITUDE).unit, "altitude in feet");
        T.near(1000, Units.convert(3280.84, "ft", "m"), 0.5, "feet to metres is offered");
    }

    public static void everyNewGaugeCanBePlacedWithEditAddGauge() {
        String[] ids = {GovPressure.PANEL, GovPressure.TARGET, GovPressure.ACTUAL, GovPressure.ERROR, SensorVolts.PANEL, PowerRun.LAST,
                BrakeTest.LAST, TrailLog.GRADE, TrailLog.ALTITUDE, SensorVolts.TPS, SensorVolts.COOLANT, SensorVolts.IAT};
        for (String id : ids) T.ok(Catalog.jeep(id) != null, id + " is in the Jeep catalog (so + GAUGE offers it)");
    }

    // ---------- the menu ----------

    static List<String> menuIds(DashMenu.State st) {
        List<String> ids = new ArrayList<>();
        for (DashMenu.Group g : DashMenu.build(st)) for (DashMenu.Entry e : g.entries) ids.add(e.id);
        return ids;
    }

    public static void menuEntriesAreForTheRightVehicle() {
        DashMenu.State j = new DashMenu.State();
        j.linked = true;
        j.powerLine = "Power run";
        j.brakeLine = "Brake test";
        List<String> jeep = menuIds(j);
        for (String id : new String[]{DashMenu.FLASH_CHECK, DashMenu.POWER_RUN, DashMenu.BRAKE_TEST, DashMenu.TRAIL}) T.ok(jeep.contains(id), "Jeep has " + id);
        DashMenu.State s = new DashMenu.State();
        s.vehicle = Vehicle.SILVERADO;
        s.linked = true;
        s.powerLine = "x";
        s.brakeLine = "x";
        List<String> truck = menuIds(s);
        T.ok(!truck.contains(DashMenu.FLASH_CHECK) && !truck.contains(DashMenu.POWER_RUN) && !truck.contains(DashMenu.BRAKE_TEST), "the Silverado has no Jeep tools");
        T.ok(truck.contains(DashMenu.TRAIL), "the trail log works in any vehicle");
        DashMenu.State off = new DashMenu.State();
        T.ok(!menuIds(off).contains(DashMenu.FLASH_CHECK), "no backup check without the link");
    }
}
