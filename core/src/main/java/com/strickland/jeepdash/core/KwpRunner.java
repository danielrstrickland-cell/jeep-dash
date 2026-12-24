package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Reads the Porsche: wakes the engine computer's line the way the GearWrench app does, then asks for the
 * groups that hold the values on screen, the busiest gauges most often. Read-only apart from clearing the
 * stored codes when the owner asks: it sends only what {@link Protocols} lists. Throws IOException when the dongle link is gone so the caller can reconnect.
 */
public final class KwpRunner implements Poller {
    public enum Kind { SETUP, READ, IDLE }

    /** Reads in a row with no answer before the key counts as off and the line is woken again. */
    static final int MISSES_BEFORE_KEY_OFF = 3;
    /** Frames in a row the dongle itself ignores before the link counts as lost. */
    static final int UNANSWERED_BEFORE_LOST = 3;
    /** Pause between wake-up attempts while the key is off. */
    static final long RETRY_WAKE_MS = 4000;
    /** What one group read costs, measured in the capture (a bit on the slow side). */
    static final long READ_MS = 220;

    static final long VOLTS_EVERY_MS = 1000;
    private boolean wantVolts;
    private long nextVoltsMs;

    /** Two bytes big-endian, 1 mV per bit (the last two of the answer); null when there are fewer. */
    static Double volts(byte[] d) {
        if (d == null || d.length < 2) return null;
        return (((d[d.length - 2] & 0xff) << 8) | (d[d.length - 1] & 0xff)) / 1000.0;
    }

    private final DongleSession session;
    private final LiveValues values;
    private final LongSupplier clock;
    private int ackMs = 1500, readMs = 1000, wakeMs = 6000;
    private Trace trace;
    private List<PorscheCatalog.Value> active = new ArrayList<>();
    private int[] cycle = new int[0];      // group numbers in reading order
    private int next;
    private boolean up;                    // the line is awake
    private long nextWakeMs = Long.MIN_VALUE;
    private int misses, unanswered;
    private volatile int goodReads;
    private volatile boolean answering = true;

    public KwpRunner(DongleSession session, LiveValues values, LongSupplier clock) {
        this.session = session;
        this.values = values;
        this.clock = clock;
    }

    /** Test hook: shorter waits. */
    void setTimeouts(int ackMs, int readMs, int wakeMs) {
        this.ackMs = ackMs; this.readMs = readMs; this.wakeMs = wakeMs;
    }

    /** Records every exchange (optional). */
    public void setTrace(Trace t) { trace = t; }

    private void note(String line) {
        Trace t = trace;
        if (t != null) t.add(String.format(java.util.Locale.US, "%8.2f  %s", clock.getAsLong() / 1000.0, line));
    }

    /** Total readings so far (the caller turns this into reads per second). */
    public int goodReads() { return goodReads; }

    /** False once the engine computer has stopped answering (key off?). */
    public boolean vehicleAnswering() { return answering; }

    /** True while the dongle is sending its "still here" message to the Porsche. */
    public boolean keepAliveRunning() { return up; }

    /** Chooses which values are read. Unknown ids are ignored. */
    public synchronized void setActive(Collection<String> paramIds) {
        List<PorscheCatalog.Value> list = new ArrayList<>();
        Map<Integer, Integer> weight = new LinkedHashMap<>();
        for (String id : new LinkedHashSet<>(paramIds)) {
            PorscheCatalog.Value v = PorscheCatalog.value(id);
            if (v == null) continue;
            list.add(v);
            weight.merge(v.group, v.param.weight, Math::max);
            for (int g : v.also) weight.merge(g, v.alsoWeight, Math::max);
        }
        active = list;
        wantVolts = new LinkedHashSet<>(paramIds).contains(PorscheCatalog.DONGLE_VOLTS);
        if (wantVolts) {
            nextVoltsMs = Long.MIN_VALUE;
            values.setStaleMs(PorscheCatalog.DONGLE_VOLTS, 3 * VOLTS_EVERY_MS);
        }
        cycle = spread(weight);
        next = 0;
        values.clearStaleMs();
        // a value read once a cycle waits the whole cycle for its turn: allow twice that before it goes blank
        long stale = Math.max(LiveValues.STALE_MS, 2 * cycle.length * READ_MS);
        for (PorscheCatalog.Value v : list) values.setStaleMs(v.param.id, stale);
    }

