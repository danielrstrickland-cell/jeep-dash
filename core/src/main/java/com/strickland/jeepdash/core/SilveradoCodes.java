package com.strickland.jeepdash.core;

import java.util.List;

/**
 * The Silverado's stored trouble codes (J1979 mode 03). A code is kept as its two bytes, 0x0300 for P0300, and is
 * written the way scan tools write it, the same as {@link KwpCodes#label}. Names come from {@link ObdCodeNames}
 * (SAE generic codes and a few GM-only ones); any other code is looked up by its number.
 */
public final class SilveradoCodes {
    private SilveradoCodes() { }

    private static final String VEHICLE = "2003 Chevrolet Silverado 1500 4.3L";

    public static String label(int code) { return KwpCodes.label(code); }

    /** The code's short name where {@link ObdCodeNames} has one, otherwise "Tap to look it up". */
    public static String text(int code) {
        return ObdCodeNames.text(code);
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
            sb.append(label(code)).append("  ").append(text(code));
        }
        return sb.toString();
    }
}
