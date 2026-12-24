package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Replays the Dec 23 captures (cable start-up, cluster session) against the cable test. */
public final class CableTestTest {
    /** A cable that answers like the captured one; unknown requests get no answer. */
    static final class Replay implements CableTest.Io {
        final Map<String, String> answers = new HashMap<>();
        final java.util.List<String> sent = new java.util.ArrayList<>();
        String pending;
        @Override public void write(byte[] f) { String h = CableTest.hexOf(f); sent.add(h); pending = answers.get(h); }
        @Override public byte[] readFrame(int ms) throws IOException {
            if (pending == null) return null;
            String[] p = pending.split(" ");
            byte[] b = new byte[p.length];
            for (int i = 0; i < p.length; i++) b[i] = (byte) Integer.parseInt(p[i], 16);
            return b;
        }
    }

    static Replay captured() {
        Replay r = new Replay();
        r.answers.put("01 03", "09 03 1e 00 32 00 0d 50 4b 53");
        r.answers.put("02 40 00", "05 40 50 45 37 41");
        r.answers.put("02 12 00", "02 12 01");
        r.answers.put("01 02", "09 02 32 34 2d 30 38 2d 31 36");
        r.answers.put("02 32 00", "03 32 00 32");
        r.answers.put(CableTest.MODULES[1][1], "31 81 5a 9b 37 4c 35 39 32 30 39 38 30 41 20 20 32 36 31 30 03 00 1c 2e 00 00 00 00 30 39 4b 4f 4d 42 49 49 4e 53 54 52 55 4d 45 4e 54 20 52 42 34 20");
        r.answers.put("03 82 1a 9b", "31 82 5a 9b 37 4c 35 39 32 30 39 38 30 41 20 20 32 36 31 30 03 00 1c 2e 00 00 00 00 30 39 4b 4f 4d 42 49 49 4e 53 54 52 55 4d 45 4e 54 20 52 42 34 20");
        r.answers.put("02 82 3e", "02 82 7e");
        r.answers.put(CableTest.MODULES[0][1], "04 81 c1 ef 8f");
        r.answers.put(CableTest.MODULES[2][1], "04 81 c1 ef 8f");
        r.answers.put(CableTest.MODULES[3][1], "09 81 5a 87 06 50 30 31 30 31");
        r.answers.put("03 82 1a 87", "09 82 5a 87 06 50 30 31 30 31");
        r.answers.put(CableTest.DTC_READ, "06 82 58 02 03 c7 2e");
        r.answers.put(CableTest.DTC_NEXT, "05 84 58 05 d6 2a");
        r.answers.put("03 82 21 04", "1b 82 61 04 06 64 8a 25 00 00 25 00 00 25 00 00 25 01 f3 25 01 f5 25 01 f9 25 01 a0");
        r.answers.put("03 82 21 33", "06 82 61 33 53 00 0d");
        r.answers.put("02 82 82", "02 82 c2");
        return r;
    }

    public static void passesAgainstTheCapturedCable() {
        Replay r = captured();
        CableTest t = new CableTest(r, null);
        T.ok(t.run(), "all steps pass: " + t.stopReason());
        T.ok(r.sent.contains(CableTest.MODULES[0][1]) && r.sent.contains(CableTest.MODULES[1][1]) && r.sent.contains(CableTest.MODULES[2][1]) && r.sent.contains(CableTest.MODULES[3][1]), "tried every module in one run");
        T.near(13.8, t.volts().get(0), 0.001, "cluster battery 13.8 V");
        T.near(13 * 0.045, t.boostBar().get(0), 1e-9, "13 counts = 0.585 bar");
        for (String s : r.sent) T.ok(CableTest.allowed(hexBytes(s)), "only allowed frames were sent: " + s);
        T.ok(!r.sent.contains("01 41") && !r.sent.contains("06 06 00 f0 01 08 01"), "never sends the 01 41 block query or the 06 06 setup");
        String rep = t.report("test");
        T.ok(rep.contains("03c7/2e 05d6/2a"), "fault codes in the report: " + rep);
        T.ok(rep.contains("> 03 82 21 33") && rep.contains("< 06 82 61 33 53 00 0d"), "the report carries the raw bytes");
    }

    public static void stopsWhenTheCableDoesNotAnswer() {
        Replay r = captured();
        r.answers.remove("01 03");
        CableTest t = new CableTest(r, null);
        T.ok(!t.run() && t.stopped(), "stops at the first silent query");
        T.ok(t.stopReason().startsWith("cable identity 01 03"), t.stopReason());
        T.ok(r.sent.size() == 1, "sent nothing more after the refusal: " + r.sent);
    }

    public static void stopsWhenTheClusterDoesNotAnswer() {
        Replay r = captured();
        r.answers.remove(CableTest.MODULES[1][1]);
        CableTest t = new CableTest(r, null);
        T.ok(t.run(), "a silent module is skipped, the run goes on");
        T.ok(t.report("x").contains("Instrument cluster: not connected"), "the report says so");
        T.ok(t.volts().isEmpty(), "no cluster values then");
    }

    public static void everythingElseIsRefusedBeforeItIsWritten() {
        String[] bad = {"01 41", "06 06 00 f0 01 08 01", "02 82 10 85", "04 82 31 01 00 00", "05 82 14 ff 00 00", "02 82 14", "04 82 2e 01 02", "03 82 30 01", "03 82 14 ff", "03 82 2e 00", "02 82 11", "1a 81 06 00"};
        for (String b : bad) T.ok(!CableTest.allowed(hexBytes(b)), "refused: " + b);
        T.ok(CableTest.allowed(hexBytes("03 82 21 33")) && CableTest.allowed(hexBytes("03 82 21 a1")), "group reads are allowed");
        T.ok(!CableTest.allowed(hexBytes("03 82 21 00")), "group 00 is not a group");
        for (String[] c : CableTest.MODULES) T.ok(CableTest.allowed(hexBytes(c[1])) && CableTest.allowed(hexBytes(c[2])), "captured connect and id read allowed: " + c[0]);
    }

