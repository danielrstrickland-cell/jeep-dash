package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The sniff drives in order, so the owner only taps Record each time he gets in: one wide drive (every unmapped value, to find
 * the ones that change at all), then those in sections of 12, then what is still unexplained in sections of 6, then of 3
 * ({@link #SIZES}), each read faster than the stage before. After every drive the report decides what moves on: a value that
 * did not change is dropped, a value that follows a reading with high confidence is explained and dropped, the rest go to the
 * next stage. A drive too short to judge is not counted and the same step comes round again. The findings are kept. Reads only:
 * every plan is a {@link TransSniff.Plan}. Saved as text ({@link #save}); not thread-safe, the caller holds one lock.
 */
public final class SniffCampaign {
    public static final int[] SIZES = {12, 6, 3};
    /** A section drive counts from this many answers per value and this long moving; a wide drive from this many passes. */
    public static final int MIN_ANSWERS = 30, MIN_PASSES = 4;
    public static final double MIN_MOVING_S = 120;

    /** -1 = the wide drive is next; 0 to 2 = sections of {@link #SIZES}; 3 = finished. */
    private int stage = -1;
    private int section;
    private final List<String> pool = new ArrayList<>(), carry = new ArrayList<>();
    /** Settled: explained or dropped. */
    private final Map<String, String> findings = new LinkedHashMap<>();
    /** The best guess so far for a value still being narrowed. */
    private final Map<String, String> leads = new LinkedHashMap<>();

    public int stage() { return stage; }
    public boolean finished() { return stage >= SIZES.length; }
    public Map<String, String> findings() { return findings; }
    public Map<String, String> leads() { return leads; }
    /** The values still without an explanation: the current stage's and those already carried on. */
    public List<String> open() {
        List<String> l = new ArrayList<>(carry);
        for (String k : pool) if (!l.contains(k) && !findings.containsKey(k)) l.add(k);
        return l;
    }

    private List<List<LabSource>> sections() { return TransSniff.sections(pool, SIZES[stage]); }

    /** The next drive's plan, or null when everything has been through the sections of 3. */
    public TransSniff.Plan next() {
        if (stage < 0) return TransSniff.Plan.wide();
        if (finished()) return null;
        return TransSniff.Plan.section(section + 1, pool, SIZES[stage]);
    }

    /** "Next: Section 2 of 5 (12 values, each about every 5 s)", for the button and the status line. */
    public String nextLine() {
        TransSniff.Plan p = next();
        if (p == null) return "All sections done: " + findings.size() + " values settled, " + carry.size() + " still unknown";
        if (stage < 0) return String.format(Locale.US, "Next: wide drive (%d unmapped values, each about every %.0f s)", p.sources().size(), p.secondsPerValue());
        return String.format(Locale.US, "Next: %s, sections of %d (%d values, each about every %.0f s)", p.title, SIZES[stage], p.sources().size(), p.secondsPerValue());
    }

    /**
     * Takes the report of a finished drive made with {@code plan} and moves on; the sentence to show. A plan that is not the one
     * {@link #next} gave (the Trans plan, an older section) changes nothing.
     */
    public String apply(TransSniff.Plan plan, TransSniffReport rep) {
        TransSniff.Plan want = next();
        if (want == null || plan == null || !want.tag.equals(plan.tag) || !want.sources().equals(plan.sources())) return "";
        int n = plan.sources().size();
        List<String> changed = rep.changed();
        if (stage < 0) {
            if (rep.rows < MIN_PASSES * n)
                return String.format(Locale.US, "Too short to count (%d answers, needs %d): the wide drive comes round again.", rep.rows, MIN_PASSES * n);
            pool.clear();
            pool.addAll(changed);
            stage = 0;
            section = 0;
            if (pool.isEmpty()) { stage = SIZES.length; return "Nothing changed on the wide drive: there is nothing to section."; }
            return String.format(Locale.US, "Wide drive done: %d of %d values changed. Next: %d sections of %d.", pool.size(), n, sections().size(), SIZES[0]);
        }
        Double moving = rep.seconds.get(TransSniffReport.STATES[0]);
        if (rep.rows < MIN_ANSWERS * n || moving == null || moving < MIN_MOVING_S)
            return String.format(Locale.US, "Too short to count (%d answers, %.0f s moving; needs %d and %.0f): this section comes round again.",
                    rep.rows, moving == null ? 0 : moving, MIN_ANSWERS * n, MIN_MOVING_S);
        int explained = 0, dropped = 0, on = 0;
        for (LabSource s : plan.sources()) {
            String key = s.key(), best = null;
            for (TransSniffReport.Follows f : rep.follows)
                if (f.source.equals(key) && Math.abs(f.r) >= TransSniffReport.FOLLOWS_HIGH) { best = rep.guesses(key).get(0); break; }
            if (!changed.contains(key)) { dropped++; leads.remove(key); findings.put(key, "changes rarely: it did not change on its section drive"); }
            else if (best != null) { explained++; leads.remove(key); findings.put(key, best); }
            else {
                on++;
                List<String> g = rep.guesses(key);
                if (!g.isEmpty()) leads.put(key, g.get(0));
                if (!carry.contains(key)) carry.add(key);
            }
        }
        String done = plan.title;
        section++;
        if (section >= sections().size()) {
            stage++;
            section = 0;
            pool.clear();
            if (!finished()) {
                pool.addAll(carry);
                carry.clear();
                if (pool.isEmpty()) stage = SIZES.length;
            }
        }
        return String.format(Locale.US, "%s done: %d explained, %d did not change, %d go on to faster sampling. %s", done, explained, dropped, on, nextLine());
    }

    /** The findings so far, one value per line, then what is still open. */
    public String summary() {
        StringBuilder sb = new StringBuilder("Sniff drives so far\n").append(nextLine()).append('\n');
        if (!findings.isEmpty()) sb.append("\nFindings\n");
        for (Map.Entry<String, String> e : findings.entrySet())
            sb.append(String.format(Locale.US, "  %-6s %s  %s\n", e.getKey(), TransSniff.what(e.getKey()), e.getValue()));
        List<String> o = open();
        if (stage >= 0 && !o.isEmpty()) {
            sb.append(finished() ? "\nStill unknown (" : "\nStill being narrowed (").append(o.size()).append(")\n");
            for (String k : o) sb.append(String.format(Locale.US, "  %-6s %s  %s\n", k, TransSniff.what(k), leads.containsKey(k) ? "lead, " + leads.get(k) : ""));
        }
        return sb.toString();
    }

    public String save() {
        StringBuilder sb = new StringBuilder("v1\n").append(stage).append('\n').append(section).append('\n')
                .append(String.join(" ", pool)).append('\n').append(String.join(" ", carry)).append('\n');
        for (Map.Entry<String, String> e : findings.entrySet()) sb.append(e.getKey()).append('\t').append(e.getValue().replace('\n', ' ')).append('\n');
        for (Map.Entry<String, String> e : leads.entrySet()) sb.append('?').append(e.getKey()).append('\t').append(e.getValue().replace('\n', ' ')).append('\n');
        return sb.toString();
    }

    /** What {@link #save} wrote; a fresh campaign for anything else. */
    public static SniffCampaign load(String text) {
        SniffCampaign c = new SniffCampaign();
        if (text == null) return c;
        String[] l = text.split("\n", -1);
        if (l.length < 5 || !l[0].equals("v1")) return c;
        try {
            c.stage = Math.max(-1, Math.min(SIZES.length, Integer.parseInt(l[1].trim())));
            c.section = Math.max(0, Integer.parseInt(l[2].trim()));
        } catch (NumberFormatException e) {
            return new SniffCampaign();
        }
        for (String k : l[3].trim().split(" ")) if (LabSource.parse(k) != null) c.pool.add(k);
        for (String k : l[4].trim().split(" ")) if (LabSource.parse(k) != null) c.carry.add(k);
        for (int i = 5; i < l.length; i++) {
            int t = l[i].indexOf('\t');
            if (t > 1 && l[i].charAt(0) == '?') c.leads.put(l[i].substring(1, t), l[i].substring(t + 1));
            else if (t > 0) c.findings.put(l[i].substring(0, t), l[i].substring(t + 1));
        }
        if (c.stage >= 0 && !c.finished() && (c.pool.isEmpty() || c.section >= c.sections().size())) return new SniffCampaign();
        return c;
    }
}
