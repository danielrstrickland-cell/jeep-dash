package com.strickland.jeepdash.core;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.TimeZone;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** The Jeep Center: grouping, spec flags (including governor pressure), log listing and sorting, REC CSV, system lines, debug bundle. */
public class JeepCenterTest {
    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");

    public static void jeepGroupsAreTheSixInOrder() {
        List<CenterRows.Group> g = CenterRows.jeep();
        String[] want = {"Engine", "Fuel", "Ignition · idle", "Trans", "Electrical", "Switches"};
        T.eq(want.length, g.size(), "six groups");
        for (int i = 0; i < want.length; i++) T.eq(want[i], g.get(i).title, "group " + i);
        for (CenterRows.Group grp : g) T.ok(!grp.rows.isEmpty(), grp.title + " has rows");
    }

    public static void everyRowIdIsARealValue() {
        for (CenterRows.Row r : CenterRows.flat(CenterRows.jeep()))
            T.ok(Catalog.jeep(r.id) != null, "row " + r.id + " is in the catalog");
    }

    public static void readIdsCoverRowsAndSpecInputs() {
        java.util.Set<String> ids = CenterRows.readIds(CenterRows.jeep());
        for (String id : new String[]{"rpm", "speed", "coolant", GovPressure.ACTUAL, GovPressure.ERROR, Switches.RAW, Misfire.IDS[2], Catalog.SOCKET_V})
            T.ok(ids.contains(id), "reads " + id);
        T.ok(GovPressure.wanted(ids), "governor reads are asked for while the tab is shown");
    }

    public static void sourceTextsNameTheSciIds() {
        T.ok(CenterRows.source("rpm").startsWith("SCI F4 0a 0b"), "rpm source");
        T.eq("0a 0b", CenterRows.rawId("rpm"), "rpm raw id");
        T.eq("14 54", CenterRows.rawId(GovPressure.ACTUAL), "gov raw id");
        T.eq("calc", CenterRows.rawId(InjectorFlow.DUTY), "worked out");
    }

    public static void cellShowsValueUnitRawAndFlag() {
        LiveValues v = new LiveValues();
        v.put("rpm", 702, 100);
        v.putAnswer("rpm", new byte[]{0x0a, 0x0b, 0x15, (byte) 0xf0});
        v.put("batt_v", 14.1, 100);
        CenterRows.Row rpm = find("rpm"), batt = find("batt_v");
        CenterRows.Cell c = CenterRows.cell(rpm, v, 200);
        T.eq("702", c.text, "rpm text");
        T.eq("rpm", c.unit, "unit");
        T.ok(c.source.contains("0a 0b 15 f0"), "raw shows the answer bytes");
        T.eq(Specs.OK, CenterRows.cell(batt, v, 200).flag, "battery in spec");
        T.eq("--", CenterRows.cell(find("coolant"), v, 200).text, "no reading");
        T.ok(!CenterRows.cell(find("coolant"), v, 200).live, "not live");
    }

    public static void switchWordAndMisfiresAreFormatted() {
        T.eq("0100 0010", CenterRows.binary(0x42), "binary");
        LiveValues v = new LiveValues();
        v.put(Switches.RAW, 0x42, 10);
        CenterRows.Row word = null, bit6 = null;
        for (CenterRows.Group g : CenterRows.jeep()) for (CenterRows.Row r : g.rows) {
            if (r.label.startsWith("Input word")) word = r;
            if (r.label.startsWith("bit 6")) bit6 = r;
        }
        T.eq("0100 0010", CenterRows.cell(word, v, 20).text, "word");
        T.eq("ON", CenterRows.cell(bit6, v, 20).text, "bit 6 set");
        v.put(Switches.RAW, 0x02, 30);
        T.eq("off", CenterRows.cell(bit6, v, 40).text, "bit 6 clear");
        v.put(Misfire.IDS[0], 31, 10);
        v.put(Misfire.IDS[2], 22, 10);
        v.put(Misfire.IDS[1], 0, 10);
        T.eq("1:31 3:22", CenterRows.misfires(v, 20), "misfire text");
        T.eq(Specs.CHECK, CenterRows.cell(find(Misfire.CYLS), v, 20).flag, "misfires flagged");
    }

    // ---------- spec flags ----------

    public static void existingSpecTagsStillWork() {
        LiveValues v = new LiveValues();
        v.put("rpm", 700, 0);
        v.put("batt_v", 14.1, 0);
        T.eq(Specs.OK, Specs.tag("batt_v", v, 10), "charging ok");
        v.put("batt_v", 12.0, 0);
        T.eq(Specs.CHECK, Specs.tag("batt_v", v, 10), "charging low");
        v.put(Catalog.SOCKET_V, 14.08, 0);
        T.eq(Specs.OK, Specs.tag(Catalog.SOCKET_V, v, 10), "socket volts in band with the engine running");
    }