    /** Each group as many times as its weight, spaced as evenly as the weights allow. */
    private static int[] spread(Map<Integer, Integer> weight) {
        int total = 0;
        for (int w : weight.values()) total += w;
        int[] out = new int[total];
        Map<Integer, Double> credit = new LinkedHashMap<>();
        for (int g : weight.keySet()) credit.put(g, 0.0);
        int last = -1;
        for (int i = 0; i < total; i++) {
            int best = -1;
            for (Map.Entry<Integer, Double> e : credit.entrySet()) {
                e.setValue(e.getValue() + weight.get(e.getKey()));
                if (e.getKey() != last && (best < 0 || e.getValue() > credit.get(best))) best = e.getKey();
            }
            if (best < 0) best = last;                   // only one group on screen
            credit.put(best, credit.get(best) - total);
            out[i] = best;
            last = best;
        }
        return out;
    }

    @Override
    public boolean poll() throws IOException { return step() != Kind.IDLE; }

    /** Runs the next step; IDLE means there is nothing to do right now. */
    public synchronized Kind step() throws IOException {
        long now = clock.getAsLong();
        if (wantVolts && now >= nextVoltsMs) {       // the dongle's own voltage read: no engine computer needed
            nextVoltsMs = now + VOLTS_EVERY_MS;
            Double volts = volts(exchange(Hex.bytes(SilveradoProtocol.BATTERY_FRAME), true, ackMs).data);
            if (volts != null && volts >= 6 && volts <= 20) values.put(PorscheCatalog.DONGLE_VOLTS, volts, clock.getAsLong());
            return Kind.READ;
        }
        if (cycle.length == 0) return Kind.IDLE;
        if (!up) {
            if (now < nextWakeMs) return Kind.IDLE;
            wake();
            return Kind.SETUP;
        }
        int group = cycle[next];
        next = (next + 1) % cycle.length;
        KwpBlocks.Block block = KwpBlocks.parse(group, exchange(KwpBlocks.request(group), true, readMs).data);
        if (block == null) {
            if (++misses >= MISSES_BEFORE_KEY_OFF) {
                misses = 0;
                up = false;                              // wake the line again on the next step
                keyOff();
            }
            return Kind.READ;
        }
        misses = 0;
        answering = true;
        PorscheCatalog.seen(group, block);
        now = clock.getAsLong();
        for (PorscheCatalog.Value v : active) {
            if (v.group != group) continue;
            Double reading = v.read(block);
            if (reading == null) continue;
            values.put(v.param.id, reading, now);
            goodReads++;
        }
        return Kind.READ;
    }

    /**
     * Reads the stored-code list with the request the GearWrench app sends, on the line live data already
     * holds open (woken first when it is not). Null when the engine computer gave no sound list.
     */
    @Override
    public synchronized List<Integer> readCodes() throws IOException {
        if (!up) wake();
        if (!up) return null;
        note("-- read stored codes");
        return KwpCodes.parse(exchange(Hex.bytes(KwpCodes.READ), true, wakeMs).data);
    }

