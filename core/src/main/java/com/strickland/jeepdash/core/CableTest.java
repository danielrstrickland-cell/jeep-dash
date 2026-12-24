package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Read-only test of the Durametric USB cable (USB serial 0483:5740) from the Cayenne's head unit. It sends only what the
 * Dec 23 captures show the cable and the car answering: the cable's own identity queries, the connect message to the
 * instrument cluster (which also asks the cluster to identify itself), tester-present, the cluster's read-measured-group
 * requests for groups 01 to ff (services 21 only reads), and the closing message. Every frame is checked against
 * that list before it is written; anything else throws and is never sent. It never sends the cable's 128-byte 01 41
 * block query or its 06 06 setup command: if the cable does not answer without them, the test stops and says so.
 * Nothing here clears, codes or writes anything in the car.
 */
public final class CableTest {
    /** The wire: one write, one frame back (null on timeout). */
    public interface Io {
        void write(byte[] frame) throws IOException;
        byte[] readFrame(int timeoutMs) throws IOException;
    }

    // what the captures show (hex, space separated)
    public static final String[] CABLE_IDENTITY = {"01 03", "02 40 00", "02 12 00", "01 02", "02 32 00"};
    /**
     * Modules whose connect message the captures show, as data: name, then the message exactly as Durametric sent it. To add a
     * module from a new capture, add one line here (copy the 1a/1b 81 06 ... message from the capture, nothing guessed).
     * The cluster's message already asks for its identity; the others only start the session.
     */
    public static final String[][] MODULES = {
            {"Engine computer (ME 7.1.1)", "1a 81 06 00 00 00 00 00 00 01 10 10 f1 00 05 01 01 00 00 00 00 01 81 00 00 00 00", "03 82 1a 9b"},
            {"Instrument cluster", "1b 81 06 00 00 00 00 00 00 02 97 61 f1 05 05 02 02 00 00 00 00 02 1a 9b 00 00 00 00", "03 82 1a 9b"},
            {"Tiptronic", "1a 81 06 00 00 00 00 00 00 02 02 1a f1 00 05 01 01 00 00 00 00 01 81 00 00 00 00", "03 82 1a 9b"},
            // seen in the Dec 24 capture; named by Durametric (photo). Connect type 03; the address byte 0x89 looks like 0x09 plus its parity bit (unconfirmed)
            {"Vehicle Electrical System (955-ElecSys, part 650.303.130.31)", "1b 81 03 19 03 39 03 d0 02 01 89 a4 f1 05 00 02 02 00 19 c0 19 02 1a 87 00 00 00 00", "03 82 1a 87"}};
    /** Read stored fault codes (service 18, all groups) and the cable's next-code fetch; both only read. */
    public static final String DTC_READ = "05 82 18 02 ff 00", DTC_NEXT = "02 84 00";
    static final String ID_READ = "03 82 1a 9b", TESTER_PRESENT = "02 82 3e", STOP = "02 82 82";
    static final int VOLTS_GROUP = 0x04, BOOST_GROUP = 0x33;
    /** Read-only sweep of the measured-value groups (service 21), each module. */
    static final int FIRST_GROUP = 0x01, LAST_GROUP = 0xff, SILENT_LIMIT = 8;

    private static byte[] hex(String s) {
        String[] p = s.split(" ");
        byte[] b = new byte[p.length];
        for (int i = 0; i < p.length; i++) b[i] = (byte) Integer.parseInt(p[i], 16);
        return b;
    }

