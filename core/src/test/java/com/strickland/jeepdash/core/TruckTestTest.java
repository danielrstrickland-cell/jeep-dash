package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Full truck test: step order, a failed step, cancel, lost dongle, the exact allowlist, and the log layout. */
public class TruckTestTest {
    private static byte[] b(String hex) { return Hex.bytes(hex); }

    private static byte[] withCrc(String hex) {
        byte[] m = b(hex);
        byte[] r = Arrays.copyOf(m, m.length + 1);
        r[m.length] = (byte) SilveradoProtocol.crc(m, m.length);
        return r;
    }

    /** The owner's truck: the real replies of SilveradoRealTest, plus plausible ones for the other supported PIDs. */
    static final class Truck implements SilveradoProbe.Transport {
        final List<String> sent = new ArrayList<>();
        boolean line, keyOn = true, infoAnswers = true, batteryAnswers = true;
        String pending = null;                                  // null: none stored
        int closeAfter = Integer.MAX_VALUE;
        Runnable onSend = () -> { };
        final Map<String, String> info = new HashMap<>();

        Truck() {
            info.put("60 c9", "00 00");
            info.put("60 c0", "77 10 2e 80");
            info.put("60 c1", "00");
            info.put("60 cb", "01");
            info.put("60 20", "31 45");                        // 12613 mV
        }

        @Override
        public DongleSession.Result send(byte[] inner, boolean wantReply, int timeoutMs) throws IOException {
            String hex = Hex.str(inner);
            sent.add(hex);
            onSend.run();
            DongleSession.Result r = new DongleSession.Result();
            if (sent.size() > closeAfter) { r.closed = true; return r; }
            r.acked = true;
            if (hex.equals("60 05 03 01")) line = true;
            if (hex.equals("60 06 00")) line = false;
            if (!wantReply) return r;
            if (hex.startsWith("60 ")) {
                String d = info.get(hex);
                boolean battery = hex.equals("60 20");
                if (d == null || (battery ? !batteryAnswers : !infoAnswers)) r.noResponse = true;
                else r.data = b(d);
                return r;
            }
            String reply = line && keyOn ? vehicle(inner) : null;
            if (reply == null) r.noResponse = true;
            else r.data = b(reply);
            return r;
        }

        private String vehicle(byte[] inner) {
            int mode = inner[7] & 0xff;
            if (mode == 0x01) {
                int pid = inner[8] & 0xff;
                if (pid == 0x00) return SilveradoRealTest.BITMAP;
                if (pid == 0x0c) return SilveradoRealTest.RPM;
                if (!SilveradoProtocol.pidList(0, b("bf bf b9 94")).contains(pid)) return null;
                int n = SilveradoProtocol.pidLength(pid);
                StringBuilder sb = new StringBuilder("48 6b 10 41 " + String.format("%02x", pid));
                for (int i = 0; i < n; i++) sb.append(String.format(" %02x", pid == 0x01 ? 0 : pid == 0x13 ? 3 : pid == 0x1c ? 1 : 0x40 + i));
                return Hex.str(withCrc(sb.toString()));
            }
            if (mode == 0x03) return SilveradoRealTest.CODES;
            if (mode == 0x07) return Hex.str(withCrc(pending != null ? pending : "48 6b 10 47 00 00 00 00 00 00"));
            if (mode == 0x22) {
                int pid = ((inner[8] & 0xff) << 8) | (inner[9] & 0xff);
                return pid == 0x1940 && (inner[4] & 0xff) == 0x6c ? Hex.str(withCrc("6c f1 10 62 19 40 40")) : null;
            }
            return null;
        }
    }

    private static TruckTest test(Truck t, String saved) {
        long[] c = {0};
        TruckTest x = new TruckTest(t, saved == null ? null : SilveradoProtocol.Link.parse(saved), () -> c[0] += 5, "20261212-1000");
        x.setSleeper(ms -> { });
        return x;
    }

    private static int count(List<String> sent, String hex) {
        int n = 0;
        for (String s : sent) if (s.equals(hex)) n++;
        return n;
    }

