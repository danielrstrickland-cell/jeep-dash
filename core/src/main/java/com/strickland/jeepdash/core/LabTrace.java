package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Lab's trace viewer: the last N lines of the link trace ({@link Trace}: "  123.45  61 04 00 02 f4 3e 01  -> 3e 80  (190 ms)"),
 * optionally only one command (the byte after the length, "f4", "14", "26"; "--" for the dash's own notes).
 */
public final class LabTrace {
    private LabTrace() { }

    /** The command a trace line is about: "f4", "26", ..., "60" for dongle set-up, "--" for a note, "" when it cannot be told. */
    public static String command(String line) {
        String[] t = line.trim().split("\\s+");
        if (t.length < 2) return "";
        if (t[1].equals("--")) return "--";
        if (t[1].equals("61") && t.length >= 6 && t[2].equals("04")) return t[5].toLowerCase(Locale.US);
        return t[1].toLowerCase(Locale.US);
    }

    /** The last {@code max} lines, oldest first; with a command ("f4", "0x26", "14"), only that command's lines (the last {@code max} of those). */
    public static List<String> lines(String trace, String cmd, int max) {
        String want = cmd == null ? "" : cmd.trim().toLowerCase(Locale.US).replace("0x", "");
        List<String> out = new ArrayList<>();
        if (trace == null) return out;
        for (String l : trace.split("\n")) {
            if (l.trim().isEmpty()) continue;
            if (want.isEmpty() || command(l).equals(want)) out.add(l);
        }
        return out.subList(Math.max(0, out.size() - Math.max(1, max)), out.size());
    }

    /** "  123.45  TX 61 04 ...\n          RX 3e 80  (190 ms)": the sent frame and the answer on their own lines. */
    public static String pretty(String line) {
        int arrow = line.indexOf("  -> ");
        if (arrow < 0) return line;
        String head = line.substring(0, arrow);
        int sp = head.trim().indexOf("  ");
        String time = sp < 0 ? "" : head.trim().substring(0, sp), tx = sp < 0 ? head.trim() : head.trim().substring(sp).trim();
        return String.format(Locale.US, "%8s  TX %s\n          RX %s", time, tx, line.substring(arrow + 5).trim());
    }
}
