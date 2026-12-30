package com.strickland.jeepdash.core;

/**
 * Dongle setup sequences and read requests, exactly as captured from the GearWrench app
 * (docs/protocol-notes.md). Read-only, with one exception the owner asked for on 2026-11-22: clearing the
 * Jeep's stored codes ({@link #allowedWrite}). Nothing here runs a test or changes how the engine runs.
 */
public final class Protocols {
    private Protocols() { }

    /** Generic OBD2 (ISO 9141-2): line setup before the 5-baud wake-up. */
    public static final String[] GENERIC_SETUP_PRE = {
            "60 05 02 01", "60 01 09 c5 92", "60 03 00 50 03 e8 00 37 00 05", "61 06 01"};

    /** The GearWrench app waits this long between the line setup and the wake-up. */
    public static final long GENERIC_PRE_WAIT_MS = 5000;

    /** 5-baud wake-up to address 0x33; the dongle answers with a type-02 reply carrying keywords 08 08. */
    public static final String GENERIC_INIT = "61 05 1e 33 02 02 01 e0 00 00 00 05";

    /** First request after the wake-up (supported PIDs); an answer here means the generic line is up. */
    public static final String GENERIC_FIRST_QUERY = "61 04 00 06 68 6a f1 01 00 c4 ff";

    /** Then: keep-alive message every 600 ms, keep-alive on, reply filter for the engine computer (48 6b d1). */
    public static final String[] GENERIC_SETUP_POST = {
            "60 04 00 06 68 6a f1 01 00 c4 02 58 01", "60 06 ff", "61 06 02 00 03 48 6b d1 00 00"};

    /** Turns the dongle's generic keep-alive off. Left on, it talks over the Jeep's own line. */
    public static final String STOP_KEEPALIVE = "60 06 00";

    /** What the GearWrench app sends when it leaves generic live data. */
    public static final String[] GENERIC_LEAVE = {"60 06 00", "60 0c 13 88 ff ff ff ff", "60 06 00"};

    /** The dongle's timing for the Jeep line as the GearWrench app sets it (part of the line setup). */
    public static final String SCI_TIMING = "60 03 00 78 07 d0 00 14 00 05";
    /**
     * Experimental fast refresh: the same timing with the first figure cut from 120 ms to 30 ms. In the
     * captures every Jeep-line answer comes back about 180 ms after the request although the bytes take
     * 2 ms on the wire, which fits the dongle waiting out 120 ms of silence before it calls the answer
     * complete. The GearWrench app never sends this value, so the runner watches for misreads and goes
     * back to the captured one on its own. It only changes how the dongle listens; nothing goes to the Jeep.
     */
    public static final String SCI_TIMING_FAST = "60 03 00 1e 07 d0 00 14 00 05";

    /** Chrysler SCI (7812.5 baud) setup. */
    public static final String[] SCI_SETUP = {
            "60 05 19 01", "60 01 49 c4 21", "60 02 00 00 1e 84 00 08", SCI_TIMING,
            "61 04 00 01 10 01"};
    /** Sent before every SCI read: switches the dongle to 62500 baud. */
    public static final String SCI_FAST = "60 02 00 00 f4 24 00 08 ff";

    /**
     * Back to 7812.5 baud. The GearWrench app sends this between fast reads and slow-speed requests; the
     * trailing ff makes the dongle take the engine computer out of its fast mode too.
     */
    public static final String SCI_SLOW = "60 02 00 00 1e 84 00 08 ff";

    /**
     * Porsche Cayenne (KWP2000 on the K-line, 10400 baud), as captured from the GearWrench app: line setup,
     * the 5-baud wake-up of the engine computer (address 01, answers with keywords ef 8f), then the dongle's
     * own "still here" message every 500 ms so the computer keeps the session open.
     */
    public static final String[] KWP_SETUP_PRE = {
            "60 05 01 01", "60 01 09 c5 02", "60 02 00 00 28 b0 00 08", "60 03 00 64 01 f4 00 37 00 05",
            "60 03 03 e8 03 e8 00 37 00 05"};
    public static final String KWP_INIT = "61 05 1e 01 02 02 00 41 00 00 00 05";
    public static final String[] KWP_SETUP_POST = {
            "60 04 00 05 81 10 f1 3e c0 01 f4 01", "60 06 ff", "60 03 00 32 01 f4 00 37 00 05"};

