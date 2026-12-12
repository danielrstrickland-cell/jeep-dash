package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The Silverado's "Find truck link" probe, the saved-setting runner, and their allowlists. */
public class SilveradoProbeTest {

    private static byte[] b(String hex) { return Hex.bytes(hex); }

    private static byte[] withCrc(String hex) {
        byte[] m = b(hex);
        byte[] r = Arrays.copyOf(m, m.length + 1);
        r[m.length] = (byte) SilveradoProtocol.crc(m, m.length);
        return r;
    }

    /** A fake dongle and truck: answers the supported-PIDs request only on the right line code (and baud frame). */
    static class Fake implements SilveradoProbe.Transport {
        final List<String> sent = new ArrayList<>();
        int goodCode = -1;
        boolean needBaud, withHeader = true;
        int closeAtFrame = Integer.MAX_VALUE;
        int line = -1;
        boolean baud;

        @Override
        public DongleSession.Result send(byte[] inner, boolean wantReply, int timeoutMs) throws IOException {
            String hex = Hex.str(inner);
            sent.add(hex);
            DongleSession.Result r = new DongleSession.Result();
            if (sent.size() > closeAtFrame) { r.closed = true; return r; }
            r.acked = true;
            if (hex.startsWith("60 05 ")) { line = inner[2] & 0xff; baud = false; }
            if (hex.equals(SilveradoProtocol.BAUD_FRAME)) baud = true;
            if (inner.length == 2) { r.data = b("01 02 03"); return r; }
            if (!wantReply) return r;
            boolean up = line == goodCode && baud == needBaud;
            if (!up) { r.noResponse = true; return r; }
            byte[] msg = Arrays.copyOfRange(inner, 4, inner.length - 1);
            int mode = msg[3] & 0xff;
            String reply;
            if (mode == 1 && (msg[4] & 0xff) == 0x00) reply = "48 6b 10 41 00 be 3f a8 13";
            else if (mode == 1 && (msg[4] & 0xff) == 0x0c) reply = "48 6b 10 41 0c 1a f8";
            else if (mode == 3) reply = "48 6b 10 43 03 01 00 00 00 00";
            else { r.noResponse = true; return r; }
            byte[] full = withCrc(reply);
            r.data = withHeader ? full : Arrays.copyOfRange(full, 3, 3 + (full.length - 4));
            return r;
        }
    }

    private static SilveradoProbe probe(Fake f) {
        long[] t = {0};
        return new SilveradoProbe(f, () -> t[0] += 7, "2026-12-12 10:00");
    }

    // ---------------- the plan ----------------

    public static void candidateCodesAndOrder() {
        List<Integer> c = SilveradoProtocol.candidateCodes();
        T.eq(Arrays.asList(3, 4), c, "only 03 (VPW) and 04 (PWM)");
        for (int skip : new int[]{0, 1, 2, 5, 7, 0x15, 0x19, 0x1a, 0x1b, 0x1c, 0x23, 0x3f, 0x40, 0xff}) T.ok(!c.contains(skip), "not " + skip);
        List<SilveradoProbe.Attempt> plan = SilveradoProbe.plan();
        T.eq(c.size() * 2, plan.size(), "two variants each");
        T.eq("0x03 (A)", plan.get(0).toString(), "first");
        T.eq("0x03 (B)", plan.get(1).toString(), "then the baud variant");
        T.eq("0x04 (A)", plan.get(2).toString(), "then the next code");
        T.eq("0x04 (B)", plan.get(plan.size() - 1).toString(), "last");
        T.eq(Arrays.asList("60 06 00", "60 05 03 01"), new SilveradoProtocol.Link(0x03, false).setupFrames(), "variant A frames");
        T.eq(Arrays.asList("60 06 00", "60 05 03 01", "60 02 00 00 28 a0 00 08"), new SilveradoProtocol.Link(0x03, true).setupFrames(),
                "variant B frames");
        T.eq("61 04 00 06 68 6a f1 01 00 17 01", Hex.str(SilveradoProbe.request()), "the request");
    }

