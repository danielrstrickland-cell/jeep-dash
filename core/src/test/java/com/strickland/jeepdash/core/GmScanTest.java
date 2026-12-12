package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Scan GM values: plan, header choice, 7F handling, parsing, stops, log, and the allowlist. */
public class GmScanTest {
    private static byte[] b(String hex) { return Hex.bytes(hex); }

    private static byte[] withCrc(String hex) {
        byte[] m = b(hex);
        byte[] r = Arrays.copyOf(m, m.length + 1);
        r[m.length] = (byte) SilveradoProtocol.crc(m, m.length);
        return r;
    }

    /** A truck: mode 01 PID 00 works; mode 22 answers by header (physical or functional) from a table. */
    static class Truck implements SilveradoProbe.Transport {
        final List<String> sent = new ArrayList<>();
        final Map<Integer, String> data = new HashMap<>();     // pid -> reply bytes after "6c f1 10 62 hh ll" (hex), or "7f" for a refusal
        boolean physicalWorks = true, functionalWorks = false, bitmap = true;
        boolean needRate;    // like the real truck: a read without the rate byte 01 is refused with 7F .. 12
        int closeAfter = Integer.MAX_VALUE;
        boolean unacked;
        Runnable onSend = () -> { };

        @Override
        public DongleSession.Result send(byte[] inner, boolean wantReply, int timeoutMs) throws IOException {
            sent.add(Hex.str(inner));
            onSend.run();
            DongleSession.Result r = new DongleSession.Result();
            if (sent.size() > closeAfter) { r.closed = true; return r; }
            r.acked = !unacked;
            if (unacked) { r.timedOut = true; return r; }
            if (!wantReply) return r;
            if (inner[4] == 0x68 && inner[7] == 0x01) {
                if (bitmap) r.data = b("48 6b 10 41 00 bf bf b9 94 2b"); else r.noResponse = true;
                return r;
            }
            boolean phys = (inner[4] & 0xff) == 0x6c;
            boolean rate = (inner[3] & 0xff) == 0x08;
            int pid = ((inner[8] & 0xff) << 8) | (inner[9] & 0xff);
            String d = data.get(pid);
            if (needRate && !rate && (phys ? physicalWorks : functionalWorks)) {
                r.data = withCrc("6c f1 10 7f 22 " + String.format("%02x %02x", pid >> 8, pid & 0xff) + " 12");
                return r;
            }
            if (d == null || (phys ? !physicalWorks : !functionalWorks)) { r.noResponse = true; return r; }
            if (d.equals("7f")) r.data = withCrc("6c f1 10 7f 22 " + String.format("%02x %02x", pid >> 8, pid & 0xff) + " 31");
            else r.data = withCrc(String.format("6c f1 10 62 %02x %02x ", pid >> 8, pid & 0xff) + d);
            return r;
        }
    }

    private static GmScan scan(Truck t) {
        long[] c = {0};
        return new GmScan(t, SilveradoProtocol.Link.parse("03A"), () -> c[0] += 5, "20261212-1000");
    }

    public static void planOrder() {
        List<Integer> p = GmScan.plan();
        T.eq(1536, p.size(), "six ranges of 256");
        T.eq(0x1100, p.get(0), "11xx first");
        T.eq(0x11ff, p.get(255), "end of 11xx");
        T.eq(0x1200, p.get(256), "then 12xx");
        T.eq(0x1900, p.get(512), "then 19xx");
        T.eq(0x1000, p.get(768), "then 10xx");
        T.eq(0x1300, p.get(1024), "then 13xx");
        T.eq(0x2800, p.get(1280), "then 28xx");
        T.eq(0x28ff, p.get(1535), "last");
    }