    /**
     * The Jeep line's extra read-only requests (docs/sci-decode-2.md, sci-decode-3.md): {@code 2e} (count of misfiring
     * cylinders), {@code 2f 01} to {@code 2f 08} (one cylinder's misfire nibble), {@code 1a 01} (the main input word) and
     * {@code 14 53}, {@code 14 54} (governor pressure target, actual), {@code 14 25} (transmission temperature). Exactly these thirteen frames
     * and nothing else of the family: never 24, 28, 29 or 2c (they write or unlock writes), no other 2f or 1a parameter,
     * and no other 14 id. They are sent at the slow speed, like the code reads.
     */
    public static final java.util.Set<String> EXTRA_READS;
    static {
        java.util.Set<String> s = new java.util.LinkedHashSet<>(Misfire.frames());
        s.add(Switches.FRAME);
        s.addAll(GovPressure.frames());
        s.add(TransLog.FRAME_TEMP);
        EXTRA_READS = java.util.Collections.unmodifiableSet(s);
    }

    /**
     * The flash spot-check's read ({@link FlashCheck}): exactly {@code 61 04 00 04 26 <bank> <hi> <lo> 01} with bank 0 to 3
     * (the 256 KB of flash; bank 0F, the RAM peek, is not allowed). Read-only, the shape Jeep Tune's backup read sends.
     * Kept apart from {@link #allowed} so live data can never send it; only the engine-off check and the two-byte part number
     * check ({@link EngineComputer}) ask this.
     */
    public static boolean allowedFlashRead(byte[] inner) {
        return inner != null && !EngineTools.forbidden(inner) && inner.length == 9 && inner[0] == 0x61 && inner[1] == 0x04 && inner[2] == 0x00 && inner[3] == 0x04
                && inner[4] == 0x26 && (inner[5] & 0xff) <= 3 && inner[8] == 0x01;
    }

    /** The RAM the Lab tab may peek at: SCI 26 bank 0F is clamped by the engine computer to $8000 to $8A4B (docs/sci-decode-3.md section 3). */
    public static final int LAB_RAM_FIRST = 0x8000, LAB_RAM_LAST = 0x8A4B;

    /**
     * What the Jeep Center's Lab tab ({@link LabSource}) may send as a read, exactly and nothing else: {@code 61 04 00 02 f4 <id> 01}
     * with id 00 to ef (never f0 to ff, which switch tables in the fast mode), {@code 14 <id>} with id 01 to 69, {@code 1a} and
     * {@code 22} with parameter 01 to 04, and {@code 61 04 00 04 26 <bank> <hi> <lo> 01} with bank 0 to 3 (flash) or bank 0F with
     * an address from $8000 to $8A4B (RAM). Every other command is refused: 13, 17, 18, 19, 21, 23, 24, 25, 27, 28, 29, 2c and the
     * rest. Kept apart from {@link #allowed}: live data can never send these frames; the Lab asks this list (and only the
     * speed changes {@code allowed} already lists go out with them).
     */
    public static boolean allowedLab(byte[] inner) {
        if (inner == null || EngineTools.forbidden(inner) || inner.length < 7) return false;
        if ((inner[0] & 0xff) != 0x61 || (inner[1] & 0xff) != 0x04 || inner[2] != 0 || inner[inner.length - 1] != 0x01) return false;
        int n = inner[3] & 0xff, cmd = inner[4] & 0xff;
        if (inner.length != 4 + n + 1) return false;
        if (n == 2) {
            int id = inner[5] & 0xff;
            switch (cmd) {
                case 0xf4: return id <= LAST_F4_ID;
                case 0x14: return id >= 0x01 && id <= 0x69;
                case 0x1a:
                case 0x22: return id >= 0x01 && id <= 0x04;
                default: return false;
            }
        }
        if (n == 4 && cmd == 0x26) {
            int bank = inner[5] & 0xff, addr = ((inner[6] & 0xff) << 8) | (inner[7] & 0xff);
            return bank <= 3 || (bank == 0x0f && addr >= LAB_RAM_FIRST && addr <= LAB_RAM_LAST);
        }
        return false;
    }

