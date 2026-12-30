package com.strickland.jeepdash.core;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

/** The Kindle board: words, "—" for what is not known, parked time, refresh choice, page and JSON. */
public final class KindleBoardTest {
    private KindleBoardTest() { }

    private static final ZoneId ET = ZoneId.of("America/New_York");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 14);

    private static long at(int h, int min) { return ZonedDateTime.of(2026, 12, 14, h, min, 0, 0, ET).toInstant().toEpochMilli(); }

    /** The Jeep's tracker as the maintenance screen saves it: odometer set, oil and tire rotation logged. */
    private static MaintSchedule maint() {
        MaintSchedule m = new MaintSchedule();
        m.setOdometer(186270, DAY);
        m.log("oil", DAY.minusDays(40), 184450, "", -1);
        m.log("tires", DAY.minusDays(90), 182570, "", -1);
        m.log("trans", DAY.minusDays(200), 176000, "", -1);
        return m;
    }

    /** A drive line as LinkService stores it (see JeepDriveReport.line). */
    private static JeepDriveReport drive() {
        return JeepDriveReport.parse("j2," + at(18, 40) + ",78.00,7.50,34.00,-4.10,41.20,13.80,0,18.40,34.00");
    }

    private static KindleBoard.Data parked() {
        KindleBoard.Data d = new KindleBoard.Data();
        d.tz = TimeZone.getTimeZone(ET);
        d.nowMs = at(22, 42);
        KindleBoard.fillMaint(d, maint(), DAY);
        KindleBoard.fillDrive(d, Arrays.asList(drive()));
        d.parkedVolts = 12.62;
        d.parkedVoltsAtMs = at(22, 30);
        d.refreshSeconds = KindleBoard.refreshSeconds(false, 60, 300);
        return d;
    }

    public static void parkedBoardUsesStoredValues() {
        KindleBoard.Data d = parked();
        KindleBoard.Board b = KindleBoard.board(d);
        T.eq("'97 GRAND CHEROKEE 5.9", b.title, "title");
        T.eq("Parked 3 h 28 m", b.sub, "parked since the drive ended (18:40 + 34 min = 19:14; now 22:42)");
    }

    public static void parkedDuration() {
        T.eq("Parked 2 h 14 m", KindleBoard.parkedText(1000L, 1000L + (2 * 60 + 14) * 60_000L + 20_000L), "2 h 14 m");
        T.eq("Parked 0 h 5 m", KindleBoard.parkedText(0L, 5 * 60_000L), "under an hour");
        T.eq("Parked 26 h 0 m", KindleBoard.parkedText(0L, 26 * 3_600_000L), "over a day stays in hours");
        T.eq("Parked —", KindleBoard.parkedText(null, 5L), "no drive stored");
        T.eq("Parked —", KindleBoard.parkedText(10_000L, 5L), "clock went back");
    }

    public static void headerSaysRunning() {
        KindleBoard.Data d = parked();
        d.running = true;
        d.connected = true;
        T.eq("Running", KindleBoard.board(d).sub, "running");
    }

    public static void refreshInterval() {
        T.eq(60, KindleBoard.refreshSeconds(true, 60, 300), "running default");
        T.eq(300, KindleBoard.refreshSeconds(false, 60, 300), "parked default");
        T.eq(60, KindleBoard.refreshSeconds(true, 0, 300), "no setting: default for running");
        T.eq(300, KindleBoard.refreshSeconds(false, 60, 0), "no setting: default for parked");
        T.eq(15, KindleBoard.refreshSeconds(true, 2, 300), "never faster than 15 s");
        T.eq(3600, KindleBoard.refreshSeconds(false, 60, 99999), "never slower than an hour");
        T.eq(120, KindleBoard.refreshSeconds(true, 120, 600), "own setting");
    }

    public static void maintenanceFields() {
        KindleBoard.Board b = KindleBoard.board(parked());
        T.eq("186,270", b.odoValue, "odometer");
        T.eq("1,180 mi", b.oilValue, "oil miles left");
        T.eq("Due at 187,450 mi", b.oilNote, "oil due odometer");
        T.eq(2, b.nextLines.size(), "two next items");
        T.eq("46RE fluid, filter, bands · 1,730 mi", b.nextLines.get(0), "soonest");
        T.eq("Rotate tires · 2,300 mi", b.nextLines.get(1), "then");
    }

    public static void oilOverdueAndUnknown() {
        MaintSchedule m = new MaintSchedule();
        m.setOdometer(186270, DAY);
        m.log("oil", DAY.minusDays(120), 182000, "", -1);       // due at 185,000: 1,270 over
        KindleBoard.Data d = new KindleBoard.Data();
        KindleBoard.fillMaint(d, m, DAY);
        T.eq("1,270 mi over", KindleBoard.board(d).oilValue, "over");

        KindleBoard.Data none = new KindleBoard.Data();
        KindleBoard.fillMaint(none, new MaintSchedule(), DAY);
        KindleBoard.Board b = KindleBoard.board(none);
        T.eq("—", b.odoValue, "odometer never set");
        T.eq("—", b.oilValue, "no oil number");
        T.eq("Odometer not set", b.oilNote, "why");
        T.eq("—", b.nextLines.get(0), "nothing known to come due");

        MaintSchedule fresh = new MaintSchedule();
        fresh.setOdometer(186270, DAY);
        KindleBoard.Data nolog = new KindleBoard.Data();
        KindleBoard.fillMaint(nolog, fresh, DAY);
        T.eq("Not logged yet", KindleBoard.board(nolog).oilNote, "oil never logged");
        T.eq("186,270", KindleBoard.board(nolog).odoValue, "odometer shown without any log");
    }

    public static void batteryParkedAndLive() {
        KindleBoard.Data d = parked();
        KindleBoard.Board b = KindleBoard.board(d);
        T.eq("Battery (parked)", b.batteryLabel, "label parked");
        T.eq("12.62 V", b.batteryValue, "last parked reading");
        T.eq("Ignition-off reading, Dec 14, 10:30 PM", b.batteryNote, "with its time");
        d.connected = true;
        d.running = true;
        d.liveVolts = 13.84;
        b = KindleBoard.board(d);
        T.eq("Battery", b.batteryLabel, "label live");
        T.eq("13.84 V", b.batteryValue, "live volts");
        d.liveVolts = null;                                     // connected but no volts answer yet: back to the stored one
        T.eq("12.62 V", KindleBoard.board(d).batteryValue, "no live reading falls back to the stored one");
        d.parkedVolts = null;
        d.parkedVoltsAtMs = null;
        b = KindleBoard.board(d);
        T.eq("—", b.batteryValue, "nothing known");
        T.eq("No ignition-off reading yet", b.batteryNote, "note");
    }

    public static void lastDriveLines() {
        KindleBoard.Board b = KindleBoard.board(parked());
        T.eq("Last drive · Dec 14, 6:40 PM", b.driveLabel, "label");
        T.eq("18.4 mi · 34 min · max coolant —", b.driveLines.get(0), "no per-drive max coolant stored");
        T.eq("Idle STFT — · LTFT −4.1% · no stalls", b.driveLines.get(1), "no per-drive STFT stored");
        T.eq("Min volts 13.8 running · no warnings", b.driveLines.get(2), "volts");
    }

    public static void lastDriveWarningsAndGaps() {
        KindleBoard.Data d = parked();
        d.lastDrive = JeepDriveReport.parse("j," + at(18, 40) + ",78.00,-,-,-,-,12.40,2,3.00,9.00");
        KindleBoard.Board b = KindleBoard.board(d);
        T.eq("3.0 mi · 9 min · max coolant —", b.driveLines.get(0), "short drive");
        T.eq("Idle STFT — · LTFT — · 2 stalls", b.driveLines.get(1), "no idle reading: dashes, stalls counted");
        T.eq("Min volts 12.4 running · low charging volts", b.driveLines.get(2), "low volts warn");
        d.lastDrive = JeepDriveReport.parse("j," + at(18, 40) + ",78.00,-,-,-,-,-,1,3.00,9.00");
        b = KindleBoard.board(d);
        T.eq("Min volts — running · warnings —", b.driveLines.get(2), "volts never read");
        T.eq("Idle STFT — · LTFT — · 1 stall", b.driveLines.get(1), "one stall");
        d.lastDrive = null;
        b = KindleBoard.board(d);
        T.eq("Last drive", b.driveLabel, "no drive");
        T.eq("—", b.driveLines.get(0), "no drive stored");
    }

    public static void openCodes() {
        CodeHistory h = new CodeHistory();
        h.record(Arrays.asList(0x6b), at(8, 0));
        h.record(Arrays.asList(0x6b, 0x05), at(18, 40));
        h.record(Arrays.asList(0x6b, 0x05), at(19, 10));
        KindleBoard.Data d = new KindleBoard.Data();
        d.tz = TimeZone.getTimeZone(ET);
        KindleBoard.fillCodes(d, h, KindleBoard.lastReadText(at(19, 10), Arrays.asList(0x6b, 0x05)));
        KindleBoard.Board b = KindleBoard.board(d);
        T.eq("2 OPEN CODES", b.codesLabel, "label");
        T.ok(b.codeLines.get(0).startsWith("P0301  "), "P number first: " + b.codeLines.get(0));
        T.ok(b.codeLines.get(0).endsWith(" · in 3 reads"), "reads: " + b.codeLines.get(0));
        T.ok(b.codeLines.get(1).startsWith("P1682  "), "second code: " + b.codeLines.get(1));
        T.eq("Last read Dec 14, 7:10 PM", b.codeLines.get(2), "time of the read");
    }

    public static void noOpenCodesAndNeverRead() {
        KindleBoard.Data d = new KindleBoard.Data();
        d.tz = TimeZone.getTimeZone(ET);
        KindleBoard.Board b = KindleBoard.board(d);
        T.eq("OPEN CODES", b.codesLabel, "never read");
        T.eq("—", b.codeLines.get(0), "unknown, not 'none'");
        T.eq(1, b.codeLines.size(), "no read time");
        KindleBoard.fillCodes(d, new CodeHistory(), KindleBoard.lastReadText(at(19, 10), new ArrayList<Integer>()));
        b = KindleBoard.board(d);
        T.eq("No open codes", b.codeLines.get(0), "read and none stored");
        T.eq("Last read Dec 14, 7:10 PM", b.codeLines.get(1), "when");
    }

    public static void lastReadText() {
        long[] at = new long[1];
        T.eq(Arrays.asList(33, 106), KindleBoard.parseLastRead("1765755600000 33,106", at), "codes");
        T.eq(1765755600000L, at[0], "time");
        T.eq(new ArrayList<Integer>(), KindleBoard.parseLastRead("1765755600000 ", at), "none stored");
        T.eq(new ArrayList<Integer>(), KindleBoard.parseLastRead("1765755600000", at), "no space");
        T.ok(KindleBoard.parseLastRead(null, at) == null, "missing");
        T.ok(KindleBoard.parseLastRead("junk 1,2", at) == null, "damaged");
        T.eq("1765755600000 33,106", KindleBoard.lastReadText(1765755600000L, Arrays.asList(33, 106, 33)), "duplicate counts once");
    }

    public static void manyCodesAreCounted() {
        KindleBoard.Data d = new KindleBoard.Data();
        KindleBoard.fillCodes(d, null, KindleBoard.lastReadText(1L, Arrays.asList(1, 2, 3, 4, 5, 6)));
        KindleBoard.Board b = KindleBoard.board(d);
        T.eq("6 OPEN CODES", b.codesLabel, "count");
        T.eq("+ 2 more", b.codeLines.get(4), "the rest are counted");
    }

    public static void footer() {
        KindleBoard.Board b = KindleBoard.board(parked());
        T.eq("Updated 10:42 PM", b.footerLeft, "updated");
        T.eq("Refreshes every 5 min", b.footerRight, "parked interval");
        KindleBoard.Data d = parked();
        d.refreshSeconds = 60;
        T.eq("Refreshes every 1 min", KindleBoard.board(d).footerRight, "running interval");
        d.refreshSeconds = 30;
        T.eq("Refreshes every 30 s", KindleBoard.board(d).footerRight, "seconds");
        d.refreshSeconds = 90;
        T.eq("Refreshes every 1 min 30 s", KindleBoard.board(d).footerRight, "mixed");
    }

    public static void htmlIsPlainAndRefreshes() {
        KindleBoard.Data d = parked();
        String h = KindleBoard.html(d);
        T.ok(h.contains("<meta http-equiv=\"refresh\" content=\"300\">"), "refresh from the data");
        T.ok(!h.toLowerCase().contains("<script"), "no script");
        T.ok(!h.toLowerCase().contains("<img"), "no images");
        T.ok(!h.contains("flex"), "no flexbox in the old browser");
        T.ok(!h.contains("#888") && !h.contains("#ccc") && !h.contains("gray") && !h.contains("grey"), "no gray fills");
        T.ok(h.contains("'97 GRAND CHEROKEE 5.9"), "title");
        T.ok(h.contains("1,180 mi"), "oil");
        T.ok(h.contains("187,450"), "due odometer");
        T.ok(h.contains("12.62 V"), "volts");
        T.ok(h.contains("Last drive · Dec 14, 6:40 PM"), "drive");
        T.ok(h.contains("Updated 10:42 PM"), "footer");
        d.refreshSeconds = 60;
        T.ok(KindleBoard.html(d).contains("content=\"60\""), "running refresh");
    }

    public static void htmlEscapes() {
        KindleBoard.Data d = parked();
        d.title = "A <b>&\"";
        String h = KindleBoard.html(d);
        T.ok(h.contains("<h1>A &lt;b&gt;&amp;&quot;</h1>"), "escaped");
    }

    public static void jsonKeepsGapsNull() {
        KindleBoard.Data d = parked();
        d.codes = null;
        @SuppressWarnings("unchecked")
        Map<String, Object> o = (Map<String, Object>) Json.parse(KindleBoard.json(d));
        T.eq("parked", o.get("state"), "state");
        T.eq(300L, o.get("refreshSeconds"), "refresh");
        @SuppressWarnings("unchecked")
        Map<String, Object> bat = (Map<String, Object>) o.get("battery");
        T.near(12.62, ((Number) bat.get("volts")).doubleValue(), 1e-9, "volts");
        T.eq(Boolean.FALSE, bat.get("live"), "not live");
        @SuppressWarnings("unchecked")
        Map<String, Object> drive = (Map<String, Object>) o.get("lastDrive");
        T.ok(drive.get("maxCoolantF") == null && drive.get("idleStftPct") == null, "no stored source: null, not zero");
        T.near(18.4, ((Number) drive.get("miles")).doubleValue(), 1e-9, "miles");
        @SuppressWarnings("unchecked")
        Map<String, Object> codes = (Map<String, Object>) o.get("codes");
        T.eq(Boolean.FALSE, codes.get("read"), "codes never read");
        T.ok(codes.get("open") == null, "unknown, not an empty list");
        @SuppressWarnings("unchecked")
        List<Object> next = (List<Object>) o.get("nextUp");
        T.eq(2, next.size(), "next up");
    }

    public static void grayPng() {
        byte[] px = new byte[8 * 4];
        Arrays.fill(px, (byte) 255);
        px[5] = 0;
        byte[] png = GrayPng.encode(px, 8, 4);
        T.eq(0x89, png[0] & 0xff, "signature");
        T.eq("PNG", new String(png, 1, 3, java.nio.charset.StandardCharsets.US_ASCII), "name");
        T.eq("IHDR", new String(png, 12, 4, java.nio.charset.StandardCharsets.US_ASCII), "first chunk");
        T.eq(8, (int) png[19], "width");
        T.eq(4, (int) png[23], "height");
        T.eq(8, (int) png[24], "8 bits");
        T.eq(0, (int) png[25], "grayscale");
        T.eq("IEND", new String(png, png.length - 8, 4, java.nio.charset.StandardCharsets.US_ASCII), "last chunk");
        boolean threw = false;
        try { GrayPng.encode(new byte[3], 2, 2); } catch (IllegalArgumentException e) { threw = true; }
        T.ok(threw, "size must match");
    }

    public static void driveReportSavesMaxCoolantAndIdleStft() {
        JeepDriveReport.Recorder rec = new JeepDriveReport.Recorder();
        LiveValues v = new LiveValues();
        long t = 0;
        for (int i = 0; i < 400; i++) {
            t += 1000;
            boolean idle = i >= 200;
            double coolant = Math.min(214, 150 + i * 0.5);
            Release3Test.feed(v, t, "rpm", idle ? 700 : 1800, "speed", idle ? 0 : 35, "coolant", coolant, "stft", 6 + (i % 2), "ltft", -4);
            rec.tick(1_700_000_000_000L + t, t, v);
        }
        JeepDriveReport r = rec.finish();
        T.near(214, r.maxCoolantF, 1e-9, "hottest coolant");
        T.near(6.5, r.idleStft, 0.1, "idle stft mean");
        JeepDriveReport back = JeepDriveReport.parse(r.line());
        T.near(214, back.maxCoolantF, 0.01, "stored coolant");
        T.near(r.idleStft, back.idleStft, 0.01, "stored stft");
        T.near(r.idleLtft, back.idleLtft, 0.01, "rest kept");
        KindleBoard.Data d = new KindleBoard.Data();
        KindleBoard.fillDrive(d, java.util.Collections.singletonList(back));
        T.near(214, d.lastDriveMaxCoolantF, 1e-9, "board coolant");
        T.near(r.idleStft, d.lastDriveIdleStft, 0.01, "board stft");
        JeepDriveReport old = JeepDriveReport.parse("j,1700000000000,150.00,-,48.00,-9.00,12.00,13.25,0,3.00,12.00,10.40,1.20");
        T.ok(old != null && Double.isNaN(old.maxCoolantF) && Double.isNaN(old.idleStft), "older stored line reads with no coolant/stft");
        KindleBoard.Data d2 = new KindleBoard.Data();
        KindleBoard.fillDrive(d2, java.util.Collections.singletonList(old));
        T.ok(d2.lastDriveMaxCoolantF == null && d2.lastDriveIdleStft == null, "old drive leaves the dash");
    }
}