    public static String hexOf(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < b.length; i++) sb.append(i == 0 ? "" : " ").append(String.format(Locale.US, "%02x", b[i] & 0xff));
        return sb.toString();
    }

    /** True when this frame is one the captures show and this test may send. */
    public static boolean allowed(byte[] f) {
        if (f == null || f.length == 0) return false;
        String h = hexOf(f);
        for (String s : CABLE_IDENTITY) if (s.equals(h)) return true;
        for (String[] m : MODULES) if (m[1].equals(h) || m[2].equals(h)) return true;
        if (DTC_READ.equals(h) || DTC_NEXT.equals(h)) return true;
        if (ID_READ.equals(h) || TESTER_PRESENT.equals(h) || STOP.equals(h)) return true;
        // read measured group: 03 82 21 gg (service 21 only reads)
        return f.length == 4 && (f[0] & 0xff) == 3 && (f[1] & 0xff) == 0x82 && (f[2] & 0xff) == 0x21 && (f[3] & 0xff) >= FIRST_GROUP;
    }

    /** True when {@code r} can be the answer to {@code req}: a reply that belongs to a different request is not taken for it. */
    static boolean matches(byte[] req, byte[] r) {
        if (r == null || r.length < 3) return false;
        int k = r[1] & 0xff, c = r[2] & 0xff;
        if (req.length == 4 && (req[0] & 0xff) == 3 && (req[1] & 0xff) == 0x82 && (req[2] & 0xff) == 0x21)       // group read
            return k == 0x82 && r.length >= 4 && ((c == 0x61 && r[3] == req[3]) || c == 0x7f);
        String h = hexOf(req);
        if (h.equals(TESTER_PRESENT)) return k == 0x82 && (c == 0x7e || c == 0x7f);
        if (req.length == 4 && (req[1] & 0xff) == 0x82 && (req[2] & 0xff) == 0x1a) return k == 0x82 && (c == 0x5a || c == 0x7f);
        if (h.equals(DTC_READ)) return k == 0x82 && (c == 0x58 || c == 0x7f);
        if (h.equals(DTC_NEXT)) return k == 0x84 || c == 0x7f;
        if (req.length > 3 && (req[1] & 0xff) == 0x81) return k == 0x81;                                           // connect
        return true;                                                                                                // cable queries, stop
    }

    /** Sends one allowed frame and returns its own answer; frames that answer something else are passed to {@code stray} and skipped. */
    static byte[] exchange(Io io, byte[] f, int timeoutMs, java.util.function.Consumer<byte[]> stray) throws IOException {
        io.write(f);
        long end = System.currentTimeMillis() + timeoutMs;
        for (int strays = 0; strays < 8; strays++) {
            long left = Math.max(1, end - System.currentTimeMillis());
            byte[] r = io.readFrame((int) Math.min(left, timeoutMs));
            if (r == null) return null;
            if (matches(f, r)) return r;
            if (stray != null) stray.accept(r);
            if (r.length == 4 && (r[1] & 0xff) == 0x82 && r[2] == 0) return null;      // the cable's own "the module said nothing" status (03 82 00 xx)
        }
        return null;
    }

    /** Hex of a frame with any 17-character vehicle number masked, for reports that leave the car. */
    static String hexMasked(byte[] f) {
        byte[] g = f.clone();
        maskVin(g);
        if (g.length > 6 && (g[1] & 0xff) == 0x82 && (g[2] & 0xff) == 0x61 && (g[3] & 0xff) >= 0x50 && (g[3] & 0xff) <= 0x52)
            for (int i = 6; i < g.length; i++) g[i] = 0x58;          // the engine's text groups hold the vehicle number and the immobilizer id
        return hexOf(g);
    }

    private static final java.util.regex.Pattern VIN = java.util.regex.Pattern.compile("[A-HJ-NPR-Z0-9]{17}");

    /** Overwrites a vehicle number found in a frame's text with 0x58 ('X'), in place. */
    static void maskVin(byte[] f) {
        StringBuilder sb = new StringBuilder();
        for (byte b : f) { int c = b & 0xff; sb.append(c >= 32 && c < 127 ? (char) c : '\u0001'); }
        java.util.regex.Matcher m = VIN.matcher(sb);
        while (m.find()) {
            String v = m.group();
            int digits = 0, letters = 0;
            for (char ch : v.toCharArray()) { if (Character.isDigit(ch)) digits++; else letters++; }
            if (digits < 3 || letters < 3) continue;
            for (int i = m.start(); i < m.end(); i++) f[i] = 0x58;
        }
    }

    public interface Listener { void line(String text); }

    private final Io io;
    private final Listener ui;
    private final long t0 = System.currentTimeMillis();
    private final List<String> raw = new ArrayList<>(), steps = new ArrayList<>();
    private final List<Double> volts = new ArrayList<>(), boostBar = new ArrayList<>();
    private boolean stopped;
    private String stopReason;

    public CableTest(Io io, Listener ui) { this.io = io; this.ui = ui; }

    private void say(String s) { steps.add(s); if (ui != null) ui.line(s); }

    private byte[] ask(String frameHex, int timeoutMs) throws IOException {
        byte[] f = hex(frameHex);
        if (!allowed(f)) throw new IllegalStateException("not on the allowed list: " + frameHex);
        raw.add(String.format(Locale.US, "%6d ms  > %s", System.currentTimeMillis() - t0, frameHex));
        byte[] r = exchange(io, f, timeoutMs, st -> raw.add(String.format(Locale.US, "%6d ms  < %s   (not the answer to this: skipped)", System.currentTimeMillis() - t0, hexMasked(st))));
        raw.add(String.format(Locale.US, "%6d ms  < %s", System.currentTimeMillis() - t0, r == null ? "(no answer)" : hexMasked(r)));
        return r;
    }

    private boolean fail(String step, String why) {
        stopped = true;
        stopReason = step + ": " + why;
        say("STOPPED at " + stopReason);
        return false;
    }

    /** Runs every step; stops at the first refusal. Returns true when all steps passed. */
    public boolean run() {
        try {
            return steps0();
        } catch (IOException e) {
            return fail("USB", String.valueOf(e.getMessage()));
        }
    }

    private final List<String> summary = new ArrayList<>(), attention = new ArrayList<>();

    private boolean steps0() throws IOException {
        say("1. The cable's own identity (five short queries)");
        for (String q : CABLE_IDENTITY) {
            byte[] r = ask(q, 1500);
            if (r == null) return fail("cable identity " + q, "the cable did not answer. Durametric also sends other start-up commands first (not sent here); the test stops instead of sending them");
            say("   " + q + "  ->  " + hexOf(r));
        }
        int n = 2;
        for (String[] m : MODULES) {
            say(n++ + ". " + m[0]);
            moduleSweep(m[0], m[1], m[2]);
            if (stopped) return false;
        }
        say("ALL STEPS DONE");
        return true;
    }

    /** Pauses between sessions, ms (tests set them to 0). */
    static int GAP_MS = 300, RETRY_GAP_MS = 1500;

    private static void gap(int ms) {
        if (ms <= 0) return;
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** Connects; when the first try gets no answer, waits and tries once more (and says so). Null when neither is answered. */
    private byte[] connectOnce(String name, String connect) throws IOException {
        for (int attempt = 1; attempt <= 2; attempt++) {
            byte[] c = ask(connect, 6000);
            if (c != null && c.length >= 3 && (c[1] & 0xff) == 0x81) return c;
            if (attempt == 1) {
                say("   " + name + ": no connect answer; closing, waiting " + RETRY_GAP_MS + " ms and trying once more");
                ask(STOP, 800);
                ask("02 32 00", 500);
                gap(RETRY_GAP_MS);
            } else {
                return c;
            }
        }
        return null;
    }

    /** Close a session the way Durametric does: stop, then one cable status query, then a short pause. */
    private byte[] closeSession() throws IOException {
        byte[] st = ask(STOP, 2000);
        ask("02 32 00", 500);
        gap(GAP_MS);
        return st;
    }

    /** The groups the cluster answered on the car (dash-378 run): 01-11 (0a-0c and 12 may be silent), 32, 33, 3c, 3d, 4a, 4b. */
    static final int[] CLUSTER_GROUPS = {0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0d, 0x0e, 0x0f, 0x10, 0x11, 0x32, 0x33, 0x3c, 0x3d, 0x4a, 0x4b};

    private String lastCodes;

    /** Text groups (part numbers, the vehicle number, the immobilizer id): not read, they answer slowly and the app needs none of them. */
    public static boolean textGroup(int g) { return g >= 0x50 && g <= 0x52; }

    private void moduleSweep(String name, String connect, String idRead) throws IOException {
        // Engine, Tiptronic and electrical system: the order that worked on dash-373 (ID, tester present, codes, groups, close).
        // The cluster stops answering group reads once its codes were read in the same session, so it goes the way Durametric does:
        // groups first, close, and the codes in a session of their own.
        boolean groupsFirst = name.startsWith("Instrument");
        long t1 = System.currentTimeMillis();
        byte[] c = connectOnce(name, connect);
        long connectMs = System.currentTimeMillis() - t1;
        if (c == null || c.length < 3 || (c[1] & 0xff) != 0x81) {
            String why = c == null ? "no answer within 6 s, twice" : "answer " + hexMasked(c);
            say("   did not connect (" + why + "); skipped, nothing else sent to it");
            summary.add(name + ": not connected (" + why + ")");
            attention.add(name + ": did not connect (" + why + ")");
            return;
        }
        say("   connected: " + hexMasked(c) + "  (" + connectMs + " ms)");
        byte[] id = null;
        if (!groupsFirst) {
            id = identityAndTester(idRead);
            readCodes();
        }
        int answered = 0, silent = 0, silentTotal = 0;
        long answeredMs = 0;
        StringBuilder groups = new StringBuilder();
        int[] list = groupsFirst ? CLUSTER_GROUPS : null;          // the cluster drops its session when a long run of groups goes unanswered
        for (int gi = 0; list == null ? gi + FIRST_GROUP <= LAST_GROUP : gi < list.length; gi++) {
            int g = list == null ? gi + FIRST_GROUP : list[gi];
            if (textGroup(g)) continue;
            long t2 = System.currentTimeMillis();
            byte[] r = ask(String.format(Locale.US, "03 82 21 %02x", g), g >= 0xc0 ? 1000 : 400);          // the c0+ text groups answer after about 400 ms
            if (r == null) {
                silentTotal++;
                if (answered == 0 && silentTotal >= 12) { say("   no group answered in the first 12 reads: sweep ended (the module is not answering group reads)"); break; }
                if (++silent >= SILENT_LIMIT) {            // a module may just ignore groups it does not have: only a dead session ends the sweep
                    byte[] alive = ask(TESTER_PRESENT, 1500);
                    if (alive == null || silentTotal > 150) { say("   session stopped answering at group " + hex2(g) + ": sweep ended"); break; }
                    silent = 0;
                }
                continue;
            }
            silent = 0;
            if (r.length > 3 && (r[1] & 0xff) == 0x82 && (r[2] & 0xff) == 0x61) {
                answered++;
                answeredMs += System.currentTimeMillis() - t2;
                groups.append(hex2(g)).append(' ');
                if (name.startsWith("Instrument") && g == VOLTS_GROUP) { Double v = voltsFrom(r); if (v != null) volts.add(v); }
                if (name.startsWith("Instrument") && g == BOOST_GROUP) { Double b = boostFrom(r); if (b != null) boostBar.add(b); }
            }
        }
        say("   groups that answered (" + answered + "): " + groups.toString().trim());
        if (groupsFirst) id = identityAndTester(idRead);
        long t3 = System.currentTimeMillis();
        byte[] st = closeSession();
        long closeMs = System.currentTimeMillis() - t3;
        say("   closed: " + (st == null ? "no answer" : hexOf(st)) + "  (" + closeMs + " ms)");
        if (groupsFirst) {                                   // the codes, in a session of their own
            byte[] c2 = connectOnce(name, connect);
            if (c2 == null || c2.length < 3 || (c2[1] & 0xff) != 0x81) {
                say("   codes: the module did not connect a second time");
                lastCodes = "  codes: not read";
                attention.add(name + ": codes not read");
            } else {
                readCodes();
                closeSession();
            }
        }
        if (answered == 0) attention.add(name + ": connected but no group answered (see the frames below)");
        if (id == null) attention.add(name + ": connected but gave no identity");
        if (st == null) attention.add(name + ": did not answer the close");
        summary.add(name + ": connected, " + answered + " groups answered" + (id == null ? "" : ", id " + ascii(id)));
        String rate = answered == 0 ? "no group answered" : String.format(Locale.US, "%d group reads, %d ms each on average = %.1f reads/s",
                answered, answeredMs / answered, answered * 1000.0 / Math.max(1, answeredMs));
        summary.add("  timing: connect " + connectMs + " ms, " + rate + ", close " + closeMs + " ms");
        if (lastCodes != null) { summary.add(lastCodes); lastCodes = null; }          // under its own module's line, not the one before
        say("   timing: connect " + connectMs + " ms, " + rate + ", close " + closeMs + " ms");
    }

    private byte[] identityAndTester(String idRead) throws IOException {
        byte[] id = ask(idRead, 3000);
        say("   identity: " + (id == null ? "(no answer)" : hexMasked(id) + "  \"" + ascii(id) + "\""));
        byte[] tp = ask(TESTER_PRESENT, 2000);
        if (tp == null || tp.length < 3 || (tp[2] & 0xff) != 0x7e) say("   tester present: " + (tp == null ? "no answer" : hexOf(tp)));
        return id;
    }

    /** Stored fault codes as raw records: the reply holds a count and the first code(s); the cable hands over the rest one by one. */
    private void readCodes() throws IOException {
        byte[] r = ask(DTC_READ, 3000);
        if (r == null || r.length < 5 || (r[1] & 0xff) != 0x82 || (r[2] & 0xff) != 0x58) {
            say("   fault codes: " + (r == null ? "no answer" : hexMasked(r)));
            attention.add("codes not read: " + (r == null ? "no answer" : hexMasked(r)));
            return;
        }
        int count = r[3] & 0xff, inline = Math.max(0, (r.length - 4) / 3);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < inline; i++) sb.append(String.format(Locale.US, "%02x%02x/%02x ", r[4 + i * 3] & 0xff, r[5 + i * 3] & 0xff, r[6 + i * 3] & 0xff));
        for (int i = inline; i < count && i < 40; i++) {
            byte[] n = ask(DTC_NEXT, 2000);
            if (n == null || n.length < 6 || (n[2] & 0xff) != 0x58) { sb.append("(next code unreadable) "); break; }
            sb.append(String.format(Locale.US, "%02x%02x/%02x ", n[3] & 0xff, n[4] & 0xff, n[5] & 0xff));
        }
        say("   stored fault codes (" + count + ", code/status, raw): " + sb.toString().trim());
        lastCodes = "  codes: " + sb.toString().trim();
    }

    private static String hex2(int g) { return String.format(Locale.US, "%02x", g); }

    private static String ascii(byte[] f0) {
        byte[] f = f0.clone();
        maskVin(f);
        StringBuilder sb = new StringBuilder();
        for (int i = 4; i < f.length; i++) { int c = f[i] & 0xff; sb.append(c >= 32 && c < 127 ? (char) c : '.'); }
        return sb.toString().trim();
    }

    private static String fmtList(List<Double> l, String unit, String fmt) {
        StringBuilder sb = new StringBuilder();
        for (double d : l) sb.append(String.format(Locale.US, fmt, d)).append(' ');
        return sb.append(unit).toString();
    }

    /** Battery volts from a cluster group 04 reply: slot 0 is kind 6, a = 100, b = tenths of a volt. */
    static Double voltsFrom(byte[] r) {
        if (r == null || r.length < 7 || (r[1] & 0xff) != 0x82 || (r[2] & 0xff) != 0x61 || (r[3] & 0xff) != VOLTS_GROUP) return null;
        if ((r[4] & 0xff) != 6) return null;
        return (r[5] & 0xff) * (r[6] & 0xff) * 0.001;
    }

    /** Boost from a cluster group 33 reply: one slot of kind 0x53, b = count, 0.045 bar a count (matched to photos, not exact). */
    static Double boostFrom(byte[] r) {
        if (r == null || r.length < 7 || (r[1] & 0xff) != 0x82 || (r[2] & 0xff) != 0x61 || (r[3] & 0xff) != BOOST_GROUP) return null;
        if ((r[4] & 0xff) != 0x53) return null;
        return (r[6] & 0xff) * 0.045;
    }

    public boolean stopped() { return stopped; }

    public String stopReason() { return stopReason; }

    public List<Double> volts() { return volts; }

    public List<Double> boostBar() { return boostBar; }

    /** The whole result as text: steps, then every frame as sent and received. */
    public String report(String deviceInfo) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Durametric cable test (read only), Cayenne head unit\n");
        sb.append("# ").append(deviceInfo).append('\n');
        sb.append("# result: ").append(stopped ? "STOPPED, " + stopReason : "all steps passed").append('\n');
        if (!attention.isEmpty()) {
            sb.append("# NEEDS ATTENTION:\n");
            for (String x : attention) sb.append("#   ").append(x).append('\n');
        }
        for (String x : summary) sb.append("# ").append(x).append('\n');
        if (!volts.isEmpty()) sb.append("# cluster battery ").append(String.format(Locale.US, "%.1f V", volts.get(0))).append('\n');
        if (!boostBar.isEmpty()) sb.append("# cluster boost ").append(String.format(Locale.US, "%.3f bar", boostBar.get(0))).append('\n');
        sb.append("# not sent on purpose: the cable's 01 41 block query and its 06 06 setup command\n\n");
        for (String s : steps) sb.append(s).append('\n');
        sb.append("\n# every frame (hex), > to the cable, < from it\n");
        for (String s : raw) sb.append(s).append('\n');
        return sb.toString();
    }
}