    public static void governorWithoutCalibrationFlagsByTheError() {
        double was = GovPressure.psiPerCount;
        GovPressure.psiPerCount = Double.NaN;
        try {
            LiveValues v = new LiveValues();
            v.put("speed", 0, 0);
            v.put(GovPressure.ACTUAL, 8, 0);
            T.eq(null, Specs.tag(GovPressure.ACTUAL, v, 10), "no error reading, no flag");
            v.put(GovPressure.TARGET, 16, 0);
            v.put(GovPressure.ERROR, 8, 0);
            T.eq(Specs.CHECK, Specs.tag(GovPressure.ACTUAL, v, 10), "error over the limit");
            v.put(GovPressure.ERROR, -2, 0);
            T.eq(Specs.OK, Specs.tag(GovPressure.ACTUAL, v, 10), "error small");
            v.put(GovPressure.ERROR, -9, 0);
            T.eq(Specs.CHECK, Specs.tag(GovPressure.ERROR, v, 10), "negative error far from target");
            v.put(GovPressure.TARGET, 202, 0);
            v.put(GovPressure.ERROR, 80, 0);
            T.eq(null, Specs.tag(GovPressure.ACTUAL, v, 10), "at cruise the target is past the line pressure: no flag");
        } finally { GovPressure.psiPerCount = was; }
    }

    public static void governorWithCalibrationUsesPsiAgainstSpeed() {
        double k = GovPressure.psiPerCount, z = GovPressure.zeroCounts;
        GovPressure.psiPerCount = 1.0;          // a test slope: 1 psi per count
        GovPressure.zeroCounts = 0;
        try {
            LiveValues v = new LiveValues();
            v.put("speed", 0, 0);
            v.put(GovPressure.ACTUAL, 9, 0);                       // 9 psi stopped: the 7 to 12 psi fault
            T.eq(Specs.CHECK, Specs.tag(GovPressure.ACTUAL, v, 10), "9 psi stopped is bad");
            v.put(GovPressure.ACTUAL, 1, 0);
            T.eq(Specs.OK, Specs.tag(GovPressure.ACTUAL, v, 10), "about 0 psi stopped is fine");
            v.put("speed", 40, 0);
            v.put(GovPressure.ACTUAL, 41, 0);
            T.eq(Specs.OK, Specs.tag(GovPressure.ACTUAL, v, 10), "41 psi at 40 mph is about 1 psi per mph");
            v.put(GovPressure.ACTUAL, 10, 0);
            T.eq(Specs.CHECK, Specs.tag(GovPressure.ACTUAL, v, 10), "10 psi at 40 mph is far off");
            CenterRows.Row act = find(GovPressure.ACTUAL);
            T.eq("10 psi", CenterRows.cell(act, v, 10).text, "the row shows psi once calibrated");
        } finally { GovPressure.psiPerCount = k; GovPressure.zeroCounts = z; }
    }

    // ---------- logs ----------

    public static void logKindsComeFromNames() {
        String[][] cases = {
                {"Jeep drive-20261121-0815.csv", "DRIVE"}, {"Jeep Fri Dec 11 5.26pm, 20 min drive.csv", "DRIVE"},
                {"Jeep Fri Dec 11 2.10pm, mark.csv", "CAPTURE"}, {"Jeep Fri Dec 11 5.26pm, end engine stopped 5.46pm.csv", "CAPTURE"},
                {"Jeep Fri Dec 11 5.26pm, end misfire P0303 5.46pm.csv", "MISFIRE"},
                {"Jeep Fri Dec 11 5.26pm, end stallwatch-fuel 5.46pm.csv", "STALL"},
                {"Jeep engine-test-20261212-0900-inj1.csv", "ENGINE_TEST"}, {"Jeep engine-tool-20261212-0900-set_idle.csv", "ENGINE_TOOL"},
                {"Jeep backup-check-20261212-0900.txt", "BACKUP_CHECK"}, {"Jeep diag-20261215-093000.csv", "DIAG_REC"},
                {"jeepdash-link-log-20261215-093000.txt", "LINK"}, {"jeepdash-crash-20261215-093000.txt", "CRASH"},
                {"jeepdash-perf-20261215-093000.txt", "PERF"}, {"jeepdash-bench-20261215-093000.txt", "BENCH"},
                {"jeepdash-graphics-20261215-093000.txt", "GRAPHICS"}, {"probe-20261215-093000.txt", "PROBE"},
                {"Silverado gm-scan-20261215.txt", "SCAN"}, {"Jeep value-scan-20261215.csv", "VALUE_SCAN"},
                {"Jeep power-run-20261215.csv", "POWER"}, {"Jeep brake-test-20261215.csv", "BRAKE"}, {"Jeep trail-20261215.gpx", "TRAIL"},
                {"jeepdash-maintenance-log-20261215.csv", "MAINTENANCE"}, {"Jeep jeepdash-debug-20261215-093000.zip", "BUNDLE"},
                {"something.bin", "OTHER"}};
        for (String[] c : cases) T.eq(c[1], CenterLogs.classify(c[0]).name(), c[0]);
    }