    public static void sequenceSentOnAMiss() {
        Fake f = new Fake();
        SilveradoProbe.Outcome o = probe(f).run();
        T.eq(SilveradoProbe.End.MISS, o.end, "nothing found");
        T.eq(Arrays.asList("60 c9", "60 c0", "60 c1", "60 cb"), f.sent.subList(0, 4), "dongle info first, never 60 c8");
        T.ok(!f.sent.contains("60 c8"), "no boot loader command");
        T.eq(Arrays.asList("60 06 00", "60 05 03 01", "61 04 00 06 68 6a f1 01 00 17 01"), f.sent.subList(4, 7), "variant A of 03");
        T.eq(Arrays.asList("60 06 00", "60 05 03 01", "60 02 00 00 28 a0 00 08", "61 04 00 06 68 6a f1 01 00 17 01"),
                f.sent.subList(7, 11), "variant B of 03");
        T.eq("60 05 04 01", f.sent.get(12), "then 04");
        T.eq("60 06 00", f.sent.get(f.sent.size() - 1), "keep-alive off at the end");
        T.ok(o.summary.startsWith("RESULT: MISS"), "summary says miss: " + o.summary);
        T.ok(o.report().startsWith("RESULT: MISS") && o.log.contains("TX 60 cb") && o.log.contains("[+0."), "log with times");
        for (String s : f.sent) T.ok(Protocols.allowedProbe(Hex.bytes(s)), "only allowed frames: " + s);
        T.ok(!f.sent.contains("60 05 01 01") && !f.sent.contains("60 05 02 01") && !f.sent.contains("60 05 07 01")
                && !f.sent.contains("60 05 19 01"), "known other lines never tried");
    }

    // ---------------- hits ----------------

    public static void hitOnVariantBWithHeader() {
        Fake f = new Fake();
        f.goodCode = 0x04;
        f.needBaud = true;
        List<String> progress = new ArrayList<>();
        SilveradoProbe p = probe(f);
        p.setProgress((line, done, total) -> progress.add(line));
        SilveradoProbe.Outcome o = p.run();
        T.eq(SilveradoProbe.End.HIT, o.end, "found");
        T.eq("04B", o.link.toPref(), "code and variant");
        T.eq(decoded(), o.pids, "supported PIDs from the bitmap");
        T.ok(o.summary.contains("0x04") && o.summary.contains("variant B") && o.summary.contains("0c"), "summary: " + o.summary);
        T.eq("Trying setting 0x04 (B)... 4 of 4", progress.get(progress.size() - 1), "progress line");
        int requests = 0;
        for (String s : f.sent) if (s.equals("61 04 00 06 68 6a f1 01 00 17 01")) requests++;
        T.eq(4 + 2, requests, "4 tries (the 4th a hit), then confirmed twice more");
        String tail = String.join("|", f.sent.subList(f.sent.size() - 6, f.sent.size()));
        T.ok(tail.contains("61 04 00 06 68 6a f1 01 0c " + Hex.str(new byte[]{(byte) SilveradoProtocol.crc(b("68 6a f1 01 0c"), 5)}) + " 01")
                && tail.contains("68 6a f1 03 cd 01") && tail.endsWith("60 06 00"), "rpm, mode 03, then leave: " + tail);
        T.ok(o.log.contains("1726.0 rpm") && o.log.contains("P0301"), "rpm and codes in the log: " + o.log);
        T.ok(f.sent.lastIndexOf("60 05 04 01") > 0, "stops at the hit");
    }

    public static void hitWithoutHeaderOrCrcAndPlainTail() {
        Fake f = new Fake();
        f.goodCode = 0x03;
        f.withHeader = false;
        SilveradoProbe.Outcome o = probe(f).run();
        T.eq(SilveradoProbe.End.HIT, o.end, "found without header");
        T.eq("03A", o.link.toPref(), "variant A of 03");
    }

