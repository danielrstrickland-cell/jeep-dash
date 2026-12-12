package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * Reads the Silverado over the dongle once {@link SilveradoProbe} has found and saved its line setting
 * ({@link SilveradoProtocol.Link}): {@code 60 06 00}, {@code 60 05 xx 01}, the baud frame for variant B, then the
 * supported-PIDs request (and the 20 and 40 masks when the truck lists them). An answer means the line is up; then the
 * catalog's pollable PIDs the truck said it supports are read with mode 01 requests, answers decoded flexibly
 * ({@link SilveradoProtocol#pidData}). No keep-alive message is sent: VPW mode 01 needs none. Read-only apart from the
 * one mode 04 clear the owner asks for on the Codes screen; it sends only what {@link Protocols} lists.
 */
public final class SilveradoRunner implements Poller {
    /** Reads in a row with no reply at all (not a reply that fails to decode) before the key is taken as off. */
    static final int MISSES_BEFORE_KEY_OFF = 5;
    static final int UNANSWERED_BEFORE_LOST = 3;
    /** After a key-off the line is set up again first after this, then every RETRY_SETUP_MS. */
    static final long FIRST_RETRY_MS = 1000;
    static final long RETRY_SETUP_MS = 4000;
    /** What one read costs before any has been measured (ms). */
    static final long READ_MS = 150;
    /** The dongle's socket voltage (the VOLTS tile) is read this often, inside the live loop. */
    static final long VOLTS_EVERY_MS = 2000;
    /** A reply that would not decode is logged at most once per PID per this long. */
    static final long LOG_UNDECODED_MS = 60_000;
    static final double MIN_VOLTS = 6, MAX_VOLTS = 20;

    private final SilveradoProbe.Transport transport;
    private final LiveValues values;
    private final LongSupplier clock;
    private final SilveradoProtocol.Link link;
    private int ackMs = 1500, readMs = 1000;
    private Trace trace;
    private List<SilveradoCatalog.Value> wanted = new ArrayList<>();
    private List<SilveradoCatalog.Value> cycle = new ArrayList<>();
    private Set<Integer> supported;          // null until the truck has said
    private int next;
    private boolean up;
    private long nextSetupMs = Long.MIN_VALUE;
    private int misses, unanswered;
    private double avgReadMs = READ_MS;       // measured: running average of what a mode 01 read took
    private int readsMeasured;
    private boolean wantVolts;                // VOLTS tile on screen and the truck has no PID 42: use the dongle's 60 20
    private long nextVoltsMs;
    private final java.util.Map<Integer, Long> undecodedLogged = new java.util.HashMap<>();
    private List<SilveradoCatalog.Value> usableNow = new ArrayList<>();
    private volatile int goodReads;
    private volatile boolean answering = true;

    public SilveradoRunner(SilveradoProbe.Transport transport, LiveValues values, LongSupplier clock, SilveradoProtocol.Link link) {
        this.transport = transport;
        this.values = values;
        this.clock = clock;
        this.link = link;
    }

    /** Test hook: shorter waits. */
    void setTimeouts(int ackMs, int readMs) { this.ackMs = ackMs; this.readMs = readMs; }

    @Override public void setTrace(Trace t) { trace = t; }
    @Override public int goodReads() { return goodReads; }
    @Override public boolean vehicleAnswering() { return answering; }
    @Override public boolean keepAliveRunning() { return false; }

    /** The PIDs the truck said it supports (empty until the line is up). */
    public synchronized Set<Integer> supported() { return supported == null ? new LinkedHashSet<>() : new LinkedHashSet<>(supported); }

    /** Chooses which values are read: the catalog's pollable ones among them (GM extras never). */
    @Override
    public synchronized void setActive(Collection<String> paramIds) {
        List<SilveradoCatalog.Value> list = new ArrayList<>();
        for (String id : SilveradoCatalog.pollable(paramIds)) list.add(SilveradoCatalog.value(id));
        wanted = list;
        rebuild();
    }

    /** Wanted values the truck supports, each as many times as its weight, interleaved. */
    private void rebuild() {
        List<SilveradoCatalog.Value> usable = new ArrayList<>();
        if (supported != null) for (SilveradoCatalog.Value v : wanted) if (supported.contains(v.pid)) usable.add(v);
        int max = 0;
        for (SilveradoCatalog.Value v : usable) max = Math.max(max, v.param.weight);
        List<SilveradoCatalog.Value> c = new ArrayList<>();
        for (int round = 0; round < max; round++) for (SilveradoCatalog.Value v : usable) if (v.param.weight > round) c.add(v);
        cycle = c;
        usableNow = usable;
        next = 0;
        boolean wasWanting = wantVolts;
        wantVolts = supported != null && !supported.contains(0x42) && containsId(wanted, "batt_v");
        if (wantVolts && !wasWanting) nextVoltsMs = Long.MIN_VALUE;
        values.clearStaleMs();
        updateStale();
    }

    private static boolean containsId(List<SilveradoCatalog.Value> list, String id) {
        for (SilveradoCatalog.Value v : list) if (v.param.id.equals(id)) return true;
        return false;
    }

    /** How long a reading may wait for its next turn: 3 cycles of the measured read time, never under 3 s. */
    static long staleFor(int cycleLength, double avgReadMs) {
        return Math.max(LiveValues.STALE_MS, Math.round(3 * cycleLength * avgReadMs));
    }

    private void updateStale() {
        long stale = staleFor(cycle.size(), avgReadMs);
        for (SilveradoCatalog.Value v : usableNow) values.setStaleMs(v.param.id, stale);
        if (wantVolts) values.setStaleMs("batt_v", Math.max(stale, 3 * VOLTS_EVERY_MS));
    }

    /** The measured average read time in ms (for tests and the log). */
    synchronized double averageReadMs() { return avgReadMs; }

    @Override
    public boolean poll() throws IOException { return step(); }

    /** The next piece of work; false when there was nothing to do right now. */
    public synchronized boolean step() throws IOException {
        if (wanted.isEmpty()) return false;
        long now = clock.getAsLong();
        if (!up) {
            if (now < nextSetupMs) return false;
            setUp();
            return true;
        }
        if (wantVolts && now >= nextVoltsMs) {
            nextVoltsMs = now + VOLTS_EVERY_MS;
            readVolts();
            return true;
        }
        if (cycle.isEmpty()) return wantVolts;   // the truck supports none of what is on screen
        SilveradoCatalog.Value v = cycle.get(next);
        next = (next + 1) % cycle.size();
        if (next == 0) updateStale();
        long t0 = clock.getAsLong();
        byte[] reply = exchange(SilveradoProtocol.wrap(v.request()), true, readMs).data;
        if (reply == null) {                      // no reply at all: only this counts toward a key-off
            if (++misses >= MISSES_BEFORE_KEY_OFF) {
                misses = 0;
                up = false;                       // set the line up again on the next step, first after 1 s
                nextSetupMs = clock.getAsLong() + FIRST_RETRY_MS;
                keyOff();
            }
            return true;
        }
        misses = 0;                               // the truck is talking, whatever it said
        Double d = v.decodeLoose(reply);
        if (d == null) {                          // a reply that is not this value's (late, or another PID's): skip it
            logUndecoded(v.pid, reply);
            return true;
        }
        long t1 = clock.getAsLong();
        readsMeasured++;
        avgReadMs += (t1 - t0 - avgReadMs) / Math.min(readsMeasured + 1, 20);
        answering = true;
        values.put(v.param.id, d, t1);
        goodReads++;
        return true;
    }

    private void logUndecoded(int pid, byte[] reply) {
        long now = clock.getAsLong();
        Long last = undecodedLogged.get(pid);
        if (last != null && now - last < LOG_UNDECODED_MS) return;
        undecodedLogged.put(pid, now);
        note(String.format(java.util.Locale.US, "-- reply for PID %02x did not decode, skipped: %s", pid, Hex.str(reply)));
    }

    /** The dongle's own read of the voltage at the OBD socket ({@code 60 20}): the VOLTS tile when the truck has no PID 42. */
    private void readVolts() throws IOException {
        byte[] reply = exchange(Hex.bytes(SilveradoProtocol.BATTERY_FRAME), true, ackMs).data;
        Double volts = TruckTest.volts(reply);
        if (volts == null || volts < MIN_VOLTS || volts > MAX_VOLTS) return;
        values.put("batt_v", volts, clock.getAsLong());
    }

    private void setUp() throws IOException {
        note("-- set up the Silverado line (" + link + ")");
        for (String f : link.setupFrames()) exchange(Hex.bytes(f), false, ackMs);
        byte[] bitmap = SilveradoProtocol.pidData(exchange(SilveradoProbe.request(), true, readMs).data, 0x00);
        if (bitmap == null) {
            note("-- the truck did not answer");
            answering = false;
            nextSetupMs = clock.getAsLong() + RETRY_SETUP_MS;
            return;
        }
        Set<Integer> s = new LinkedHashSet<>(SilveradoProtocol.pidList(0, bitmap));
        for (int base : new int[]{0x20, 0x40}) {
            if (!s.contains(base)) continue;
            byte[] more = SilveradoProtocol.pidData(exchange(SilveradoProtocol.wrap(SilveradoProtocol.currentData(base)), true, readMs).data, base);
            if (more != null) s.addAll(SilveradoProtocol.pidList(base, more));
        }
        supported = s;
        up = true;
        misses = 0;
        answering = true;
        rebuild();
    }

    /** The stored codes (mode 03), reading the line up first when it is not. Null when the truck gave no usable list. */
    @Override
    public synchronized List<Integer> readCodes() throws IOException {
        if (!up) setUp();
        if (!up) return null;
        note("-- read stored codes");
        return SilveradoProtocol.codesIn(exchange(SilveradoProtocol.wrap(SilveradoProtocol.readCodes()), true, readMs).data);
    }

    /**
     * Clears the stored codes (mode 04): the dash's one write to the truck, only after the engine speed was read as 0,
     * then reads the list back.
     */
    @Override
    public synchronized SciCodes.Cleared clearCodes() throws IOException {
        List<Integer> before = readCodes();
        if (before == null) return new SciCodes.Cleared(SciCodes.Outcome.NOT_ANSWERING, null);
        byte[] rpm = SilveradoProtocol.pidData(exchange(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x0c)), true, readMs).data, 0x0c);
        if (rpm == null) return new SciCodes.Cleared(SciCodes.Outcome.NOT_ANSWERING, before);
        if (((rpm[0] & 0xff) * 256 + (rpm[1] & 0xff)) > 0) return new SciCodes.Cleared(SciCodes.Outcome.ENGINE_RUNNING, before);
        note("-- clear stored codes (asked for on the Codes screen)");
        byte[] inner = SilveradoProtocol.wrap(SilveradoProtocol.clearCodes());
        if (!Protocols.allowedWrite(inner)) throw new IllegalStateException("not a permitted write: " + Hex.str(inner));
        byte[] answer = transact(inner, true, readMs).data;
        SciCodes.Outcome outcome = SilveradoProtocol.clearedIn(answer) ? SciCodes.Outcome.CLEARED
                : SilveradoProtocol.refusedIn(answer) ? SciCodes.Outcome.DENIED : SciCodes.Outcome.FAILED;
        return new SciCodes.Cleared(outcome, readCodes());
    }

    /** Orderly stop: keep-alive off (the dongle's own). Best effort. */
    @Override
    public synchronized void leave() {
        up = false;
        try {
            exchange(Hex.bytes(SilveradoProtocol.LEAVE_FRAME), false, ackMs);
        } catch (IOException ignored) {
            // the link is going away anyway
        }
    }

    /** Key off: the readings are not wiped; they grey out through their normal stale time. */
    private void keyOff() {
        answering = false;
    }

    private void note(String line) {
        Trace t = trace;
        if (t != null) t.add(String.format(java.util.Locale.US, "%8.2f  %s", clock.getAsLong() / 1000.0, line));
    }

    private DongleSession.Result exchange(byte[] inner, boolean wantReply, int timeoutMs) throws IOException {
        if (!Protocols.allowed(inner)) throw new IllegalStateException("not on the read-only list: " + Hex.str(inner));
        return transact(inner, wantReply, timeoutMs);
    }

    private DongleSession.Result transact(byte[] inner, boolean wantReply, int timeoutMs) throws IOException {
        long t0 = clock.getAsLong();
        DongleSession.Result r = transport.send(inner, wantReply, timeoutMs);
        if (trace != null) {
            String out = r.closed ? "LINK CLOSED" : r.data != null ? "-> " + Hex.str(r.data)
                    : r.noResponse ? "-> (vehicle did not answer)" : r.timedOut ? (r.acked ? "-> acked, no reply" : "-> NO ANSWER FROM DONGLE")
                    : "-> ok";
            note(Hex.str(inner) + "  " + out + "  (" + (clock.getAsLong() - t0) + " ms)");
        }
        if (r.closed) throw new IOException("link closed");
        if (r.acked) unanswered = 0;
        else if (++unanswered >= UNANSWERED_BEFORE_LOST) {
            unanswered = 0;
            throw new IOException("dongle stopped answering");
        }
        return r;
    }
}
