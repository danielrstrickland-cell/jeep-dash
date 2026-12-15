package com.strickland.jeepdash.core;

/**
 * The engine computer's main input word ($110), read with SCI {@code 1a 01} (read only): the reply is
 * {@code 1a 01 <byte>}. The disassembly says the word holds run/crank, park-neutral, brake and A/C request, but it
 * does not say which bit is which; only bit 6 (0x40) is seen in the code, in the guard that stops the idle-set
 * command in park or neutral or with the brake on. So the panel shows eight lamps by bit number, names none of
 * them but bit 6 ("P/N or brake"), and the raw byte goes in the drive log ({@link #RAW}) so the first drive can
 * name the rest (press the brake, switch the A/C, move the shifter, and see which lamp moves).
 */
public final class Switches {
    private Switches() { }

    public static final String PANEL = "switches";
    public static final String RAW = "switch_raw";
    public static final String FRAME = "61 04 00 02 1a 01 01";
    /** Bit 6, the only one the code names: park-neutral / brake logic. */
    public static final int PN_BRAKE_BIT = 6;
    public static final long STALE_MS = 6000;

    /** Takes the reply to {@link #FRAME}; true when it was one. */
    public static boolean apply(byte[] reply, LiveValues v, long now) {
        if (reply == null || reply.length < 3 || (reply[0] & 0xff) != 0x1a || (reply[1] & 0xff) != 0x01) return false;
        v.put(RAW, reply[2] & 0xff, now);
        v.putAnswer(RAW, reply);
        return true;
    }

    /** Lamp label for bit n (7 down to 0): "7", "6 P/N·BRK", ... kept short. */
    public static String label(int bit) { return bit == PN_BRAKE_BIT ? "6 P/N·BRK" : String.valueOf(bit); }

    /** The lamps for a raw byte: bit 7 first. */
    public static PanelData panel(int raw) {
        PanelData d = new PanelData(PanelData.Kind.LAMPS);
        d.labels = new String[8];
        d.lit = new boolean[8];
        for (int i = 0; i < 8; i++) {
            int bit = 7 - i;
            d.labels[i] = label(bit);
            d.lit[i] = (raw & (1 << bit)) != 0;
        }
        d.head = String.format("0x%02X", raw & 0xff);
        return d;
    }
}
