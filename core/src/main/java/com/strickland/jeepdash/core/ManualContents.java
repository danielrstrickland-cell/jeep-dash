package com.strickland.jeepdash.core;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The Contents view of the Manual tab: every manual as a tree of any depth. charm.li comes from the stored topic
 * addresses (one source per vehicle; every folder of an address is a level), a PDF from its outline (bookmarks, any
 * depth) or, with none, from runs of 25 pages. Also the search box: every word must be in the path of an entry and at
 * least one in its own name, so a folder hit does not drag all its children along.
 */
public final class ManualContents {
    private ManualContents() { }

    public static final int PAGES_PER_CHAPTER = 25;
    private static final String RD = "Repair and Diagnosis", PL = "Parts and Labor", ARROW = " \u203a ";

    /**
     * One row of the tree. A folder has kids; a page has a url (charm.li) or a page number (PDF, 1-based). A folder
     * may be a page too (its address is a topic): the view then shows an "Open page" row first.
     */
    public static final class Entry {
        public final String sourceId;
        public final Entry parent;                       // null only for a source's hidden root
        public final Entry chapter;                      // the level-1 ancestor (itself for a chapter)
        public final List<Entry> kids = new ArrayList<>();
        public String name;
        public String url;
        public int page;
        int leaves;
        String low, pathLow;

        Entry(String sourceId, Entry parent, String name) {
            this.sourceId = sourceId; this.parent = parent; this.name = name;
            this.chapter = parent == null ? this : parent.parent == null ? this : parent.chapter;
        }

        public boolean folder() { return !kids.isEmpty(); }
        public boolean openable() { return url != null || page > 0; }
        /** Pages below (1 for a page with nothing under it). */
        public int count() { return leaves; }
        public int depth() { int d = 0; for (Entry e = this; e.parent != null; e = e.parent) d++; return d; }

        /** The chain from the chapter down to this entry. */
        public List<Entry> path() {
            List<Entry> out = new ArrayList<>();
            for (Entry e = this; e != null && e.parent != null; e = e.parent) out.add(0, e);
            return out;
        }

        /** "Transmission and Drivetrain \u203a Transfer Case", the entry's own name last unless excludeSelf. */
        public String pathText(boolean excludeSelf) {
            List<Entry> p = path();
            if (excludeSelf && !p.isEmpty()) p.remove(p.size() - 1);
            StringBuilder b = new StringBuilder();
            for (Entry e : p) { if (b.length() > 0) b.append(ARROW); b.append(e.name); }
            return b.toString();
        }

        String low() { if (low == null) low = name.toLowerCase(Locale.ROOT); return low; }

        String pathLow() {
            if (pathLow == null) pathLow = parent == null || parent.parent == null ? low() : parent.pathLow() + " " + low();
            return pathLow;
        }
    }

    public static final class Source {
        public final String id, name;
        public final boolean pdf, thumbs;                // thumbs: a PDF with no outline, so rows carry page pictures
        public final Entry root;                         // hidden; its kids are the chapters
        public final List<Entry> chapters;
        private List<Entry> flat;
        Source(String id, String name, boolean pdf, boolean thumbs, Entry root) {
            this.id = id; this.name = name; this.pdf = pdf; this.thumbs = thumbs; this.root = root; this.chapters = root.kids;
            finish(root);
        }
        public int count() { int n = 0; for (Entry c : chapters) n += c.count(); return n; }
        /** Every entry below the root, in reading order (built once). */
        synchronized List<Entry> flat() {
            if (flat == null) { List<Entry> l = new ArrayList<>(); walk(root, l); flat = l; }
            return flat;
        }
        /** The entry with these names from the chapter down, or null. */
        public Entry find(List<String> names) {
            Entry cur = root;
            for (String n : names) {
                Entry next = null;
                for (Entry k : cur.kids) if (k.name.equals(n)) { next = k; break; }
                if (next == null) return null;
                cur = next;
            }
            return cur == root ? null : cur;
        }
        public int maxDepth() { int m = 0; for (Entry e : flat()) m = Math.max(m, e.depth()); return m; }
        public int nodeCount() { return flat().size(); }
    }

    private static void walk(Entry e, List<Entry> out) {
        for (Entry k : e.kids) { out.add(k); walk(k, out); }
    }

    private static int finish(Entry e) {
        if (e.kids.isEmpty()) { e.leaves = 1; return 1; }
        int n = 0;
        for (Entry k : e.kids) n += finish(k);
        e.leaves = n;
        return n;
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
        final Entry root;
        final Map<String, Entry> by = new HashMap<>();
        Builder(String id, String name) { this.id = id; this.name = name; root = new Entry(id, null, ""); }
    }

