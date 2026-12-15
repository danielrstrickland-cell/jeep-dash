package com.strickland.jeepdash.core;

/**
 * Per-cylinder misfire counts, read from the engine computer's own misfire table (JTEC SCI commands 2e and 2f, both
 * read only; see docs/sci-decode-2.md). {@code 2f <cyl>} answers {@code 2f <cyl> <nibble>}: the nibble's top bit
 * (0x08) says the cylinder's figure is valid and the low three bits are the count. {@code 2e} answers
 * {@code 2e <count>}: how many cylinders have an active misfire. The decode of the nibble follows the disassembly
 * (handler 0xE100) but has not been seen on the truck yet, so every raw reply is kept in the trace and in the
 * drive log ({@link #RAW}) to be checked on the first drive. A reply that does not fit gives no reading.
 */
public final class Misfire {
    private Misfire() { }

    public static final int CYLINDERS = 8;
    /** misfire_1 .. misfire_8: the computer's count for each cylinder. */
    public static final String[] IDS = new String[CYLINDERS];
    static {
        for (int i = 0; i < CYLINDERS; i++) IDS[i] = "misfire_" + (i + 1);
    }
    /** The worst cylinder, as the panel's text ("Cyl 1: 5"), and its count as the number. */
    public static final String WORST = "misfire_worst";
    /** All eight cylinders as one strip of bars. */
    public static final String STRIP = "misfire_strip";
    /** 2e: how many cylinders have an active misfire. */
    public static final String CYLS = "misfire_cyls";
    /** The raw replies for the drive log: nibble of cylinder n in hex digit n-1, a cylinder not read counts 0. */
    public static final String RAW = "misfire_raw";

    /** How long a count stays on screen without a fresh read (a full sweep takes under 12 s). */
    public static final long STALE_MS = 30_000;

    /** 2e, the count of misfiring cylinders. */
    public static final String FRAME_COUNT = "61 04 00 01 2e 01";

    /** 2f for cylinder 1..8. */
    public static String frame(int cyl) {
        if (cyl < 1 || cyl > CYLINDERS) throw new IllegalArgumentException("cylinder " + cyl);
        return String.format("61 04 00 02 2f %02x 01", cyl);
    }

    /** Every frame this module may send, in the order they are read. */
    public static java.util.List<String> frames() {
        java.util.List<String> l = new java.util.ArrayList<>();
        l.add(FRAME_COUNT);
        for (int i = 1; i <= CYLINDERS; i++) l.add(frame(i));
        return l;
    }

    /** True for a value this module owns. */
    public static boolean owns(String id) {
        if (id.equals(WORST) || id.equals(STRIP) || id.equals(CYLS) || id.equals(RAW)) return true;
        for (String s : IDS) if (s.equals(id)) return true;
        return false;
    }

    /** The count in a valid nibble (top bit set), else null. */
    public static Integer count(int nibble) {
        if (nibble < 0 || nibble > 0x0f || (nibble & 0x08) == 0) return null;
        return nibble & 0x07;
    }

    /**
     * Takes one reply to one of this module's frames and puts what it says into the readings. Returns true when the
     * reply was for that frame and made sense. {@code reply} is the data the dongle returned (no frame, no sum).
     */
    public static boolean apply(String frame, byte[] reply, LiveValues v, long now) {
        if (reply == null) return false;
        if (frame.equals(FRAME_COUNT)) {
            if (reply.length < 2 || (reply[0] & 0xff) != 0x2e) return false;
            int n = reply[1] & 0xff;
            if (n > CYLINDERS) return false;
            v.put(CYLS, n, now);
            v.putAnswer(CYLS, reply);
            return true;
        }
        for (int cyl = 1; cyl <= CYLINDERS; cyl++) {
            if (!frame.equals(frame(cyl))) continue;
            if (reply.length < 3 || (reply[0] & 0xff) != 0x2f || (reply[1] & 0xff) != cyl) return false;
            int raw = reply[2] & 0xff;
            Double old = v.get(RAW, now);
            long packed = old == null ? 0 : old.longValue();
            packed &= ~(0xfL << (4 * (cyl - 1)));
            packed |= ((long) (raw & 0x0f)) << (4 * (cyl - 1));
            v.put(RAW, packed, now);
            v.putAnswer(IDS[cyl - 1], reply);
            Integer c = count(raw);
            if (c == null) v.remove(IDS[cyl - 1]);
            else v.put(IDS[cyl - 1], c, now);
            return true;
        }
        return false;
    }

    /** The worst cylinder (lowest number on a tie) and its count, or null when no cylinder has a reading. */
    public static int[] worst(LiveValues v, long now) {
        int[] best = null;
        for (int i = 0; i < CYLINDERS; i++) {
            Double d = v.get(IDS[i], now);
            if (d == null) continue;
            if (best == null || d > best[1]) best = new int[]{i + 1, (int) Math.round(d)};
        }
        return best;
    }

    /** How many cylinders have a reading now. */
    public static int read(LiveValues v, long now) {
        int n = 0;
        for (String id : IDS) if (v.get(id, now) != null) n++;
        return n;
    }
}
