package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The 2003 Silverado's engine computer speaks SAE J1850 VPW (10.4 kbit/s on the OBD-II connector, pin 2). This
 * class builds and checks the vehicle messages only; how the XTOOL dongle is put onto the VPW line is not known,
 * so {@link SilveradoProbe} finds the line code read-only and it is saved ({@link #LINK_PREF}).
 *
 * Message layout (J1979 over VPW, three header bytes, data, one CRC byte):
 * <pre>
 *   request  68 6A F1 | mode | data...   | crc      (priority/type 68, target 6A = all engine computers, tester F1)
 *   reply    48 6B 10 | mode+40 | data... | crc     (48, 6B = to the tester's functional address, 10 = engine computer)
 * </pre>
 * The CRC is the SAE J1850 CRC-8: polynomial 0x1D, start value 0xFF, result inverted, over every byte before it.
 * {@code 68 6A F1 01 00} (supported PIDs 01-20) has CRC 0x17, the byte the GearWrench app's first VPW try carried
 * on the Jeep (docs/protocol-notes.md).
 *
 * The dongle's frame around a message is assumed to be the one the Jeep's generic line uses in the captures,
 * {@code 61 04 <length16> <message> 01}. That shape is an ASSUMPTION (the probe tests it: a hit proves it).
 */
public final class SilveradoProtocol {
    private SilveradoProtocol() { }

    /** Request header: priority/type 68, all engine computers 6A, tester F1. */
    public static final int[] REQUEST_HEADER = {0x68, 0x6a, 0xf1};
    /** Reply header from the engine computer: 48, tester's functional address 6B, engine computer 10. */
    public static final int[] REPLY_HEADER = {0x48, 0x6b, 0x10};

    public static final int MODE_CURRENT_DATA = 0x01, MODE_READ_CODES = 0x03, MODE_CLEAR_CODES = 0x04, MODE_PENDING_CODES = 0x07;
    /** Positive reply: the request's mode plus 0x40. */
    public static final int REPLY_OFFSET = 0x40;

    /**
     * GM enhanced reads ("mode 22"): one place for the byte layout, because the PIDs and their scalings come from
     * parameter files. The live dash sends only the confirmed ones, in GM's form: physical header, trailing rate byte
     * {@code 6C 10 F1 22 <hi> <lo> 01 crc}, wrapped {@code 61 04 00 08 ... 01}; the truck answers
     * {@code 6C F1 10 62 <hi> <lo> data.. crc} ({@link #enhancedReplyData}). See {@link Protocols#allowed}.
     */
    public static final int ENHANCED_MODE = 0x22, ENHANCED_PID_BYTES = 2;

    /**
     * No GearWrench capture of the truck exists, so the dongle's J1850 VPW line code is found by {@link SilveradoProbe}
     * and saved in this preference (as {@link Link#toPref}). The link starts only when it is saved.
     */
    public static final String LINK_PREF = "silverado_link";

    /** The dongle's 10400 baud frame (as the Cayenne's line setup sends it), the second of the two ways the probe tries. */
    public static final String BAUD_FRAME = "60 02 00 00 28 a0 00 08";

    /** Dongle command that turns its keep-alive off (nothing else is ever sent to leave the line). */
    public static final String LEAVE_FRAME = "60 06 00";

    /** Dongle information replies the probe logs first (captured earlier, known safe). */
    public static final String[] INFO_FRAMES = {"60 c9", "60 c0", "60 c1", "60 cb"};   // never 60 c8: it puts the dongle in its boot loader (vehiclebench xtool-a30m notes)

    /**
     * Dongle command that reads the voltage at the OBD socket (the Full truck test's one extra dongle frame). The answer
     * is two bytes, big-endian, 1 mV per bit (vehiclebench xtool-a30m notes). Read-only.
     */
    public static final String BATTERY_FRAME = "60 20";

    /** What the link shows while no setting is saved. */
    public static final String WAITING_STATUS = "Silverado link: run Diagnostics \u203a Find truck link";

    /** False until the probe has found and saved a setting: the link code does not try to connect before. */
    public static boolean linkReady(String savedPref) { return Link.parse(savedPref) != null; }

    /**
     * Line codes the probe may try: only 03 and 04, which XTOOL's own app lists as "SAE J1850 VPW and PWM"
     * (vehiclebench, docs/sources/xtool-a30m.md, from CProtocol::Pack). No blind sweep: other codes include DoIP
     * (1a, 1b, 1c, 23), which may drive the DoIP activation pin to battery voltage, and BMW lines (15-17).
     */
    public static boolean isCandidateCode(int code) {
        return code == 0x03 || code == 0x04;
    }

    public static List<Integer> candidateCodes() {
        List<Integer> out = new ArrayList<>();
        for (int c = 0; c <= 0x3f; c++) if (isCandidateCode(c)) out.add(c);
        return out;
    }

    /** The dongle's line-select frame: 60 05 xx 01. */
    public static String lineFrame(int code) { return String.format(Locale.US, "60 05 %02x 01", code); }

    /** A saved setting: the line code and whether the baud frame follows it (variant B). */
    public static final class Link {
        public final int code;
        public final boolean baud;

        public Link(int code, boolean baud) {
            if (!isCandidateCode(code)) throw new IllegalArgumentException("not a candidate line code: " + code);
            this.code = code;
            this.baud = baud;
        }

        public char variant() { return baud ? 'B' : 'A'; }

        /** "12B": two hex digits and the variant. */
        public String toPref() { return String.format(Locale.US, "%02x%c", code, variant()); }

        /** Null for anything that is not a saved setting. */
        public static Link parse(String pref) {
            if (pref == null || pref.length() != 3) return null;
            try {
                int code = Integer.parseInt(pref.substring(0, 2), 16);
                char v = Character.toUpperCase(pref.charAt(2));
                if ((v != 'A' && v != 'B') || !isCandidateCode(code)) return null;
                return new Link(code, v == 'B');
            } catch (NumberFormatException e) {
                return null;
            }
        }

        /** The dongle frames that put it on the line, in order (before the first request). */
        public List<String> setupFrames() {
            List<String> f = new ArrayList<>();
            f.add(LEAVE_FRAME);
            f.add(lineFrame(code));
            if (baud) f.add(BAUD_FRAME);
            return f;
        }

        @Override public boolean equals(Object o) { return o instanceof Link && ((Link) o).code == code && ((Link) o).baud == baud; }
        @Override public int hashCode() { return code * 2 + (baud ? 1 : 0); }
        @Override public String toString() { return "0x" + String.format(Locale.US, "%02x", code) + " (" + variant() + ")"; }
    }

    /** Data bytes of a mode 01 PID by the standard (J1979); -1 where not listed here. */
    public static int pidLength(int pid) {
        if (pid == 0x03 || pid == 0x0c || pid == 0x10 || pid == 0x1f || pid == 0x21 || pid == 0x22 || pid == 0x23
                || pid == 0x31 || pid == 0x32 || (pid >= 0x14 && pid <= 0x1b) || (pid >= 0x3c && pid <= 0x3f)
                || pid == 0x42 || pid == 0x43 || pid == 0x44) return 2;
        if (pid == 0x00 || pid == 0x20 || pid == 0x40 || pid == 0x41 || (pid >= 0x24 && pid <= 0x2b)
                || (pid >= 0x34 && pid <= 0x3b)) return 4;
        if (pid == 0x01 || pid == 0x02) return 4;
        if ((pid >= 0x04 && pid <= 0x0b) || (pid >= 0x0d && pid <= 0x13) || (pid >= 0x1c && pid <= 0x1e)
                || (pid >= 0x2c && pid <= 0x30) || pid == 0x33 || (pid >= 0x45 && pid <= 0x4e)) return 1;
        return -1;
    }

    /**
     * The data bytes of a mode 01 answer for this PID, found flexibly: the reply may or may not carry the
     * {@code 48 6b 10} header and the CRC, so this looks for {@code 41 <pid>} and takes the PID's standard number of
     * bytes after it (anything after those is the CRC or padding). Null when it is not there or is cut short.
     */
    public static byte[] pidData(byte[] reply, int pid) {
        if (reply == null) return null;
        int n = pidLength(pid);
        for (int i = 0; i + 1 < reply.length; i++) {
            if ((reply[i] & 0xff) != MODE_CURRENT_DATA + REPLY_OFFSET || (reply[i + 1] & 0xff) != pid) continue;
            int from = i + 2;
            int len = n;
            if (len < 0) {                     // unknown PID: whatever is left, less a sound CRC
                len = reply.length - from;
                if (i == 3 && headerIs(reply, REPLY_HEADER) && crcOk(reply)) len--;
            }
            if (len <= 0 || reply.length - from < len) continue;
            byte[] d = new byte[len];
            System.arraycopy(reply, from, d, 0, len);
            return d;
        }
        return null;
    }

    /** The PIDs a supported-PIDs bitmap lists: bit 31 of the four bytes is base + 1, bit 0 is base + 32. */
    public static List<Integer> pidList(int base, byte[] bitmap) {
        List<Integer> out = new ArrayList<>();
        if (bitmap == null || bitmap.length < 4) return out;
        for (int i = 0; i < 32; i++) if ((bitmap[i / 8] & (0x80 >> (i % 8))) != 0) out.add(base + i + 1);
        return out;
    }

    /** "01 03 04 05 0c 0d" for the log. */
    public static String pidListText(List<Integer> pids) {
        StringBuilder sb = new StringBuilder();
        for (int p : pids) sb.append(sb.length() == 0 ? "" : " ").append(String.format(Locale.US, "%02x", p));
        return sb.length() == 0 ? "(none)" : sb.toString();
    }

    /**
     * The stored codes from one mode 03 answer, found flexibly (header and CRC optional): the bytes after 43 as
     * two-byte codes, 00 00 padding dropped. Null when there is no 43 answer; empty when there are no codes.
     */
    public static List<Integer> codesIn(byte[] reply) { return codesIn(reply, MODE_READ_CODES); }

    /** The same for mode 07 (pending codes, reply 47). */
    public static List<Integer> pendingCodesIn(byte[] reply) { return codesIn(reply, MODE_PENDING_CODES); }

    private static List<Integer> codesIn(byte[] reply, int mode) {
        if (reply == null || reply.length == 0) return null;
        int at = -1;
        boolean header = headerIs(reply, REPLY_HEADER);
        if (header && reply.length > 3 && (reply[3] & 0xff) == mode + REPLY_OFFSET) at = 4;
        else if ((reply[0] & 0xff) == mode + REPLY_OFFSET) at = 1;
        if (at < 0) return null;
        int end = reply.length;
        if (header && crcOk(reply)) end--;
        else if ((end - at) % 2 != 0) end--;                    // an odd byte left over is a CRC
        List<Integer> codes = new ArrayList<>();
        for (int i = at; i + 1 < end; i += 2) {
            int code = ((reply[i] & 0xff) << 8) | (reply[i + 1] & 0xff);
            if (code != 0) codes.add(code);
        }
        return codes;
    }

    /** True when the answer is the positive reply to mode 04 (44, with or without header and CRC). */
    public static boolean clearedIn(byte[] reply) {
        if (reply == null || reply.length == 0) return false;
        if (headerIs(reply, REPLY_HEADER)) return reply.length > 3 && (reply[3] & 0xff) == MODE_CLEAR_CODES + REPLY_OFFSET;
        return (reply[0] & 0xff) == MODE_CLEAR_CODES + REPLY_OFFSET;
    }

    /** True when the answer is a refusal of the mode 04 (7f 04 ..). */
    public static boolean refusedIn(byte[] reply) {
        if (reply == null) return false;
        for (int i = 0; i + 1 < reply.length; i++) if ((reply[i] & 0xff) == 0x7f && (reply[i + 1] & 0xff) == MODE_CLEAR_CODES) return true;
        return false;
    }

    /** SAE J1850 CRC-8 (poly 0x1D, init 0xFF, final XOR 0xFF) over data[0..len). */
    public static int crc(byte[] data, int len) {
        int crc = 0xff;
        for (int i = 0; i < len; i++) {
            crc ^= data[i] & 0xff;
            for (int bit = 0; bit < 8; bit++) crc = (crc & 0x80) != 0 ? ((crc << 1) ^ 0x1d) & 0xff : (crc << 1) & 0xff;
        }
        return crc ^ 0xff;
    }

    /** A request message: header, mode, data bytes, CRC. */
    public static byte[] message(int mode, int... data) {
        byte[] m = new byte[REQUEST_HEADER.length + 1 + data.length + 1];
        for (int i = 0; i < REQUEST_HEADER.length; i++) m[i] = (byte) REQUEST_HEADER[i];
        m[3] = (byte) mode;
        for (int i = 0; i < data.length; i++) m[4 + i] = (byte) data[i];
        m[m.length - 1] = (byte) crc(m, m.length - 1);
        return m;
    }

    /** Mode 01 request for one PID (supported-PID masks, live data). */
    public static byte[] currentData(int pid) { return message(MODE_CURRENT_DATA, pid); }

    /** Mode 03: the stored trouble codes. */
    public static byte[] readCodes() { return message(MODE_READ_CODES); }

    /** Mode 07: the pending codes (seen on the last drive cycle, not yet stored). A read; only the Full truck test sends it. */
    public static byte[] readPending() { return message(MODE_PENDING_CODES); }

    /** Mode 04: clear the stored codes. Only ever sent from the Codes screen, after confirmation and engine speed 0. */
    public static byte[] clearCodes() { return message(MODE_CLEAR_CODES); }

    /** GM enhanced read request, functional header, no rate byte (the form the truck refused with 7F .. 12). */
    public static byte[] enhancedRead(int pid) {
        if (pid < 0 || pid > 0xffff) throw new IllegalArgumentException("not a two-byte PID: " + pid);
        return message(ENHANCED_MODE, pid >> 8, pid & 0xff);
    }

    /** Physical request header for GM mode 22 reads: priority/type 6C, engine computer 10, tester F1. */
    public static final int[] PHYSICAL_HEADER = {0x6c, 0x10, 0xf1};

    /** A GM enhanced read with the given three-byte header (physical 6C 10 F1 or functional 68 6A F1) and its CRC. */
    public static byte[] enhancedRead(int[] header, int pid) { return enhancedRead(header, pid, false); }

    /**
     * The same, optionally with GM's trailing "data rate" byte 01 ({@code 22 hh ll 01}). The truck refused every
     * two-byte request with 7F 22 .. 12 (wrong format) in the 2026-12-11 scan; GM's own tools send the rate byte
     * (gmtnation "VPW bus scantool accessible vehicle data" thread), so the scan tries it first.
     */
    public static byte[] enhancedRead(int[] header, int pid, boolean rate) {
        if (pid < 0 || pid > 0xffff) throw new IllegalArgumentException("not a two-byte PID: " + pid);
        int n = rate ? 8 : 7;
        byte[] m = new byte[n];
        for (int i = 0; i < 3; i++) m[i] = (byte) header[i];
        m[3] = (byte) ENHANCED_MODE;
        m[4] = (byte) (pid >> 8);
        m[5] = (byte) pid;
        if (rate) m[6] = 0x01;
        m[n - 1] = (byte) crc(m, n - 1);
        return m;
    }

    /** The dongle's frame around a message (assumed shape, see the class comment). */
    public static byte[] wrap(byte[] message) {
        byte[] f = new byte[4 + message.length + 1];
        f[0] = 0x61;
        f[1] = 0x04;
        f[2] = (byte) (message.length >> 8);
        f[3] = (byte) message.length;
        System.arraycopy(message, 0, f, 4, message.length);
        f[f.length - 1] = 0x01;
        return f;
    }

    private static boolean headerIs(byte[] m, int[] header) {
        if (m == null || m.length < header.length) return false;
        for (int i = 0; i < header.length; i++) if ((m[i] & 0xff) != header[i]) return false;
        return true;
    }

    private static boolean crcOk(byte[] m) { return m.length >= 5 && (m[m.length - 1] & 0xff) == crc(m, m.length - 1); }

    /**
     * True for exactly the two reads the dash may send to the Silverado: mode 01 with one PID, and mode 03, each
     * with its header and a correct CRC. Mode 04 and mode 22 are not reads.
     */
    public static boolean isRead(byte[] m) {
        if (!headerIs(m, REQUEST_HEADER) || !crcOk(m)) return false;
        int mode = m[3] & 0xff;
        return mode == MODE_CURRENT_DATA && m.length == 6 || mode == MODE_READ_CODES && m.length == 5;
    }

    /** Reply header of a GM mode 22 answer: priority/type 6C, to the tester F1, from the engine computer 10. */
    public static final int[] ENHANCED_REPLY_HEADER = {0x6c, 0xf1, 0x10};

    /**
     * The data bytes of a sound GM mode 22 answer {@code 6C F1 10 62 hh ll data.. crc} to a read of {@code pid}: header,
     * positive reply byte, the echoed PID, a correct CRC. Null otherwise (another PID's answer, a refusal, a bad CRC).
     */
    public static byte[] enhancedReplyData(byte[] reply, int pid) {
        if (!headerIs(reply, ENHANCED_REPLY_HEADER) || !crcOk(reply) || reply.length < 7 || (reply[3] & 0xff) != ENHANCED_MODE + REPLY_OFFSET
                || (reply[4] & 0xff) != pid >> 8 || (reply[5] & 0xff) != (pid & 0xff)) return null;
        byte[] d = new byte[reply.length - 7];
        System.arraycopy(reply, 6, d, 0, d.length);
        return d;
    }

    /**
     * True for the live dash's one kind of mode 22 read: the wrapped rate-byte form {@code 61 04 00 08 6c 10 f1 22 hh ll 01
     * crc 01} with a correct CRC and a PID of a confirmed GM reading ({@link SilveradoCatalog#isGmPid}).
     */
    public static boolean isGmLiveRead(byte[] inner) {
        if (inner == null || inner.length != 13 || inner[0] != 0x61 || inner[1] != 0x04 || inner[2] != 0x00 || inner[3] != 0x08
                || inner[12] != 0x01) return false;
        byte[] m = java.util.Arrays.copyOfRange(inner, 4, 12);
        if (!headerIs(m, PHYSICAL_HEADER) || (m[3] & 0xff) != ENHANCED_MODE || m[6] != 0x01 || !crcOk(m)) return false;
        return SilveradoCatalog.isGmPid(((m[4] & 0xff) << 8) | (m[5] & 0xff));
    }

    /**
     * True when {@code reply} is the engine computer's answer to {@code request} (the message, or the wrapped frame): the
     * reply header {@code 48 6B 10} (or {@code 6C F1 10} for mode 22) with the request's mode + 0x40 or a refusal 0x7F, or the
     * same without header (the flexible decoders accept those). Anything else is another module's frame the dongle handed back
     * (Class 2 broadcasts such as {@code 88 25 29 07 00 97}, {@code 08 ff 60 03 73}, {@code 88 4b 10 11 22 ab}), which is not an answer.
     * A null reply is "no reply", not this.
     */
    public static boolean isExpectedReply(byte[] request, byte[] reply) {
        if (request == null || reply == null || reply.length == 0) return false;
        int at = request.length > 4 && request[0] == 0x61 && request[1] == 0x04 ? 4 : 0;
        if (request.length < at + 4) return false;
        int mode = request[at + 3] & 0xff;
        int ok = mode + REPLY_OFFSET;
        if (reply.length >= 4 && (headerIs(reply, REPLY_HEADER) || headerIs(reply, ENHANCED_REPLY_HEADER))) {
            int m = reply[3] & 0xff;
            return m == ok || m == 0x7f;
        }
        int first = reply[0] & 0xff;
        return first == ok || first == 0x7f;
    }

    /** True only for the mode 04 clear-codes message with a correct CRC. */
    public static boolean isClear(byte[] m) {
        return headerIs(m, REQUEST_HEADER) && crcOk(m) && m.length == 5 && (m[3] & 0xff) == MODE_CLEAR_CODES;
    }

    /** A sound reply to the given mode: reply header, mode + 0x40, correct CRC; its data bytes, else null. */
    public static byte[] replyData(byte[] reply, int mode) {
        if (!headerIs(reply, REPLY_HEADER) || !crcOk(reply) || (reply[3] & 0xff) != mode + REPLY_OFFSET) return null;
        byte[] d = new byte[reply.length - 5];
        System.arraycopy(reply, 4, d, 0, d.length);
        return d;
    }

    /**
     * The stored codes in the mode 03 replies, one reply per engine computer message (up to three codes each, as
     * two bytes apiece, padded with 00 00); each code is kept as its two bytes (0x0300 for P0300). Null when any
     * reply is not sound. An empty list means no codes.
     */
    public static List<Integer> parseCodes(List<byte[]> replies) {
        if (replies == null) return null;
        List<Integer> codes = new ArrayList<>();
        for (byte[] r : replies) {
            byte[] d = replyData(r, MODE_READ_CODES);
            if (d == null || d.length % 2 != 0) return null;
            for (int i = 0; i < d.length; i += 2) {
                int code = ((d[i] & 0xff) << 8) | (d[i + 1] & 0xff);
                if (code != 0) codes.add(code);
            }
        }
        return codes;
    }

    /** True when the reply is the engine computer's positive answer to the mode 04 clear. */
    public static boolean cleared(byte[] reply) {
        byte[] d = replyData(reply, MODE_CLEAR_CODES);
        return d != null && d.length == 0;
    }

    /** "68 6a f1 01 00 17" for the link log. */
    public static String hex(byte[] m) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < m.length; i++) sb.append(i == 0 ? "" : " ").append(String.format(Locale.US, "%02x", m[i] & 0xff));
        return sb.toString();
    }
}