    public static void parseReplies() {
        GmScan.Reply r = GmScan.parse(b("6c f1 10 62 19 40 40 ff"), 0x1940);
        T.eq(GmScan.Kind.ANSWERED, r.kind, "answered");
        T.eq("40", Hex.str(r.data), "data byte");
        r = GmScan.parse(b("6c f1 10 62 11 55 80 12 34"), 0x1155);
        T.eq("80 12", Hex.str(r.data), "two data bytes, crc dropped");
        r = GmScan.parse(b("62 19 40 40"), 0x1940);
        T.eq("40", Hex.str(r.data), "no header, no crc");
        T.eq(GmScan.Kind.ODD, GmScan.parse(b("6c f1 10 62 19 41 40 ff"), 0x1940).kind, "another pid's answer");
        r = GmScan.parse(b("6c f1 10 7f 22 19 40 31 aa"), 0x1940);
        T.eq(GmScan.Kind.REFUSED, r.kind, "7f");
        T.eq(0x31, r.code, "refusal code");
        T.eq(GmScan.Kind.REFUSED, GmScan.parse(b("6c f1 10 7f 22 12"), 0x1940).kind, "short 7f");
        T.eq(GmScan.Kind.SILENT, GmScan.parse(null, 0x1940).kind, "nothing");
        T.eq(GmScan.Kind.ODD, GmScan.parse(b("01 ff ff"), 0x1940).kind, "junk");
    }

    public static void fullScanPhysicalHeader() {
        Truck t = new Truck();
        t.data.put(0x1940, "40");
        t.data.put(0x1155, "80");
        t.data.put(0x1200, "7f");
        t.data.put(0x2801, "12 34");
        List<String> says = new ArrayList<>();
        GmScan s = scan(t);
        s.setProgress((line, done, total) -> says.add(line));
        GmScan.Outcome o = s.run();
        T.eq(GmScan.End.DONE, o.end, "done");
        T.eq(GmScan.PHYSICAL, o.header, "physical header");
        T.eq(Arrays.asList(0x1155, 0x1940, 0x2801), new ArrayList<>(sorted(o.answered.keySet())), "answered pids");
        T.eq("40", Hex.str(o.answered.get(0x1940)), "data");
        T.eq(1, o.refused, "7f counted as refused, not answered");
        T.ok(!o.answered.containsKey(0x1200), "refused is not answered");
        T.eq(1536 - 3 - 1, o.silent, "the rest silent");
        T.eq("Reading 0x1100... 1 of 1536", says.get(2), "progress line after the header checks: " + says.subList(0, 4));
        T.eq("Reading 0x28ff... 1536 of 1536", says.get(says.size() - 1), "last progress");
        T.eq(Arrays.asList("60 06 00", "60 05 03 01", "61 04 00 06 68 6a f1 01 00 17 01"), t.sent.subList(0, 3), "link setup from 03A");
        T.eq(hexReq(GmScan.PHYSICAL, 0x1940), t.sent.get(3), "first check read: 1940 with 6c 10 f1 and the rate byte");
        T.eq("60 06 00", t.sent.get(t.sent.size() - 1), "ends with 60 06 00");
        for (String x : t.sent) T.ok(Protocols.allowedGmScan(b(x)), "on the list: " + x);
        T.ok(o.summary.startsWith("RESULT: DONE, header 6C 10 F1 (physical); 1536 of 1536 read; 3 PIDs answered"), o.summary);
        T.ok(o.summary.contains("1940=40") && o.summary.contains("1155=80") && o.summary.contains("2801=1234"), o.summary);
        T.ok(o.report().startsWith("RESULT:") && o.log.contains("TX 61 04 00 08 6c 10 f1") && o.log.contains("RX 6c f1 10 62 19 40 40")
                && o.log.contains("[+0."), "log");
        T.ok(o.report().contains("pid,bytes,hex\n1155,1,80\n1940,1,40\n2801,2,1234\n") || o.report().contains("pid,bytes,hex\n"), "csv section");
        T.ok(o.csv.contains("2801,2,1234") && o.csv.contains("1940,1,40"), o.csv);
        T.ok(o.report().trim().endsWith(o.csv.trim()), "csv at the end");
        int order = t.sent.indexOf(hexReq(GmScan.PHYSICAL, 0x1100));
        T.ok(order > 0 && t.sent.indexOf(hexReq(GmScan.PHYSICAL, 0x1200)) > order
                && t.sent.indexOf(hexReq(GmScan.PHYSICAL, 0x1900)) > t.sent.indexOf(hexReq(GmScan.PHYSICAL, 0x1200))
                && t.sent.indexOf(hexReq(GmScan.PHYSICAL, 0x1000)) > t.sent.indexOf(hexReq(GmScan.PHYSICAL, 0x1900)), "range order on the wire");
    }