    /**
     * Clears the stored codes: the dash's one write to this engine computer. Sent only after the engine
     * speed has been read as zero, as the one frame the GearWrench app sends, and followed by a fresh read
     * of the list.
     */
    @Override
    public synchronized SciCodes.Cleared clearCodes() throws IOException {
        List<Integer> before = readCodes();
        if (before == null) return new SciCodes.Cleared(SciCodes.Outcome.NOT_ANSWERING, null);
        PorscheCatalog.Value rpm = PorscheCatalog.value("rpm");
        KwpBlocks.Block block = KwpBlocks.parse(rpm.group, exchange(KwpBlocks.request(rpm.group), true, readMs).data);
        Double turning = block == null ? null : rpm.read(block);
        if (turning == null) return new SciCodes.Cleared(SciCodes.Outcome.NOT_ANSWERING, before);
        if (turning > 0) return new SciCodes.Cleared(SciCodes.Outcome.ENGINE_RUNNING, before);
        note("-- clear stored codes (asked for on the Codes screen)");
        byte[] inner = Hex.bytes(KwpCodes.CLEAR);
        if (!Protocols.allowedWrite(inner)) throw new IllegalStateException("not a permitted write: " + KwpCodes.CLEAR);
        byte[] answer = transact(inner, true, wakeMs).data;
        SciCodes.Outcome outcome = KwpCodes.cleared(answer) ? SciCodes.Outcome.CLEARED
                : KwpCodes.refused(answer) ? SciCodes.Outcome.DENIED : SciCodes.Outcome.FAILED;
        return new SciCodes.Cleared(outcome, readCodes());
    }

    private void wake() throws IOException {
        note("-- wake the Porsche line (KWP2000)");
        send(Protocols.STOP_KEEPALIVE);                  // one left running would talk over the wake-up
        for (String c : Protocols.KWP_SETUP_PRE) send(c);
        if (exchange(Hex.bytes(Protocols.KWP_INIT), true, wakeMs).data == null) {
            note("-- the engine computer did not wake up");
            keyOff();
            nextWakeMs = clock.getAsLong() + RETRY_WAKE_MS;
            return;
        }
        for (String c : Protocols.KWP_SETUP_POST) send(c);
        up = true;
        misses = 0;
    }

    /**
     * One raw read of a measured-value group for the Cayenne's value scan: the engine computer's whole answer
     * (a value block or its refusal, both worth keeping), or null when nothing came back. Read only: the same
     * request live data sends, on the line live data holds open.
     */
    public synchronized byte[] scanRead(int group) throws IOException {
        if (!up) wake();
        if (!up) return null;
        return exchange(KwpBlocks.request(group), true, readMs).data;
    }

    /**
     * One Lab read of a measured-value group (reads only, the same request as {@link #scanRead}): the whole answer, or null when none came back.
     * Anything but a group source is refused.
     */
    public synchronized byte[] labRead(LabSource source) throws IOException {
        if (source == null || source.kind != LabSource.Kind.GROUP) throw new IllegalStateException("not a Cayenne group: " + source);
        return scanRead(source.addr);
    }

    /** Orderly stop: turns the dongle's keep-alive off. Best effort. */
    public synchronized void leave() {
        up = false;
        try {
            send(Protocols.STOP_KEEPALIVE);
        } catch (IOException ignored) {
            // the link is going away anyway
        }
    }

    /** The engine computer is silent: say so, and take every old reading off the screen. */
    private void keyOff() {
        answering = false;
        values.clear();
        PorscheCatalog.newDrive();
    }

    private void send(String hex) throws IOException { exchange(Hex.bytes(hex), false, ackMs); }

    private DongleSession.Result exchange(byte[] inner, boolean wantReply, int timeoutMs) throws IOException {
        if (!Protocols.allowed(inner)) throw new IllegalStateException("not on the read-only list: " + Hex.str(inner));
        return transact(inner, wantReply, timeoutMs);
    }

    private DongleSession.Result transact(byte[] inner, boolean wantReply, int timeoutMs) throws IOException {
        long t0 = clock.getAsLong();
        DongleSession.Result r = session.send(inner, wantReply, timeoutMs);
        if (trace != null) {
            String out = r.closed ? "LINK CLOSED" : r.data != null ? "-> " + Hex.str(r.data)
                    : r.noResponse ? "-> (vehicle did not answer)" : r.timedOut ? (r.acked ? "-> acked, no reply" : "-> NO ANSWER FROM DONGLE")
                    : "-> ok";
            note(Hex.str(inner) + "  " + out + "  (" + (clock.getAsLong() - t0) + " ms)");
        }
        if (r.closed) throw new IOException("link closed");
        if (r.acked) {
            unanswered = 0;
        } else if (++unanswered >= UNANSWERED_BEFORE_LOST) {
            unanswered = 0;
            throw new IOException("dongle stopped answering");
        }
        return r;
    }
}
