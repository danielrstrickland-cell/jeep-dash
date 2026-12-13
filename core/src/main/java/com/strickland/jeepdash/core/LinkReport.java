package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The text of the Link report: everything needed to diagnose the dongle link and to map the engine computer's values,
 * as lines that fit a head unit screen, so someone can photograph each page and send the photos on. Pure text work;
 * the screen pages it. Each line starts with a colour mark: {@code !} red (a failure), {@code ~} amber (worth a look,
 * or a group the dash does not read yet), {@code +} green (fine), {@code .} dim (a heading or note), a space for plain.
 */
public final class LinkReport {
    private LinkReport() { }

    /** Which link-log lines belong on the connection pages: the Bluetooth snapshot, every connect try and the pairing steps. */
    static boolean connectionLine(String l) {
        String s = l.toLowerCase(Locale.US);
        return s.contains("debug") || s.contains("connect") || s.contains("paired") || s.contains("pair") || s.contains("found the dongle")
                || s.contains("wake") || s.contains("link error") || s.contains("did not answer");
    }

    private static String mark(String l) {
        String s = l.toLowerCase(Locale.US);
        if (s.contains("failed") || s.contains("error") || s.contains("not paired") || s.contains("did not answer") || s.contains("refused")
                || s.contains("no serial service")) return "!";
        if (s.contains("connected (way") || s.contains("paired with the dongle")) return "+";
        if (s.contains("headset=2") || s.contains("a2dp=2")) return "~";
        return " ";
    }

    /** Section 1: the connection. The Bluetooth snapshot and tries from the link log, then the log's last lines. */
    public static List<String> connection(String linkLog) {
        List<String> out = new ArrayList<>();
        out.add(".CONNECTION (from the link log)");
        String[] lines = linkLog == null ? new String[0] : linkLog.split("\n");
        int shown = 0;
        for (String l : lines) {
            if (!connectionLine(l)) continue;
            out.add(mark(l) + clip(l));
            shown++;
        }
        if (shown == 0) out.add("~No connect attempts in the log yet.");
        out.add(".");
        out.add(".LAST 40 LINES OF THE LINK LOG");
        for (int i = Math.max(0, lines.length - 40); i < lines.length; i++) if (!lines[i].trim().isEmpty()) out.add(mark(lines[i]) + clip(lines[i]));
        return out;
    }

    private static String clip(String l) { return l.length() > 110 ? l.substring(0, 110) : l; }

    /** One answer from the scan CSV, as short text; null when there was none. */
    static String shortAnswer(String cell) {
        if (cell == null) return null;
        String c = cell.trim();
        if (c.isEmpty() || c.startsWith("no answer") || c.equals("skipped")) return null;
        boolean retry = c.endsWith("(retry)");
        if (retry) c = c.substring(0, c.length() - 7).trim();
        String[] h = c.split(" ");
        try {
            int n = h.length;
            if (n >= 6 && h[3].equals("7f")) return "refused " + h[5] + (retry ? "*" : "");
            if (n < 7 || !h[3].equals("61")) return c;
            StringBuilder sb = new StringBuilder();
            for (int i = 5; i < n - 1; i++) {                 // data bytes, then the checksum
                if ((i - 5) % 3 == 0 && i > 5) sb.append(" | ");
                else if (i > 5) sb.append(' ');
                sb.append(h[i]);
            }
            return sb.toString() + (retry ? "*" : "");
        } catch (RuntimeException e) {
            return c;
        }
    }

    /**
     * Section 2: the scan. Groups the dash does not read yet first (amber), the ones it knows after (green with the
     * names). Each line: group, then pass 1's slots as kind-a-b triples (the 3 bytes per slot, '|' between slots), and
     * "chg" when pass 2 differed (a value that moves).
     */
    public static List<String> scan(String csv) {
        List<String> out = new ArrayList<>();
        out.add(".VALUES SCAN (group | slot kind a b)");
        if (csv == null || csv.isEmpty()) {
            out.add("~No scan has been run. Menu > Diagnostics > Scan all values (warm, idling, Park).");
            return out;
        }
        String[] rows = csv.split("\n");
        List<String> unknown = new ArrayList<>(), known = new ArrayList<>();
        int answered = 0, refused = 0, silent = 0, total = 0;
        for (int i = 1; i < rows.length; i++) {
            String[] f = rows[i].split(",", -1);
            if (f.length < 3) continue;
            String p1 = shortAnswer(f[2]);
            String p2 = f.length > 3 ? shortAnswer(f[3]) : null;
            if (f[2].equals("skipped")) continue;
            total++;
            if (p1 == null) { if (f[2].trim().startsWith("no answer")) silent++; continue; }
            if (p1.startsWith("refused")) { refused++; continue; }
            answered++;
            String id = f[0].replace("0x", "");
            boolean named = !f[1].trim().isEmpty();
            String line = id + "  " + p1 + (p2 != null && !p2.equals(p1) ? "   chg" : "");
            if (named) known.add("+" + id + " " + f[1].trim() + ": " + p1 + (p2 != null && !p2.equals(p1) ? "  chg" : ""));
            else unknown.add("~" + line);
        }
        out.add((answered > 0 ? "+" : "!") + "Groups asked " + total + ": answered " + answered + ", refused " + refused + ", silent " + silent);
        out.add(".NOT READ BY THE DASH YET (" + unknown.size() + "):");
        out.addAll(unknown);
        out.add(".READ BY THE DASH (" + known.size() + "):");
        out.addAll(known);
        return out;
    }

    /** Section 3: build, time, state and the live values at the moment of the report. */
    public static List<String> notes(List<String> facts, List<String> liveValues) {
        List<String> out = new ArrayList<>();
        out.add(".BUILD, STATE AND LIVE VALUES");
        for (String f : facts) out.add(mark(f) + clip(f));
        out.add(".");
        out.add(".LIVE VALUES NOW");
        if (liveValues.isEmpty()) out.add("~No live values: the engine computer is not answering.");
        for (String v : liveValues) out.add(" " + v);
        return out;
    }

    /** Splits lines into pages of at most {@code perPage}; a heading is never the last line of a page. */
    public static List<List<String>> pages(List<String> lines, int perPage) {
        List<List<String>> out = new ArrayList<>();
        int per = Math.max(4, perPage);
        List<String> cur = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            boolean heading = l.startsWith(".") && l.length() > 1;
            if (cur.size() >= per || (heading && cur.size() >= per - 1)) { out.add(cur); cur = new ArrayList<>(); }
            cur.add(l);
        }
        if (!cur.isEmpty()) out.add(cur);
        if (out.isEmpty()) out.add(new ArrayList<>());
        return out;
    }
}
