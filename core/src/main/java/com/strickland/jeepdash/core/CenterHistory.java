package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The last 60 seconds of each value, kept while the Jeep Center is open, for the graph a tapped row shows. */
public final class CenterHistory {
    public static final long WINDOW_MS = 60_000;
    private final Map<String, List<double[]>> byId = new HashMap<>();

    public synchronized void add(String id, long nowMs, double value) {
        List<double[]> l = byId.get(id);
        if (l == null) { l = new ArrayList<>(); byId.put(id, l); }
        l.add(new double[]{nowMs, value});
        while (!l.isEmpty() && nowMs - (long) l.get(0)[0] > WINDOW_MS) l.remove(0);
    }

    /** Points (time ms, value), oldest first. */
    public synchronized List<double[]> points(String id) {
        List<double[]> l = byId.get(id);
        return l == null ? new ArrayList<double[]>() : new ArrayList<>(l);
    }

    public synchronized void clear() { byId.clear(); }
}