    public static void logsAreNewestFirstAndUnsentFilters() {
        List<CenterLogs.Entry> in = new ArrayList<>();
        in.add(new CenterLogs.Entry("Jeep diag-b.csv", "u1", 2048, 1000));
        in.add(new CenterLogs.Entry("Jeep diag-a.csv", "u2", 100, 3000));
        in.add(new CenterLogs.Entry("jeepdash-perf-x.txt", "u3", 5 * 1024 * 1024, 2000));
        in.add(new CenterLogs.Entry("Jeep diag-c.csv", "u4", 1, 3000));
        List<CenterLogs.Entry> s = CenterLogs.sorted(in);
        T.eq("Jeep diag-a.csv", s.get(0).name, "newest, name breaks a tie");
        T.eq("Jeep diag-c.csv", s.get(1).name, "same time by name");
        T.eq("jeepdash-perf-x.txt", s.get(2).name, "then 2000");
        T.eq("Jeep diag-b.csv", s.get(3).name, "oldest last");
        T.eq(3, CenterLogs.only(in, CenterLogs.Kind.DIAG_REC).size(), "only one kind");
        List<CenterLogs.Entry> un = CenterLogs.unsent(in, new HashSet<>(Arrays.asList("Jeep diag-a.csv")), "Jeep diag-c.csv");
        T.eq(2, un.size(), "sent and open ones left out");
        T.eq("2 KB", CenterLogs.sizeText(2048), "size text");
        T.eq("5.0 MB", CenterLogs.sizeText(5 * 1024 * 1024), "MB");
        T.ok(CenterLogs.summary(in).contains("3 diag rec"), "summary counts kinds");
        T.ok(CenterLogs.line(s.get(0), UTC).contains("Jeep diag-a.csv"), "line has the name");
    }

    // ---------- REC ----------

    public static void recFileNameAndRows() {
        T.eq("Jeep diag-19700101-000000.csv", CenterRec.fileName(Vehicle.JEEP, 0, UTC), "name");
        List<CenterRows.Row> rows = new ArrayList<>(Arrays.asList(find("rpm"), find("batt_v"), find(Misfire.CYLS)));
        CenterRec rec = new CenterRec(Vehicle.JEEP, rows, UTC);
        T.eq("time_ms,time,vehicle,mark,rpm,batt_v,misfire_cyls,flags\n", rec.header(), "header");
        LiveValues v = new LiveValues();
        v.put("rpm", 700, 0);
        v.put("batt_v", 12.0, 0);
        v.put(Misfire.IDS[0], 5, 0);
        String r = rec.row(0, v, 10, null);
        T.eq("0,1970-01-01 00:00:00,Jeep,,700,12,1:5,batt_v misfire_cyls\n", r, "row with flags");
        T.ok(rec.row(1000, v, 10, "stumble, rough").contains("\"stumble, rough\""), "mark is quoted");
        T.eq(2, rec.rowsWritten(), "rows counted");
        String nothing = rec.row(2000, new LiveValues(), 10, null);
        T.eq("2000,1970-01-01 00:00:02,Jeep,,,,,\n", nothing, "no readings are empty cells");
    }

    // ---------- system, tabs, bundle ----------

