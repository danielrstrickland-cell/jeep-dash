package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The engine values logged when a trouble code newly appears: a snapshot of the real readings at that moment plus a
 * window of the readings just before it (about a minute, one a second, from an in-memory {@link Ring} the link service
 * feeds while linked). A reading the dash did not have is NaN and is never filled in. {@link Log} keeps the last
 * {@link #KEEP} snapshots and turns them to and from plain text for the app's file store.
 */
public final class CodeSnapshots {
    private CodeSnapshots() { }

    /** Snapshots kept. */
    public static final int KEEP = 20;
    /** The ring keeps this many seconds of readings, sampled at most once per {@link #MIN_GAP_MS}. */
    public static final int WINDOW_S = 60;
    public static final long MIN_GAP_MS = 900;
    /** Value ids sampled, in column order, and the words shown for them. */
    public static final String[] IDS = {"rpm", "coolant", "stft", "ltft", "map_kpa", "batt_v", "speed", "o2_front"};
    public static final String[] LABELS = {"RPM", "Coolant", "Short trim", "Long trim", "MAP", "Volts", "Speed", "O2"};
    public static final int RPM = 0, COOLANT = 1, STFT = 2, LTFT = 3, MAP = 4, VOLTS = 5, SPEED = 6, O2 = 7;

    /** One second's readings: wall-clock time and one value per {@link #IDS} column (NaN = no reading). */
    public static final class Sample {
        public final long ms;
        public final double[] v;
        public Sample(long ms, double[] v) { this.ms = ms; this.v = v; }

        public boolean hasAny() {
            for (double d : v) if (!Double.isNaN(d)) return true;
            return false;
        }
    }

    /** The sample of the current readings (links between the dash's values and the columns). */
    public static Sample sample(LiveValues values, long nowMs, long wallMs) {
        double[] v = new double[IDS.length];
        for (int i = 0; i < v.length; i++) {
            Double d = values.get(IDS[i], nowMs);
            v[i] = d == null ? Double.NaN : d;
        }
        return new Sample(wallMs, v);
    }

    /** The last minute of samples, in memory only. Safe to call from several threads. */
    public static final class Ring {
        private final ArrayList<Sample> items = new ArrayList<>();

        /** Adds a sample unless one was added less than MIN_GAP_MS before; empty samples are not kept. */
        public synchronized boolean add(Sample s) {
            if (!s.hasAny()) return false;
            if (!items.isEmpty() && s.ms - items.get(items.size() - 1).ms < MIN_GAP_MS && s.ms >= items.get(items.size() - 1).ms) return false;
            items.add(s);
            while (items.size() > WINDOW_S) items.remove(0);
            return true;
        }

        /** Samples taken in the last spanMs up to wallMs, oldest first. */
        public synchronized List<Sample> before(long wallMs, long spanMs) {
            List<Sample> out = new ArrayList<>();
            for (Sample s : items) if (s.ms <= wallMs && wallMs - s.ms <= spanMs) out.add(s);
            return out;
        }

        public synchronized int size() { return items.size(); }
    }

    /** One code's snapshot: the readings at the moment (may be null) and the window before it. */
    public static final class Snap {
        public final int code;
        public final long ms;
        public final Sample at;
        public final List<Sample> before;
        public Snap(int code, long ms, Sample at, List<Sample> before) { this.code = code; this.ms = ms; this.at = at; this.before = before; }

        /** True when there is at least one real value. */
        public boolean hasValues() {
            if (at != null && at.hasAny()) return true;
            for (Sample s : before) if (s.hasAny()) return true;
            return false;
        }

        /** The value of a column at the moment, or the newest one in the window when the moment had none; NaN when none. */
        public double value(int col) {
            if (at != null && !Double.isNaN(at.v[col])) return at.v[col];
            for (int i = before.size() - 1; i >= 0; i--) if (!Double.isNaN(before.get(i).v[col])) return before.get(i).v[col];
            return Double.NaN;
        }

        /** The window plus the moment itself, oldest first, for a graph. */
        public List<Sample> series() {
            List<Sample> l = new ArrayList<>(before);
            if (at != null) l.add(at);
            return l;
        }
    }

    /** The kept snapshots, newest first. */
    public static final class Log {
        private final List<Snap> snaps = new ArrayList<>();

        public synchronized void add(Snap s) {
            if (s == null || !s.hasValues()) return;
            snaps.add(0, s);
            while (snaps.size() > KEEP) snaps.remove(snaps.size() - 1);
        }

        /** The newest snapshot for this code, or null. */
        public synchronized Snap latest(int code) {
            for (Snap s : snaps) if (s.code == code) return s;
            return null;
        }

        public synchronized int size() { return snaps.size(); }

        private static String n(double v) { return Double.isNaN(v) ? "-" : String.format(Locale.US, "%.1f", v); }

        private static double d(String s) { return "-".equals(s) ? Double.NaN : Double.parseDouble(s); }

        private static void row(StringBuilder sb, char tag, Sample s) {
            sb.append(tag).append(',').append(s.ms);
            for (double x : s.v) sb.append(',').append(n(x));
            sb.append('\n');
        }

        private static Sample parseRow(String[] f, boolean old) {
            if (f.length != 2 + IDS.length) return null;
            double[] v = new double[IDS.length];
            for (int i = 0; i < v.length; i++) v[i] = d(f[2 + i]) * (old && TrimScale.is(IDS[i]) ? TrimScale.FIX : 1);
            return new Sample(Long.parseLong(f[1]), v);
        }

        public synchronized String toText() {
            StringBuilder sb = new StringBuilder("code-snapshots 2\n");
            for (Snap s : snaps) {
                sb.append("S,").append(s.code).append(',').append(s.ms).append('\n');
                if (s.at != null) row(sb, 'A', s.at);
                for (Sample b : s.before) row(sb, 'B', b);
            }
            return sb.toString();
        }

        /** The log from stored text; damaged lines are skipped, bad text gives an empty log. */
        public static Log parse(String text) {
            Log log = new Log();
            if (text == null) return log;
            String[] lines = text.split("\n");
            boolean old = lines.length > 0 && lines[0].trim().equals("code-snapshots 1");       // its trims are on the old scale (see TrimScale)
            if (!old && (lines.length == 0 || !lines[0].trim().equals("code-snapshots 2"))) return log;
            int code = 0;
            long ms = 0;
            Sample at = null;
            List<Sample> before = null;
            List<Snap> out = new ArrayList<>();
            for (int i = 1; i < lines.length; i++) {
                String[] f = lines[i].trim().split(",");
                try {
                    if (f[0].equals("S") && f.length == 3) {
                        if (before != null) out.add(new Snap(code, ms, at, before));
                        code = Integer.parseInt(f[1]);
                        ms = Long.parseLong(f[2]);
                        at = null;
                        before = new ArrayList<>();
                    } else if (before != null && f[0].equals("A")) {
                        at = parseRow(f, old);
                    } else if (before != null && f[0].equals("B")) {
                        Sample s = parseRow(f, old);
                        if (s != null) before.add(s);
                    }
                } catch (RuntimeException e) {
                    // a damaged line is skipped
                }
            }
            if (before != null) out.add(new Snap(code, ms, at, before));
            for (int i = out.size() - 1; i >= 0; i--) log.add(out.get(i));      // stored newest first; add() puts each at the front
            return log;
        }
    }

    /** Codes in the new read that were not in the previous read (null previous: all of them are new). */
    public static List<Integer> newlySet(List<Integer> previous, List<Integer> now) {
        List<Integer> out = new ArrayList<>();
        if (now == null) return out;
        for (int c : now) if ((previous == null || !previous.contains(c)) && !out.contains(c)) out.add(c);
        return out;
    }
}