    private static List<Integer> sorted(java.util.Collection<Integer> c) {
        List<Integer> l = new ArrayList<>(c);
        java.util.Collections.sort(l);
        return l;
    }

    private static String hexReq(int[] h, int pid) { return Hex.str(GmScan.request(h, pid, true)); }
    private static String hexPlain(int[] h, int pid) { return Hex.str(GmScan.request(h, pid, false)); }

    /** The 2026-12-11 truck: every read without the rate byte came back 7F 22 hh ll 12. With it, the scan reads. */
    public static void theRealTruckNeedsTheRateByte() {
        T.eq("61 04 00 08 6c 10 f1 22 19 40 01 " + Hex.str(new byte[]{(byte) SilveradoProtocol.crc(b("6c 10 f1 22 19 40 01"), 7)}) + " 01",
                hexReq(GmScan.PHYSICAL, 0x1940), "rate form");
        T.eq("61 04 00 07 6c 10 f1 22 19 40 be 01", hexPlain(GmScan.PHYSICAL, 0x1940), "the plain form, as sent on 12-11");
        T.eq(GmScan.Kind.REFUSED, GmScan.parse(b("6c f1 10 7f 22 19 40 12 fc"), 0x1940).kind, "real refusal");
        Truck t = new Truck();
        t.needRate = true;
        t.data.put(0x1940, "40");
        t.data.put(0x1105, "9c");
        GmScan.Outcome o = scan(t).run();
        T.eq(GmScan.End.DONE, o.end, "done");
        T.ok(o.rate, "rate byte used");
        T.eq(Arrays.asList(0x1105, 0x1940), new ArrayList<>(sorted(o.answered.keySet())), "answered with the rate byte");
        T.ok(Protocols.allowedGmScan(b(hexReq(GmScan.PHYSICAL, 0x1105))) && Protocols.allowedGmScan(b(hexPlain(GmScan.PHYSICAL, 0x1105))), "both forms allowed");
        T.ok(!Protocols.allowedGmScan(b("61 04 00 08 6c 10 f1 22 19 40 02 " + Hex.str(new byte[]{(byte) SilveradoProtocol.crc(b("6c 10 f1 22 19 40 02"), 7)}) + " 01")),
                "only rate byte 01");
        for (String x : t.sent) T.ok(Protocols.allowedGmScan(b(x)), "on the list: " + x);
    }

    public static void fallsBackToTheFunctionalHeader() {
        Truck t = new Truck();
        t.physicalWorks = false;
        t.functionalWorks = true;
        t.data.put(0x1155, "80");
        t.data.put(0x1101, "05");
        GmScan.Outcome o = scan(t).run();
        T.eq(GmScan.End.DONE, o.end, "done");
        T.eq(GmScan.FUNCTIONAL, o.header, "functional header used");
        T.ok(o.summary.contains("header 68 6A F1 (functional)"), o.summary);
        T.eq(Arrays.asList(0x1101, 0x1155), new ArrayList<>(sorted(o.answered.keySet())), "found with the second header");
        int i = t.sent.indexOf(hexPlain(GmScan.PHYSICAL, 0x1155));
        T.eq(hexReq(GmScan.FUNCTIONAL, 0x1940), t.sent.get(i + 1), "after both physical checks, the functional one");
        T.ok(t.sent.contains(hexReq(GmScan.FUNCTIONAL, 0x1101)) && !t.sent.contains(hexReq(GmScan.PHYSICAL, 0x1101)), "scan on functional only");
        T.ok(o.log.contains("68 6A F1 (functional) + rate byte: answered, using it"), "logs which header");
    }

