package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Text search over the owner's manuals (one text per page). Case-insensitive, every word must be on the page;
 * ranked by how often the words appear, with a bonus when the whole phrase appears and for words in the title
 * line. Gives a title line, a snippet and where the matched words are in it, for highlighting.
 */
public final class ManualSearch {
    private ManualSearch() { }

    /** One searchable thing: a PDF (pages) or the pages Dan opened on charm.li (refs hold each page's URL). */
    public static final class Source {
        public final String id, name;
        public final boolean charm;
        public final List<String> pages;
        public final List<String> refs;          // charm only: the URL of each entry
        public final List<String> titles;        // optional: each entry's title (else the first heading-like line)
        public final boolean lowered;            // pages are already lower case and one line: search skips that work
        public Source(String id, String name, boolean charm, List<String> pages, List<String> refs) {
            this(id, name, charm, pages, refs, null, false);
        }
        public Source(String id, String name, boolean charm, List<String> pages, List<String> refs, List<String> titles, boolean lowered) {
            this.id = id; this.name = name; this.charm = charm; this.pages = pages; this.refs = refs;
            this.titles = titles; this.lowered = lowered;
        }
    }

    public static final class Hit {
        public String sourceId, sourceName, ref, title, snippet;
        public boolean charm, topicOnly;
        public String label;                     // where it is from, e.g. "charm.li 97 5.2 · Transfer Case"
        public int page;                         // 1-based; 0 for charm
        public int[] marks = new int[0];         // start,end pairs in snippet
        public double score;
    }

    public static List<String> words(String q) {
        List<String> out = new ArrayList<>();
        if (q == null) return out;
        for (String w : q.toLowerCase(Locale.ROOT).trim().split("[\\s]+")) if (!w.isEmpty() && !out.contains(w)) out.add(w);
        return out;
    }

    static int count(String hay, String w) {
        int n = 0;
        for (int i = hay.indexOf(w); i >= 0; i = hay.indexOf(w, i + w.length())) n++;
        return n;
    }

    /** The first heading-like line: 3 to 80 characters, not a sentence ending in a full stop; else the fallback. */
    public static String titleLine(String text, String fallback) {
        int seen = 0;
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (t.length() >= 3 && t.length() <= 80 && !t.endsWith(".") && t.matches(".*[A-Za-z].*")) return t;
            if (++seen >= 4) break;
        }
        return fallback;
    }

    public static List<Hit> search(String query, List<Source> sources, int max) {
        List<String> ws = words(query);
        List<Hit> hits = new ArrayList<>();
        if (ws.isEmpty()) return hits;
        String phrase = String.join(" ", ws);
        for (Source s : sources) {
            for (int p = 0; p < s.pages.size(); p++) {
                String text = s.pages.get(p);
                if (text == null || text.isEmpty()) continue;
                String low = s.lowered ? text : text.toLowerCase(Locale.ROOT);
                double score = 0;
                boolean all = true;
                for (String w : ws) {
                    int c = count(low, w);
                    if (c == 0) { all = false; break; }
                    score += Math.min(c, 20);
                }
                if (!all) continue;
                String flat = s.lowered ? low : low.replaceAll("\\s+", " ");
                if (ws.size() > 1 && flat.contains(phrase)) score += 10;
                String title = s.titles != null && p < s.titles.size() && !s.titles.get(p).isEmpty() ? s.titles.get(p) : titleLine(text, s.name);
                String tl = title.toLowerCase(Locale.ROOT);
                for (String w : ws) if (tl.contains(w)) score += 3;
                Hit h = new Hit();
                h.sourceId = s.id; h.sourceName = s.name; h.charm = s.charm; h.page = s.charm ? 0 : p + 1;
                h.ref = s.refs != null && p < s.refs.size() ? s.refs.get(p) : null;
                h.title = title; h.score = score;
                snippet(h, text, ws);
                hits.add(h);
            }
        }
        hits.sort((a, b) -> Double.compare(b.score, a.score));
        return hits.size() > max ? new ArrayList<>(hits.subList(0, max)) : hits;
    }

    public static void snippet(Hit h, String text, List<String> ws) {
        String flat = text.replaceAll("\\s+", " ").trim();
        String low = flat.toLowerCase(Locale.ROOT);
        int first = Integer.MAX_VALUE;
        for (String w : ws) { int i = low.indexOf(w); if (i >= 0 && i < first) first = i; }
        if (first == Integer.MAX_VALUE) first = 0;
        int start = Math.max(0, first - 40), end = Math.min(flat.length(), start + 150);
        if (start > 0) { int sp = flat.indexOf(' ', start); if (sp >= 0 && sp < first) start = sp + 1; }
        String body = flat.substring(start, end);
        String pre = start > 0 ? "..." : "", post = end < flat.length() ? "..." : "";
        h.snippet = pre + body + post;
        String lb = body.toLowerCase(Locale.ROOT);
        boolean[] on = new boolean[body.length()];
        for (String w : ws)
            for (int i = lb.indexOf(w); i >= 0; i = lb.indexOf(w, i + w.length()))
                for (int k = i; k < i + w.length(); k++) on[k] = true;
        List<Integer> m = new ArrayList<>();
        for (int i = 0; i < on.length; i++) {
            if (on[i] && (i == 0 || !on[i - 1])) m.add(pre.length() + i);
            if (on[i] && (i == on.length - 1 || !on[i + 1])) m.add(pre.length() + i + 1);
        }
        h.marks = new int[m.size()];
        for (int i = 0; i < h.marks.length; i++) h.marks[i] = m.get(i);
    }

    // ---------------- stored form: pages joined by form feed ----------------

    public static String encode(List<String> pages) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < pages.size(); i++) {
            if (i > 0) b.append('\f');
            b.append(pages.get(i).replace('\f', ' '));
        }
        return b.toString();
    }

    public static List<String> decode(String s) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        int from = 0;
        while (true) {
            int i = s.indexOf('\f', from);
            if (i < 0) { out.add(s.substring(from)); break; }
            out.add(s.substring(from, i));
            from = i + 1;
        }
        return out;
    }

    /** True when the pages hold no real text (a scanned PDF). */
    public static boolean noText(List<String> pages) {
        long n = 0;
        for (String p : pages) n += p.trim().length();
        return n < 20L * Math.max(1, pages.size() / 10 + 1);
    }
}
