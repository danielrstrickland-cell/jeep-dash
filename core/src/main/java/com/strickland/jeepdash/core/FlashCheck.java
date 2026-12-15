package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * "Check computer matches backup" (Jeep only, engine off, reads only). Reads a handful of fixed bytes of the engine
 * computer's flash with SCI command 26 ({@code 26 <bank> <hi> <lo>}, one byte back; the same read Jeep Tune's backup read
 * uses, docs/sci-decode-3.md section 3) and compares each with the value in the owner's backup image. Only these few address
 * and value pairs are kept here ({@link #TABLE}); the backup image itself is never in the app or the repository. A
 * mismatch means the computer's calibration is not the one that was backed up (a reflash, or a different computer).
 * It is the gate a future write tool must pass first.
 */
public final class FlashCheck {
    private FlashCheck() { }

    /** One byte to check: where it is in the flash (0 to 0x3FFFF), the stock value, and what it is. */
    public static final class Item {
        public final int addr, value;
        public final String what;
        Item(int addr, int value, String what) { this.addr = addr; this.value = value; this.what = what; }
        public int bank() { return addr >> 16; }
        public String addrText() { return String.format(Locale.US, "%05X", addr); }
    }

    /**
     * Address and stock value pairs taken from the owner's stock image (JTEC 56041519AE): the rev limit word, the
     * checksum byte, the adaptive-cell breakpoints (docs/sci-decode-3.md section 4), two cylinder-config cals, and
     * three plain bytes spread over flash banks 0 to 2 so a different file shows up even where no cal is named.
     */
    public static final List<Item> TABLE;
    static {
        List<Item> t = new ArrayList<>();
        t.add(new Item(0x3A78, 0xA5, "rev limit word, high byte"));
        t.add(new Item(0x3A79, 0xA0, "rev limit word, low byte"));
        t.add(new Item(0x2742, 0x19, "checksum byte"));
        t.add(new Item(0x366E, 0x57, "MAP breakpoint 1"));
        t.add(new Item(0x366F, 0x74, "MAP breakpoint 2"));
        t.add(new Item(0x3670, 0x91, "MAP breakpoint 3"));
        t.add(new Item(0x3671, 0xAF, "MAP breakpoint 4"));
        t.add(new Item(0x3672, 0xCC, "MAP breakpoint 5"));
        t.add(new Item(0x3673, 0x04, "MAP hysteresis"));
        t.add(new Item(0x3674, 0x2A, "rpm breakpoint 1"));
        t.add(new Item(0x3675, 0x38, "rpm breakpoint 2"));
        t.add(new Item(0x3676, 0x02, "rpm hysteresis"));
        t.add(new Item(0x2707, 0x08, "cylinder config cal"));
        t.add(new Item(0x270A, 0xC5, "sensor gating cal"));
        t.add(new Item(0x01200, 0x50, "flash bank 0 sample"));
        t.add(new Item(0x15A31, 0xE9, "flash bank 1 sample"));
        t.add(new Item(0x29C47, 0x08, "flash bank 2 sample"));
        TABLE = java.util.Collections.unmodifiableList(t);
    }

    /** What the engine computer must be doing before the check: engine not turning, battery good (Jeep Tune's gate). */
    public static final double MIN_VOLTS = 12.0;
    /** A run stops after this many reads in a row got no answer. */
    public static final int MAX_SILENT = 5;
    /** Each byte is asked up to this many times before it counts as unanswered. */
    public static final int TRIES = 2;

    /** Reads one byte of flash: the byte, or -1 for no (usable) answer. */
    public interface Reader { int read(int addr) throws IOException; }

    public enum Outcome { MATCH, MISMATCH, INCOMPLETE, ENGINE_RUNNING, LOW_BATTERY, NOT_ANSWERING }

    /** One address's result: got is -1 when it never answered. */
    public static final class Line {
        public final Item item;
        public final int got;
        Line(Item item, int got) { this.item = item; this.got = got; }
        public boolean answered() { return got >= 0; }
        public boolean matches() { return got == item.value; }
        public String text() {
            String head = String.format(Locale.US, "%s  %s", item.addrText(), item.what);
            if (!answered()) return head + ": no answer";
            return matches() ? String.format(Locale.US, "%s: %02X matches", head, got)
                    : String.format(Locale.US, "%s: read %02X, backup has %02X  MISMATCH", head, got, item.value);
        }
    }

    public static final class Result {
        public final Outcome outcome;
        public final List<Line> lines;
        public final double volts;
        Result(Outcome outcome, List<Line> lines, double volts) { this.outcome = outcome; this.lines = lines; this.volts = volts; }

        public int matched() { int n = 0; for (Line l : lines) if (l.answered() && l.matches()) n++; return n; }
        public int mismatched() { int n = 0; for (Line l : lines) if (l.answered() && !l.matches()) n++; return n; }

        public String summary() {
            switch (outcome) {
                case ENGINE_RUNNING: return "Not run: the engine is turning. Turn the engine off (key on) and try again.";
                case LOW_BATTERY: return String.format(Locale.US, "Not run: battery %.1f V is under %.1f V.", volts, MIN_VOLTS);
                case NOT_ANSWERING: return "Not run: the engine computer did not answer. Turn the key on.";
                case MATCH: return "All " + lines.size() + " bytes match the backup: this is the calibration that was backed up.";
                case MISMATCH: return mismatched() + " of " + lines.size() + " bytes DIFFER from the backup: the computer's calibration is not the backed-up one.";
                default: return "Stopped early: " + matched() + " matched, " + mismatched() + " differ, "
                        + (lines.size() - matched() - mismatched()) + " got no answer.";
            }
        }

        /** The report as text for the dialog and the saved file (first line is the vehicle comment). */
        public String report() {
            StringBuilder sb = new StringBuilder(LogNames.commentLine(Vehicle.JEEP));
            sb.append("# check computer matches backup (flash bytes by SCI 26, reads only)\n");
            sb.append(summary()).append('\n');
            for (Line l : lines) sb.append(l.text()).append('\n');
            return sb.toString();
        }
    }

    /** The gate's result when the first checks fail (no flash byte is read). */
    public static Result refused(Outcome why, double volts) { return new Result(why, new ArrayList<Line>(), volts); }

    /** Runs the whole table through the reader. */
    public static Result run(Reader r, double volts) throws IOException {
        List<Line> lines = new ArrayList<>();
        int silent = 0;
        boolean stopped = false;
        for (Item it : TABLE) {
            int got = -1;
            if (!stopped) {
                for (int i = 0; i < TRIES && got < 0; i++) got = r.read(it.addr);
                silent = got < 0 ? silent + 1 : 0;
                if (silent >= MAX_SILENT) stopped = true;
            }
            lines.add(new Line(it, got));
        }
        Result tmp = new Result(Outcome.MATCH, lines, volts);
        int ans = tmp.matched() + tmp.mismatched();
        Outcome o = ans < lines.size() ? Outcome.INCOMPLETE : tmp.mismatched() > 0 ? Outcome.MISMATCH : Outcome.MATCH;
        return new Result(o, lines, volts);
    }

    // ---------------- the request and its answer ----------------

    /** The frame {@code 61 04 00 04 26 <bank> <hi> <lo> 01} for a flash address 0 to 0x3FFFF (banks 0 to 3 only). */
    public static byte[] request(int addr) {
        if (addr < 0 || addr > 0x3FFFF) throw new IllegalArgumentException("not a flash address: " + addr);
        return new byte[]{0x61, 0x04, 0x00, 0x04, 0x26, (byte) (addr >> 16), (byte) (addr >> 8), (byte) addr, 0x01};
    }

    /**
     * The byte in the engine computer's answer, or -1. Three answer shapes are accepted as Jeep Tune's read does:
     * A: {@code <bank> <hi> <lo> <value>} after a 26 echo (5 bytes), B: 4 bytes {@code <bank> <hi> <lo> <value>}, and C
     * (seen on the real car): 5 bytes {@code hi hi lo lo value}. The address bytes in the answer must match the one asked.
     */
    public static int value(byte[] d, int addr) {
        if (d == null) return -1;
        int bank = (addr >> 16) & 0xff, hi = (addr >> 8) & 0xff, lo = addr & 0xff;
        if (d.length == 5 && (d[0] & 0xff) == hi && (d[1] & 0xff) == hi && (d[2] & 0xff) == lo && (d[3] & 0xff) == lo) return d[4] & 0xff;
        if (d.length == 5 && (d[1] & 0xff) == bank && (d[2] & 0xff) == hi && (d[3] & 0xff) == lo) return d[4] & 0xff;
        if (d.length == 4 && (d[0] & 0xff) == bank && (d[1] & 0xff) == hi && (d[2] & 0xff) == lo) return d[3] & 0xff;
        return -1;
    }
}
