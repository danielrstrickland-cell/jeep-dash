package com.strickland.jeepdash.core;

import java.util.List;

/**
 * The Silverado's trouble codes: stored (J1979 mode 03) and, when none are stored or the read failed, the pending ones (mode 07),
 * which the list marks with {@link #PENDING}. A code is kept as its two bytes, 0x0300 for P0300, and is
 * written the way scan tools write it, the same as {@link KwpCodes#label}. Names come from {@link ObdCodeNames}
 * (SAE generic codes and a few GM-only ones); any other code is looked up by its number.
 */
public final class SilveradoCodes {
    private SilveradoCodes() { }

    private static final String VEHICLE = "2003 Chevrolet Silverado 1500 4.3L";

    /** Flag added to a code in the list when it came from the pending read (mode 07); the code itself is the low 16 bits. */
    public static final int PENDING = 0x10000;

    public static boolean isPending(int code) { return (code & PENDING) != 0; }

    /** The list read from the truck: the stored codes, else (none stored, or that read failed) the pending ones flagged {@link #PENDING}. */
    public static List<Integer> combine(List<Integer> stored, List<Integer> pending) {
        if (stored != null && !stored.isEmpty()) return stored;
        if (pending == null || pending.isEmpty()) return stored;       // null when the stored read failed too, else empty
        List<Integer> out = new java.util.ArrayList<>();
        for (int c : pending) out.add(c | PENDING);
        return out;
    }

    public static String label(int code) { return KwpCodes.label(code & 0xffff); }

    /** The code's short name where {@link ObdCodeNames} has one, otherwise "Tap to look it up". */
    public static String text(int code) {
        return ObdCodeNames.text(code & 0xffff);
    }

    /** Words to search the web with for one code. */
    public static String searchQuery(int code) {
        String name = text(code);
        return label(code) + (ObdCodeNames.UNKNOWN.equals(name) ? "" : " " + name) + " " + VEHICLE;
    }

    /** The list as the Codes screen shows it: one line per code, or a sentence when there is nothing to list. */
    public static String listing(List<Integer> codes) {
        if (codes == null)
            return "The truck did not answer. Turn the key on. If no truck link is set up yet, run Diagnostics \u203a Find truck link first.";
        if (codes == null || codes.isEmpty()) return SciCodes.listing(codes);
        StringBuilder sb = new StringBuilder();
        for (int code : codes) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(label(code)).append(isPending(code) ? " (pending)" : "").append("  ").append(text(code));
        }
        return sb.toString();
    }
}
