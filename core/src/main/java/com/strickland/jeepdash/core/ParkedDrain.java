package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Parked battery drain (Jeep only). While the tablet is on and the engine computer is silent (key off), the dongle's own
 * socket-volts read ({@code 60 20}, the only thing asked: nothing goes to the engine computer, so it is not kept awake) is
 * filed every {@link #EVERY_MS}. The timeline is kept across restarts. Right after the engine stops the battery's surface
 * charge is still coming down, so the first {@link #SETTLE_MS} of each parking spell is not judged; after that a fall of
 * more than {@link #DROP_V_PER_H} volts an hour (over at least {@link #MIN_SPAN_MS}), or volts under {@link #LOW_V}, raises
 * the warning once per parking spell. Nothing is estimated: only readings, and rates worked out from them.
 */
public final class ParkedDrain {
    public static final String PANEL = "parked_v";
    public static final long EVERY_MS = 5 * 60_000L, SETTLE_MS = 60 * 60_000L, MIN_SPAN_MS = 60 * 60_000L;
    /** A gap this long between readings ends a parking spell (the tablet was off, or the Jeep ran in between). */
    public static final long GAP_MS = 20 * 60_000L;
    public static final double DROP_V_PER_H = 0.3, LOW_V = 12.2;
    public static final int MAX_POINTS = 700;
    /** The engine computer must have been silent this long before the dash stops asking it anything. */
    public static final long PARK_AFTER_MS = 120_000;
    /** While parked the dongle's volts are read this often only to tell the key came on or the engine started. */
    public static final long WATCH_EVERY_MS = 5_000;
    /** Volts this high mean the alternator is charging; a fall of this much from the resting level means a load (key on). */
    public static final double RUNNING_V = 13.0, LOAD_DIP_V = 0.25;

    private static final class Pt {
        final long wall; final double v; final boolean newSpell;
        Pt(long wall, double v, boolean newSpell) { this.wall = wall; this.v = v; this.newSpell = newSpell; }
    }

    private final List<Pt> pts = new ArrayList<>();
    private boolean breakNext = true, raised;
    private double base = Double.NaN;
    private long lastSeenAt = -1;
    private String line = "";

    /** The socket volts are read only while the engine is not running (and always while parked). */
    public static Set<String> withInputs(Set<String> ids, boolean engineRunning) {
        Set<String> out = new LinkedHashSet<>(ids);
        out.add("rpm");
        if (!engineRunning) out.add(Catalog.SOCKET_V);
        return out;
    }

    /** The engine computer answered again (the key is on or the Jeep ran): the next reading starts a new parking spell. */
    public synchronized void spellOver() { breakNext = true; base = Double.NaN; }

    /**
     * Files the socket volts when {@code silent} (the engine computer has not answered for a while) and {@link #EVERY_MS}
     * has passed. Returns a warning when a new one just began, else null.
     */
    public synchronized String sample(boolean silent, Double socketV, long wallMs) {
        if (!silent) return null;               // not parked (or not yet: a false alarm does not end the spell; see spellOver)
        if (socketV == null) return null;
        Pt last = pts.isEmpty() ? null : pts.get(pts.size() - 1);
        if (last != null && wallMs - last.wall < EVERY_MS && wallMs >= last.wall) return null;
        boolean fresh = breakNext || last == null || wallMs - last.wall > GAP_MS || wallMs < last.wall;
        if (fresh) raised = false;
        pts.add(new Pt(wallMs, socketV, fresh));
        breakNext = false;
        while (pts.size() > MAX_POINTS) pts.remove(0);
        return judge(wallMs);
    }

    private int spellStart() {
        int i = pts.size() - 1;
        while (i > 0 && !pts.get(i).newSpell) i--;
        return Math.max(0, i);
    }

    private String judge(long wall) {
        String out = null;
        int s = spellStart();
        Pt last = pts.get(pts.size() - 1);
        long since = last.wall - pts.get(s).wall;
        line = "";
        if (since < SETTLE_MS) return null;
        // the settled part of the spell: from the first reading an hour after it began
        Pt first = null;
        for (int i = s; i < pts.size(); i++) if (pts.get(i).wall - pts.get(s).wall >= SETTLE_MS) { first = pts.get(i); break; }
        boolean low = last.v < LOW_V;
        double rate = Double.NaN;
        if (first != null && last.wall - first.wall >= MIN_SPAN_MS) rate = (first.v - last.v) / ((last.wall - first.wall) / 3_600_000.0);
        boolean fast = !Double.isNaN(rate) && rate > DROP_V_PER_H;
        if (low || fast) {
            String m = low
                    ? String.format(Locale.US, "Parked battery low: %.2f V (under %.1f V); engine computer or a light drawing power?", last.v, LOW_V)
                    : String.format(Locale.US, "Parked battery draining: %.2f V an hour (over %.1f); something is drawing power", rate, DROP_V_PER_H);
            line = m;
            if (!raised) { raised = true; out = m; }
        }
        return out;
    }

    /** The warning that stands now ("" when none). */
    public synchronized String line() { return line; }

    public synchronized int count() { return pts.size(); }

    /** The newest filed socket-volts reading, or null when none was ever filed. */
    public synchronized Double lastVolts() { return pts.isEmpty() ? null : pts.get(pts.size() - 1).v; }

    /** When the newest reading was filed (wall-clock ms), or null when none was. */
    public synchronized Long lastWallMs() { return pts.isEmpty() ? null : pts.get(pts.size() - 1).wall; }

    // ---------------- waking from parked ----------------

    /**
     * While parked the dash asks nothing of the engine computer; this reads the dongle's volts to tell it is time to look
     * again: the alternator charging (engine started), or the volts falling {@link #LOAD_DIP_V} under the resting level
     * (the key came on and loads came up). True means ask the engine computer again. Call with each new volts reading.
     */
    public synchronized boolean wakeCheck(double volts) {
        if (volts >= RUNNING_V) return true;
        if (Double.isNaN(base)) { base = volts; return false; }
        if (volts <= base - LOAD_DIP_V) return true;
        base += (volts - base) * 0.2;
        return false;
    }

    /** Forget the resting level (parking begins). */
    public synchronized void parkBegins() { base = Double.NaN; }

    // ---------------- the gauge ----------------

    private static String span(long ms) {
        long m = ms / 60_000;
        return m >= 120 ? (m / 60) + " h " + (m % 60) + " min" : m + " min";
    }

    /** Volts over the last spell as a line, with the fall since the first settled reading; null before any reading. */
    public synchronized PanelData panel() {
        if (pts.isEmpty()) return null;
        int s = spellStart();
        Pt last = pts.get(pts.size() - 1);
        PanelData d = new PanelData(PanelData.Kind.TREND);
        d.fmt = "%.1f";
        d.minSpan = 0.3;
        int n = pts.size() - s, buckets = Math.min(24, n);
        d.series = new double[buckets];
        for (int b = 0; b < buckets; b++) {
            int lo = s + b * n / buckets, hi = s + (b + 1) * n / buckets;
            double sum = 0;
            for (int i = lo; i < hi; i++) sum += pts.get(i).v;
            d.series[b] = sum / Math.max(1, hi - lo);
        }
        d.head = String.format(Locale.US, "%.2f V", last.v);
        long len = last.wall - pts.get(s).wall;
        Pt first = null;
        for (int i = s; i < pts.size(); i++) if (pts.get(i).wall - pts.get(s).wall >= SETTLE_MS) { first = pts.get(i); break; }
        d.line("parked " + span(len) + ", " + n + (n == 1 ? " reading" : " readings"));
        if (first != null && first != last) {
            double drop = first.v - last.v, hours = (last.wall - first.wall) / 3_600_000.0;
            d.line(String.format(Locale.US, "%s %.2f V since 1 h after shut-off (%.2f V/h)", drop >= 0 ? "down" : "up", Math.abs(drop), hours > 0 ? drop / hours : 0));
        } else {
            d.line("settling after the drive (judged after 1 h)");
        }
        d.level = !line.isEmpty() ? PanelData.WARN : PanelData.PLAIN;
        return d;
    }

    // ---------------- storage ----------------

    public synchronized String serialize() {
        StringBuilder sb = new StringBuilder();
        for (Pt p : pts) sb.append(p.wall).append(',').append(String.format(Locale.US, "%.3f", p.v)).append(',').append(p.newSpell ? 1 : 0).append('\n');
        return sb.toString();
    }

    public static ParkedDrain parse(String text) {
        ParkedDrain d = new ParkedDrain();
        if (text == null) return d;
        for (String l : text.split("\n")) {
            try {
                String[] f = l.trim().split(",");
                if (f.length != 3) continue;
                double v = Double.parseDouble(f[1]);
                if (Double.isNaN(v) || v < 0 || v > 30) continue;
                d.pts.add(new Pt(Long.parseLong(f[0]), v, "1".equals(f[2])));
            } catch (RuntimeException ignored) {
                // skip a damaged line
            }
        }
        while (d.pts.size() > MAX_POINTS) d.pts.remove(0);
        return d;
    }
}