    public static void hitDetection() {
        T.ok(SilveradoProtocol.pidData(b("48 6b 10 41 00 be 3f a8 13 55"), 0) != null, "header and crc");
        T.eq("be 3f a8 13", Hex.str(SilveradoProtocol.pidData(b("48 6b 10 41 00 be 3f a8 13 55"), 0)), "four bytes, crc dropped");
        T.eq("be 3f a8 13", Hex.str(SilveradoProtocol.pidData(b("41 00 be 3f a8 13"), 0)), "bare");
        T.eq("be 3f a8 13", Hex.str(SilveradoProtocol.pidData(b("01 00 0a 48 6b 10 41 00 be 3f a8 13 55"), 0)), "inside a dongle wrapper");
        T.eq(null, SilveradoProtocol.pidData(b("41 00 be 3f"), 0), "cut short");
        T.eq(null, SilveradoProtocol.pidData(b("48 6b 10 41 05 6c 11"), 0), "another pid");
        T.eq(null, SilveradoProtocol.pidData(b("7f 01 12"), 0), "refusal");
        T.eq(null, SilveradoProtocol.pidData(null, 0), "nothing");
    }

    public static void aFalseHitIsNotKept() {
        // answers once, never again: the confirmation fails and the search goes on
        Fake f = new Fake() {
            int n;
            @Override public DongleSession.Result send(byte[] inner, boolean wantReply, int t) throws IOException {
                DongleSession.Result r = super.send(inner, wantReply, t);
                if (wantReply && r.data != null && Hex.str(inner).startsWith("61 04 00 06") && ++n > 1) { r.data = null; r.noResponse = true; }
                return r;
            }
        };
        f.goodCode = 0x04;
        SilveradoProbe.Outcome o = probe(f).run();
        T.eq(SilveradoProbe.End.MISS, o.end, "unconfirmed hit is a miss");
        T.ok(o.log.contains("FAILED"), "logged");
    }

    public static void pidBitmapDecode() {
        T.eq(Arrays.asList(1, 3, 4, 5, 6, 7, 11, 12, 13, 14, 15, 16, 17, 19, 21, 28, 31, 32), decoded(), "be 3f a8 13");
        T.eq("01 03", SilveradoProtocol.pidListText(SilveradoProtocol.pidList(0, b("a0 00 00 00"))), "a0 = 01 and 03");
        T.eq("21", SilveradoProtocol.pidListText(SilveradoProtocol.pidList(0x20, b("80 00 00 00"))), "base 20");
        T.eq("(none)", SilveradoProtocol.pidListText(SilveradoProtocol.pidList(0, b("00 00 00 00"))), "empty");
        T.eq(0x20, SilveradoProtocol.pidList(0, b("00 00 00 01")).get(0), "last bit is pid 20");
    }

    private static List<Integer> decoded() { return SilveradoProtocol.pidList(0, b("be 3f a8 13")); }

    // ---------------- stopping ----------------

    public static void cancelStopsAndKeepsTheLog() {
        Fake f = new Fake();
        SilveradoProbe p = probe(f);
        p.setProgress((line, done, total) -> { if (done == 3) p.cancel(); });
        SilveradoProbe.Outcome o = p.run();
        T.eq(SilveradoProbe.End.CANCELLED, o.end, "cancelled");
        T.ok(o.summary.startsWith("RESULT: CANCELLED"), o.summary);
        T.eq("60 06 00", f.sent.get(f.sent.size() - 1), "still leaves the dongle quiet");
        T.ok(!f.sent.contains("60 05 05 01"), "nothing after the cancel");
    }

    public static void bluetoothLossStopsWithoutSendingMore() {
        Fake f = new Fake();
        f.closeAtFrame = 8;
        SilveradoProbe.Outcome o = probe(f).run();
        T.eq(SilveradoProbe.End.LOST, o.end, "lost");
        T.eq(9, f.sent.size(), "nothing sent after the link closed");
        T.ok(o.summary.startsWith("RESULT: LOST"), o.summary);
        // a dongle that never acknowledges counts as lost too
        Fake silent = new Fake() {
            @Override public DongleSession.Result send(byte[] i, boolean w, int t) {
                sent.add(Hex.str(i));
                DongleSession.Result r = new DongleSession.Result();
                r.timedOut = true;
                return r;
            }
        };
        T.eq(SilveradoProbe.End.LOST, probe(silent).run().end, "silent dongle");
        T.ok(silent.sent.size() <= 4, "gives up after three: " + silent.sent.size());
    }

