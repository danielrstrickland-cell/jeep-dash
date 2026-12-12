package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * "Find truck link": the Silverado's dongle line code for J1850 VPW is unknown (nobody could capture the GearWrench
 * app on the truck), so this tries the candidate codes one by one and asks the truck the one harmless question every
 * OBD-II engine computer answers, "which PIDs do you support" (mode 01, PID 00). Read-only: every frame it sends
 * has to pass {@link Protocols#allowedProbe}, which lists exactly the dongle information frames, {@code 60 06 00},
 * {@code 60 05 xx 01} for the candidate codes, the 10400 baud frame and the mode 01 / mode 03 reads. Nothing else
 * reaches the truck or the dongle (no {@code 60 01} pin or voltage commands, no mode 04, no mode 22).
 *
 * For each code two variants are tried: A is {@code 60 06 00}, {@code 60 05 xx 01}, the request; B has the baud frame
 * {@code 60 02 00 00 28 a0 00 08} (10400 baud) before the request. The request is {@code 68 6a f1 01 00 17} wrapped
 * as {@code 61 04 00 06 .. 01} (the wrapper is an assumption; a hit proves it). A hit is any answer holding
 * {@code 41 00} and four bytes, with or without the {@code 48 6b 10} header and CRC. A hit is confirmed twice more,
 * then PID 0c (engine speed) and mode 03 (stored codes) are read once, and the probe stops. Every frame and answer is
 * logged with a time.
 */
public final class SilveradoProbe {
    /** The dongle: sends one inner frame and waits (a {@link DongleSession} or a fake in tests). */
    public interface Transport {
        DongleSession.Result send(byte[] inner, boolean wantReply, int timeoutMs) throws IOException;
    }

    public interface Progress {
        /** "Trying setting 0x12 (A)... 14 of 118"; done counts from 1. */
        void onProgress(String line, int done, int total);
    }

    public enum End { HIT, MISS, CANCELLED, LOST }

    /** One attempt: a line code and whether the baud frame goes before the request. */
    public static final class Attempt {
        public final int code;
        public final boolean baud;
        Attempt(int code, boolean baud) { this.code = code; this.baud = baud; }

        public SilveradoProtocol.Link link() { return new SilveradoProtocol.Link(code, baud); }

        /** The dongle frames before the request, in order. */
        public List<String> frames() { return link().setupFrames(); }

        @Override public String toString() { return link().toString(); }
    }

    public static final class Outcome {
        public End end;
        public SilveradoProtocol.Link link;
        public List<Integer> pids = new ArrayList<>();
        public int tried;
        public String summary = "", log = "";

        /** The file's text: the summary line first, then every frame. */
        public String report() { return summary + "\n\n" + log; }
    }

    public static final int REPLY_MS = 1500, ACK_MS = 1500, CONFIRMATIONS = 2;
    /** Frames in a row the dongle itself does not acknowledge before the link counts as lost. */
    static final int UNACKED_BEFORE_LOST = 3;

    /** The request: SAE mode 01 PID 00 over VPW, in the dongle's frame. */
    public static byte[] request() { return SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x00)); }

    /** Every attempt in order: 03, 04, 05, 06, 08..18, 1a..3f, each A then B. */
    public static List<Attempt> plan() {
        List<Attempt> out = new ArrayList<>();
        for (int code : SilveradoProtocol.candidateCodes()) {
            out.add(new Attempt(code, false));
            out.add(new Attempt(code, true));
        }
        return out;
    }

    private static final class Halt extends Exception {
        final End end;
        Halt(End end, String why) { super(why); this.end = end; }
    }

    private final Transport transport;
    private final LongSupplier clock;
    private final String date;
    private final StringBuilder log = new StringBuilder();
    private volatile boolean cancelled;
    private Progress progress;
    private long t0;
    private int unacked;
    private boolean leaving;

    /** @param date shown in the log's first line (the caller's date and time) */
    public SilveradoProbe(Transport transport, LongSupplier clock, String date) {
        this.transport = transport;
        this.clock = clock;
        this.date = date;
    }

    public void setProgress(Progress p) { progress = p; }

    /** Stops after the frame in flight. */
    public void cancel() { cancelled = true; }

    public Outcome run() {
        Outcome out = new Outcome();
        t0 = clock.getAsLong();
        List<Attempt> plan = plan();
        line("Silverado link probe " + date + "; " + plan.size() + " settings to try");
        try {
            for (String f : SilveradoProtocol.INFO_FRAMES) tx(Hex.bytes(f), true, ACK_MS);
            for (int i = 0; i < plan.size() && out.end == null; i++) {
                Attempt a = plan.get(i);
                out.tried = i + 1;
                String say = "Trying setting 0x" + String.format(Locale.US, "%02x", a.code) + " (" + (a.baud ? 'B' : 'A')
                        + ")... " + (i + 1) + " of " + plan.size();
                line("---- " + say);
                if (progress != null) progress.onProgress(say, i + 1, plan.size());
                for (String f : a.frames()) tx(Hex.bytes(f), false, ACK_MS);
                byte[] bitmap = hit(tx(request(), true, REPLY_MS));
                if (bitmap == null) continue;
                line("answer to the supported-PIDs request: setting " + a + " looks right, confirming");
                boolean sure = true;
                for (int k = 1; k <= CONFIRMATIONS && sure; k++) {
                    sure = hit(tx(request(), true, REPLY_MS)) != null;
                    line("confirmation " + k + (sure ? " ok" : " FAILED"));
                }
                if (!sure) continue;
                out.end = End.HIT;
                out.link = a.link();
                out.pids = SilveradoProtocol.pidList(0, bitmap);
                readRpmAndCodes();
            }
            if (out.end == null) out.end = End.MISS;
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
                tx(Hex.bytes(SilveradoProtocol.LEAVE_FRAME), false, ACK_MS);   // dongle keep-alive off
            } catch (Halt | IOException ignored) {
                // leaving is best effort
            }
        }
        out.summary = summary(out, plan.size());
        out.log = log.toString();
        return out;
    }

    private static String summary(Outcome o, int total) {
        switch (o.end) {
            case HIT:
                return "RESULT: HIT, line code 0x" + String.format(Locale.US, "%02x", o.link.code) + " variant " + o.link.variant()
                        + (o.link.baud ? " (with the 10400 baud frame)" : "") + "; supported PIDs 01-20: "
                        + SilveradoProtocol.pidListText(o.pids) + " (setting saved)";
            case MISS:
                return "RESULT: MISS, none of the " + total + " settings got an answer from the truck (is the key on?)";
            case CANCELLED:
                return "RESULT: CANCELLED after " + o.tried + " of " + total + " settings, no answer so far";
            default:
                return "RESULT: LOST the dongle (Bluetooth) at setting " + o.tried + " of " + total + ", no answer so far";
        }
    }

    private void readRpmAndCodes() throws Halt, IOException {
        byte[] rpm = SilveradoProtocol.pidData(answer(tx(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x0c)), true, REPLY_MS)), 0x0c);
        line(rpm == null ? "engine speed (PID 0c): no usable answer"
                : "engine speed (PID 0c): " + (((rpm[0] & 0xff) * 256 + (rpm[1] & 0xff)) / 4.0) + " rpm");
        List<Integer> codes = SilveradoProtocol.codesIn(answer(tx(SilveradoProtocol.wrap(SilveradoProtocol.readCodes()), true, REPLY_MS)));
        if (codes == null) line("stored codes (mode 03): no usable answer");
        else {
            StringBuilder sb = new StringBuilder();
            for (int c : codes) sb.append(' ').append(SilveradoCodes.label(c));
            line("stored codes (mode 03): " + (codes.isEmpty() ? "none" : sb.toString().trim()));
        }
    }

    private static byte[] answer(DongleSession.Result r) { return r == null ? null : r.data; }

    /** The four bitmap bytes when this answer holds {@code 41 00 xx xx xx xx}; else null. */
    private static byte[] hit(DongleSession.Result r) { return SilveradoProtocol.pidData(answer(r), 0x00); }

    private DongleSession.Result tx(byte[] frame, boolean wantReply, int timeoutMs) throws Halt, IOException {
        if (cancelled && !leaving) throw new Halt(End.CANCELLED, "cancelled");
        if (!Protocols.allowedProbe(frame)) throw new IllegalStateException("not on the probe list: " + Hex.str(frame));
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
