package com.strickland.jeepdash.core;

import java.io.IOException;

/**
 * Which engine computer is on the Jeep's line. The dash was mapped on the Jeep's own 5.9 computer; the spare Ram computer keeps
 * its live values in another table under other ids, so the 5.9's requests would come back as unrelated numbers there (see
 * {@link RamLive} and docs/ram-live.md). It is told from its part number, two bytes of it, read from flash with SCI 26 (a read).
 */
public enum EngineComputer {
    ZJ("Jeep 5.9", "56041519AE"),
    RAM("Ram 5.9", "56040273AG");

    public final String name, part;

    EngineComputer(String name, String part) { this.name = name; this.part = part; }

    /** Settings: tell by itself, or the owner's fixed choice. */
    public enum Choice {
        AUTO, ZJ, RAM;
        public static Choice of(String s) {
            for (Choice c : values()) if (c.name().equalsIgnoreCase(s)) return c;
            return AUTO;
        }
    }

    /** The choices as Settings shows them, in the order of {@link Choice}. */
    public static final String[] PICKS = {"Auto", "Jeep 5.9", "Ram 5.9"};

    public static EngineComputer of(String s) { return "RAM".equalsIgnoreCase(s) ? RAM : ZJ; }

    /** Flash bytes of the part number that differ: {address, value}. The 5.9 has other bytes at the Ram's addresses and the reverse. */
    static final int[][] ZJ_BYTES = {{0x2741, 0x15}, {0x2742, 0x19}}, RAM_BYTES = {{0x1002, 0x02}, {0x1003, 0x73}};

    /** What the flash bytes said: ZJ, RAM, OTHER (answered, but neither part number) or SILENT (a byte was not answered). */
    enum Found { ZJ, RAM, OTHER, SILENT }

    static Found identify(FlashCheck.Reader r) throws IOException {
        Boolean zj = matches(r, ZJ_BYTES);
        if (zj == null) return Found.SILENT;
        if (zj) return Found.ZJ;
        Boolean ram = matches(r, RAM_BYTES);
        return ram == null ? Found.SILENT : ram ? Found.RAM : Found.OTHER;
    }

    private static Boolean matches(FlashCheck.Reader r, int[][] bytes) throws IOException {
        for (int[] b : bytes) {
            int got = -1;
            for (int i = 0; i < FlashCheck.TRIES && got < 0; i++) got = r.read(b[0]);
            if (got < 0) return null;
            if (got != b[1]) return false;
        }
        return true;
    }

    // The computer the link is reading, for labels only (what is sent is decided in PollRunner).
    private static volatile EngineComputer current = ZJ;

    public static EngineComputer current() { return current; }

    private static volatile boolean told;

    static void setCurrent(EngineComputer c) { current = c; told = true; }

    /** For the drive log's last column: the part number's digits, or empty before the computer has been told. */
    static String logPart() { return told ? current.part.substring(0, 8) : ""; }

    /** Test hook: as before any link. */
    static void forget() { current = ZJ; told = false; }

    public static boolean ram() { return current == RAM; }

    /** Why a feature mapped only on the 5.9 does nothing on the Ram computer. */
    public static final String NOT_ON_RAM = "Not available on the Ram computer: this was only worked out for the Jeep 5.9 computer.";
}
