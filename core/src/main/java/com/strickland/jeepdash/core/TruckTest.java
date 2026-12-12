package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.LongSupplier;

/**
 * "Full truck test" (Diagnostics, Silverado): one run, one log, reads only, so the owner can test at the truck once.
 * Six steps, each logged under a section header and reported on screen; a step that fails is logged and the test moves
 * on when it safely can (no truck link, no list of supported readings and a lost dongle stop what depends on them):
 * <ol>
 * <li>dongle information ({@code 60 c9, c0, c1, cb}, never {@code 60 c8}) and the battery voltage at the OBD socket
 * ({@code 60 20}: two bytes big-endian, 1 mV per bit);</li>
 * <li>the link: the saved setting, or, when none is saved, {@link SilveradoProbe} (03/04 only) and the hit is reported
 * through {@link #linkFound};</li>
 * <li>the supported mode 01 PIDs (00, then the 20 and 40 masks when flagged);</li>
 * <li>every supported PID read five times about 100 ms apart, raw and decoded with the catalog's formula, then PID 01
 * (MIL, number of codes), 13 (O2 sensor locations) and 1c (OBD standard) twice each;</li>
 * <li>stored codes (mode 03) and pending codes (mode 07) with their names ({@link ObdCodeNames}); never cleared;</li>
 * <li>the GM extras: {@link GmScan} as it is, header fallback included.</li>
 * </ol>
 * Everything sent has to pass {@link Protocols#allowedTruckTest}. The report is a RESULT block (one line per step), the
 * gauge table, the full timestamped TX/RX trace, and the CSV of GM answers.
 */
public final class TruckTest {
    public static final int STEPS = 6;
    public static final String[] STEP_NAMES = {"Dongle info and battery", "Truck link", "Supported readings",
            "Every gauge", "Trouble codes", "GM extras"};
    /** What the screen says while each step runs ("Step 4 of 6: reading every gauge..."). */
    public static final String[] STEP_DOING = {"reading the dongle and the battery voltage…", "checking the truck link…",
            "asking which readings the truck supports…", "reading every gauge…", "reading the trouble codes…",
            "scanning the GM extras…"};

    public static final int ACK_MS = 1500, READ_MS = 1000, GAUGE_READS = 5, STATUS_READS = 2, GAP_MS = 100;
    static final int UNACKED_BEFORE_LOST = 3;
    /** PIDs read twice and decoded specially; the other supported PIDs are read {@link #GAUGE_READS} times. */
    static final int[] STATUS_PIDS = {0x01, 0x13, 0x1c};

    public interface Progress {
        /** "Step 4 of 6: reading every gauge... PID 0c, read 2 of 5"; step counts from 1. */
        void onProgress(String line, int step, int total);
    }

    public interface Sleeper { void sleep(long ms) throws InterruptedException; }

    public enum End { DONE, CANCELLED, LOST }

    public enum Status {
        OK("ok"), FAILED("failed"), SKIPPED("skipped"), CANCELLED("cancelled");
        public final String word;
        Status(String word) { this.word = word; }
    }

    public static final class StepResult {
        public final int step;
        public Status status = Status.SKIPPED;
        public String facts = "not run";
        StepResult(int step) { this.step = step; }

        public String name() { return STEP_NAMES[step - 1]; }

        /** "Step 3 of 6, Supported readings: ok - 22 PIDs: 01 03 ..." */
        public String line() { return "Step " + step + " of " + STEPS + ", " + name() + ": " + status.word + " - " + facts; }
    }

    public static final class Outcome {
        public End end = End.DONE;
        public final List<StepResult> steps = new ArrayList<>();
        public SilveradoProtocol.Link link;
        public boolean linkFound;
        public String result = "", table = "", log = "", csv = "";

        public int okCount() {
            int n = 0;
            for (StepResult s : steps) if (s.status == Status.OK) n++;
            return n;
        }

        /** The first line of the RESULT block. */
        public String summary() {
            String tail = end == End.DONE ? "" : end == End.CANCELLED ? ", CANCELLED" : ", LOST the dongle (Bluetooth)";
            return "RESULT: " + okCount() + " of " + STEPS + " steps ok" + tail;
        }

