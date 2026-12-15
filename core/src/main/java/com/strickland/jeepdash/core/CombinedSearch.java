package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * One ranked list from every source: PDF pages, saved and offline charm.li pages (full text) and charm.li topic
 * titles for pages that are not downloaded. Title matches come first; the same topic is listed once.
 */
public final class CombinedSearch {
    private CombinedSearch() { }

    private static final double TITLE_TIER = 1000;

    /** A topic-title-only hit for a page with no text on the tablet. */
    static ManualSearch.Hit topicHit(CharmTopics.Topic t, List<String> ws) {
        String ti = t.title.toLowerCase(Locale.ROOT), pa = t.path.toLowerCase(Locale.ROOT);
        int inTitle = 0, inPath = 0;
        for (String w : ws) { if (ti.contains(w)) inTitle++; else if (pa.contains(w)) inPath++; }
        ManualSearch.Hit h = new ManualSearch.Hit();
        h.charm = true;
        h.topicOnly = true;
        h.ref = t.url;
        h.title = t.title;
        h.snippet = t.path;
        h.label = CharmCrawl.fullLabel(t.url);
        h.score = 2 * inTitle + inPath - t.path.length() / 1000.0 + (inTitle == ws.size() ? TITLE_TIER : 0);
        return h;
    }

    static String key(ManualSearch.Hit h) {
        String l = h.label == null ? "" : h.label.toLowerCase(Locale.ROOT);
        if (h.charm) return l;            // label holds source and path: the same topic under any address
        return l + "\u0000" + h.page;
    }

    /**
     * textHits come from ManualSearch.search (labels already set); topics are the matches of CharmTopics.search.
     * haveUrls are the addresses with full text (a topic for one of them is not repeated).
     */
    public static List<ManualSearch.Hit> merge(String query, List<ManualSearch.Hit> textHits, List<CharmTopics.Topic> topics,
                                               Set<String> haveUrls, int max) {
        List<String> ws = ManualSearch.words(query);
        List<ManualSearch.Hit> all = new ArrayList<>();
        for (ManualSearch.Hit h : textHits) {
            ManualSearch.Hit c = h;
            String tl = h.title == null ? "" : h.title.toLowerCase(Locale.ROOT);
            boolean allInTitle = !ws.isEmpty();
            for (String w : ws) if (!tl.contains(w)) { allInTitle = false; break; }
            if (allInTitle) c.score += TITLE_TIER;
            all.add(c);
        }
        Set<String> textKeys = new HashSet<>();
        for (ManualSearch.Hit h : textHits) textKeys.add(key(h));
        for (CharmTopics.Topic t : topics) {
            String u = CharmCrawl.normalize(t.url);
            if (haveUrls != null && haveUrls.contains(u)) continue;
            ManualSearch.Hit th = topicHit(t, ws);
            if (textKeys.contains(key(th))) continue;         // the page itself is already in the list, with its text
            all.add(th);
        }
        all.sort((a, b) -> Double.compare(b.score, a.score));
        List<ManualSearch.Hit> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ManualSearch.Hit h : all) {
            if (!seen.add(key(h))) continue;
            out.add(h);
            if (out.size() >= max) break;
        }
        return out;
    }
}
