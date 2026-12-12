package com.strickland.jeepdash.core;

import java.util.List;

/**
 * The Silverado's stored trouble codes (J1979 mode 03). A code is kept as its two bytes, 0x0300 for P0300, and is
 * written the way scan tools write it, the same as {@link KwpCodes#label}. Names are only the standard SAE
 * misfire codes; any other code is looked up by its number.
 */
public final class SilveradoCodes {
    private SilveradoCodes() { }

    private static final String VEHICLE = "2003 Chevrolet Silverado 1500 4.3L";

    public static String label(int code) { return KwpCodes.label(code); }

    /** The code's name where it is a standard misfire code, otherwise a hint. */
    public static String text(int code) {
        int c = code & 0xffff;
        if (c == 0x0300) return "Random / multiple cylinder misfire detected";
        if (c >= 0x0301 && c <= 0x0306) return "Cylinder " + (c - 0x0300) + " misfire detected";
        return "Tap to look it up";
    }

    /** Words to search the web with for one code. */
    public static String searchQuery(int code) {
        String name = text(code);
        return label(code) + ("Tap to look it up".equals(name) ? "" : " " + name) + " " + VEHICLE;
    }

    /** The list as the Codes screen shows it: one line per code, or a sentence when there is nothing to list. */
    public static String listing(List<Integer> codes) {
        if (codes == null && !SilveradoProtocol.linkReady())
            return SilveradoProtocol.WAITING_STATUS + ". The codes cannot be read until the dongle's setup is captured.";
        if (codes == null || codes.isEmpty()) return SciCodes.listing(codes);
        StringBuilder sb = new StringBuilder();
        for (int code : codes) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(label(code)).append("  ").append(text(code));
        }
        return sb.toString();
    }
}