        /** The file's text: RESULT block, gauge table, full trace, GM CSV. */
        public String report() { return result + "\n" + table + "\n==== FULL TRACE\n" + log + "\n" + csv; }
    }

    private static final class Halt extends Exception {
        Halt(String why) { super(why); }
    }

    /** A step that could not do its job; the text goes into the RESULT block. */
    private static final class Fail extends Exception {
        Fail(String why) { super(why); }
    }

    private interface Body { String run() throws Halt, Fail, IOException; }

    /** One PID's reads. */
    private static final class Stat {
        final int pid;
        final String name, unit;
        int answered;
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE, last = Double.NaN;
        boolean decoded;
        String lastRaw = "";
        Stat(int pid, String name, String unit) { this.pid = pid; this.name = name; this.unit = unit; }
    }

    private final SilveradoProbe.Transport transport;
    private final SilveradoProtocol.Link saved;
    private final LongSupplier clock;
    private final String stamp;
    private final StringBuilder log = new StringBuilder();
    private volatile boolean cancelled;
    private volatile SilveradoProbe probe;
    private volatile GmScan gmScan;
    private Progress progress;
    private Sleeper sleeper = Thread::sleep;
    private long t0;
    private int unacked;
    private boolean leaving, lost;

    private SilveradoProtocol.Link link;
    private boolean linkFound;
    private List<Integer> supported;
    private final Map<Integer, Stat> stats = new LinkedHashMap<>();
    private String gmCsv = "---- CSV\npid,bytes,hex\n";

    /**
     * @param saved the saved line setting, or null to find it with the probe
     * @param stamp the caller's date and time, yyyyMMdd-HHmm, shown in the report
     */
    public TruckTest(SilveradoProbe.Transport transport, SilveradoProtocol.Link saved, LongSupplier clock, String stamp) {
        this.transport = transport;
        this.saved = saved;
        this.clock = clock;
        this.stamp = stamp;
    }

    public void setProgress(Progress p) { progress = p; }

    /** Test hook: no real waiting between reads. */
    void setSleeper(Sleeper s) { sleeper = s; }

    /** Stops after the frame in flight, whichever step is running. */
    public void cancel() {
        cancelled = true;
        SilveradoProbe p = probe;
        if (p != null) p.cancel();
        GmScan g = gmScan;
        if (g != null) g.cancel();
    }

    /** The setting the probe found (only when none was saved); null otherwise. Valid after {@link #run}. */
    public SilveradoProtocol.Link linkFound() { return linkFound ? link : null; }

    public Outcome run() {
        Outcome out = new Outcome();
        t0 = clock.getAsLong();
        line("Full truck test " + stamp + "; saved setting " + (saved == null ? "none" : saved.toPref()));
        for (int i = 1; i <= STEPS; i++) out.steps.add(new StepResult(i));
        for (StepResult r : out.steps) {
            if (out.end != End.DONE) break;
            Body body = body(r.step);
            if (cancelled) { r.status = Status.CANCELLED; r.facts = "cancelled before it started"; out.end = End.CANCELLED; break; }
            String need = missing(r.step);
            if (need != null) { r.status = Status.SKIPPED; r.facts = need; line("==== Step " + r.step + " of " + STEPS + ": " + r.name() + " SKIPPED: " + need); continue; }
            line("==== Step " + r.step + " of " + STEPS + ": " + r.name());
            say(r.step, STEP_DOING[r.step - 1]);
            try {
                r.facts = body.run();
                r.status = Status.OK;
            } catch (Fail f) {
                r.status = Status.FAILED;
                r.facts = f.getMessage();
            } catch (Halt h) {
                r.status = Status.CANCELLED;
                r.facts = "cancelled";
                out.end = End.CANCELLED;
            } catch (IOException e) {
                r.status = Status.FAILED;
                r.facts = "lost the dongle: " + e.getMessage();
                lost = true;
                out.end = End.LOST;
            }
            line("Step " + r.step + " result: " + r.status.word + " - " + r.facts);
        }
        for (StepResult r : out.steps) {
            if (r.status == Status.SKIPPED && r.facts.equals("not run"))
                r.facts = out.end == End.CANCELLED ? "not run (cancelled)" : "not run (dongle lost)";
        }
        if (!lost) {
            leaving = true;
            try {
                tx(Hex.bytes(SilveradoProtocol.LEAVE_FRAME), false, ACK_MS);
            } catch (Halt | IOException ignored) {
                // leaving is best effort
            }
        }
        out.link = link;
        out.linkFound = linkFound;
        StringBuilder sb = new StringBuilder(out.summary()).append(" (Full truck test ").append(stamp).append(")\n");
        for (StepResult r : out.steps) sb.append(r.line()).append('\n');
        out.result = sb.toString();
        out.table = table();
        out.log = log.toString();
        out.csv = gmCsv;
        return out;
    }