    public static void aFullRunOnTheRealReplies() {
        Truck t = new Truck();
        TruckTest x = test(t, "03A");
        List<String> shown = new ArrayList<>();
        x.setProgress((line, step, total) -> shown.add(line));
        TruckTest.Outcome o = x.run();
        T.eq(TruckTest.End.DONE, o.end, "finished");
        T.eq(6, o.okCount(), "all six steps ok: " + o.result);
        T.ok(o.steps.get(0).facts.contains("12.61 V") && o.steps.get(0).facts.contains("c0=77 10 2e 80"), "dongle and battery: " + o.steps.get(0).facts);
        T.ok(o.steps.get(1).facts.equals("using the saved setting 03A"), "saved setting: " + o.steps.get(1).facts);
        T.ok(o.steps.get(2).facts.startsWith("22 PIDs supported: 01 03 04 05 06 07 08 09 0b 0c"), "supported: " + o.steps.get(2).facts);
        T.ok(o.steps.get(3).facts.startsWith("19 of 19 PIDs answered (5 reads each)"), "gauges: " + o.steps.get(3).facts);
        T.ok(o.steps.get(3).facts.contains("01: check-engine light off, 0 codes") && o.steps.get(3).facts.contains("13: O2 sensors present: B1S1 B1S2")
                && o.steps.get(3).facts.contains("1c: OBD standard OBD-II (CARB) (1)"), "status PIDs: " + o.steps.get(3).facts);
        T.eq("stored: P0128 Thermostat: engine slow to warm up, P0341 Cam position sensor range/performance, P0430 Catalyst efficiency below threshold, bank 2; pending: none",
                o.steps.get(4).facts, "codes with names");
        T.ok(o.steps.get(5).facts.startsWith("1 GM PIDs answered"), "GM: " + o.steps.get(5).facts);
        T.ok(!o.linkFound && o.linkFound == (x.linkFound() != null), "nothing new to save");
        // reads: five of a gauge, two of a status PID
        T.eq(5, count(t.sent, "61 04 00 06 68 6a f1 01 0c 8b 01"), "rpm read five times");
        T.eq(2, count(t.sent, Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x01)))), "PID 01 read twice");
        T.eq(2, count(t.sent, Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x1c)))), "PID 1c read twice");
        // the trace: sections in order, raw and decoded
        String log = o.log;
        int at = -1;
        for (int i = 1; i <= 6; i++) {
            int next = log.indexOf("==== Step " + i + " of 6: ");
            T.ok(next > at, "section " + i + " in order");
            at = next;
        }
        T.ok(log.contains("PID 0c Engine RPM read 1/5: raw 0b 19 -> 710.25 rpm"), "raw and decoded");
        T.ok(log.contains("TX 60 20") && log.contains("RX 31 45"), "battery frame in the trace");
        T.ok(o.table.contains("0c   Engine RPM") && o.table.contains("5/5") && o.table.contains("710.25"), "table: " + o.table);
        T.ok(o.csv.startsWith("---- CSV\npid,bytes,hex\n1940,1,40"), "CSV: " + o.csv);
        // progress texts
        T.ok(shown.contains("Step 1 of 6: reading the dongle and the battery voltage…"), "progress line 1");
        boolean four = false;
        for (String s : shown) four |= s.startsWith("Step 4 of 6: reading every gauge…");
        T.ok(four, "progress line 4");
        T.eq("60 06 00", t.sent.get(t.sent.size() - 1), "the keep-alive is switched off at the end");
        T.eq("60 c9", t.sent.get(0), "dongle info first");
        for (String s : t.sent) T.ok(Protocols.allowedTruckTest(b(s)), "sent only what is allowed: " + s);
        for (String s : t.sent) T.ok(!s.startsWith("60 c8") && !s.startsWith("60 ca") && !s.startsWith("60 fe") && !s.startsWith("60 01"), "never: " + s);
    }

    public static void theLogHasTheResultBlockFirst() {
        TruckTest.Outcome o = test(new Truck(), "03A").run();
        String r = o.report();
        String[] lines = r.split("\n");
        T.eq("RESULT: 6 of 6 steps ok (Full truck test 20261212-1000)", lines[0], "first line");
        for (int i = 1; i <= 6; i++)
            T.ok(lines[i].startsWith("Step " + i + " of 6, " + TruckTest.STEP_NAMES[i - 1] + ": ok - "), "step line " + i + ": " + lines[i]);
        T.eq("", lines[7], "blank line after the block");
        int result = 0, gauges = r.indexOf("GAUGES"), trace = r.indexOf("==== FULL TRACE"), csv = r.indexOf("---- CSV");
        T.ok(result < gauges && gauges < trace && trace < csv, "RESULT, gauge table, trace, CSV in that order");
        T.ok(r.contains("] Full truck test 20261212-1000; saved setting 03A") && r.contains("[+0.00"), "trace starts with a time");
    }

    public static void withoutASavedSettingTheProbeRunsAndItsHitIsReported() {
        Truck t = new Truck();
        TruckTest x = test(t, null);
        TruckTest.Outcome o = x.run();
        T.eq(6, o.okCount(), "all ok: " + o.result);
        T.ok(o.steps.get(1).facts.contains("the probe found 03A and it is saved"), o.steps.get(1).facts);
        T.eq(SilveradoProtocol.Link.parse("03A"), x.linkFound(), "to be saved by the caller");
        T.ok(o.log.contains("---- probe log") && o.log.contains("Silverado link probe"), "probe log inside the trace");
        for (String s : t.sent) T.ok(Protocols.allowedTruckTest(b(s)), "allowed: " + s);
    }

    public static void aFailedStepIsLoggedAndTheTestMovesOn() {
        Truck t = new Truck();
        t.infoAnswers = false;
        t.batteryAnswers = false;
        TruckTest.Outcome o = test(t, "03A").run();
        T.eq(TruckTest.Status.FAILED, o.steps.get(0).status, "step 1 failed");
        T.ok(o.steps.get(0).facts.contains("no information"), o.steps.get(0).facts);
        for (int i = 1; i < 6; i++) T.eq(TruckTest.Status.OK, o.steps.get(i).status, "step " + (i + 1) + " still ran");
        T.eq(5, o.okCount(), "five ok");
        T.ok(o.result.split("\n")[1].startsWith("Step 1 of 6, Dongle info and battery: failed - "), "RESULT line: " + o.result);
        T.eq(TruckTest.End.DONE, o.end, "not an abort");
    }

    public static void aMissingBatteryAnswerIsNotAFailure() {
        Truck t = new Truck();
        t.batteryAnswers = false;
        TruckTest.Outcome o = test(t, "03A").run();
        T.eq(TruckTest.Status.OK, o.steps.get(0).status, "info answered");
        T.ok(o.steps.get(0).facts.contains("battery at the OBD socket: no usable answer"), o.steps.get(0).facts);
    }

    public static void keyOffStopsWhatNeedsTheTruck() {
        Truck t = new Truck();
        t.keyOn = false;
        TruckTest.Outcome o = test(t, "03A").run();
        List<TruckTest.Status> want = Arrays.asList(TruckTest.Status.OK, TruckTest.Status.OK, TruckTest.Status.FAILED,
                TruckTest.Status.SKIPPED, TruckTest.Status.FAILED, TruckTest.Status.FAILED);
        List<TruckTest.Status> got = new ArrayList<>();
        for (TruckTest.StepResult s : o.steps) got.add(s.status);
        T.eq(want, got, "step statuses: " + o.result);
        T.ok(o.steps.get(3).facts.contains("no list of supported readings"), o.steps.get(3).facts);
        T.eq(TruckTest.End.DONE, o.end, "ran to the end");
    }

    public static void cancelStopsAtOnceAndSaysSo() {
        Truck t = new Truck();
        TruckTest x = test(t, "03A");
        x.setProgress((line, step, total) -> { if (step == 4) x.cancel(); });
        TruckTest.Outcome o = x.run();
        T.eq(TruckTest.End.CANCELLED, o.end, "cancelled");
        T.eq(TruckTest.Status.OK, o.steps.get(2).status, "step 3 had finished");
        T.eq(TruckTest.Status.CANCELLED, o.steps.get(3).status, "step 4 cancelled");
        T.eq("not run (cancelled)", o.steps.get(4).facts, "step 5 not run");
        T.eq("not run (cancelled)", o.steps.get(5).facts, "step 6 not run");
        T.ok(o.result.startsWith("RESULT: 3 of 6 steps ok, CANCELLED"), o.result);
        T.eq("60 06 00", t.sent.get(t.sent.size() - 1), "still leaves the line cleanly");
        T.eq(0, count(t.sent, SilveradoProtocol.wrap(SilveradoProtocol.readCodes()).length == 0 ? "" : Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.readCodes()))), "no codes read after cancel");
    }

    public static void cancelDuringTheGmScanStopsIt() {
        Truck t = new Truck();
        TruckTest x = test(t, "03A");
        t.onSend = () -> { if (t.sent.size() > 400) x.cancel(); };
        TruckTest.Outcome o = x.run();
        T.eq(TruckTest.End.CANCELLED, o.end, "cancelled");
        T.eq(TruckTest.Status.CANCELLED, o.steps.get(5).status, "step 6 cancelled");
        T.ok(t.sent.size() < 600, "stopped early: " + t.sent.size());
        T.ok(o.csv.startsWith("---- CSV"), "CSV section still there");
    }

    public static void aLostDongleSkipsTheRest() {
        Truck t = new Truck();
        t.closeAfter = 40;
        TruckTest.Outcome o = test(t, "03A").run();
        T.eq(TruckTest.End.LOST, o.end, "lost");
        T.ok(o.result.startsWith("RESULT: ") && o.result.split("\n")[0].contains("LOST the dongle"), o.result);
        T.eq(TruckTest.Status.FAILED, o.steps.get(3).status, "the step in flight failed");
        T.ok(o.steps.get(4).facts.startsWith("not run (dongle lost)"), o.steps.get(4).facts);
        T.ok(!t.sent.get(t.sent.size() - 1).equals("60 06 00") || t.sent.size() <= 41, "no frames after the loss");
    }

    // ---------------- allowlist ----------------

    private static String wrapped(int mode, int... data) { return Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.message(mode, data))); }

    public static void theAllowlistIsExactBothWays() {
        List<String> yes = new ArrayList<>(Arrays.asList("60 c9", "60 c0", "60 c1", "60 cb", "60 06 00", "60 05 03 01", "60 05 04 01",
                SilveradoProtocol.BAUD_FRAME, "60 20",
                wrapped(0x01, 0x00), wrapped(0x01, 0x0c), wrapped(0x01, 0x42), wrapped(0x01, 0x1c), wrapped(0x03), wrapped(0x07),
                "61 04 00 05 68 6a f1 07 " + String.format("%02x", SilveradoProtocol.crc(b("68 6a f1 07"), 4)) + " 01",
                Hex.str(GmScan.request(GmScan.PHYSICAL, 0x1940)), Hex.str(GmScan.request(GmScan.FUNCTIONAL, 0x2855))));
        for (String s : yes) T.ok(Protocols.allowedTruckTest(b(s)), "allowed: " + s);
        // it is the union of the probe's, the GM scan's and the three additions
        for (String s : yes) {
            boolean base = Protocols.allowedProbe(b(s)) || Protocols.allowedGmScan(b(s));
            boolean added = s.equals("60 20") || s.equals(wrapped(0x07)) || (s.startsWith("61 04 00 06") && s.contains(" 01 ") && !base);
            T.ok(base || added, "explained: " + s);
        }
        String badCrc = wrapped(0x07).replace("68 6a f1 07 ", "68 6a f1 07 ff ").substring(0, 0);
        List<String> no = new ArrayList<>();
        for (int mode : new int[]{0x04, 0x14, 0x2e, 0x3b, 0xae, 0x27, 0x31, 0x34, 0x36, 0x10, 0x20, 0xa0, 0x08, 0x09, 0x02}) {
            no.add(wrapped(mode));
            no.add(wrapped(mode, 0x00));
            no.add(wrapped(mode, 0x01, 0x02));
        }
        no.addAll(Arrays.asList("60 01", "60 01 09 c5 92", "60 c8", "60 ca", "60 fe", "60 21", "60 20 00", "60 c2", "60 05 01 01", "60 05 02 01",
                "60 05 07 01", "60 05 19 01", "60 05 1a 01", "60 05 03 00", "60 06 ff", "60 03 00 50 03 e8 00 37 00 05",
                "61 04 00 05 68 6a f1 07 00 01",                  // wrong CRC for mode 07
                "61 04 00 06 68 6a f1 01 0c 00 01",               // wrong CRC for mode 01
                "61 04 00 05 68 6a f1 03 00 01",                  // wrong CRC for mode 03
                "68 6a f1 07 " + String.format("%02x", SilveradoProtocol.crc(b("68 6a f1 07"), 4)),   // not wrapped
                "61 04 00 07 6c 10 f1 22 19 40 00 01",           // wrong CRC for a GM read
                Hex.str(withCrc("6c 10 f1 2e 19 40 01")),
                "61 04 00 08 68 6a f1 01 0c 0d 8b 01", "61 04 00 06 6c 10 f1 01 0c 00 01"));
        for (String s : no) T.ok(!Protocols.allowedTruckTest(b(s)), "refused: " + s);
        T.ok(!Protocols.allowedTruckTest(null) && !Protocols.allowedTruckTest(new byte[0]), "null and empty");
        // a write with the GM physical header and a good CRC is still refused
        for (int mode : new int[]{0x04, 0x14, 0x2e, 0x3b, 0xae, 0x27, 0x31, 0x34, 0x36, 0x10, 0x20, 0xa0}) {
            byte[] m = withCrc(String.format("6c 10 f1 %02x 19 40", mode));
            T.ok(!Protocols.allowedTruckTest(SilveradoProtocol.wrap(m)), "GM-header write refused: mode " + Integer.toHexString(mode));
        }
    }

    public static void theLiveLinkListIsNotWidened() {
        T.ok(Protocols.allowed(b("60 20")), "60 20 (the dongle's socket voltage) is on the live list, as a dongle-only read");
        T.ok(!Protocols.allowed(b("60 20 00")) && !Protocols.allowed(b("60 21")) && !Protocols.allowed(b("60 01")), "and nothing next to it");
        T.ok(!Protocols.allowed(SilveradoProtocol.wrap(SilveradoProtocol.readPending())), "mode 07 is not on the live list");
        T.ok(!Protocols.allowedProbe(b("60 20")) && !Protocols.allowedGmScan(b("60 20")), "nor the probe's or the scan's");
        T.ok(!Protocols.allowedWrite(SilveradoProtocol.wrap(SilveradoProtocol.readPending())), "and not a write");
    }

    // ---------------- helpers ----------------

    public static void batteryVoltsAreTwoBytesBigEndianInMillivolts() {
        T.near(12.613, TruckTest.volts(b("31 45")), 1e-9, "12613 mV");
        T.near(14.4, TruckTest.volts(b("38 40")), 1e-9, "14400 mV");
        T.near(12.613, TruckTest.volts(b("01 31 45")), 1e-9, "the last two bytes");
        T.eq(null, TruckTest.volts(b("31")), "one byte is not an answer");
        T.eq(null, TruckTest.volts(null), "no answer");
    }

    public static void pendingCodesAreReadFromMode07() {
        T.eq(Arrays.asList(0x0171), SilveradoProtocol.pendingCodesIn(withCrc("48 6b 10 47 01 71 00 00 00 00")), "one pending code");
        T.eq(new ArrayList<Integer>(), SilveradoProtocol.pendingCodesIn(withCrc("48 6b 10 47 00 00 00 00 00 00")), "none");
        T.eq(null, SilveradoProtocol.pendingCodesIn(b(SilveradoRealTest.CODES)), "a mode 03 answer is not a mode 07 one");
        T.eq("68 6a f1 07 " + String.format("%02x", SilveradoProtocol.crc(b("68 6a f1 07"), 4)), SilveradoProtocol.hex(SilveradoProtocol.readPending()), "request");
        Truck t = new Truck();
        t.pending = "48 6b 10 47 01 71 00 00 00 00";
        TruckTest.Outcome o = test(t, "03A").run();
        T.ok(o.steps.get(4).facts.endsWith("pending: P0171 Fuel system too lean, bank 1"), o.steps.get(4).facts);
    }
}
