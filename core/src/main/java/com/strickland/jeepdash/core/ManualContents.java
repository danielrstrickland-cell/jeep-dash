package com.strickland.jeepdash.core;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The Contents view of the Manual tab: every manual as chapters, sub-chapters and topics. charm.li comes from the
 * stored topic addresses (one source per vehicle), a PDF from its outline (bookmarks) or, with none, from runs of
 * 25 pages. Also the filter box: every word must be in the chapter, sub-chapter or topic title.
 */
public final class ManualContents {
    private ManualContents() { }

    public static final int PAGES_PER_CHAPTER = 25;
    private static final String RD = "Repair and Diagnosis", PL = "Parts and Labor", SEP = " · ";

    public static final class Topic {
        public final String title, sub, url, sourceId;   // sub: the small line; url for charm.li, page (1-based) for a PDF
        public final int page;
        String low;
        public Topic(String title, String sub, String url, String sourceId, int page) {
            this.title = title; this.sub = sub; this.url = url; this.sourceId = sourceId; this.page = page;
        }
    }

    /** A sub-chapter heading and its topics (name is empty when the chapter has no sub-chapters). */
    public static final class Group {
        public final String name;
        public final List<Topic> topics;
        public Group(String name, List<Topic> topics) { this.name = name; this.topics = topics; }
    }

    public static final class Chapter {
        public final String name, sourceId, sourceName;
        public final List<Group> groups;
        public Chapter(String name, String sourceId, String sourceName, List<Group> groups) {
            this.name = name; this.sourceId = sourceId; this.sourceName = sourceName; this.groups = groups;
        }
        public int count() { int n = 0; for (Group g : groups) n += g.topics.size(); return n; }
    }

    public static final class Source {
        public final String id, name;
        public final boolean pdf, thumbs;                // thumbs: a PDF with no outline, so tiles are page pictures
        public final List<Chapter> chapters;
        public Source(String id, String name, boolean pdf, boolean thumbs, List<Chapter> chapters) {
            this.id = id; this.name = name; this.pdf = pdf; this.thumbs = thumbs; this.chapters = chapters;
        }
        public int count() { int n = 0; for (Chapter c : chapters) n += c.count(); return n; }
    }

    /** One bookmark of a PDF: a title, the 1-based page it points to (0 when it points nowhere) and its children. */
    public static final class Node {
        public final String title;
        public final int page;
        public final List<Node> children = new ArrayList<>();
        public Node(String title, int page) { this.title = title; this.page = page; }
        public Node add(Node n) { children.add(n); return this; }
    }

    // ---------------- charm.li ----------------