    private static final java.util.Set<String> FIXED = new java.util.HashSet<>();
    static {
        String[][] groups = {GENERIC_SETUP_PRE, {GENERIC_INIT, GENERIC_FIRST_QUERY}, GENERIC_SETUP_POST,
                {STOP_KEEPALIVE, SCI_FAST, SCI_SLOW, SCI_TIMING_FAST}, GENERIC_LEAVE, SCI_SETUP,
                KWP_SETUP_PRE, {KWP_INIT}, KWP_SETUP_POST, {KwpCodes.READ},
                {SilveradoProtocol.BATTERY_FRAME}};      // the dongle's own OBD-socket voltage read (Silverado's volts tile)
        for (String[] g : groups) for (String c : g) FIXED.add(c);
    }

    /**
     * The read-only list. True only for the captured line-setup commands above, a generic "show current
     * data" request (mode 01, ISO sum or the Silverado's J1850 CRC), the Silverado's mode 03 "read codes" (CRC), a
     * Jeep-line read of the F4 live-data table and a Porsche "read measured values" request (service 21) to the
     * engine computer, and the Silverado's confirmed GM enhanced reads: exactly the wrapped rate-byte mode 22 read
     * {@code 61 04 00 08 6c 10 f1 22 hh ll 01 crc 01} with a valid CRC and a PID of {@link SilveradoCatalog#isGmPid}
     * (nothing else of mode 22: no other PID, no functional header, no read without the rate byte). A Jeep-line read may only ask ids 00 to ef
     * ({@link #LAST_F4_ID}). Nothing that clears codes, runs a test or writes
     * anything can pass, whatever the rest of the app asks for; clearing codes has its own list below.
     */
    public static boolean allowed(byte[] inner) {
        if (inner == null || inner.length < 2 || EngineTools.forbidden(inner)) return false;
        if (FIXED.contains(Hex.str(inner))) return true;
        if (EXTRA_READS.contains(Hex.str(inner))) return true;
        if (silveradoLineSetup(inner)) return true;
        if ((inner[0] & 0xff) != 0x61 || (inner[1] & 0xff) != 0x04 || inner.length < 7) return false;
        int n = ((inner[2] & 0xff) << 8) | (inner[3] & 0xff);
        if (inner.length != 4 + n + 1 || inner[inner.length - 1] != 0x01) return false;
        if (SilveradoProtocol.isGmLiveRead(inner)) return true;   // confirmed GM mode 22 read, rate byte form, physical header
        if ((n == 5 || n == 6) && (inner[4] & 0xff) == 0x68 && (inner[5] & 0xff) == 0x6a && (inner[6] & 0xff) == 0xf1
                && (inner[7] & 0xff) == 0x03) {                // Silverado (J1850 VPW) mode 03, with its CRC
            return SilveradoProtocol.isRead(java.util.Arrays.copyOfRange(inner, 4, 4 + n));
        }
        if (n == 6 && (inner[4] & 0xff) == 0x82) {      // 82 10 f1 21 <group> <sum>
            return (inner[5] & 0xff) == 0x10 && (inner[6] & 0xff) == 0xf1 && (inner[7] & 0xff) == 0x21
                    && (inner[9] & 0xff) == ((0x82 + 0x10 + 0xf1 + 0x21 + (inner[8] & 0xff)) & 0xff);
        }
        if (n == 6) {                                   // 68 6a f1 01 <pid> <sum or, on the Silverado's VPW line, CRC>
            if ((inner[4] & 0xff) != 0x68 || (inner[5] & 0xff) != 0x6a || (inner[6] & 0xff) != 0xf1
                    || (inner[7] & 0xff) != 0x01) return false;
            return (inner[9] & 0xff) == ((0x68 + 0x6a + 0xf1 + 0x01 + (inner[8] & 0xff)) & 0xff)
                    || SilveradoProtocol.isRead(java.util.Arrays.copyOfRange(inner, 4, 10));
        }
        if ((n == 2 || n == 3) && (inner[4] & 0xff) == RamLive.PAGE) {           // the Ram computer's live page: only the ids mapped there
            for (int i = 5; i < 4 + n; i++) if (!RamLive.listed(inner[i] & 0xff)) return false;
            return true;
        }
        if ((n != 2 && n != 3) || (inner[4] & 0xff) != 0xf4) return false;     // f4 <id> [<id>]
        for (int i = 5; i < 4 + n; i++) if ((inner[i] & 0xff) > LAST_F4_ID) return false;
        return true;
    }

