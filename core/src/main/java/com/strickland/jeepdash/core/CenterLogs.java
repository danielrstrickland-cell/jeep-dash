package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The Jeep Center's Logs tab: every file the app writes, told apart by its name, listed newest first. The files themselves
 * are found on the Android side (Downloads/JeepDash and the app's own folders); what a name means, the order, the "not yet
 * sent" list and the text of each line are here.
 */
public final class CenterLogs {
    private CenterLogs() { }

    public enum Kind {
        DRIVE("Drive log"), CAPTURE("Capture (mark / engine stopped)"), STALL("Stall watch"), MISFIRE("Misfire capture"),
        ENGINE_TEST("Engine test"), ENGINE_TOOL("Engine tool"), BACKUP_CHECK("Backup check"), DIAG_REC("Diag REC"),
        LINK("Link log"), TRACE("Trace"), CRASH("Crash report"), PERF("Performance"), BENCH("Benchmark"), GRAPHICS("Graphics"),
        PROBE("Probe"), SCAN("Scan"), VALUE_SCAN("Value scan"), POWER("Power run"), BRAKE("Brake test"), TRAIL("Trail log"),
        TUNE("Tune log"), MAINTENANCE("Maintenance log"), BUNDLE("Debug bundle"), LAB("Lab export"), OTHER("Other");
        public final String label;
        Kind(String label) { this.label = label; }
    }

    public static final class Entry {
        public final String name, where;      // where: an opaque handle the Android side opens (a content address or a path)
        public final long size, timeMs;
        public final Kind kind;
        public Entry(String name, String where, long size, long timeMs) {
            this.name = name; this.where = where; this.size = size; this.timeMs = timeMs; this.kind = classify(name);
        }
    }

    /** The name without a leading vehicle tag ("Jeep ", "Cayenne ", "Silverado "), lower case. */
    static String bare(String name) {
        String n = name == null ? "" : name;
        for (Vehicle v : Vehicle.values()) if (n.startsWith(LogNames.tag(v))) { n = n.substring(LogNames.tag(v).length()); break; }
        return n.toLowerCase(Locale.US);
    }

    public static Kind classify(String name) {
        String n = bare(name);
        if (n.startsWith("jeepdash-debug")) return Kind.BUNDLE;
        if (n.startsWith("jeepdash-link-log")) return Kind.LINK;
        if (n.startsWith("jeepdash-trace")) return Kind.TRACE;
        if (n.startsWith("jeepdash-crash") || n.startsWith("exit-") || n.startsWith("crash")) return Kind.CRASH;
        if (n.startsWith("jeepdash-perf")) return Kind.PERF;
        if (n.startsWith("jeepdash-bench")) return Kind.BENCH;
        if (n.startsWith("jeepdash-graphics")) return Kind.GRAPHICS;
        if (n.startsWith("jeepdash-maintenance")) return Kind.MAINTENANCE;
        if (n.startsWith("diag-")) return Kind.DIAG_REC;
        if (n.startsWith("lab-") || n.startsWith("trans-sniff-") || n.startsWith("sniff-")) return Kind.LAB;
        if (n.startsWith("engine-test-")) return Kind.ENGINE_TEST;
        if (n.startsWith("engine-tool-")) return Kind.ENGINE_TOOL;
        if (n.startsWith("backup-check-")) return Kind.BACKUP_CHECK;
        if (n.startsWith("value-scan-")) return Kind.VALUE_SCAN;
        if (n.startsWith("power-run-")) return Kind.POWER;
        if (n.startsWith("brake-test-")) return Kind.BRAKE;
        if (n.startsWith("trail-") || n.endsWith(".gpx")) return Kind.TRAIL;
        if (n.startsWith("probe-") || n.startsWith("listen-") || n.contains("silverado-probe") || n.startsWith("jeepdash-probe")) return Kind.PROBE;
        if (n.startsWith("gm-scan-") || n.startsWith("truck-test-") || n.startsWith("jeepdash-scan")) return Kind.SCAN;
        if (n.contains("stallwatch")) return Kind.STALL;
        if (n.contains("misfire")) return Kind.MISFIRE;
        if (n.startsWith("misfire-")) return Kind.MISFIRE;
        if (n.contains(", mark.csv") || n.contains(", end ")) return Kind.CAPTURE;
        if (n.startsWith("drive-") || n.endsWith("drive.csv")) return Kind.DRIVE;
        if (n.startsWith("tune") || n.contains("tune-")) return Kind.TUNE;
        return Kind.OTHER;
    }

    /** Newest first; the same time sorts by name so the order never jumps. */
    public static List<Entry> sorted(List<Entry> in) {
        List<Entry> out = new ArrayList<>(in);
        Collections.sort(out, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) {
                int c = Long.compare(b.timeMs, a.timeMs);
                return c != 0 ? c : a.name.compareTo(b.name);
            }
        });
        return out;
    }

    /** Only this kind (null = all), newest first. */
    public static List<Entry> only(List<Entry> in, Kind k) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : sorted(in)) if (k == null || e.kind == k) out.add(e);
        return out;
    }

    /** The ones whose names are not in {@code sent}, leaving out the file still being written. */
    public static List<Entry> unsent(List<Entry> in, Set<String> sent, String openName) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : sorted(in)) if (!sent.contains(e.name) && !e.name.equals(openName)) out.add(e);
        return out;
    }

    /** "42 KB", "1.3 MB", "812 B". */
    public static String sizeText(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return Math.max(1, Math.round(bytes / 1024.0)) + " KB";
        return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    /** One list line: "Diag REC  42 KB  Tue Dec 15 9.30am  Jeep diag-20261215-093000.csv". */
    public static String line(Entry e, java.util.TimeZone tz) {
        return String.format(Locale.US, "%-24s %8s  %s   %s", e.kind.label, sizeText(e.size), LogNames.when(e.timeMs, tz), e.name);
    }

    /** How many of each kind, for the tab's summary line ("12 drive logs, 3 captures ..."); kinds with none are left out. */
    public static String summary(List<Entry> in) {
        int[] n = new int[Kind.values().length];
        for (Entry e : in) n[e.kind.ordinal()]++;
        StringBuilder sb = new StringBuilder();
        for (Kind k : Kind.values()) if (n[k.ordinal()] > 0) sb.append(sb.length() > 0 ? ", " : "").append(n[k.ordinal()]).append(' ').append(k.label.toLowerCase(Locale.US));
        return sb.length() == 0 ? "no logs yet" : sb.toString();
    }
}