    private Body body(int step) {
        switch (step) {
            case 1: return this::stepDongle;
            case 2: return this::stepLink;
            case 3: return this::stepSupported;
            case 4: return this::stepGauges;
            case 5: return this::stepCodes;
            default: return this::stepGm;
        }
    }

    /** Why a step cannot run, or null. */
    private String missing(int step) {
        if (lost && step > 0) return "skipped, the dongle was lost";
        if (step >= 3 && link == null) return "skipped, no truck link";
        if (step == 4 && supported == null) return "skipped, no list of supported readings";
        return null;
    }

    // ---------------- step 1: dongle info and battery ----------------

    private String stepDongle() throws Halt, Fail, IOException {
        StringBuilder facts = new StringBuilder();
        boolean any = false;
        for (String f : SilveradoProtocol.INFO_FRAMES) {
            DongleSession.Result r = tx(Hex.bytes(f), true, ACK_MS);
            if (r.data != null) any = true;
            facts.append(facts.length() == 0 ? "dongle " : ", ").append(f.substring(3)).append("=").append(r.data == null ? "no data" : Hex.str(r.data));
        }
        DongleSession.Result b = tx(Hex.bytes(SilveradoProtocol.BATTERY_FRAME), true, ACK_MS);
        Double volts = volts(b.data);
        String battery;
        if (volts == null) battery = "battery at the OBD socket: no usable answer";
        else {
            any = true;
            battery = String.format(Locale.US, "battery at the OBD socket %.2f V (60 20 -> %s)", volts, Hex.str(b.data));
            line(battery + (volts < 6 || volts > 20 ? " (odd value)" : ""));
        }
        if (!any) throw new Fail("the dongle gave no information and no battery voltage; " + facts);
        return battery + "; " + facts;
    }

    /** Two bytes big-endian, 1 mV per bit; with extra bytes in front, the last two are taken. Null when there are fewer than two. */
    static Double volts(byte[] d) {
        if (d == null || d.length < 2) return null;
        int mv = ((d[d.length - 2] & 0xff) << 8) | (d[d.length - 1] & 0xff);
        return mv / 1000.0;
    }

    // ---------------- step 2: link ----------------

    private String stepLink() throws Halt, Fail, IOException {
        if (saved != null) {
            link = saved;
            line("using the saved setting " + saved.toPref() + " " + saved);
            return "using the saved setting " + saved.toPref();
        }
        line("no saved setting: running the link probe (03 and 04 only)");
        SilveradoProbe p = new SilveradoProbe(transport, clock, stamp);
        p.setProgress((l, done, total) -> say(2, "finding the truck link. " + l));
        probe = p;
        if (cancelled) p.cancel();
        SilveradoProbe.Outcome o;
        try {
            o = p.run();
        } finally {
            probe = null;
        }
        line("---- probe log");
        log.append(o.log);
        line("---- end of probe log");
        switch (o.end) {
            case HIT:
                link = o.link;
                linkFound = true;
                return "no setting was saved; the probe found " + o.link.toPref() + " and it is saved";
            case CANCELLED:
                throw new Halt("cancelled");
            case LOST:
                throw new IOException("the probe lost the dongle");
            default:
                throw new Fail("no saved setting and the probe found none: " + o.summary);
        }
    }

    // ---------------- step 3: supported PIDs ----------------

