package com.strickland.jeepdash.core;

import java.util.Locale;

/**
 * One thing the Lab screen can read from the engine computer (the Jeep's SCI sources, or the Cayenne's KWP measured-value groups), and the exact read frame for it. Every source maps
 * to a frame {@link Protocols#allowedLab} accepts, and to nothing else: F4 ids 00 to ef, command 14 ids 01 to 69, commands 1A
 * and 22 parameters 01 to 04, a RAM byte ($8000 to $8A4B, SCI 26 bank 0F, docs/sci-decode-3.md section 3) or a flash byte
 * (SCI 26 bank 0 to 3). Reads only; constructing a source outside those ranges throws.
 */
public final class LabSource {
    public enum Kind {
        F4("F4 live id", "f4", 0x00, 0xef), CMD14("Cmd 14 id", "14", 0x01, 0x69), CMD1A("Cmd 1A", "1a", 0x01, 0x04),
        CMD22("Cmd 22", "22", 0x01, 0x04), RAM("RAM $", "ram", Protocols.LAB_RAM_FIRST, Protocols.LAB_RAM_LAST),
        FLASH("Flash 0-3FFFF", "flash", 0, 0x3FFFF),
        /** The Cayenne's measured-value group (KWP2000 service 21): read-only, the same request live data sends. */
        GROUP("KWP group", "g", 0x01, 0xff);
        public final String title, tag;
        public final int first, last;
        Kind(String title, String tag, int first, int last) { this.title = title; this.tag = tag; this.first = first; this.last = last; }
    }

    public final Kind kind;
    public final int addr;

    private LabSource(Kind kind, int addr) {
        if (addr < kind.first || addr > kind.last)
            throw new IllegalArgumentException(String.format(Locale.US, "%s %x is outside %x to %x", kind.tag, addr, kind.first, kind.last));
        this.kind = kind;
        this.addr = addr;
    }

    public static LabSource of(Kind kind, int addr) { return new LabSource(kind, addr); }

    /** Parses "F4:3E", "14:52", "1A:01", "22:02", "RAM:8A4B", "FLASH:03A78" (the form {@link #key} writes); null when it is not one. */
    public static LabSource parse(String key) {
        if (key == null) return null;
        int c = key.indexOf(':');
        if (c < 0) return null;
        String tag = key.substring(0, c).trim().toLowerCase(Locale.US);
        for (Kind k : Kind.values()) {
            if (!k.tag.equals(tag)) continue;
            try {
                return new LabSource(k, Integer.parseInt(key.substring(c + 1).trim().replace("$", "").replace("0x", ""), 16));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        return null;
    }

    /** "F4:3E", "RAM:8A4B": stable text for lists, saved state and CSV. */
    public String key() {
        int w = kind == Kind.FLASH ? 5 : kind == Kind.RAM ? 4 : 2;
        return kind.tag.toUpperCase(Locale.US) + ":" + String.format(Locale.US, "%0" + w + "X", addr);
    }

    /** The read frame, {@code 61 04 00 nn cmd ... 01}. */
    public byte[] frame() {
        switch (kind) {
            case F4: return Protocols.sciRequest(addr);
            case RAM: return new byte[]{0x61, 0x04, 0x00, 0x04, 0x26, 0x0F, (byte) (addr >> 8), (byte) addr, 0x01};
            case FLASH: return FlashCheck.request(addr);
            case GROUP: return KwpBlocks.request(addr);
            default: return new byte[]{0x61, 0x04, 0x00, 0x02, (byte) Integer.parseInt(kind.tag, 16), (byte) addr, 0x01};
        }
    }

    /** F4 reads go at the fast speed like live data; everything else at the slow speed, like the misfire and code reads. */
    public boolean fast() { return kind == Kind.F4; }

    /** The next id or address of the same kind, or null at the end of the range (for the explorer's word view). */
    public LabSource next() { return addr >= kind.last ? null : new LabSource(kind, addr + 1); }

    /** The address a 26 answer must echo (RAM is bank 0F). */
    int memoryAddr() { return kind == Kind.RAM ? 0xF0000 | (addr & 0xFFFF) : addr; }

    @Override public boolean equals(Object o) { return o instanceof LabSource && ((LabSource) o).kind == kind && ((LabSource) o).addr == addr; }
    @Override public int hashCode() { return kind.ordinal() * 0x100000 + addr; }
    @Override public String toString() { return key(); }
}
