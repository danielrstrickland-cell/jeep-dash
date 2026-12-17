package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads a trans sniff recording ({@link TransSniff#csv}) back and says which bits moved with the transmission. The gear and the
 * converter lock are worked out from engine speed against road speed ({@link Gears}, with the learned gearing the file carries),
 * then every bit of every source is compared with each state: moving, 1st to 4th, converter locked (the gears and the lock
 * only among answers taken while moving). A bit is a match when it
 * agrees with the state at least {@link #STRONG} of the time on both sides (set while the state is on, clear while it is off, or
 * the other way round), counting only answers taken well clear of a change ({@link #GUARD_MS}), since the worked-out gear lags a
 * shift by a second or two. Byte values that follow road speed are listed too (governor pressure should). Everything here is a
 * count over the recording: a match is a candidate to confirm on a second drive, not a decode.
 */
public final class TransSniffReport {
    public static final double STRONG = 0.90, POSSIBLE = 0.80;
    /** Answers on each side (bit set and clear, state on and off) before a bit is judged at all. */
    public static final int MIN_EACH = 4;
    public static final long GUARD_MS = 2500;
    static final String[] STATES = {"moving", "1st gear", "2nd gear", "3rd gear", "4th gear (overdrive)", "converter locked"};

    /** One bit against one state. */
    public static final class Match {
        public final String source, state;
        public final int byteIndex, bit;
        public final double agreement;
        /** True when the bit is clear while the state is on. */
        public final boolean inverted;
        public final int samples;
        Match(String source, int byteIndex, int bit, String state, double agreement, boolean inverted, int samples) {
            this.source = source; this.byteIndex = byteIndex; this.bit = bit; this.state = state;
            this.agreement = agreement; this.inverted = inverted; this.samples = samples;
        }
    }

    /** A byte that rises and falls with road speed. */
    public static final class Follows {
        public final String source;
        public final double r, perMph;
        public final int samples;
        Follows(String source, double r, double perMph, int samples) { this.source = source; this.r = r; this.perMph = perMph; this.samples = samples; }
    }

    public final List<Match> matches = new ArrayList<>();
    public final List<Follows> follows = new ArrayList<>();
    /** Seconds of the recording in each state of {@link #STATES}, plus "stopped" first. */
    public final Map<String, Double> seconds = new LinkedHashMap<>();
    public int rows, shifts, lockups;
    public boolean gearingLearned;
    private final Map<String, Seen> seen = new TreeMap<>();
    private final Map<String, String> what = new LinkedHashMap<>();

    private static final class Seen {
        int n, changed;
        final int[] last = new int[1];
        final Map<String, Integer> values = new LinkedHashMap<>();
    }

    private static final class R {
        long t;
        String key;
        int[] data;
        Double rpm, mph;
        /** Per state: 1 on, 0 off, -1 not known. */
        final int[] st = new int[STATES.length];
        final boolean[] clear = new boolean[STATES.length];
    }

    private TransSniffReport() { }

    public static TransSniffReport analyze(String csv) {
        TransSniffReport rep = new TransSniffReport();
        List<R> rs = parse(csv, rep);
        rep.rows = rs.size();
        rep.states(rs);
        rep.judge(rs);
        return rep;
    }

    private static List<R> parse(String csv, TransSniffReport rep) {
        List<R> out = new ArrayList<>();
        double top = 0;
        for (String line : csv.split("\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("time_ms")) continue;
            String[] c = line.split(",", -1);
            if (c.length < 7) continue;
            try {
                R r = new R();
                r.t = Long.parseLong(c[0]);
                r.key = c[1];
                String[] hx = c[3].trim().split("\\s+");
                r.data = new int[hx.length];
                for (int i = 0; i < hx.length; i++) r.data[i] = Integer.parseInt(hx[i], 16);
                r.rpm = c[5].isEmpty() ? null : Double.valueOf(c[5]);
                r.mph = c[6].isEmpty() ? null : Double.valueOf(c[6]);
                if (c.length > 9 && !c[9].isEmpty()) top = Double.parseDouble(c[9]);
                if (!rep.what.containsKey(r.key)) rep.what.put(r.key, c[2]);
                out.add(r);
            } catch (RuntimeException ignored) { }
        }
        rep.topRpmPerMph = top;
        return out;
    }

    private double topRpmPerMph;

    /** Works the state of every answer out from its rpm and mph, the time in each state, and which answers are clear of a change. */
    private void states(List<R> rs) {
        Gears gears = Gears.jeep();
        if (topRpmPerMph > 0) gears.restore(topRpmPerMph);
        gearingLearned = gears.learned();
        seconds.put("stopped", 0.0);
        for (String s : STATES) seconds.put(s, 0.0);
        for (int i = 0; i < rs.size(); i++) {
            R r = rs.get(i);
            java.util.Arrays.fill(r.st, -1);
            if (r.rpm == null || r.mph == null) continue;
            gears.sample(r.rpm, r.mph, r.t);
            boolean stopped = r.mph < 1, moving = r.mph >= Gears.MIN_MPH;
            Double g = gears.gear(r.t);
            int gear = moving && g != null ? (int) Math.round(g) : 0;
            Gears.Converter cv = gears.converter(r.rpm, r.mph, r.t);
            r.st[0] = moving ? 1 : stopped ? 0 : -1;
            for (int k = 1; k <= 3; k++) r.st[k] = gear == 0 ? -1 : gear == k ? 1 : 0;
            r.st[4] = gear == 0 ? -1 : gear == 4 ? 1 : 0;
            r.st[5] = cv == null ? -1 : cv.locked ? 1 : 0;      // judged only while moving, or every bit that means "moving" would match
            double dt = i + 1 < rs.size() ? Math.min(2.0, (rs.get(i + 1).t - r.t) / 1000.0) : 0;
            if (stopped) seconds.merge("stopped", dt, Double::sum);
            for (int k = 0; k < STATES.length; k++) if (r.st[k] == 1) seconds.merge(STATES[k], dt, Double::sum);
        }
        int lo = 0, hi = 0, lastGear = 0, lastLock = -1;
        for (int i = 0; i < rs.size(); i++) {
            R r = rs.get(i);
            while (rs.get(lo).t < r.t - GUARD_MS) lo++;
            while (hi + 1 < rs.size() && rs.get(hi + 1).t <= r.t + GUARD_MS) hi++;
            for (int k = 0; k < STATES.length; k++) {
                boolean same = r.st[k] != -1;
                for (int j = lo; same && j <= hi; j++) same = rs.get(j).st[k] == r.st[k];
                r.clear[k] = same;
            }
            // changes are counted between settled stretches only: the worked-out gear flickers during a shift
            int gear = 0;
            for (int k = 1; k <= 4; k++) if (r.st[k] == 1 && r.clear[k]) gear = k;
            if (gear != 0 && lastGear != 0 && gear != lastGear) shifts++;
            if (gear != 0) lastGear = gear;
            if (r.clear[5]) {
                if (r.st[5] == 1 && lastLock == 0) lockups++;
                lastLock = r.st[5];
            }
        }
    }

    private void judge(List<R> rs) {
        // counts[source][byte][bit][state][bit value][state value]
        Map<String, int[][][][][]> counts = new TreeMap<>();
        Map<String, double[]> sums = new TreeMap<>();      // n, sx, sy, sxx, syy, sxy (x = mph, y = byte)
        Map<String, java.util.Set<Integer>> distinct = new TreeMap<>();
        for (R r : rs) {
            Seen s = seen.computeIfAbsent(r.key, k -> new Seen());
            int w = Math.min(r.data.length, 8);
            if (s.n > 0) s.changed |= s.last[0] ^ r.data[0];
            s.last[0] = r.data[0];
            s.n++;
            StringBuilder hx = new StringBuilder();
            for (int b = 0; b < w; b++) hx.append(String.format(Locale.US, "%02X", r.data[b]));
            s.values.merge(hx.toString(), 1, Integer::sum);
            int[][][][][] c = counts.computeIfAbsent(r.key, k -> new int[2][8][STATES.length][2][2]);
            for (int b = 0; b < Math.min(w, 2); b++)
                for (int bit = 0; bit < 8; bit++)
                    for (int k = 0; k < STATES.length; k++)
                        if (r.clear[k]) c[b][bit][k][(r.data[b] >> bit) & 1][r.st[k]]++;
            if (r.mph != null) {
                double[] m = sums.computeIfAbsent(r.key, k -> new double[6]);
                double x = r.mph, y = r.data[0];
                m[0]++; m[1] += x; m[2] += y; m[3] += x * x; m[4] += y * y; m[5] += x * y;
                distinct.computeIfAbsent(r.key, k -> new java.util.HashSet<>()).add(r.data[0]);
            }
        }
        for (Map.Entry<String, int[][][][][]> e : counts.entrySet())
            for (int b = 0; b < 2; b++)
                for (int bit = 0; bit < 8; bit++)
                    for (int k = 0; k < STATES.length; k++) {
                        int[][] q = e.getValue()[b][bit][k];
                        int on = q[1][1] + q[0][1], off = q[1][0] + q[0][0], set = q[1][1] + q[1][0], clr = q[0][1] + q[0][0];
                        if (on < MIN_EACH || off < MIN_EACH || set < MIN_EACH || clr < MIN_EACH) continue;
                        double bal = (q[1][1] / (double) on + q[0][0] / (double) off) / 2;
                        double agree = Math.max(bal, 1 - bal);
                        if (agree >= POSSIBLE) matches.add(new Match(e.getKey(), b, bit, STATES[k], agree, bal < 0.5, on + off));
                    }
        matches.sort((a, b) -> Double.compare(b.agreement, a.agreement));
        for (Map.Entry<String, double[]> e : sums.entrySet()) {
            double[] m = e.getValue();
            if (m[0] < 20 || distinct.get(e.getKey()).size() < 5) continue;
            double vx = m[3] - m[1] * m[1] / m[0], vy = m[4] - m[2] * m[2] / m[0], cxy = m[5] - m[1] * m[2] / m[0];
            if (vx <= 0 || vy <= 0) continue;
            double r = cxy / Math.sqrt(vx * vy);
            if (Math.abs(r) >= 0.8) follows.add(new Follows(e.getKey(), r, cxy / vx, (int) m[0]));
        }
        follows.sort((a, b) -> Double.compare(Math.abs(b.r), Math.abs(a.r)));
    }

    /** The report as plain text: what the drive covered, the matches, what follows road speed, then every source's values. */
    public String text() {
        StringBuilder sb = new StringBuilder();
        sb.append("Trans sniff report\n").append(String.format(Locale.US, "%,d answers. ", rows));
        if (rows == 0) return sb.append("Nothing was recorded.\n").toString();
        sb.append(gearingLearned ? String.format(Locale.US, "Gear worked out from rpm and mph (%.1f rpm per mph in 4th, locked).\n", topRpmPerMph)
                : "The car's gearing is not learned yet, so gears are a stock guess and lockup is not judged: hold a steady 50+ mph for a minute first.\n");
        sb.append("\nThe drive covered\n");
        for (Map.Entry<String, Double> e : seconds.entrySet()) sb.append(String.format(Locale.US, "  %-22s %4.0f s\n", e.getKey(), e.getValue()));
        sb.append(String.format(Locale.US, "  %d gear changes, %d lockups\n", shifts, lockups));
        if (seconds.get(STATES[4]) < 20) sb.append("  ! Under 20 s in 4th: drive a few minutes above 45 mph for overdrive to be judged.\n");
        if (gearingLearned && seconds.get(STATES[5]) < 20) sb.append("  ! Under 20 s locked: hold a steady light throttle above 45 mph for lockup to be judged.\n");
        if (seconds.get("stopped") < 10) sb.append("  ! Under 10 s stopped: include a few stops.\n");

        sb.append("\nBits that moved with the transmission (candidates, confirm on a second drive)\n");
        int strong = 0;
        for (Match m : matches) if (m.agreement >= STRONG) { strong++; sb.append(line(m)); }
        if (strong == 0) sb.append("  none at ").append(Math.round(STRONG * 100)).append("% or better\n");
        boolean head = false;
        for (Match m : matches) {
            if (m.agreement >= STRONG) continue;
            if (!head) { head = true; sb.append("Possible (80 to 90%)\n"); }
            sb.append(line(m));
        }

        sb.append("\nValues that follow road speed\n");
        if (follows.isEmpty()) sb.append("  none\n");
        for (Follows f : follows)
            sb.append(String.format(Locale.US, "  %-6s r %+.2f, %+.2f counts per mph (%d answers)  %s\n", f.source, f.r, f.perMph, f.samples, note(f.source)));

        sb.append("\nEvery source\n");
        for (Map.Entry<String, Seen> e : seen.entrySet()) {
            Seen s = e.getValue();
            sb.append(String.format(Locale.US, "  %-6s %4d answers, %d values, bits that changed %s  %s\n", e.getKey(), s.n, s.values.size(),
                    s.changed == 0 ? "none" : LabDecode.bits(s.changed), note(e.getKey())));
            if (s.values.size() <= 8) {
                StringBuilder v = new StringBuilder("         ");
                for (Map.Entry<String, Integer> x : s.values.entrySet()) v.append(x.getKey()).append(" x").append(x.getValue()).append("  ");
                sb.append(v.toString().replaceAll("\\s+$", "")).append('\n');
            }
        }
        return sb.toString();
    }

    private String note(String key) {
        String w = what.get(key);
        return w == null || w.isEmpty() ? "" : "(" + w + ")";
    }

    private String line(Match m) {
        return String.format(Locale.US, "  %-6s %sbit %d is %s while %s: %.0f%% of %d answers  %s\n", m.source, m.byteIndex == 0 ? "" : "byte B ",
                m.bit, m.inverted ? "clear" : "set", m.state, m.agreement * 100, m.samples, note(m.source));
    }
}