    static byte[] hexBytes(String s) {
        String[] p = s.split(" ");
        byte[] b = new byte[p.length];
        for (int i = 0; i < p.length; i++) b[i] = (byte) Integer.parseInt(p[i], 16);
        return b;
    }

    /** A cable that sends an old answer first (as the cluster seems to): each request must still get its own answer. */
    public static void aReplyToAnotherRequestIsNotTakenForTheAnswer() throws Exception {
        final java.util.ArrayDeque<byte[]> q = new java.util.ArrayDeque<>();
        CableTest.Io io = new CableTest.Io() {
            @Override public void write(byte[] f) {
                q.add(hexBytes("06 82 61 33 53 00 00"));                             // an old answer (group 33) arrives first
                q.add(hexBytes("1b 82 61 04 06 64 8a 25 00 00 25 00 00 25 00 00 25 01 f3 25 01 f5 25 01 f9 25 01 a0"));
            }
            @Override public byte[] readFrame(int ms) { return q.poll(); }
        };
        byte[] ok = CableTest.exchange(io, hexBytes("03 82 21 04"), 500, null);
        T.ok(ok != null && (ok[3] & 0xff) == 4, "the group 04 answer is found behind the stray frame");
        q.clear();
        byte[] none = CableTest.exchange(io, hexBytes("03 82 21 05"), 500, null);
        T.ok(none == null, "an answer for group 04 is not an answer for group 05");
    }

    public static void aVehicleNumberIsMaskedInReports() {
        byte[] f = hexBytes("17 82 61 51 5f 28 41 42 43 44 45 46 31 32 33 34 35 36 37 38 39 30 31 20 56");   // a made-up 17-character number
        String h = CableTest.hexMasked(f);
        T.ok(!h.contains("41 42 43 44 45 46"), "the number's bytes are gone: " + h);
        T.ok(h.contains("58 58 58 58 58"), "masked with X");
    }

    /** The cluster on the head unit answered every group with the cable's status frame 03 82 00 xx: that is "no answer", at once. */
    public static void theCablesStatusFrameIsNoAnswer() throws Exception {
        final java.util.ArrayDeque<byte[]> q = new java.util.ArrayDeque<>();
        CableTest.Io io = new CableTest.Io() {
            @Override public void write(byte[] f) { q.add(hexBytes("03 82 00 58")); q.add(hexBytes("03 82 00 00")); }
            @Override public byte[] readFrame(int ms) { return q.poll(); }
        };
        long t = System.currentTimeMillis();
        T.ok(CableTest.exchange(io, hexBytes("03 82 21 01"), 2000, null) == null, "status frame is not an answer");
        T.ok(System.currentTimeMillis() - t < 500, "and it does not wait out the timeout");
    }

    /** A cable like the real one: one module session at a time, a connect while one is open gets no answer. */
    static final class OneSessionCable implements CableTest.Io {
        final Map<String, String> answers;
        boolean open;
        int refused, connects, maxOpen;
        byte[] pending;
        final java.util.List<String> log = new java.util.ArrayList<>();
        OneSessionCable(Map<String, String> answers) { this.answers = answers; }
        @Override public void write(byte[] f) {
            String h = CableTest.hexOf(f);
            log.add(h);
            pending = null;
            boolean isConnect = f.length > 20 && (f[1] & 0xff) == 0x81;
            if (isConnect) {
                if (open) { refused++; return; }                    // a session is open: the connect is ignored
                open = true; connects++;
            }
            if (h.equals(CableTest.STOP)) { open = false; pending = hexBytes("02 82 c2"); return; }
            String a = answers.get(h);
            if (a != null) pending = hexBytes(a);
        }
        @Override public byte[] readFrame(int ms) { byte[] p = pending; pending = null; return p; }
    }

    /** Every module's connect must find the cable with no session open: each session is closed before the next module. */
    public static void everySessionIsClosedBeforeTheNextModule() throws Exception {
        CableTest.GAP_MS = 0; CableTest.RETRY_GAP_MS = 0;
        OneSessionCable cable = new OneSessionCable(captured().answers);
        CableTest t = new CableTest(cable, null);
        T.ok(t.run(), "the test runs");
        T.ok(cable.refused == 0, "no connect was ignored because a session was still open: " + cable.refused);
        T.ok(!cable.open, "nothing is left open at the end");
        T.ok(t.report("x").indexOf("NEEDS ATTENTION") < 0, "every module connected");
        CarCheckTest.checkAgainst(cable);
        T.ok(cable.refused == 0 && !cable.open, "the whole-car check closes its sessions too");
    }

    /** The summary at the top lists each module's codes under its own line, and the text groups (vehicle number) are never asked. */
    public static void summaryOrderAndNoTextGroups() throws Exception {
        CableTest.GAP_MS = 0; CableTest.RETRY_GAP_MS = 0;
        CableTestTest.Replay r = captured();
        CableTest t = new CableTest(r, null);
        t.run();
        String rep = t.report("x");
        int eng = rep.indexOf("# Engine computer"), cl = rep.indexOf("# Instrument cluster");
        T.ok(eng > 0 && cl > eng, "engine line, then cluster line");
        T.ok(rep.indexOf("#   codes:", eng) < cl && rep.indexOf("#   codes:", eng) > eng, "the engine's codes sit under the engine line");
        for (String sent : r.sent) T.ok(!sent.equals("03 82 21 50") && !sent.equals("03 82 21 51") && !sent.equals("03 82 21 52"), "never asks the text groups");
    }
}