    private String stepSupported() throws Halt, Fail, IOException {
        for (String f : link.setupFrames()) tx(Hex.bytes(f), false, ACK_MS);
        byte[] bitmap = SilveradoProtocol.pidData(ask(SilveradoProbe.request(), READ_MS), 0x00);
        if (bitmap == null) throw new Fail("the truck did not answer the supported-PIDs request (key on? setting "
                + link.toPref() + " right?)");
        TreeSet<Integer> all = new TreeSet<>(SilveradoProtocol.pidList(0, bitmap));
        for (int base : new int[]{0x20, 0x40}) {
            if (!all.contains(base)) continue;
            byte[] more = SilveradoProtocol.pidData(ask(SilveradoProtocol.wrap(SilveradoProtocol.currentData(base)), READ_MS), base);
            if (more != null) all.addAll(SilveradoProtocol.pidList(base, more));
            else line("the truck flagged the " + String.format(Locale.US, "%02x", base) + " mask but did not answer it");
        }
        supported = new ArrayList<>(all);
        line("supported PIDs: " + SilveradoProtocol.pidListText(supported));
        return supported.size() + " PIDs supported: " + SilveradoProtocol.pidListText(supported);
    }

    // ---------------- step 4: every gauge ----------------

    private static boolean isMask(int pid) { return pid % 0x20 == 0; }

    private static boolean isStatusPid(int pid) {
        for (int p : STATUS_PIDS) if (p == pid) return true;
        return false;
    }

    private String stepGauges() throws Halt, Fail, IOException {
        List<Integer> gauges = new ArrayList<>();
        for (int pid : supported) if (!isMask(pid) && !isStatusPid(pid)) gauges.add(pid);
        int answeredPids = 0, short5 = 0;
        for (int i = 0; i < gauges.size(); i++) {
            int pid = gauges.get(i);
            SilveradoCatalog.Value v = catalogValue(pid);
            Stat st = new Stat(pid, v == null ? "(not in the catalog)" : v.param.name, v == null ? "" : v.param.unit);
            stats.put(pid, st);
            for (int k = 1; k <= GAUGE_READS; k++) {
                say(4, String.format(Locale.US, "reading every gauge… PID %02x (%d of %d), read %d of %d", pid, i + 1, gauges.size(), k, GAUGE_READS));
                byte[] reply = ask(SilveradoProtocol.wrap(SilveradoProtocol.currentData(pid)), READ_MS);
                byte[] data = SilveradoProtocol.pidData(reply, pid);
                if (data == null) {
                    line(String.format(Locale.US, "PID %02x %s read %d/%d: no usable answer", pid, st.name, k, GAUGE_READS));
                } else {
                    st.answered++;
                    st.lastRaw = Hex.str(data);
                    Double d = v == null ? null : v.decodeLoose(reply);
                    if (d != null) {
                        st.decoded = true;
                        st.min = Math.min(st.min, d);
                        st.max = Math.max(st.max, d);
                        st.last = d;
                    }
                    line(String.format(Locale.US, "PID %02x %s read %d/%d: raw %s -> %s", pid, st.name, k, GAUGE_READS, st.lastRaw,
                            d == null ? "(raw only)" : num(d) + " " + st.unit));
                }
                nap(k == GAUGE_READS && i == gauges.size() - 1 ? 0 : GAP_MS);
            }
            if (st.answered > 0) answeredPids++;
            if (st.answered < GAUGE_READS) short5++;
        }
        StringBuilder extra = new StringBuilder();
        for (int pid : STATUS_PIDS) {
            if (!supported.contains(pid)) continue;
            String text = null;
            for (int k = 1; k <= STATUS_READS; k++) {
                say(4, String.format(Locale.US, "reading every gauge… PID %02x, read %d of %d", pid, k, STATUS_READS));
                byte[] data = SilveradoProtocol.pidData(ask(SilveradoProtocol.wrap(SilveradoProtocol.currentData(pid)), READ_MS), pid);
                String t = data == null ? null : statusText(pid, data);
                line(String.format(Locale.US, "PID %02x read %d/%d: %s", pid, k, STATUS_READS,
                        data == null ? "no usable answer" : "raw " + Hex.str(data) + " -> " + t));
                if (t != null) text = t;
                nap(GAP_MS);
            }
            extra.append("; ").append(String.format(Locale.US, "%02x", pid)).append(": ").append(text == null ? "no answer" : text);
        }
        if (gauges.size() > 0 && answeredPids == 0) throw new Fail("none of the " + gauges.size() + " supported PIDs answered a read" + extra);
        return answeredPids + " of " + gauges.size() + " PIDs answered (" + GAUGE_READS + " reads each"
                + (short5 > 0 ? ", " + short5 + " with fewer answers" : "") + ")" + extra;
    }