    // ---------------- allowlists ----------------

    public static void probeAllowlistIsExact() {
        String[] ok = {"60 cb", "60 c1", "60 c0", "60 c9", "60 06 00", "60 05 03 01", "60 05 04 01", "60 02 00 00 28 a0 00 08", "61 04 00 06 68 6a f1 01 00 17 01",
                Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x0c))), Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.readCodes()))};
        for (String s : ok) T.ok(Protocols.allowedProbe(b(s)), "allowed " + s);
        String[] no = {"60 c8", "60 d3", "60 fe", "60 05 3f 01", "60 05 1a 01", "60 05 1b 01", "60 05 1c 01", "60 05 23 01", "60 05 15 01", "60 05 18 01", "60 05 05 01", "60 01 09 c5 92", "60 01 49 c4 21", "60 01 00", "60 05 01 01", "60 05 02 01", "60 05 07 01", "60 05 19 01",
                "60 05 00 01", "60 05 40 01", "60 05 03 02", "60 05 03", "60 06 ff", "60 02 00 00 1e 84 00 08", "60 ca", "60 cc",
                "60 0c 13 88 ff ff ff ff", Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.clearCodes())),
                Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.enhancedRead(0x1940))),
                Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x05))),
                Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.message(0x04, 0x01))),
                Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.message(0x22, 0x19, 0x40))),
                "61 04 00 06 68 6a f1 01 00 18 01", "61 04 00 06 68 6a f1 01 00 17 00", "61 05 1e 33 02 02 01 e0 00 00 00 05",
                "61 06 01", "f4 00", "", "60"};
        for (String s : no) T.ok(!Protocols.allowedProbe(b(s)), "refused " + s);
        T.ok(!Protocols.allowedProbe(null), "null");
    }

    public static void probeRefusesToSendAnythingOffTheList() {
        // a transport that would be handed a bad frame never is: the probe's own frames all pass (see sequenceSentOnAMiss)
        boolean threw = false;
        try {
            Fake f = new Fake();
            SilveradoProbe p = probe(f);
            java.lang.reflect.Method m = SilveradoProbe.class.getDeclaredMethod("tx", byte[].class, boolean.class, int.class);
            m.setAccessible(true);
            try {
                m.invoke(p, b("60 01 09 c5 92"), false, 100);
            } catch (java.lang.reflect.InvocationTargetException e) {
                threw = e.getCause() instanceof IllegalStateException;
            }
            T.eq(0, f.sent.size(), "nothing sent");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        T.ok(threw, "refused with an exception");
    }

    public static void liveLinkAllowsTheSavedSetupOnly() {
        T.ok(Protocols.allowed(b("60 05 04 01")) && Protocols.allowed(b("60 05 03 01")) && !Protocols.allowed(b("60 05 12 01")) && !Protocols.allowed(b("60 05 1a 01")), "only 03 and 04");
        T.ok(Protocols.allowed(b(SilveradoProtocol.BAUD_FRAME)) && Protocols.allowed(b("60 06 00")), "baud frame and keep-alive off");
        T.ok(!Protocols.allowed(b("60 05 40 01")) && !Protocols.allowed(b("60 05 12 02")) && !Protocols.allowed(b("60 05 00 01")),
                "other line frames");
        T.ok(!Protocols.allowed(b("60 01 09 c5 93")) && !Protocols.allowed(b("60 02 00 00 28 a0 00 09")), "other config frames");
        T.ok(Protocols.allowedWrite(SilveradoProtocol.wrap(SilveradoProtocol.clearCodes())) && !Protocols.allowedWrite(b("60 05 12 01")),
                "write list unchanged");
    }

    // ---------------- DTC parse ----------------

    public static void codeParsing() {
        T.eq(Arrays.asList(0x0301, 0x0171), SilveradoProtocol.codesIn(withCrc("48 6b 10 43 03 01 01 71 00 00")), "with header and crc");
        T.eq(Arrays.asList(0x0301, 0x0171), SilveradoProtocol.codesIn(b("43 03 01 01 71 00 00")), "bare, even tail");
        T.eq(Arrays.asList(0x0301, 0x0171), SilveradoProtocol.codesIn(b("43 03 01 01 71 00 00 55")), "bare with a crc byte");
        T.eq(new ArrayList<Integer>(), SilveradoProtocol.codesIn(withCrc("48 6b 10 43 00 00 00 00 00 00")), "none");
        T.eq(null, SilveradoProtocol.codesIn(b("7f 03 12")), "no 43");
        T.eq(null, SilveradoProtocol.codesIn(null), "nothing");
        T.eq("P0301", SilveradoCodes.label(0x0301), "P");
        T.eq("C0035", SilveradoCodes.label(0x4035), "C");
        T.eq("B0100", SilveradoCodes.label(0x8100), "B");
        T.eq("U0100", SilveradoCodes.label(0xc100), "U");
        T.ok(SilveradoProtocol.clearedIn(b("44")) && SilveradoProtocol.clearedIn(withCrc("48 6b 10 44")) && !SilveradoProtocol.clearedIn(b("7f 04 22")),
                "clear answer");
    }

    // ---------------- the runner on a saved setting ----------------

    /** A truck on a fake dongle: answers by PID once the line frames have come in. */
    static final class Truck implements SilveradoProbe.Transport {
        final List<String> sent = new ArrayList<>();
        boolean keyOn = true;
        int rpm = 0;
        String codes = "48 6b 10 43 03 01 00 00 00 00";
        int lineCode = -1;
        boolean cleared;

        @Override
        public DongleSession.Result send(byte[] inner, boolean wantReply, int timeoutMs) {
            sent.add(Hex.str(inner));
            DongleSession.Result r = new DongleSession.Result();
            r.acked = true;
            if (inner[0] == 0x60 && inner[1] == 0x05) lineCode = inner[2] & 0xff;
            if (!wantReply) return r;
            if (!keyOn || lineCode != 0x03 || inner[0] == 0x60) { r.noResponse = true; return r; }     // 60 20 (the dongle's volts) is not on this fake
            byte[] msg = Arrays.copyOfRange(inner, 4, inner.length - 1);
            int mode = msg[3] & 0xff, pid = msg.length > 4 ? msg[4] & 0xff : -1;
            String reply = null;
            if (mode == 1) {
                switch (pid) {
                    case 0x00: reply = "48 6b 10 41 00 98 18 80 01"; break;                  // 01 04 05 0c 0d 11 20
                    case 0x20: reply = "48 6b 10 41 20 00 00 00 01"; break;                  // 40 supported
                    case 0x40: reply = "48 6b 10 41 40 00 00 00 00"; break;
                    case 0x05: reply = "48 6b 10 41 05 6c"; break;
                    case 0x0c: reply = String.format("48 6b 10 41 0c %02x %02x", (rpm * 4) >> 8, (rpm * 4) & 0xff); break;
                    case 0x0d: reply = "48 6b 10 41 0d 4b"; break;
                    case 0x11: reply = "48 6b 10 41 11 80"; break;
                    default: break;
                }
            } else if (mode == 3) reply = codes;
            else if (mode == 4) { cleared = true; codes = "48 6b 10 43 00 00 00 00 00 00"; reply = "48 6b 10 44"; }
            if (reply == null) { r.noResponse = true; return r; }
            r.data = withCrc(reply);
            return r;
        }
    }

    private static SilveradoRunner runner(Truck t, LiveValues v, long[] clock) {
        SilveradoRunner r = new SilveradoRunner(t, v, () -> clock[0], new SilveradoProtocol.Link(0x03, false));
        r.setTimeouts(50, 50);
        return r;
    }

    public static void runnerSetsUpWithTheSavedSettingAndPollsOnlySupportedPids() throws IOException {
        Truck t = new Truck();
        LiveValues v = new LiveValues();
        long[] clock = {1000};
        SilveradoRunner r = runner(t, v, clock);
        r.setActive(Arrays.asList("rpm", "speed", "coolant", "throttle", "maf", "trans_temp", "mpg", "batt_v"));
        T.ok(r.poll(), "first step sets up");
        T.eq(Arrays.asList("60 06 00", "60 05 03 01", "61 04 00 06 68 6a f1 01 00 17 01"), t.sent.subList(0, 3), "setup order, variant A");
        T.ok(t.sent.contains("61 04 00 06 68 6a f1 01 20 " + Hex.str(new byte[]{(byte) SilveradoProtocol.crc(b("68 6a f1 01 20"), 5)}) + " 01"),
                "reads the 20 mask when the truck lists it");
        T.ok(r.supported().contains(0x0c) && r.supported().contains(0x0d) && r.supported().contains(0x05), "bitmap");
        for (int i = 0; i < 12; i++) { clock[0] += 100; T.ok(r.poll(), "poll"); }
        T.ok(v.get("rpm", clock[0]) != null && v.get("speed", clock[0]) != null && v.get("coolant", clock[0]) != null, "values came in");
        T.near(75 * 0.621371, v.get("speed", clock[0]), 1e-6, "speed decoded");
        T.near(154.4, v.get("coolant", clock[0]), 0.01, "coolant decoded");
        T.ok(v.get("maf", clock[0]) == null, "maf is not supported by this truck: never asked");
        for (String s : t.sent) {
            T.ok(!s.contains("68 6a f1 22") && !s.startsWith("61 04 00 07 68 6a f1 22"), "no mode 22: " + s);
            T.ok(!s.contains("f1 01 10 "), "maf pid not asked: " + s);
        }
        T.ok(r.vehicleAnswering() && r.goodReads() > 0, "answering");
    }

    public static void runnerKeyOffAndNoKeepAlive() throws IOException {
        Truck t = new Truck();
        LiveValues v = new LiveValues();
        long[] clock = {1000};
        SilveradoRunner r = runner(t, v, clock);
        r.setActive(Arrays.asList("rpm", "speed", "coolant"));
        r.poll();
        t.keyOn = false;
        for (int i = 0; i < 6; i++) { clock[0] += 100; r.poll(); }
        T.ok(!r.vehicleAnswering(), "key off noticed");
        T.ok(!r.keepAliveRunning(), "no keep-alive");
        for (String s : t.sent) T.ok(!s.startsWith("60 04"), "no keep-alive message: " + s);
        clock[0] += 10000;
        t.keyOn = true;
        r.poll();
        T.ok(r.vehicleAnswering(), "back on");
    }

    public static void runnerReadsAndClearsCodes() throws IOException {
        Truck t = new Truck();
        LiveValues v = new LiveValues();
        long[] clock = {1000};
        SilveradoRunner r = runner(t, v, clock);
        T.eq(Arrays.asList(0x0301), r.readCodes(), "read sets the line up itself");
        t.rpm = 800;
        SciCodes.Cleared c = r.clearCodes();
        T.eq(SciCodes.Outcome.ENGINE_RUNNING, c.outcome, "not while running");
        T.ok(!t.cleared, "nothing sent");
        t.rpm = 0;
        c = r.clearCodes();
        T.eq(SciCodes.Outcome.CLEARED, c.outcome, "cleared");
        T.eq(new ArrayList<Integer>(), c.left, "read back empty");
        T.ok(t.cleared && t.sent.contains(Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.clearCodes()))), "mode 04 sent once asked");
    }

    public static void runnerWithoutASettingNeverStartsAndStatusSaysSo() {
        T.ok(!SilveradoProtocol.linkReady(null), "nothing saved");
        T.ok(SilveradoProtocol.WAITING_STATUS.contains("Find truck link"), "tells the owner");
    }
}
