package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Search over every Settings row. Every word typed must appear (as the start of a word, or anywhere in the title or
 * subtitle) in the row's title, subtitle, keywords, group or section. Title hits come before subtitle hits, then
 * keyword and section hits; ties keep the screen's order.
 */
public final class SettingsSearch {
    private SettingsSearch() { }

    /** A row score, lower is better; -1 when the row does not match. */
    static int score(SettingsModel.Row r, String[] words) {
        String title = lower(r.title), sub = lower(r.subtitle), kw = lower(r.keywords);
        String where = lower(r.group().title + " " + r.section().title);
        int total = 0;
        for (String w : words) {
            int s;
            if (startsWord(title, w)) s = 0;
            else if (title.contains(w)) s = 1;
            else if (startsWord(sub, w) || sub.contains(w)) s = 2;
            else if (startsWord(kw, w)) s = 3;
            else if (where.contains(w)) s = 4;
            else return -1;
            total += s;
        }
        return total;
    }

    /** The rows that match, best first; an empty or blank query matches nothing. */
    public static List<SettingsModel.Row> filter(List<SettingsModel.Section> all, String query) {
        List<SettingsModel.Row> out = new ArrayList<>();
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) return out;
        String[] words = lower(q).split("\\s+");
        List<int[]> scored = new ArrayList<>();
        List<SettingsModel.Row> rows = SettingsModel.rows(all);
        for (int i = 0; i < rows.size(); i++) {
            int s = score(rows.get(i), words);
            if (s >= 0) scored.add(new int[]{s, i});
        }
        scored.sort((a, b) -> a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]));
        for (int[] s : scored) out.add(rows.get(s[1]));
        return out;
    }

    private static boolean startsWord(String text, String w) {
        int i = text.indexOf(w);
        while (i >= 0) {
            if (i == 0 || !Character.isLetterOrDigit(text.charAt(i - 1))) return true;
            i = text.indexOf(w, i + 1);
        }
        return false;
    }

    private static String lower(String s) { return s.toLowerCase(Locale.US); }
}
