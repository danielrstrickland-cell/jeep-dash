package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The 2003 Silverado's engine computer speaks SAE J1850 VPW (10.4 kbit/s on the OBD-II connector, pin 2). This
 * class builds and checks the vehicle messages only; how the XTOOL dongle is put onto the VPW line is not known
 * yet and has to come from a capture of the GearWrench app on the truck ({@link #SETUP}, empty on purpose).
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
 * {@code 61 04 <length16> <message> 01}. That shape is an ASSUMPTION until the Silverado capture shows it.
 */
public final class SilveradoProtocol {
    private SilveradoProtocol() { }

    /** Request header: priority/type 68, all engine computers 6A, tester F1. */
    public static final int[] REQUEST_HEADER = {0x68, 0x6a, 0xf1};
    /** Reply header from the engine computer: 48, tester's functional address 6B, engine computer 10. */
    public static final int[] REPLY_HEADER = {0x48, 0x6b, 0x10};

    public static final int MODE_CURRENT_DATA = 0x01, MODE_READ_CODES = 0x03, MODE_CLEAR_CODES = 0x04;
    /** Positive reply: the request's mode plus 0x40. */
    public static final int REPLY_OFFSET = 0x40;

    /**
     * GM enhanced reads ("mode 22"): one place for the byte layout, because the PIDs and their scalings come from
     * forum posts and the layout itself has to be confirmed on the truck. Request {@code 68 6A F1 22 <hi> <lo> crc},
     * reply {@code 48 6B 10 62 <hi> <lo> A [B] crc}. NOT sent by the dash and NOT on the read-only list
     * ({@link Protocols#allowed}) until the owner has confirmed them.
     */
    public static final int ENHANCED_MODE = 0x22, ENHANCED_PID_BYTES = 2;

    /** Fill from GearWrench capture on the Silverado: the dongle commands that put it on the J1850 VPW line. */
    public static final String[] SETUP = {};

    /** What the link shows while {@link #SETUP} is empty. */
    public static final String WAITING_STATUS = "Silverado link: waiting for the dongle capture";

    /** False until the owner's capture has filled {@link #SETUP}: the link code does not try to connect before. */
    public static boolean linkReady() { return SETUP.length > 0; }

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

    /** Mode 04: clear the stored codes. Only ever sent from the Codes screen, after confirmation and engine speed 0. */
    public static byte[] clearCodes() { return message(MODE_CLEAR_CODES); }

    /** GM enhanced read request, for when the PIDs are confirmed (see {@link #ENHANCED_MODE}); not sent today. */
    public static byte[] enhancedRead(int pid) {
        if (pid < 0 || pid > 0xffff) throw new IllegalArgumentException("not a two-byte PID: " + pid);
        return message(ENHANCED_MODE, pid >> 8, pid & 0xff);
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