    /** What PID 01, 13 and 1c say, in a few words. */
    static String statusText(int pid, byte[] d) {
        int a = d[0] & 0xff;
        switch (pid) {
            case 0x01: return "check-engine light " + ((a & 0x80) != 0 ? "ON" : "off") + ", " + (a & 0x7f) + " codes";
            case 0x13: {
                StringBuilder sb = new StringBuilder();
                for (int bank = 1; bank <= 2; bank++)
                    for (int s = 1; s <= 4; s++)
                        if ((a & (1 << ((bank - 1) * 4 + s - 1))) != 0) sb.append(sb.length() == 0 ? "" : " ").append("B").append(bank).append("S").append(s);
                return "O2 sensors present: " + (sb.length() == 0 ? "none" : sb);
            }
            default: return "OBD standard " + obdStandard(a);
        }
    }

    private static String obdStandard(int a) {
        String[] names = {null, "OBD-II (CARB)", "OBD (EPA)", "OBD and OBD-II", "OBD-I", "not OBD compliant", "EOBD (Europe)",
                "EOBD and OBD-II", "EOBD and OBD", "EOBD, OBD and OBD-II", "JOBD (Japan)", "JOBD and OBD-II", "JOBD and EOBD",
                "JOBD, EOBD and OBD-II"};
        return a >= 1 && a < names.length ? names[a] + " (" + a + ")" : "code " + a;
    }

    private static SilveradoCatalog.Value catalogValue(int pid) {
        for (SilveradoCatalog.Value v : SilveradoCatalog.values())
            if (v.mode == SilveradoProtocol.MODE_CURRENT_DATA && v.pid == pid && !v.unconfirmed) return v;
        return null;
    }

    private String table() {
        StringBuilder sb = new StringBuilder("GAUGES (min / max / last of up to " + GAUGE_READS + " reads, decoded with the catalog's formula)\n");
        if (stats.isEmpty()) return sb.append("(no gauges were read)\n").toString();
        sb.append("pid  name                      answered  min        max        last       unit\n");
        for (Stat s : stats.values()) {
            String min = s.decoded ? num(s.min) : "-", max = s.decoded ? num(s.max) : "-";
            String last = s.decoded ? num(s.last) : s.answered > 0 ? "raw " + s.lastRaw : "-";
            sb.append(String.format(Locale.US, "%02x   %-25s %d/%d       %-10s %-10s %-10s %s\n", s.pid, s.name, s.answered, GAUGE_READS,
                    min, max, last, s.unit));
        }
        return sb.toString();
    }

    private static String num(double d) { return String.format(Locale.US, "%.2f", d); }

    // ---------------- step 5: codes ----------------

    private String stepCodes() throws Halt, Fail, IOException {
        byte[] stored = ask(SilveradoProtocol.wrap(SilveradoProtocol.readCodes()), READ_MS);
        List<Integer> codes = SilveradoProtocol.codesIn(stored);
        byte[] pending = ask(SilveradoProtocol.wrap(SilveradoProtocol.readPending()), READ_MS);
        List<Integer> pend = SilveradoProtocol.pendingCodesIn(pending);
        String s = codeList(codes), p = codeList(pend);
        line("stored codes (mode 03): " + s);
        line("pending codes (mode 07): " + p);
        if (codes == null) throw new Fail("stored codes: no usable answer; pending codes: " + p);
        return "stored: " + s + "; pending: " + p;
    }

    /** "P0128 Thermostat: engine slow to warm up, P0341 ...", "none", or "no usable answer". */
    static String codeList(List<Integer> codes) {
        if (codes == null) return "no usable answer";
        if (codes.isEmpty()) return "none";
        StringBuilder sb = new StringBuilder();
        for (int c : codes) sb.append(sb.length() == 0 ? "" : ", ").append(SilveradoCodes.label(c)).append(' ').append(SilveradoCodes.text(c));
        return sb.toString();
    }