    public static void aRefusalCountsAsAnAnswerForTheHeaderChoice() {
        Truck t = new Truck();
        t.data.put(0x1940, "7f");
        GmScan.Outcome o = scan(t).run();
        T.eq(GmScan.PHYSICAL, o.header, "7f means the header is heard, used when nothing answers");
        T.ok(o.rate, "the first heard form: with the rate byte");
        T.ok(t.sent.contains(hexReq(GmScan.FUNCTIONAL, 0x1940)), "all four forms tried while none answers");
        T.eq(0, o.answered.size(), "nothing answered");
        T.ok(o.refused >= 1, "refused counted");
    }

    public static void noAnswerAtAllEndsEarly() {
        Truck t = new Truck();
        t.bitmap = false;
        t.physicalWorks = false;
        GmScan.Outcome o = scan(t).run();
        T.eq(GmScan.End.NO_ANSWER, o.end, "nothing at all");
        T.ok(o.summary.startsWith("RESULT: NO ANSWER"), o.summary);
        T.eq(3 + 4 * 2 + 1, t.sent.size(), "setup, bitmap, two checks per form (4 forms), leave");
    }

    public static void headersSilentButTruckUpScansAnyway() {
        Truck t = new Truck();
        t.physicalWorks = false;
        GmScan.Outcome o = scan(t).run();
        T.eq(GmScan.End.DONE, o.end, "scan continues");
        T.eq(GmScan.PHYSICAL, o.header, "physical by default");
        T.ok(o.log.contains("anyway"), "logged");
    }

    public static void cancelStops() {
        Truck t = new Truck();
        GmScan s = scan(t);
        s.setProgress((line, done, total) -> { if (done == 20) s.cancel(); });
        GmScan.Outcome o = s.run();
        T.eq(GmScan.End.CANCELLED, o.end, "cancelled");
        T.ok(o.summary.startsWith("RESULT: CANCELLED after 20 of 1536"), o.summary);
        T.eq("60 06 00", t.sent.get(t.sent.size() - 1), "leaves quietly");
        T.ok(t.sent.size() < 40, "nothing more after the cancel: " + t.sent.size());
    }

    public static void bluetoothLossStopsAndSendsNothingMore() {
        Truck t = new Truck();
        t.closeAfter = 30;
        GmScan.Outcome o = scan(t).run();
        T.eq(GmScan.End.LOST, o.end, "lost");
        T.eq(31, t.sent.size(), "nothing after the closed frame, not even the leave");
        T.ok(o.summary.startsWith("RESULT: LOST"), o.summary);
    }

    public static void threeUnacknowledgedFramesStop() {
        Truck t = new Truck();
        t.onSend = () -> { if (t.sent.size() > 10) t.unacked = true; };
        GmScan.Outcome o = scan(t).run();
        T.eq(GmScan.End.LOST, o.end, "lost");
        T.eq(13, t.sent.size(), "three silent frames after the tenth, then stop");
    }

    public static void refusesAnythingOffTheList() throws Exception {
        Truck t = new Truck();
        GmScan s = scan(t);
        java.lang.reflect.Method m = GmScan.class.getDeclaredMethod("tx", byte[].class, boolean.class, int.class);
        m.setAccessible(true);
        boolean threw = false;
        try {
            m.invoke(s, b("60 01 09 c5 92"), false, 100);
        } catch (java.lang.reflect.InvocationTargetException e) {
            threw = e.getCause() instanceof IllegalStateException;
        }
        T.ok(threw && t.sent.isEmpty(), "nothing sent");
    }

    // ---------------- allowlists ----------------

    private static byte[] wrapped(String msgWithoutCrc) { return SilveradoProtocol.wrap(withCrc(msgWithoutCrc)); }