    /**
     * The Silverado link's own setup frames: {@code 60 05 xx 01} with xx from the probe's candidate list and the
     * 10400 baud frame (see {@link SilveradoProbe}); {@code 60 06 00} is already in {@link #FIXED}.
     */
    static boolean silveradoLineSetup(byte[] inner) {
        if (inner.length == 4 && inner[0] == 0x60 && inner[1] == 0x05 && inner[3] == 0x01)
            return SilveradoProtocol.isCandidateCode(inner[2] & 0xff);
        return Hex.str(inner).equals(SilveradoProtocol.BAUD_FRAME);
    }

    /**
     * The Silverado's mode 07 (pending codes) read, exactly {@code 61 04 00 05 68 6a f1 07 b9 01}: a read, sent by the Codes
     * screen after mode 03 found nothing. Not part of {@link #allowed}, so live data cannot send it.
     */
    public static boolean allowedPending(byte[] inner) {
        return inner != null && Hex.str(inner).equals(PENDING_FRAME);
    }

    private static final String PENDING_FRAME = Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.readPending()));

    private static final java.util.Set<String> PROBE = new java.util.HashSet<>();
    static {
        PROBE.add(SilveradoProtocol.LEAVE_FRAME);
        PROBE.add(SilveradoProtocol.BAUD_FRAME);
        for (String c : SilveradoProtocol.INFO_FRAMES) PROBE.add(c);
        for (int code : SilveradoProtocol.candidateCodes()) PROBE.add(SilveradoProtocol.lineFrame(code));
        PROBE.add(Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x00))));
        PROBE.add(Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x0c))));
        PROBE.add(Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.readCodes())));
    }

    /**
     * What the "Find truck link" probe may send, exactly and nothing else: the six dongle information frames,
     * {@code 60 06 00}, {@code 60 05 xx 01} for the candidate line codes only (never 01, 02, 07, 19), the one baud
     * frame, and the VPW mode 01 PID 00, mode 01 PID 0c and mode 03 requests with their CRC. No {@code 60 01}
     * pin/voltage commands, no mode 04, no mode 22.
     */
    public static boolean allowedProbe(byte[] inner) {
        return inner != null && PROBE.contains(Hex.str(inner));
    }

    private static final java.util.Set<String> GM_SCAN = new java.util.HashSet<>();
    static {
        GM_SCAN.add(SilveradoProtocol.LEAVE_FRAME);
        GM_SCAN.add(SilveradoProtocol.BAUD_FRAME);
        GM_SCAN.add(SilveradoProtocol.lineFrame(0x03));
        GM_SCAN.add(SilveradoProtocol.lineFrame(0x04));
        GM_SCAN.add(Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x00))));
    }

    /**
     * What "Scan GM values" ({@link GmScan}) may send, exactly: the saved-link setup frames ({@code 60 06 00},
     * {@code 60 05 03 01} or {@code 04}, the baud frame), the mode 01 PID 00 request, and wrapped mode 22 reads
     * ({@code 61 04 00 07 <hdr> 22 hh ll crc 01}) with header {@code 6c 10 f1} or {@code 68 6a f1}, exactly two PID bytes
     * and a valid CRC. Everything else is refused: modes 04, 14, 2e, 3b, ae (writes), 27 (security), 31, 34, 36
     * (routines, download), 10, 20, a0, {@code 60 01}, {@code 60 c8}, {@code 60 ca}, {@code 60 fe}, the DoIP and other line codes.
     */
    public static boolean allowedGmScan(byte[] inner) {
        if (inner == null) return false;
        if (GM_SCAN.contains(Hex.str(inner))) return true;
        // 61 04 00 07 <hdr> 22 hh ll crc 01, or with GM's rate byte: 61 04 00 08 <hdr> 22 hh ll 01 crc 01
        boolean rate = inner.length == 13 && inner[3] == 0x08;
        if (!(inner.length == 12 && inner[3] == 0x07) && !rate) return false;
        if (inner[0] != 0x61 || inner[1] != 0x04 || inner[2] != 0x00 || inner[inner.length - 1] != 0x01 || inner[7] != 0x22) return false;
        int n = rate ? 8 : 7;
        byte[] m = java.util.Arrays.copyOfRange(inner, 4, 4 + n);
        if (rate && m[6] != 0x01) return false;
        boolean physical = (m[0] & 0xff) == 0x6c && (m[1] & 0xff) == 0x10 && (m[2] & 0xff) == 0xf1;
        boolean functional = (m[0] & 0xff) == 0x68 && (m[1] & 0xff) == 0x6a && (m[2] & 0xff) == 0xf1;
        return (physical || functional) && (m[n - 1] & 0xff) == SilveradoProtocol.crc(m, n - 1);
    }

    private static final String BATTERY = SilveradoProtocol.BATTERY_FRAME;
    private static final String PENDING = Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.readPending()));

    /**
     * What the "Full truck test" ({@link TruckTest}) may send, exactly: everything {@link #allowedProbe} and
     * {@link #allowedGmScan} allow, the dongle's battery-voltage read {@code 60 20}, the wrapped mode 07 (pending codes)
     * read {@code 61 04 00 05 68 6a f1 07 <crc> 01} with its CRC, and a wrapped mode 01 read of any one PID with a valid
     * CRC (the test reads every PID the truck lists). Refused: every write and test (modes 04, 14, 2e, 3b, ae, 27, 31, 34,
     * 36, 10, 20, a0), {@code 60 01}, {@code 60 c8}, {@code 60 ca}, {@code 60 fe}, other line codes, and any mode 01 or 07
     * frame with a wrong CRC. The live link's {@link #allowed} does not take any of the three additions.
     */
    public static boolean allowedTruckTest(byte[] inner) {
        if (inner == null) return false;
        if (allowedProbe(inner) || allowedGmScan(inner)) return true;
        String hex = Hex.str(inner);
        if (hex.equals(BATTERY) || hex.equals(PENDING)) return true;
        if (inner.length != 11 || inner[0] != 0x61 || inner[1] != 0x04 || inner[2] != 0x00 || inner[3] != 0x06
                || inner[10] != 0x01) return false;
        byte[] m = java.util.Arrays.copyOfRange(inner, 4, 10);
        return SilveradoProtocol.isRead(m) && (m[3] & 0xff) == SilveradoProtocol.MODE_CURRENT_DATA;
    }

    /**
     * The last id of the F4 live-data table. In the engine computer's fast mode a byte from f0 to ff picks
     * another table instead of reading one (fe also drops it back to slow speed), so no read may carry one.
     * ChryslerScanner reads the whole table as the 240 ids 00 to ef (docs/protocol-notes.md).
     */
    public static final int LAST_F4_ID = 0xef;

    /**
     * The "Scan all values" request: exactly the Jeep-line read live data sends for one value
     * ({@code 61 04 00 02 f4 <id> 01}), for any id of the table. Refuses an id outside 00 to ef.
     */
    public static byte[] scanRequest(int id) {
        if (id < 0 || id > LAST_F4_ID) throw new IllegalArgumentException("not an id of the live-data table: " + id);
        return sciRequest(id);
    }

    /**
     * The scan's own list, checked on top of {@link #allowed}: a one-id F4 read with an id from 00 to ef, and
     * nothing else. Two-id reads, other tables, the stored-code requests and every set-up command are refused.
     */
    public static boolean allowedScan(byte[] inner) {
        return inner != null && inner.length == 7 && (inner[0] & 0xff) == 0x61 && (inner[1] & 0xff) == 0x04
                && inner[2] == 0 && inner[3] == 0x02 && (inner[4] & 0xff) == 0xf4
                && (inner[5] & 0xff) <= LAST_F4_ID && inner[6] == 0x01;
    }

    /**
     * The one thing the dash may change in the engine computer: clearing its stored codes, as the frames
     * the GearWrench app sends for Clear DTC (two on the Jeep, one on the Porsche) and, for the Silverado, the one
     * mode 04 message (J1979 over VPW, wrapped as {@link SilveradoProtocol#wrap}) and nothing else. Kept apart from {@link #allowed} so
     * that live data can never send them; only the clear itself asks this.
     */
    public static boolean allowedWrite(byte[] inner) {
        if (inner == null) return false;      // not checked against EngineTools.forbidden: the captured clear's second frame is 23 01
        String hex = Hex.str(inner);
        return hex.equals(SciCodes.CLEAR) || hex.equals(SciCodes.CLEAR_ALL) || hex.equals(KwpCodes.CLEAR)
                || hex.equals(Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.clearCodes())));
    }

    /**
     * What the engine tools runner ({@link EngineTools}, "Engine tools (changes settings for a while)") may send as a write,
     * exactly: {@code 61 04 00 02 19 <n> 01} for n 75 to 137 (set idle 600 to 1096 rpm), {@code 23 02} and {@code 23 03} (reset
     * learned fuel trims, reset idle-air learn), {@code 13 0A}, {@code 13 01}, {@code 13 02}, {@code 13 03}, {@code 13 23},
     * {@code 13 24} (ASD relay and coil outputs, engine off) and {@code 13 00} (stop). 72 frames. Never 24, 28, 29, 2C or 23 01
     * ({@link EngineTools#forbidden}). Kept apart from {@link #allowed} and {@link #allowedWrite}: live data, the scans and the
     * code clear can never send any of these.
     */
    public static boolean allowedTools(byte[] inner) {
        return inner != null && !EngineTools.forbidden(inner) && EngineTools.FRAMES.contains(Hex.str(inner));
    }

    public static byte[] genericRequest(int pid) {
        int sum = (0x68 + 0x6a + 0xf1 + 0x01 + pid) & 0xff;
        return new byte[]{0x61, 0x04, 0x00, 0x06, 0x68, 0x6a, (byte) 0xf1, 0x01, (byte) pid, (byte) sum, 0x01};
    }

    public static byte[] sciRequest(int... ids) { return pageRequest(0xf4, ids); }

    /** A live value's own request: its ids on its page (f4 on the 5.9, f3 on the Ram computer). */
    static byte[] sciRequest(Param p) { return pageRequest(p.sciPage, p.sciIds); }

    static byte[] pageRequest(int page, int... ids) {
        byte[] b = new byte[4 + 1 + ids.length + 1];
        b[0] = 0x61; b[1] = 0x04; b[2] = 0x00; b[3] = (byte) (ids.length + 1);
        b[4] = (byte) page;
        for (int i = 0; i < ids.length; i++) b[5 + i] = (byte) ids[i];
        b[b.length - 1] = 0x01;
        return b;
    }

    /** Queries (61 04, 61 05, 60 cX status) get a reply; line configuration only gets an ack. */
    public static boolean wantsReply(byte[] inner) {
        if (inner.length < 2) return false;
        int a = inner[0] & 0xff, b = inner[1] & 0xff;
        return (a == 0x61 && (b == 0x04 || b == 0x05)) || (a == 0x60 && b >= 0xc0);
    }
}