    public static void systemTabLinesAndFlags() {
        CenterSystem.Info i = new CenterSystem.Info();
        i.link = "LIVE"; i.readsPerSec = 9.1; i.missed5min = 3; i.socketVolts = 14.08; i.engineRpm = 700.0;
        i.backupResult = "matches 17/17"; i.backupAtMs = 0L; i.unsentLogs = 2; i.oilDueMi = 2610.0; i.build = "dash-228";
        List<CenterSystem.Group> g = CenterSystem.groups(i, UTC, Vehicle.JEEP);
        T.eq(6, g.size(), "six groups on the Jeep");
        T.eq("Link · dongle", g.get(0).title, "first");
        T.eq(Specs.OK, g.get(0).lines.get(5).flag, "socket volts ok");
        T.eq(CenterSystem.PART, g.get(1).lines.get(0).value, "part number");
        T.eq(Specs.OK, g.get(1).lines.get(1).flag, "backup matches");
        T.eq(Specs.CHECK, g.get(5).lines.get(3).flag, "unsent logs flagged");
        T.eq("in 2,610 mi", g.get(5).lines.get(4).value, "oil due");
        T.eq("--", g.get(2).lines.get(0).value, "unknown stays --");
        T.eq(5, CenterSystem.groups(i, UTC, Vehicle.SILVERADO).size(), "no engine computer group off the Jeep");
        T.ok(CenterSystem.text(g).contains("Reads/s: 9.1"), "text form");
    }

    public static void backupCheckFillsTheEngineComputerLines() throws Exception {
        FlashCheck.Result ok = FlashCheck.run(addr -> {
            for (FlashCheck.Item it : FlashCheck.TABLE) if (it.addr == addr) return it.value;
            return 0;
        }, 13.0);
        CenterSystem.Info i = new CenterSystem.Info();
        CenterSystem.applyBackup(i, ok, 5L);
        T.eq("matches 17/17", i.backupResult, "match text");
        T.eq(0x19, i.flashChecksumByte, "checksum byte");
        T.near(5300, i.revLimitRpm, 0.01, "rev limit from the flash word");
        FlashCheck.Result bad = FlashCheck.run(addr -> 0, 13.0);
        CenterSystem.Info j = new CenterSystem.Info();
        CenterSystem.applyBackup(j, bad, 0);
        T.ok(j.backupResult.startsWith("DIFFERS"), "mismatch text");
        T.eq(Specs.CHECK, CenterSystem.groups(j, UTC, Vehicle.JEEP).get(1).lines.get(1).flag, "mismatch flagged");
    }

    public static void tabsPerVehicle() {
        T.eq(java.util.Arrays.asList(CenterTabs.Tab.LIVE, CenterTabs.Tab.SYSTEM), CenterTabs.forVehicle(Vehicle.JEEP), "Jeep Center: Live, System (the Map is its own screen)");
        T.eq(java.util.Arrays.asList(CenterTabs.Tab.LIVE, CenterTabs.Tab.SYSTEM), CenterTabs.forVehicle(Vehicle.SILVERADO), "Silverado Center: Live, System");
        T.eq(java.util.Arrays.asList(CenterTabs.Tab.LIVE, CenterTabs.Tab.SYSTEM), CenterTabs.forVehicle(Vehicle.PORSCHE), "Cayenne Center: Live, System");
    }

    public static void genericRowsAreTheVehiclesOwnValues() {
        List<CenterRows.Group> g = CenterRows.generic(SilveradoCatalog.all());
        T.eq(1, g.size(), "one group");
        T.ok(!g.get(0).rows.isEmpty(), "has rows");
    }

    public static void historyKeepsSixtySeconds() {
        CenterHistory h = new CenterHistory();
        for (int t = 0; t <= 100; t++) h.add("rpm", t * 1000L, t);
        List<double[]> p = h.points("rpm");
        T.eq(61, p.size(), "61 points over 60 s");
        T.eq(40.0, p.get(0)[1], "oldest kept");
    }

    public static void debugBundleZipsWhatIsThere() throws Exception {
        DebugBundle b = new DebugBundle().add("link-log.txt", "link").add("trace.txt", "t").add("crash.txt", null).add("device.txt", "Pixel");
        byte[] z = b.zip();
        List<String> names = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(z))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) names.add(e.getName());
        }
        T.eq(Arrays.asList("contents.txt", "link-log.txt", "trace.txt", "device.txt"), names, "entries");
        T.ok(b.contents().contains("left out (nothing yet): crash.txt"), "names what is missing");
        T.eq("Jeep jeepdash-debug-1.zip", DebugBundle.fileName(Vehicle.JEEP, "1"), "name");
    }

    public static void answerBytesAreKept() {
        LiveValues v = new LiveValues();
        v.putAnswer("rpm", new byte[]{0x0a, 0x0b});
        T.eq("0a 0b", v.answer("rpm"), "hex");
        T.eq(null, v.answer("coolant"), "none");
    }

    private static CenterRows.Row find(String id) {
        for (CenterRows.Row r : CenterRows.flat(CenterRows.jeep())) if (r.id.equals(id)) return r;
        throw new IllegalStateException("no row " + id);
    }
}
