package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The Lab tab's readings of a raw answer: the data bytes, and every plausible way to read them (hex, decimal, signed, volts, temperature, words). */
public final class LabDecode {
    private LabDecode() { }

    /**
     * The data bytes of an answer to {@code source}: an F4 answer is {@code <id> <value>}, a 14, 1A or 22 answer echoes its command
     * and parameter, a 26 answer carries the address (three shapes, as {@link FlashCheck#value} accepts). Null when there is no
     * answer or a 26 answer that is not for this address; an answer that does not echo is taken whole.
     */
    public static byte[] data(LabSource s, byte[] reply) {
        if (reply == null || reply.length == 0) return null;
        switch (s.kind) {
            case F4:
                return reply.length >= 2 && (reply[0] & 0xff) == s.addr ? java.util.Arrays.copyOfRange(reply, 1, reply.length) : null;
            case RAM:
            case FLASH: {
                int v = FlashCheck.value(reply, s.memoryAddr());
                return v < 0 ? null : new byte[]{(byte) v};
            }
            default: {
                int cmd = Integer.parseInt(s.kind.tag, 16);
                if (reply.length >= 3 && (reply[0] & 0xff) == cmd && (reply[1] & 0xff) == s.addr) return java.util.Arrays.copyOfRange(reply, 2, reply.length);
                if (reply.length >= 2 && (reply[0] & 0xff) == cmd) return java.util.Arrays.copyOfRange(reply, 1, reply.length);
                return reply;
            }
        }
    }

    /** "3E 1A", the data as hex; empty for none. */
    public static String hex(byte[] data) { return data == null ? "" : Hex.str(data); }

    /** First one or two data bytes as one number for a sparkline: the byte, or the big-endian word. */
    public static double number(byte[] data) {
        if (data == null || data.length == 0) return Double.NaN;
        return data.length == 1 ? data[0] & 0xff : ((data[0] & 0xff) << 8) | (data[1] & 0xff);
    }

    /** Every reading, one per line, "label  value". */
    public static List<String> lines(byte[] data) {
        List<String> out = new ArrayList<>();
        if (data == null || data.length == 0) { out.add("no data"); return out; }
        out.add("raw hex      " + Hex.str(data).toUpperCase(Locale.US));
        for (int i = 0; i < data.length; i++) {
            int a = data[i] & 0xff;
            String n = data.length == 1 ? "" : "[" + (char) ('A' + Math.min(i, 25)) + "] ";
            out.add(String.format(Locale.US, "%sdecimal     %d", n, a));
            out.add(String.format(Locale.US, "%ssigned      %d", n, (byte) a));
            out.add(String.format(Locale.US, "%sbits        %s", n, bits(a)));
            out.add(String.format(Locale.US, "%sx5/255 V    %.3f V", n, a * 5.0 / 255));
            double c = a - 64;
            out.add(String.format(Locale.US, "%sA-64 C->F   %.0f C = %.1f F", n, c, c * 9 / 5 + 32));
        }
        for (int i = 0; i + 1 < data.length; i++) {
            int a = data[i] & 0xff, b = data[i + 1] & 0xff;
            String p = (char) ('A' + i) + "" + (char) ('A' + i + 1);
            out.add(String.format(Locale.US, "%s big-endian %d  (signed %d)  0x%04X", p, a << 8 | b, (short) (a << 8 | b), a << 8 | b));
            out.add(String.format(Locale.US, "%s little-end  %d  (signed %d)  0x%04X", new StringBuilder(p).reverse(), b << 8 | a, (short) (b << 8 | a), b << 8 | a));
            out.add(String.format(Locale.US, "%s x5/65535 V  %.4f V (word)", p, (a << 8 | b) * 5.0 / 65535));
        }
        return out;
    }

    /** "00111110". */
    public static String bits(int a) {
        String s = Integer.toBinaryString(a & 0xff);
        return "00000000".substring(s.length()) + s;
    }
}