    /**
     * One source per vehicle (year and model folders), oldest first, each a tree of every folder level. Repair and
     * Diagnosis folders are the chapters; Parts and Labor is one chapter holding its folders. Addresses that are not
     * under a vehicle's two sections are skipped. A folder whose own address is a topic keeps that address.
     */
    public static List<Source> charm(List<CharmTopics.Topic> topics) {
        Map<String, Builder> by = new TreeMap<>();
        for (CharmTopics.Topic t : topics) {
            List<String> s = segments(t.url);
            if (s.size() < 5 || !s.get(0).equals("Jeep") || !s.get(1).matches("\\d{4}")) continue;
            boolean parts = s.get(3).equals(PL);
            if (!parts && !s.get(3).equals(RD)) continue;
            List<String> names = new ArrayList<>();
            if (parts) names.add(PL);
            names.addAll(s.subList(4, s.size()));
            String key = s.get(1) + "/" + s.get(2);
            Builder b = by.get(key);
            if (b == null) { b = new Builder("charm:" + key, CharmCrawl.sourceLabel(t.url)); by.put(key, b); }
            Entry cur = b.root;
            StringBuilder k = new StringBuilder(parts ? "P" : "R");
            for (String n : names) {
                k.append('\u0000').append(n);
                String kk = k.toString();
                Entry e = b.by.get(kk);
                if (e == null) { e = new Entry(b.id, cur, n); cur.kids.add(e); b.by.put(kk, e); }
                cur = e;
            }
            if (cur.url == null) {
                cur.url = t.url;
                if (!t.title.trim().isEmpty()) cur.name = t.title.trim();
            }
        }
        List<Source> out = new ArrayList<>();
        for (Builder b : by.values()) {
            sortKids(b.root, true);
            out.add(new Source(b.id, b.name, false, false, b.root));
        }
        return out;
    }

    private static void sortKids(Entry e, boolean chapters) {
        if (chapters) e.kids.sort((x, y) -> {
            int d = Integer.compare(rank(x.name), rank(y.name));
            return d != 0 ? d : x.name.compareToIgnoreCase(y.name);
        });
        else e.kids.sort((x, y) -> x.name.compareToIgnoreCase(y.name));
        for (Entry k : e.kids) if (!k.kids.isEmpty()) sortKids(k, false);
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

    /** A PDF with an outline: top-level bookmarks are chapters; their children, to any depth, are the levels below. */
    public static Source pdfOutline(String id, String name, List<Node> outline) {
        Entry root = new Entry(id, null, "");
        addNodes(root, outline, id);
        return new Source(id, name, true, false, root);
    }

    private static void addNodes(Entry parent, List<Node> nodes, String id) {
        for (Node n : nodes) {
            Entry e = new Entry(id, parent, n.title);
            e.page = n.page;
            parent.kids.add(e);
            if (!n.children.isEmpty()) addNodes(e, n.children, id);
        }
    }

    /** A PDF with no outline: "Pages 1-25", "Pages 26-50" ...; each row is a page, titled by its first text line. */
    public static Source pdfPages(String id, String name, List<String> pageTexts) {
        Entry root = new Entry(id, null, "");
        int n = pageTexts.size();
        for (int from = 1; from <= n; from += PAGES_PER_CHAPTER) {
            int to = Math.min(n, from + PAGES_PER_CHAPTER - 1);
            Entry c = new Entry(id, root, "Pages " + from + "-" + to);
            root.kids.add(c);
            for (int p = from; p <= to; p++) {
                Entry e = new Entry(id, c, ManualSearch.titleLine(pageTexts.get(p - 1), "Page " + p));
                e.page = p;
                c.kids.add(e);
            }
        }
        return new Source(id, name, true, true, root);
    }

    // ---------------- search ----------------

    /** The matches inside one chapter, in reading order. */
    public static final class Hits {
        public final Entry chapter;
        public final List<Entry> hits = new ArrayList<>();
        Hits(Entry chapter) { this.chapter = chapter; }
    }

    /**
     * Entries of the chosen source (null = all) whose path holds every word of the query and whose own name holds at
     * least one, grouped by chapter. An empty query returns an empty list (the view then browses the tree).
     */
    public static List<Hits> search(List<Source> sources, String sourceId, String query) {
        List<String> ws = ManualSearch.words(query);
        List<Hits> out = new ArrayList<>();
        if (ws.isEmpty()) return out;
        for (Source s : sources) {
            if (sourceId != null && !sourceId.equals(s.id)) continue;
            Hits cur = null;
            for (Entry e : s.flat()) {
                String own = e.low(), path = e.pathLow();
                boolean all = true, any = false;
                for (String w : ws) {
                    if (!path.contains(w)) { all = false; break; }
                    if (own.contains(w)) any = true;
                }
                if (!all || !any) continue;
                if (cur == null || cur.chapter != e.chapter) {
                    cur = null;
                    for (int i = out.size() - 1; i >= 0 && cur == null; i--) if (out.get(i).chapter == e.chapter) cur = out.get(i);
                    if (cur == null) { cur = new Hits(e.chapter); out.add(cur); }
                }
                cur.hits.add(e);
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