    private static List<String> segments(String url) {
        List<String> out = new ArrayList<>();
        try {
            String p = java.net.URI.create(url).getRawPath();
            if (p == null) return out;
            for (String s : p.split("/")) {
                if (s.isEmpty()) continue;
                try { out.add(URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8)); } catch (RuntimeException e) { out.add(s); }
            }
        } catch (RuntimeException e) { /* none */ }
        return out;
    }

    private static final class Builder {
        final String id, name;
        final Map<String, Map<String, List<Topic>>> chapters = new LinkedHashMap<>();
        final Set<String> seen = new HashSet<>();
        Builder(String id, String name) { this.id = id; this.name = name; }
    }

    /** One source per vehicle (year and model folders), oldest first. Addresses that are not topic pages are skipped. */
    public static List<Source> charm(List<CharmTopics.Topic> topics) {
        Map<String, Builder> by = new TreeMap<>();
        for (CharmTopics.Topic t : topics) {
            List<String> s = segments(t.url);
            if (s.size() < 5 || !s.get(0).equals("Jeep") || !s.get(1).matches("\\d{4}")) continue;
            boolean parts = s.get(3).equals(PL);
            if (!parts && !s.get(3).equals(RD)) continue;
            List<String> f = s.subList(4, s.size());
            String chapter, group, rest;
            if (parts) {                                   // Parts and Labor is one chapter, its first folder is the sub-chapter
                chapter = PL;
                group = f.get(0);
                rest = restOf(f, 1, t.title);
            } else {
                if (f.size() < 2) continue;                // a chapter's own folder page, not a topic
                chapter = f.get(0);
                group = f.size() >= 3 ? f.get(1) : "";
                rest = restOf(f, 2, t.title);
            }
            String key = s.get(1) + "/" + s.get(2);
            Builder b = by.get(key);
            if (b == null) { b = new Builder("charm:" + key, CharmCrawl.sourceLabel(t.url)); by.put(key, b); }
            if (!b.seen.add(chapter + "\u0000" + group + "\u0000" + t.title + "\u0000" + rest)) continue;   // same title and path
            b.chapters.computeIfAbsent(chapter, k -> new LinkedHashMap<>()).computeIfAbsent(group, k -> new ArrayList<>())
                    .add(new Topic(t.title, rest, t.url, b.id, 0));
        }
        List<Source> out = new ArrayList<>();
        for (Builder b : by.values()) {
            List<Chapter> cs = new ArrayList<>();
            for (Map.Entry<String, Map<String, List<Topic>>> c : b.chapters.entrySet()) {
                List<Group> gs = new ArrayList<>();
                for (Map.Entry<String, List<Topic>> g : c.getValue().entrySet()) gs.add(new Group(g.getKey(), g.getValue()));
                gs.sort((x, y) -> x.name.compareToIgnoreCase(y.name));
                cs.add(new Chapter(c.getKey(), b.id, b.name, gs));
            }
            cs.sort((x, y) -> {
                int d = Integer.compare(rank(x.name), rank(y.name));
                return d != 0 ? d : x.name.compareToIgnoreCase(y.name);
            });
            out.add(new Source(b.id, b.name, false, false, cs));
        }
        return out;
    }

    /** The folders from index "from" up to the page's own folder (the last one, when it is the title), joined with a dot. */
    private static String restOf(List<String> f, int from, String title) {
        int end = f.size();
        if (end > from && f.get(end - 1).equalsIgnoreCase(title)) end--;
        return from < end ? String.join(SEP, f.subList(from, end)) : "";
    }

    private static final String[] ORDER = {"maintenance", "engine cooling and exhaust", "transmission and drivetrain",
            "powertrain management", "brakes", "steering and suspension", "starting and charging", "sensors and switches",
            "specifications", "diagrams"};

    /** Maintenance first, then the main systems, the rest alphabetical (rank equal), Parts and Labor last. */
    static int rank(String chapter) {
        String n = chapter.toLowerCase(Locale.ROOT).replace(",", "").trim();
        if (n.equals(PL.toLowerCase(Locale.ROOT))) return 1000;
        for (int i = 0; i < ORDER.length; i++) if (n.equals(ORDER[i]) || n.startsWith(ORDER[i] + " ")) return i;
        return ORDER.length;
    }

    // ---------------- PDFs ----------------

    /** A PDF with an outline: top-level bookmarks are chapters, their children sub-chapters, deeper ones tiles under them. */
    public static Source pdfOutline(String id, String name, List<Node> outline) {
        List<Chapter> cs = new ArrayList<>();
        for (Node top : outline) {
            List<Group> gs = new ArrayList<>();
            if (top.children.isEmpty()) {
                List<Topic> one = new ArrayList<>();
                one.add(new Topic(top.title, "", null, id, top.page));
                gs.add(new Group("", one));
            } else {
                List<Topic> loose = new ArrayList<>();
                for (Node sub : top.children) {
                    if (sub.children.isEmpty()) { loose.add(new Topic(sub.title, "", null, id, sub.page)); continue; }
                    List<Topic> ts = new ArrayList<>();
                    ts.add(new Topic(sub.title, "", null, id, sub.page));
                    flatten(sub.children, "", id, ts);
                    gs.add(new Group(sub.title, ts));
                }
                if (!loose.isEmpty()) gs.add(0, new Group("", loose));
            }
            cs.add(new Chapter(top.title, id, name, gs));
        }
        return new Source(id, name, true, false, cs);
    }

    private static void flatten(List<Node> nodes, String path, String id, List<Topic> out) {
        for (Node n : nodes) {
            out.add(new Topic(n.title, path, null, id, n.page));
            if (!n.children.isEmpty()) flatten(n.children, path.isEmpty() ? n.title : path + SEP + n.title, id, out);
        }
    }

    /** A PDF with no outline: "Pages 1-25", "Pages 26-50" ...; each tile is a page, titled by its first text line. */
    public static Source pdfPages(String id, String name, List<String> pageTexts) {
        List<Chapter> cs = new ArrayList<>();
        int n = pageTexts.size();
        for (int from = 1; from <= n; from += PAGES_PER_CHAPTER) {
            int to = Math.min(n, from + PAGES_PER_CHAPTER - 1);
            List<Topic> ts = new ArrayList<>();
            for (int p = from; p <= to; p++)
                ts.add(new Topic(ManualSearch.titleLine(pageTexts.get(p - 1), "Page " + p), "Page " + p, null, id, p));
            List<Group> gs = new ArrayList<>();
            gs.add(new Group("", ts));
            cs.add(new Chapter("Pages " + from + "-" + to, id, name, gs));
        }
        return new Source(id, name, true, true, cs);
    }

    // ---------------- filter ----------------

    /**
     * The chapters of the chosen source (null = all sources) that have a topic matching every word of the query, each
     * holding only its matching topics. An empty query returns every chapter whole.
     */
    public static List<Chapter> filter(List<Source> sources, String sourceId, String query) {
        List<String> ws = ManualSearch.words(query);
        List<Chapter> out = new ArrayList<>();
        for (Source s : sources) {
            if (sourceId != null && !sourceId.equals(s.id)) continue;
            for (Chapter c : s.chapters) {
                if (ws.isEmpty()) { out.add(c); continue; }
                String cl = c.name.toLowerCase(Locale.ROOT);
                List<Group> gs = new ArrayList<>();
                for (Group g : c.groups) {
                    String gl = cl + " " + g.name.toLowerCase(Locale.ROOT);
                    List<Topic> ts = null;
                    for (Topic t : g.topics) {
                        if (t.low == null) t.low = t.title.toLowerCase(Locale.ROOT);
                        boolean all = true;
                        for (String w : ws) if (!gl.contains(w) && !t.low.contains(w)) { all = false; break; }
                        if (!all) continue;
                        if (ts == null) ts = new ArrayList<>();
                        ts.add(t);
                    }
                    if (ts != null) gs.add(new Group(g.name, ts));
                }
                if (!gs.isEmpty()) out.add(new Chapter(c.name, c.sourceId, c.sourceName, gs));
            }
        }
        return out;
    }

    /** Start,end pairs of every place a word occurs in the text (case-insensitive, overlaps merged). */
    public static int[] marks(String text, List<String> words) {
        if (text == null || text.isEmpty() || words.isEmpty()) return new int[0];
        String low = text.toLowerCase(Locale.ROOT);
        if (low.length() != text.length()) return new int[0];
        boolean[] on = new boolean[low.length()];
        for (String w : words) {
            if (w.isEmpty()) continue;
            for (int i = low.indexOf(w); i >= 0; i = low.indexOf(w, i + 1)) for (int k = i; k < i + w.length(); k++) on[k] = true;
        }
        List<Integer> r = new ArrayList<>();
        for (int i = 0; i < on.length; i++) {
            if (!on[i]) continue;
            int j = i;
            while (j < on.length && on[j]) j++;
            r.add(i);
            r.add(j);
            i = j;
        }
        int[] a = new int[r.size()];
        for (int i = 0; i < a.length; i++) a[i] = r.get(i);
        return a;
    }
}
