package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * "Scan GM values" (Diagnostics, Silverado only): reads GM enhanced data by PID (mode 22 over J1850 VPW) across the
 * likely ranges and records which PIDs the engine computer answers, with their raw bytes. Reads only. Every frame it
 * sends has to pass {@link Protocols#allowedGmScan}: the saved link's setup frames, the mode 01 PID 00 request and
 * wrapped mode 22 reads, nothing else (no writes, security access, routines or other dongle commands).
 *
 * Sequence: link setup from the saved setting (as {@link SilveradoRunner} does), the supported-PIDs request, a quick
 * header check (PIDs 1940 and 1155 with the physical header {@code 6C 10 F1}; if neither gets any reply at all, not even
 * a 7F refusal, the same two with the functional header {@code 68 6A F1}; whichever header got a reply is used for the
 * scan), then every PID of 1100-11FF, 1200-12FF, 1900-19FF, 1000-10FF, 1300-13FF and 2800-28FF in that order.
 * Reply layout {@code 6C F1 10 62 <hi> <lo> <data...> <crc>}; refusal {@code ... 7F 22 ... <31|12|11>}.
 */
public final class GmScan {
    public interface Progress {
        /** "Reading 0x1940... 345 of 1536"; done counts from 1. */
        void onProgress(String line, int done, int total);
    }

    public enum End { DONE, CANCELLED, LOST, NO_ANSWER }

    /** What one read came to. */
    public enum Kind { ANSWERED, REFUSED, SILENT, ODD }

    /** One reply understood: a data answer ({@code 62}) or a refusal ({@code 7F 22}). */
    public static final class Reply {
        public final Kind kind;
        public final byte[] data;
        public final int code;
        Reply(Kind kind, byte[] data, int code) { this.kind = kind; this.data = data; this.code = code; }
    }

    public static final class Outcome {
        public End end;
        /** The header used for the scan: PHYSICAL or FUNCTIONAL; null when it was cancelled before any was chosen. */
        public int[] header;
        /** Whether the reads carry GM's trailing rate byte 01. */
        public boolean rate;
        public final Map<Integer, byte[]> answered = new LinkedHashMap<>();
        public int refused, silent, odd, tried;
        public String summary = "", log = "", csv = "";

        /** The file's text: the summary line first, every frame, then the CSV section. */
        public String report() { return summary + "\n\n" + log + "\n" + csv; }
    }

    public static final int[] PHYSICAL = SilveradoProtocol.PHYSICAL_HEADER;
    public static final int[] FUNCTIONAL = SilveradoProtocol.REQUEST_HEADER;
    /** The PIDs of the quick header check. */
    public static final int[] CHECK_PIDS = {0x1940, 0x1155};
    /** First PID of each 256-PID range, in scan order (the likeliest first). */
    public static final int[] RANGE_STARTS = {0x1100, 0x1200, 0x1900, 0x1000, 0x1300, 0x2800};

    public static final int ACK_MS = 1500, READ_MS = 300, SETUP_READ_MS = 1000;
    static final int UNACKED_BEFORE_LOST = 3;

    /** Every PID in scan order. */
    public static List<Integer> plan() {
        List<Integer> out = new ArrayList<>();
        for (int start : RANGE_STARTS) for (int i = 0; i < 256; i++) out.add(start + i);
        return out;
    }

    private static final class Halt extends Exception {
        final End end;
        Halt(End end, String why) { super(why); this.end = end; }
    }

    private final SilveradoProbe.Transport transport;
    private final SilveradoProtocol.Link link;
    private final LongSupplier clock;
    private final String date;
    private final StringBuilder log = new StringBuilder();
    private volatile boolean cancelled;
    private Progress progress;
    private long t0;
    private int unacked;
    private boolean leaving;

    public GmScan(SilveradoProbe.Transport transport, SilveradoProtocol.Link link, LongSupplier clock, String date) {
        this.transport = transport;
        this.link = link;
        this.clock = clock;
        this.date = date;
    }

    public void setProgress(Progress p) { progress = p; }

    /** Stops after the frame in flight. */
    public void cancel() { cancelled = true; }

    /** The wrapped mode 22 read of one PID with a header. */
    public static byte[] request(int[] header, int pid) { return request(header, pid, false); }

    public static byte[] request(int[] header, int pid, boolean rate) {
        return SilveradoProtocol.wrap(SilveradoProtocol.enhancedRead(header, pid, rate));
    }

    private boolean rate;

    /**
     * Understands one answer to a read of {@code pid}: {@code <hdr> 62 hh ll data.. crc} (header 6C F1 10 or 48 6B 10; the
     * last byte is the CRC and is dropped), the same without header and CRC, or a refusal holding {@code 7F 22}.
     * No answer at all gives SILENT; anything else is ODD (kept raw in the log).
     */
    public static Reply parse(byte[] reply, int pid) {
        if (reply == null || reply.length == 0) return new Reply(Kind.SILENT, null, -1);
        boolean header = reply.length >= 4 && (reply[3] & 0xff) == 0x62
                && ((reply[1] & 0xff) == 0xf1 && (reply[2] & 0xff) == 0x10 || (reply[1] & 0xff) == 0x6b && (reply[2] & 0xff) == 0x10);
        int at = header ? 3 : (reply[0] & 0xff) == 0x62 ? 0 : -1;
        if (at >= 0 && reply.length >= at + 3 && (reply[at + 1] & 0xff) == pid >> 8 && (reply[at + 2] & 0xff) == (pid & 0xff)) {
            int end = header ? reply.length - 1 : reply.length;
            int from = at + 3;
            byte[] d = new byte[Math.max(0, end - from)];
            System.arraycopy(reply, from, d, 0, d.length);
            return new Reply(Kind.ANSWERED, d, -1);
        }
        for (int i = 0; i + 1 < reply.length; i++) {
            if ((reply[i] & 0xff) != 0x7f || (reply[i + 1] & 0xff) != SilveradoProtocol.ENHANCED_MODE) continue;
            int code = -1;
            for (int k = i + 2; k < reply.length; k++) {
                int v = reply[k] & 0xff;
                if (v == 0x31 || v == 0x12 || v == 0x11) code = v;
            }
            return new Reply(Kind.REFUSED, null, code);
        }
        return new Reply(Kind.ODD, null, -1);
    }

    public Outcome run() {
        Outcome out = new Outcome();
        t0 = clock.getAsLong();
        List<Integer> plan = plan();
        line("GM scan " + date + "; link setting " + link + "; " + plan.size() + " PIDs");
        try {
            for (String f : link.setupFrames()) tx(Hex.bytes(f), false, ACK_MS);
            say(out, "Setting up the link", 0, plan.size());
            boolean up = SilveradoProtocol.pidData(ask(SilveradoProbe.request(), SETUP_READ_MS), 0x00) != null;
            line(up ? "the truck answers the supported-PIDs request" : "the truck did not answer the supported-PIDs request (key on?)");
            int[] header = chooseHeader(out, plan.size());
            boolean any = header != null;
            if (header == null) {
                if (!up) {
                    out.end = End.NO_ANSWER;
                    throw new Halt(End.NO_ANSWER, "the truck answered nothing: key off or wrong link setting");
                }
                header = PHYSICAL;
                line("neither header got any reply to 1940 or 1155; scanning with " + headerText(header) + " anyway");
            }
            out.header = header;
            out.rate = rate;
            line("reads " + (rate ? "with" : "without") + " the rate byte 01");
            for (int i = 0; i < plan.size(); i++) {
                int pid = plan.get(i);
                out.tried = i + 1;
                say(out, String.format(Locale.US, "Reading 0x%04x... %d of %d", pid, i + 1, plan.size()), i + 1, plan.size());
                record(out, pid, parse(ask(request(header, pid, rate), READ_MS), pid), true);
            }
            out.end = End.DONE;
        } catch (Halt h) {
            out.end = h.end;
            line("STOPPED: " + h.getMessage());
        } catch (IOException e) {
            out.end = End.LOST;
            line("STOPPED: " + e.getMessage());
        }
        if (out.end != End.LOST) {
            leaving = true;
            try {
                tx(Hex.bytes(SilveradoProtocol.LEAVE_FRAME), false, ACK_MS);
            } catch (Halt | IOException ignored) {
                // leaving is best effort
            }
        }
        out.summary = summary(out, plan.size());
        out.csv = csv(out);
        out.log = log.toString();
        return out;
    }

    /**
     * Tries the check PIDs with the physical header, then the functional one, each first with GM's rate byte and then
     * without. The first form that gets a real answer (62) wins; else the first that got any reply; null when none did.
     */
    private int[] chooseHeader(Outcome out, int total) throws Halt, IOException {
        int[] heardH = null;
        boolean heardRate = false;
        for (int[] h : new int[][]{PHYSICAL, FUNCTIONAL}) {
            for (boolean r : new boolean[]{true, false}) {
                String form = headerText(h) + (r ? " + rate byte" : "");
                say(out, "Checking " + form, 0, total);
                boolean heard = false, answered = false;
                for (int pid : CHECK_PIDS) {
                    Reply rep = parse(ask(request(h, pid, r), READ_MS), pid);
                    if (rep.kind != Kind.SILENT) heard = true;
                    if (rep.kind == Kind.ANSWERED) answered = true;
                    record(out, pid, rep, false);
                }
                line(form + (answered ? ": answered, using it" : heard ? ": got a reply" : ": no reply to 1940 or 1155"));
                if (answered) { rate = r; return h; }
                if (heard && heardH == null) { heardH = h; heardRate = r; }
            }
        }
        rate = heardRate;
        if (heardH != null) line("no form got a real answer; using " + headerText(heardH) + (heardRate ? " + rate byte" : ""));
        return heardH;
    }

    private void record(Outcome out, int pid, Reply r, boolean count) {
        switch (r.kind) {
            case ANSWERED:
                out.answered.put(pid, r.data);
                line(String.format(Locale.US, "PID %04x answered: %s", pid, r.data.length == 0 ? "(no data)" : Hex.str(r.data)));
                break;
            case REFUSED:
                if (count) out.refused++;
                line(String.format(Locale.US, "PID %04x refused%s", pid, r.code < 0 ? "" : String.format(Locale.US, " (%02x)", r.code)));
                break;
            case ODD:
                if (count) out.odd++;
                break;
            default:
                if (count) out.silent++;
                break;
        }
    }

    private void say(Outcome out, String say, int done, int total) {
        if (progress != null) progress.onProgress(say, done, total);
    }

    static String headerText(int[] h) {
        return String.format(Locale.US, "%02X %02X %02X", h[0], h[1], h[2]) + (h == PHYSICAL ? " (physical)" : " (functional)");
    }

    private static String summary(Outcome o, int total) {
        StringBuilder list = new StringBuilder();
        for (Map.Entry<Integer, byte[]> e : o.answered.entrySet())
            list.append(list.length() == 0 ? "" : ", ").append(String.format(Locale.US, "%04x=%s", e.getKey(), e.getValue().length == 0 ? "-" : Hex.str(e.getValue()).replace(" ", "")));
        String found = o.answered.size() + " PIDs answered" + (list.length() == 0 ? "" : " [" + list + "]") + ", " + o.refused + " refused (7F), "
                + o.silent + " silent, " + o.odd + " other";
        String hdr = o.header == null ? "no header chosen" : "header " + headerText(o.header);
        switch (o.end) {
            case DONE:
                return "RESULT: DONE, " + hdr + "; " + o.tried + " of " + total + " read; " + found;
            case CANCELLED:
                return "RESULT: CANCELLED after " + o.tried + " of " + total + ", " + hdr + "; " + found;
            case NO_ANSWER:
                return "RESULT: NO ANSWER, the truck did not answer the supported-PIDs request or either header (key on? link setting?)";
            default:
                return "RESULT: LOST the dongle (Bluetooth) after " + o.tried + " of " + total + ", " + hdr + "; " + found;
        }
    }

    private static String csv(Outcome o) {
        StringBuilder sb = new StringBuilder("---- CSV\npid,bytes,hex\n");
        for (Map.Entry<Integer, byte[]> e : o.answered.entrySet())
            sb.append(String.format(Locale.US, "%04x,%d,%s\n", e.getKey(), e.getValue().length, Hex.str(e.getValue()).replace(" ", "")));
        return sb.toString();
    }

    private static byte[] answer(DongleSession.Result r) { return r == null ? null : r.data; }

    /** Sends a request that wants an answer {@link #TRIES} times at most. */
    static final int TRIES = 3;

    /**
     * Sends the request and returns the engine computer's reply bytes, or null for no reply. When the dongle hands back another
     * module's frame instead (a Class 2 broadcast such as {@code 88 25 29 07 00 97}: not {@code 6C F1 10 62|7F} or
     * {@code 48 6B 10 4x} for this request) it is logged and the same request is sent again, up to {@link #TRIES} times in
     * all; if only such frames ever come, the read counts as silent.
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
        if (cancelled && !leaving) throw new Halt(End.CANCELLED, "cancelled");
        if (!Protocols.allowedGmScan(frame)) throw new IllegalStateException("not on the GM scan list: " + Hex.str(frame));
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
        if (cancelled && !leaving) throw new Halt(End.CANCELLED, "cancelled");
        return r;
    }

    private void line(String s) {
        long ms = clock.getAsLong() - t0;
        log.append(String.format(Locale.US, "[+%d.%03d] ", ms / 1000, ms % 1000)).append(s).append('\n');
    }
}
