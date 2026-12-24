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
 * Reads the Cayenne's engine computer over the Durametric cable, with the same group decoding the dongle path uses
 * (PorscheCatalog values, busiest gauges most often). Read only: every frame goes through the CableTest allowlist in
 * CableSession. The caller (CableLink) owns the thread, the module visits and the stop rules.
 */
public final class CableEngine {
    public enum Step { READ, SILENT, IDLE }

    static final int READ_TIMEOUT_MS = 700, MISSES_BEFORE_SILENT = 3;
    static final long TESTER_EVERY_MS = 1500, READ_MS = 100;

    private final CableSession session;
    private final LiveValues values;
    private final LongSupplier clock;
    private List<PorscheCatalog.Value> active = new ArrayList<>();
    private int[] cycle = new int[0];
    private int next, misses;
    private long nextTesterMs;
    private volatile int goodReads;
    private volatile boolean up;

    public CableEngine(CableSession session, LiveValues values, LongSupplier clock) {
        this.session = session;
        this.values = values;
        this.clock = clock;
    }

    public int goodReads() { return goodReads; }

    public boolean up() { return up; }

    /** Chooses which values are read; ids that are not engine values are ignored. {@code slowerExtra} lengthens the time before a reading goes blank. */
    public synchronized void setActive(Collection<String> paramIds, long extraStaleMs) {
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
        cycle = KwpRunner.spread(weight);
        next = 0;
        long stale = Math.max(Math.max(LiveValues.STALE_MS, 2 * cycle.length * READ_MS), extraStaleMs);
        for (PorscheCatalog.Value v : list) values.setStaleMs(v.param.id, stale);
    }

    /** Opens the engine computer's session on the cable; false when it does not answer. */
    public boolean connect() throws IOException {
        up = false;
        if (!session.connect(CableTest.MODULES[0][0])) return false;
        up = true;
        misses = 0;
        nextTesterMs = clock.getAsLong() + TESTER_EVERY_MS;
        return true;
    }

    /** One read (or the tester-present message when it is due). SILENT means the engine stopped answering. */
    public synchronized Step step() throws IOException {
        if (!up) return Step.SILENT;
        long now = clock.getAsLong();
        if (now >= nextTesterMs) {
            nextTesterMs = now + TESTER_EVERY_MS;
            if (!session.testerPresent() && ++misses >= MISSES_BEFORE_SILENT) return gone();
        }
        if (cycle.length == 0) return Step.IDLE;
        int group = cycle[next];
        next = (next + 1) % cycle.length;
        byte[] r = session.rawGroup(group, READ_TIMEOUT_MS);
        if (r == null) {
            if (++misses >= MISSES_BEFORE_SILENT) return gone();
            return Step.READ;
        }
        misses = 0;
        KwpBlocks.Block block = KwpBlocks.fromCable(group, r);
        if (block == null) return Step.READ;                  // a refusal: the module is there, the group is not
        PorscheCatalog.seen(group, block);
        now = clock.getAsLong();
        for (PorscheCatalog.Value v : active) {
            if (v.group != group) continue;
            Double reading = v.read(block);
            if (reading == null) continue;
            values.put(v.param.id, reading, now);
            goodReads++;
        }
        return Step.READ;
    }

    private Step gone() {
        up = false;
        values.clear();
        PorscheCatalog.newDrive();
        return Step.SILENT;
    }

    /** The engine's stored codes in the app's own numbering (0x1525 for P1525), read in the open session; null when it does not answer. */
    public synchronized List<Integer> readCodes() throws IOException {
        if (!up) return null;
        List<DurametricCodes.Code> raw = session.codes(DurametricCodes.wordingKey(CableTest.MODULES[0][0]));
        if (raw == null) return null;
        List<Integer> out = new ArrayList<>();
        for (DurametricCodes.Code c : raw) {
            String p = DurametricCodes.pcode(c.number);
            out.add(p == null ? c.number : Integer.parseInt(p.substring(1), 16));
        }
        return out;
    }

    /**
     * One read of a measured-value group for the Lab and the value scan, handed back in the dongle's frame shape (8n f1 10 61 gg ... checksum)
     * so the same screens read it; null when nothing came back. The vehicle-number groups (50-52) are not read.
     */
    public synchronized byte[] groupAsDongleFrame(int group) throws IOException {
        if (!up || CableTest.textGroup(group)) return null;
        byte[] r = session.rawGroup(group, group >= 0xc0 ? 1000 : READ_TIMEOUT_MS);
        if (r == null || r.length < 5 || (r[1] & 0xff) != 0x82) return null;
        int n = r.length - 2;
        byte[] f = new byte[n + 4];
        f[0] = (byte) (0x80 | n);
        f[1] = (byte) 0xf1;
        f[2] = 0x10;
        System.arraycopy(r, 2, f, 3, n);
        int sum = 0;
        for (int i = 0; i < f.length - 1; i++) sum += f[i] & 0xff;
        f[f.length - 1] = (byte) sum;
        return f;
    }

    /** Closes the engine session (before a visit to another module, or at the end). */
    public void leave() throws IOException {
        up = false;
        session.close();
    }
}
