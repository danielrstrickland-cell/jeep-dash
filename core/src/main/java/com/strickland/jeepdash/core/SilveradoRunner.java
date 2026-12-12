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
 * ({@link SilveradoProtocol#pidData}); the confirmed GM readings on screen are read with mode 22 (rate byte form, answers
 * {@code 6C F1 10 62 hh ll data..}). Fast ones take their turn in every round, slow ones ({@link SilveradoCatalog.Value#everyMs})
 * only every second or few. No keep-alive message is sent: VPW mode 01 needs none. Read-only apart from the
 * one mode 04 clear the owner asks for on the Codes screen; it sends only what {@link Protocols} lists.
 *
 * Between answers the dongle sometimes hands back an unrelated Class 2 broadcast frame instead (88 25 29 07 00 97,
 * 08 ff 60 03 73 ...). Such a frame is neither an answer nor a miss: it is logged and the same request is sent again, up to
 * {@link #TRIES} times in all. Only no reply at all counts toward a key-off.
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
    /** A request is sent this many times in all when the dongle keeps handing back another module's frame. */
    static final int TRIES = 3;

    private final SilveradoProbe.Transport transport;
    private final LiveValues values;
    private final LongSupplier clock;
    private final SilveradoProtocol.Link link;
    private int ackMs = 1500, readMs = 1000;
    private Trace trace;
    private List<SilveradoCatalog.Value> wanted = new ArrayList<>();
    private List<SilveradoCatalog.Value> cycle = new ArrayList<>();
    private List<SilveradoCatalog.Value> slow = new ArrayList<>();          // read on a timer, not in every round
    private final java.util.Map<String, Long> slowDue = new java.util.HashMap<>();
    private boolean foreign;                  // the last exchangeAnswer saw another module's frame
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

    /**
     * Wanted values the truck supports (a GM reading needs only the line to be up), the every-round ones as many times as
     * their weight, interleaved; the ones with their own period go to the timer list.
     */
    private void rebuild() {
        List<SilveradoCatalog.Value> usable = new ArrayList<>(), timed = new ArrayList<>();
        if (supported != null) for (SilveradoCatalog.Value v : wanted) {
            if (v.isGm() || supported.contains(v.pid)) usable.add(v);
        }
        List<SilveradoCatalog.Value> everyRound = new ArrayList<>();
        for (SilveradoCatalog.Value v : usable) (v.everyMs > 0 ? timed : everyRound).add(v);
        int max = 0;
        for (SilveradoCatalog.Value v : everyRound) max = Math.max(max, v.param.weight);
        List<SilveradoCatalog.Value> c = new ArrayList<>();
        for (int round = 0; round < max; round++) for (SilveradoCatalog.Value v : everyRound) if (v.param.weight > round) c.add(v);
        cycle = c;
        slow = timed;
        slowDue.keySet().retainAll(idsOf(timed));
        usableNow = usable;
        next = 0;
        boolean wasWanting = wantVolts;
        wantVolts = supported != null && !supported.contains(0x42) && containsId(wanted, "batt_v");
        if (wantVolts && !wasWanting) nextVoltsMs = Long.MIN_VALUE;
        values.clearStaleMs();
        updateStale();
    }

    private static Set<String> idsOf(List<SilveradoCatalog.Value> list) {
        Set<String> out = new LinkedHashSet<>();
        for (SilveradoCatalog.Value v : list) out.add(v.param.id);
        return out;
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
        long stale = staleFor(cycle.size() + slow.size(), avgReadMs);
        for (SilveradoCatalog.Value v : usableNow) values.setStaleMs(v.param.id, Math.max(stale, 3 * v.everyMs));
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
        SilveradoCatalog.Value v = dueSlow(now);
        if (v != null) {
            slowDue.put(v.param.id, now + v.everyMs);
        } else {
            if (cycle.isEmpty()) return wantVolts;   // the truck supports none of what is on screen, or the slow ones are not due yet
            v = cycle.get(next);
            next = (next + 1) % cycle.size();
            if (next == 0) updateStale();
        }
        long t0 = clock.getAsLong();
        byte[] request = SilveradoProtocol.wrap(v.request());
        byte[] reply = exchangeAnswer(request, readMs).data;
        if (reply == null) {
            if (foreign) return true;             // other modules were talking: neither an answer nor a miss
            if (++misses >= MISSES_BEFORE_KEY_OFF) {   // no reply at all: only this counts toward a key-off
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

    /** The slow value most overdue, or null when none is due. */
    private SilveradoCatalog.Value dueSlow(long now) {
        SilveradoCatalog.Value best = null;
        long bestDue = Long.MAX_VALUE;
        for (SilveradoCatalog.Value v : slow) {
            long due = slowDue.getOrDefault(v.param.id, Long.MIN_VALUE);
            if (due <= now && due < bestDue) {
                best = v;
                bestDue = due;
            }
        }
        return best;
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
        byte[] bitmap = SilveradoProtocol.pidData(exchangeAnswer(SilveradoProbe.request(), readMs).data, 0x00);
        if (bitmap == null) {
            note("-- the truck did not answer");
            answering = false;
            nextSetupMs = clock.getAsLong() + RETRY_SETUP_MS;
            return;
        }
        Set<Integer> s = new LinkedHashSet<>(SilveradoProtocol.pidList(0, bitmap));
        for (int base : new int[]{0x20, 0x40}) {
            if (!s.contains(base)) continue;
            byte[] more = SilveradoProtocol.pidData(exchangeAnswer(SilveradoProtocol.wrap(SilveradoProtocol.currentData(base)), readMs).data, base);
            if (more != null) s.addAll(SilveradoProtocol.pidList(base, more));
        }
        supported = s;
        up = true;
        misses = 0;
        answering = true;
        rebuild();
    }

    /**
     * The codes for the Codes screen: the stored ones (mode 03) and, when none are stored or that read failed, the pending
     * ones (mode 07, flagged {@link SilveradoCodes#PENDING}); the line is set up first when it is not. Each read is retried
     * when another module's frame comes back instead of the answer. Null when neither read gave a usable list.
     */
    @Override
    public synchronized List<Integer> readCodes() throws IOException {
        if (!up) setUp();
        if (!up) return null;
        note("-- read stored codes");
        List<Integer> stored = SilveradoProtocol.codesIn(exchangeAnswer(SilveradoProtocol.wrap(SilveradoProtocol.readCodes()), readMs).data);
        if (stored != null && !stored.isEmpty()) return stored;
        note("-- no stored codes (" + (stored == null ? "no usable answer" : "none") + "): read pending codes");
        byte[] inner = SilveradoProtocol.wrap(SilveradoProtocol.readPending());
        if (!Protocols.allowedPending(inner)) throw new IllegalStateException("not a permitted read: " + Hex.str(inner));
        List<Integer> pending = SilveradoProtocol.pendingCodesIn(transactAnswer(inner, readMs).data);
        return SilveradoCodes.combine(stored, pending);
    }

    /**
     * Clears the stored codes (mode 04): the dash's one write to the truck, only after the engine speed was read as 0,
     * then reads the list back.
     */
    @Override
    public synchronized SciCodes.Cleared clearCodes() throws IOException {
        List<Integer> before = readCodes();
        if (before == null) return new SciCodes.Cleared(SciCodes.Outcome.NOT_ANSWERING, null);
        byte[] rpm = SilveradoProtocol.pidData(exchangeAnswer(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x0c)), readMs).data, 0x0c);
        if (rpm == null) return new SciCodes.Cleared(SciCodes.Outcome.NOT_ANSWERING, before);
        if (((rpm[0] & 0xff) * 256 + (rpm[1] & 0xff)) > 0) return new SciCodes.Cleared(SciCodes.Outcome.ENGINE_RUNNING, before);
        note("-- clear stored codes (asked for on the Codes screen)");
        byte[] inner = SilveradoProtocol.wrap(SilveradoProtocol.clearCodes());
        if (!Protocols.allowedWrite(inner)) throw new IllegalStateException("not a permitted write: " + Hex.str(inner));
        byte[] answer = transactAnswer(inner, readMs).data;       // a mode 04 repeats harmlessly if another module's frame came back first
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

    /**
     * Sends a request that expects an answer and returns it. A reply that is another module's frame (not {@code 48 6B 10 4x}
     * or {@code 6C F1 10 62|7F} for this request, see {@link SilveradoProtocol#isExpectedReply}) is logged and the same
     * request is sent again, {@link #TRIES} times in all; {@link #foreign} says whether any was seen, and the result then
     * carries no data unless a later try got the answer.
     */
    private DongleSession.Result exchangeAnswer(byte[] inner, int timeoutMs) throws IOException {
        if (!Protocols.allowed(inner)) throw new IllegalStateException("not on the read-only list: " + Hex.str(inner));
        return transactAnswer(inner, timeoutMs);
    }

    private DongleSession.Result transactAnswer(byte[] inner, int timeoutMs) throws IOException {
        foreign = false;
        DongleSession.Result r = null;
        for (int attempt = 1; attempt <= TRIES; attempt++) {
            r = transact(inner, true, timeoutMs);
            if (r.data == null || SilveradoProtocol.isExpectedReply(inner, r.data)) return r;
            foreign = true;
            note("-- another module's frame, not the answer (try " + attempt + " of " + TRIES + "): " + Hex.str(r.data));
        }
        DongleSession.Result none = new DongleSession.Result();
        none.acked = r.acked;
        none.timedOut = true;
        return none;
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