    public static void gmScanAllowlistIsExact() {
        String[] ok = {"60 06 00", "60 05 03 01", "60 05 04 01", "60 02 00 00 28 a0 00 08", "61 04 00 06 68 6a f1 01 00 17 01"};
        for (String s : ok) T.ok(Protocols.allowedGmScan(b(s)), "allowed " + s);
        for (int pid : new int[]{0x1940, 0x1155, 0x1100, 0x2800, 0x28ff, 0x10ff, 0x0000, 0xffff}) {
            T.ok(Protocols.allowedGmScan(GmScan.request(GmScan.PHYSICAL, pid)), "physical read " + pid);
            T.ok(Protocols.allowedGmScan(GmScan.request(GmScan.FUNCTIONAL, pid)), "functional read " + pid);
        }
        T.eq("61 04 00 07 6c 10 f1 22 19 40 " + Hex.str(new byte[]{(byte) SilveradoProtocol.crc(b("6c 10 f1 22 19 40"), 6)}) + " 01",
                Hex.str(GmScan.request(GmScan.PHYSICAL, 0x1940)), "wire form");
        String[] no = {
                "60 c8", "60 ca", "60 fe", "60 01 09 c5 92", "60 01 00", "60 c9", "60 c0", "60 c1", "60 cb", "60 05 01 01", "60 05 02 01",
                "60 05 07 01", "60 05 19 01", "60 05 1a 01", "60 05 1b 01", "60 05 23 01", "60 05 1c 01", "60 05 05 01", "60 05 03 02",
                "60 06 ff", "60 02 00 00 1e 84 00 08", "61 06 01", "", "60",
                "61 04 00 06 68 6a f1 01 0c 8b 01",                                   // mode 01 PID 0c is not part of the scan list
                Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.readCodes())),
                Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.clearCodes())),
                Hex.str(wrapped("6c 10 f1 04")), Hex.str(wrapped("6c 10 f1 14 19 40")), Hex.str(wrapped("6c 10 f1 2e 19 40 00")),
                Hex.str(wrapped("6c 10 f1 3b 19 40 00")), Hex.str(wrapped("6c 10 f1 ae 19 40")), Hex.str(wrapped("6c 10 f1 27 01")),
                Hex.str(wrapped("6c 10 f1 31 19 40")), Hex.str(wrapped("6c 10 f1 34 19 40")), Hex.str(wrapped("6c 10 f1 36 19 40")),
                Hex.str(wrapped("6c 10 f1 10 02")), Hex.str(wrapped("6c 10 f1 20 19 40")), Hex.str(wrapped("6c 10 f1 a0 19 40")),
                Hex.str(wrapped("6c 10 f1 22 19")), Hex.str(wrapped("6c 10 f1 22 19 40 41")), Hex.str(wrapped("6c 10 f1 22")),
                Hex.str(wrapped("6c 10 f2 22 19 40")), Hex.str(wrapped("6c 11 f1 22 19 40")), Hex.str(wrapped("68 6a f1 22 19 40 00")),
                Hex.str(wrapped("68 6b f1 22 19 40")), Hex.str(wrapped("48 6b 10 22 19 40")),
                "61 04 00 07 6c 10 f1 22 19 40 00 01",                                 // wrong CRC
                "61 04 00 07 6c 10 f1 22 19 40 " + Hex.str(new byte[]{(byte) SilveradoProtocol.crc(b("6c 10 f1 22 19 40"), 6)}) + " 00",
                "61 04 00 08 6c 10 f1 22 19 40 00 00 01",
                "61 05 00 07 6c 10 f1 22 19 40 00 01",
        };
        for (String s : no) T.ok(!Protocols.allowedGmScan(b(s)), "refused " + s);
        T.ok(!Protocols.allowedGmScan(null), "null");
    }

    public static void liveAndWriteListsUnchanged() {
        T.ok(!Protocols.allowed(GmScan.request(GmScan.PHYSICAL, 0x1940)), "live data still has no mode 22 (physical)");
        T.ok(!Protocols.allowed(GmScan.request(GmScan.FUNCTIONAL, 0x1940)), "live data still has no mode 22 (functional)");
        T.ok(!Protocols.allowedProbe(GmScan.request(GmScan.PHYSICAL, 0x1940)), "the probe neither");
        T.ok(!Protocols.allowedWrite(GmScan.request(GmScan.PHYSICAL, 0x1940)), "not a write");
        T.ok(Protocols.allowedWrite(SilveradoProtocol.wrap(SilveradoProtocol.clearCodes())), "the one write is as before");
    }
}
