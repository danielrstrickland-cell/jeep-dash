package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Stored and pending trouble codes on the Ram computer (56040273AG), reads only. Traced in its program and run in an emulator
 * (docs/ram-codes.md); not tried on a live one yet.
 *
 * <p>The 5.9's list command ({@code 10}) always answers "10 fd fe 0b" there, codes or not, so it must never be read as "no codes".
 * Its own list command ({@code 32}) is not used: it also makes the computer write the codes to its permanent memory. Instead the
 * eight list bytes are read one by one with SCI 26, which changes nothing, and the pending codes with {@code 33}.
 *
 * <p>In the dash's lists a stored code is {@link #STORED} plus the Ram's fault number, a pending one {@link #PENDING} plus the P
 * number's four digits, so neither can be taken for a 5.9 code (the two computers give some numbers different meanings).
 */
public final class RamCodes {
    private RamCodes() { }

    static final int STORED = 0x10000, PENDING = 0x20000;

    /** The list of the last eight stored faults, newest first, and the map with one bit for every stored fault. */
    static final int LIST = 0xF8B9A, LIST_N = 8, BITS = 0xF8B5A, BITS_N = 32;

    /** Asks for the pending codes. Answer: 33, two bytes for each code (its P number), fe fe, checksum. */
    static final String READ_PENDING = "61 04 00 01 33 01";

    private static final Map<Integer, String> P = new HashMap<>(), NAMES = new HashMap<>(), BY_P = new HashMap<>();
    static {
        for (String row : RamCodeNames.ROWS) {
            String[] f = row.split("\\|", -1);
            int id = Integer.parseInt(f[0], 16), p = Integer.parseInt(f[1], 16);
            P.put(id, "P" + f[1]);
            if (f[2].isEmpty()) continue;
            NAMES.put(id, f[2]);
            String other = BY_P.get(p);
            BY_P.put(p, other == null ? f[2] : other + ", or: " + f[2]);         // P1740 only: two tests share it
        }
    }

    /** True for a code of the Ram computer in one of the dash's lists. */
    public static boolean is(int code) { return (code & (STORED | PENDING)) != 0; }

    /** True when the fault was seen but its code has not set yet (most need a second trip). */
    public static boolean pending(int code) { return (code & PENDING) != 0; }

    /** How many codes of a list are stored, leaving out the Ram's pending ones. Only for the Jeep's lists. */
    public static int storedCount(List<Integer> codes) {
        int n = 0;
        for (int c : codes) if (!pending(c)) n++;
        return n;
    }

    static SciCodes.Code describe(int code) {
        if (pending(code)) {
            String name = BY_P.get(code & 0xffff);
            return new SciCodes.Code(code, String.format(Locale.US, "P%04X", code & 0xffff), name != null ? name : "Meaning not confirmed");
        }
        int id = code & 0xff;
        String p = P.get(id), name = NAMES.get(id);
        return new SciCodes.Code(code, p, name != null ? name
                : p != null ? String.format(Locale.US, "Meaning not confirmed (Ram fault number %02X)", id) : "Meaning not known");
    }

    // ---------------- what a code means for this Jeep ----------------

    private static final java.util.Set<String> GOVERNOR = set("P1756", "P1757", "P1762", "P1763", "P1764"),
            LIMP = set("P0748", "P0753", "P0743", "P1765"),
            LEAK = set("P1495", "P1494", "P0442", "P0455", "P0456", "P1486"),
            FRONT_HEAT = set("P0031", "P0032"), REAR_HEAT = set("P0037", "P0038"),
            INJECTOR = set("P0201", "P0202", "P0203", "P0204", "P0205", "P0206", "P0207", "P0208");

    private static java.util.Set<String> set(String... s) { return new java.util.HashSet<>(java.util.Arrays.asList(s)); }

    /** True for the codes with which the computer gives up normal control of the transmission. */
    public static boolean trans(int code) {
        String p = is(code) ? describe(code).pcode : null;
        return p != null && (GOVERNOR.contains(p) || LIMP.contains(p));
    }

    /** True for a code this Jeep probably sets only because it lacks a part, or a wire, that the Ram had. */
    public static boolean likely(int code) {
        String p = is(code) ? describe(code).pcode : null;
        return p != null && (LEAK.contains(p) || FRONT_HEAT.contains(p) || REAR_HEAT.contains(p) || p.equals("P1687") || p.equals("P1596"));
    }

    /** What the Ram computer does with this fault, or why it is likely in this Jeep; empty when there is nothing to add. */
    public static String note(int code) {
        String p = is(code) ? describe(code).pcode : null;
        if (p == null) return "";
        if (GOVERNOR.contains(p)) return "Transmission: with this fault the computer stops adjusting governor pressure and holds the solenoid at a fixed setting. End the drive and check it before going on.";
        if (LIMP.contains(p)) return "Transmission: with this fault the computer turns the transmission relay off, so there is no overdrive or lockup (limp mode). End the drive and check it before going on.";
        if (LEAK.contains(p)) return "Likely in this Jeep: the Ram checks its fuel vapor system with a leak pump, and the Jeep's own computer has that test turned off. It does not change how the engine runs.";
        if (FRONT_HEAT.contains(p)) return "Likely if the front O2 heater is not wired to the Ram computer's heater pin. Not harmless: the computer stops using the O2 sensor and wipes its learned fuel trims.";
        if (REAR_HEAT.contains(p)) return "Likely if the rear O2 heater is not wired to the Ram computer's heater pin.";
        if (INJECTOR.contains(p)) return "With this fault the computer stops using the O2 sensor and wipes its learned fuel trims.";
        if (p.equals("P1687")) return "Likely in this Jeep if its gauges do not send the messages the Ram computer waits for. It lights no lamp and does not change how the engine runs.";
        if (p.equals("P1596")) return "Likely in this Jeep: its cruise buttons use other voltages than the Ram's. Only cruise control is affected.";
        return "";
    }

    static String searchQuery(int code) {
        SciCodes.Code c = describe(code);
        String name = pending(code) ? BY_P.get(code & 0xffff) : NAMES.get(code & 0xff);
        return (c.pcode != null ? c.pcode : String.format(Locale.US, "Chrysler engine computer fault code %02X hex", code & 0xff))
                + (name != null ? " " + name : "") + " 2001 Dodge Ram 2500 5.9 gas";
    }

    // ---------------- reading ----------------

    /** The read of one byte of the lists above; nothing else of the computer's memory. */
    static byte[] request(int addr) {
        return new byte[]{0x61, 0x04, 0x00, 0x04, 0x26, (byte) (addr >> 16), (byte) (addr >> 8), (byte) addr, 0x01};
    }

    /** Exactly the 40 byte reads of the two lists and the pending request. Kept apart from live data's list. */
    static boolean allowed(byte[] inner) {
        if (inner == null) return false;
        String s = Hex.str(inner);
        if (s.equals(READ_PENDING)) return true;
        if (inner.length != 9) return false;
        int addr = (inner[5] & 0xff) << 16 | (inner[6] & 0xff) << 8 | (inner[7] & 0xff);
        return s.equals(Hex.str(request(addr))) && (addr >= LIST && addr < LIST + LIST_N || addr >= BITS && addr < BITS + BITS_N);
    }

    /** A read's answer: codes is null when the stored list did not come back whole; note says what else is missing, or is empty. */
    static final class Read {
        final List<Integer> codes;
        final String note;
        Read(List<Integer> codes, String note) { this.codes = codes; this.note = note; }
    }

    interface Asker { byte[] ask(byte[] frame) throws IOException; }

    /** Reads the stored list (all of it or nothing), the full map when the list is full, then the pending codes. */
    static Read read(Asker a) throws IOException {
        LinkedHashSet<Integer> ids = list(a);
        if (ids == null) return new Read(null, "");
        StringBuilder note = new StringBuilder();
        if (ids.size() >= LIST_N) {                                     // the list holds eight; the map holds every one
            List<Integer> more = new ArrayList<>();
            for (int i = 0; i < BITS_N && more != null; i++) {
                int b = value(a, BITS + i);
                if (b < 0) more = null;
                else for (int k = 0; k < 8; k++) if ((b >> k & 1) != 0) more.add(i * 8 + k);
            }
            if (more != null) ids.addAll(more);
            else note.append("More than these eight may be stored; the rest did not come back. Read again.");
        }
        List<Integer> out = new ArrayList<>();
        for (int id : ids) out.add(STORED | id);
        List<Integer> waiting = null;
        for (int i = 0; i < FlashCheck.TRIES && waiting == null; i++) waiting = parsePending(a.ask(Hex.bytes(READ_PENDING)));
        if (waiting != null) for (int p : waiting) out.add(PENDING | p);
        else note.append(note.length() > 0 ? " " : "").append("Pending codes did not come back. Read again.");
        return new Read(out, note.toString());
    }

    /** The stored fault numbers, newest first; null when a byte did not come back or the list kept changing. */
    private static LinkedHashSet<Integer> list(Asker a) throws IOException {
        for (int pass = 0; pass < 2; pass++) {
            LinkedHashSet<Integer> ids = new LinkedHashSet<>();
            int first = -1;
            for (int i = 0; i < LIST_N; i++) {
                int b = value(a, LIST + i);
                if (b < 0) return null;
                if (i == 0) first = b;
                if (b != 0) ids.add(b);
            }
            int again = value(a, LIST);                                  // a code set meanwhile moves the list along
            if (again < 0) return null;
            if (again == first) return ids;
        }
        return null;
    }

    private static int value(Asker a, int addr) throws IOException {
        int got = -1;
        for (int i = 0; i < FlashCheck.TRIES && got < 0; i++) got = FlashCheck.value(a.ask(request(addr)), addr);
        return got;
    }

    /** The P numbers in an answer to {@link #READ_PENDING}; null when it is not a sound list. */
    static List<Integer> parsePending(byte[] r) {
        if (r == null || r.length < 4 || r.length % 2 != 0 || (r[0] & 0xff) != 0x33) return null;
        int last = r.length - 1, sum = 0;
        for (int i = 0; i < last; i++) sum += r[i] & 0xff;
        if ((sum & 0xff) != (r[last] & 0xff) || (r[last - 1] & 0xff) != 0xfe || (r[last - 2] & 0xff) != 0xfe) return null;
        LinkedHashSet<Integer> out = new LinkedHashSet<>();
        for (int i = 1; i < last - 2; i += 2) out.add((r[i] & 0xff) << 8 | (r[i + 1] & 0xff));
        return new ArrayList<>(out);
    }
}