    // ---------------- step 6: GM extras ----------------

    private String stepGm() throws Halt, Fail, IOException {
        GmScan g = new GmScan(transport, link, clock, stamp);
        g.setProgress((l, done, total) -> say(6, "scanning the GM extras… " + l));
        gmScan = g;
        if (cancelled) g.cancel();
        GmScan.Outcome o;
        try {
            o = g.run();
        } finally {
            gmScan = null;
        }
        line("---- GM scan log");
        log.append(o.log);
        line("---- end of GM scan log");
        gmCsv = o.csv;
        String facts = o.answered.size() + " GM PIDs answered, " + o.refused + " refused, " + o.silent + " silent, " + o.odd + " other; "
                + (o.header == null ? "no header chosen" : "header " + GmScan.headerText(o.header)) + "; " + o.tried + " of "
                + GmScan.plan().size() + " read";
        switch (o.end) {
            case DONE:
                return facts;
            case CANCELLED:
                throw new Halt("cancelled: " + facts);
            case LOST:
                throw new IOException("the GM scan lost the dongle after " + facts);
            default:
                throw new Fail("the truck did not answer the GM scan (" + o.summary + ")");
        }
    }

    // ---------------- plumbing ----------------

    private void say(int step, String what) {
        if (progress != null) progress.onProgress("Step " + step + " of " + STEPS + ": " + what, step, STEPS);
    }

    private void nap(long ms) throws Halt {
        if (ms <= 0) return;
        try {
            sleeper.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Halt("interrupted");
        }
        if (cancelled && !leaving) throw new Halt("cancelled");
    }

    private static byte[] answer(DongleSession.Result r) { return r == null ? null : r.data; }

    /** A request is sent this many times in all when the dongle keeps handing back another module's frame. */
    static final int TRIES = 3;

    /**
     * Sends a request that wants an answer and returns the reply bytes, or null for no reply. Another module's frame
     * ({@code 88 25 29 07 00 97}, {@code 08 ff 60 03 73} ...: not {@code 48 6B 10 4x} for this request) is logged and the same
     * request sent again, {@link #TRIES} times in all, as the live link does; if only such frames come, the result is null.
     */
    private byte[] ask(byte[] frame, int timeoutMs) throws Halt, IOException {
        for (int attempt = 1; attempt <= TRIES; attempt++) {
            byte[] data = answer(tx(frame, true, timeoutMs));
            if (data == null || SilveradoProtocol.isExpectedReply(frame, data)) return data;
            line("other traffic on the line, not the answer (try " + attempt + " of " + TRIES + "): " + Hex.str(data));
        }
        return null;
    }

    private DongleSession.Result tx(byte[] frame, boolean wantReply, int timeoutMs) throws Halt, IOException {
        if (cancelled && !leaving) throw new Halt("cancelled");
        if (!Protocols.allowedTruckTest(frame)) throw new IllegalStateException("not on the truck test list: " + Hex.str(frame));
        line("TX " + Hex.str(frame));
        DongleSession.Result r;
        try {
            r = transport.send(frame, wantReply, timeoutMs);
        } catch (IOException e) {
            throw new IOException("Bluetooth write failed: " + e.getMessage());
        }
        line("RX " + (r.closed ? "LINK CLOSED" : r.data != null ? Hex.str(r.data)
                : r.noResponse ? "01 ff ff (the truck did not answer)" : r.timedOut ? (r.acked ? "acked, no reply" : "NO ANSWER FROM DONGLE")
                : "ok"));
        if (r.closed) throw new IOException("the dongle link closed");
        if (r.acked) unacked = 0;
        else if (++unacked >= UNACKED_BEFORE_LOST) throw new IOException("the dongle stopped answering");
        if (cancelled && !leaving) throw new Halt("cancelled");
        return r;
    }

    private void line(String s) {
        long ms = clock.getAsLong() - t0;
        log.append(String.format(Locale.US, "[+%d.%03d] ", ms / 1000, ms % 1000)).append(s).append('\n');
    }
}
