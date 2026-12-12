package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The owner's real probe log (setting 03A saved) fed through the runner and protocol decoders. */
public class SilveradoRealTest {
    private static byte[] b(String hex) { return Hex.bytes(hex); }

    static final String BITMAP = "48 6b 10 41 00 bf bf b9 94 2b";
    static final String RPM = "48 6b 10 41 0c 0b 19 e5";
    static final String CODES = "48 6b 10 43 01 28 03 41 04 30 72";

    /** The truck as logged: answers exactly these requests once 60 05 03 01 has been sent. */
    static final class Real implements SilveradoProbe.Transport {
        final List<String> sent = new ArrayList<>();
        boolean line;

        @Override
        public DongleSession.Result send(byte[] inner, boolean wantReply, int timeoutMs) {
            String hex = Hex.str(inner);
            sent.add(hex);
            DongleSession.Result r = new DongleSession.Result();
            r.acked = true;
            if (hex.equals("60 05 03 01")) line = true;
            if (!wantReply) return r;
            String reply = null;
            if (line) {
                if (hex.equals("61 04 00 06 68 6a f1 01 00 17 01")) reply = BITMAP;
                else if (hex.equals("61 04 00 06 68 6a f1 01 0c 8b 01")) reply = RPM;
                else if (hex.equals("61 04 00 05 68 6a f1 03 cd 01")) reply = CODES;
            }
            if (reply == null) r.noResponse = true;
            else r.data = b(reply);
            return r;
        }
    }

    public static void realFramesHaveValidCrcs() {
        for (String s : new String[]{BITMAP, RPM, CODES}) {
            byte[] m = b(s);
            T.eq(SilveradoProtocol.crc(m, m.length - 1), m[m.length - 1] & 0xff, "reply CRC valid: " + s);
        }
        T.eq("61 04 00 06 68 6a f1 01 00 17 01", Hex.str(SilveradoProbe.request()), "request");
        T.eq("61 04 00 06 68 6a f1 01 0c 8b 01", Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.currentData(0x0c))), "rpm request");
        T.eq("61 04 00 05 68 6a f1 03 cd 01", Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.readCodes())), "codes request");
    }

    public static void realRepliesDecode() {
        List<Integer> want = Arrays.asList(1, 3, 4, 5, 6, 7, 8, 9, 11, 12, 13, 14, 15, 16, 17, 19, 20, 21, 24, 25, 28, 30);
        T.eq(want, SilveradoProtocol.pidList(0, SilveradoProtocol.pidData(b(BITMAP), 0x00)), "supported PIDs");
        T.eq("01 03 04 05 06 07 08 09 0b 0c 0d 0e 0f 10 11 13 14 15 18 19 1c 1e",
                SilveradoProtocol.pidListText(want), "as hex");
        T.ok(!want.contains(0x20), "no 21+");
        byte[] rpm = SilveradoProtocol.pidData(b(RPM), 0x0c);
        T.near(710.25, ((rpm[0] & 0xff) * 256 + (rpm[1] & 0xff)) / 4.0, 1e-9, "rpm raw");
        T.near(710.25, SilveradoCatalog.value("rpm").decodeLoose(b(RPM)), 1e-9, "rpm via the catalog");
        T.near(710.25, SilveradoCatalog.value("rpm").decode(b(RPM)), 1e-9, "rpm strict decode");
        T.eq(Arrays.asList(0x0128, 0x0341, 0x0430), SilveradoProtocol.codesIn(b(CODES)), "codes flexible");
        T.eq(Arrays.asList(0x0128, 0x0341, 0x0430), SilveradoProtocol.parseCodes(Arrays.asList(b(CODES))), "codes strict");
        T.eq("P0128 P0341 P0430", SilveradoCodes.label(0x0128) + " " + SilveradoCodes.label(0x0341) + " " + SilveradoCodes.label(0x0430), "labels");
    }

    public static void runnerOnTheRealTruck() throws IOException {
        Real t = new Real();
        LiveValues v = new LiveValues();
        long[] clock = {1000};
        SilveradoRunner r = new SilveradoRunner(t, v, () -> clock[0], SilveradoProtocol.Link.parse("03A"));
        r.setTimeouts(50, 50);
        r.setActive(Arrays.asList("rpm", "batt_v", "run_time"));
        T.ok(r.poll(), "set up");
        T.eq(Arrays.asList("60 06 00", "60 05 03 01", "61 04 00 06 68 6a f1 01 00 17 01"), t.sent, "setup on 03A, no baud frame, no 20 mask");
        T.eq(Arrays.asList(1, 3, 4, 5, 6, 7, 8, 9, 11, 12, 13, 14, 15, 16, 17, 19, 20, 21, 24, 25, 28, 30),
                new ArrayList<>(r.supported()), "supported set");
        for (int i = 0; i < 7; i++) { clock[0] += 100; T.ok(r.poll(), "poll"); }       // one of them the dongle's volts read, unanswered here
        T.near(710.25, v.get("rpm", clock[0]), 1e-9, "rpm from the real reply");
        T.ok(v.get("batt_v", clock[0]) == null && v.get("run_time", clock[0]) == null, "unsupported tiles stay blank (--)");
        for (String s : t.sent) T.ok(!s.contains("f1 01 42 ") && !s.contains("f1 01 1f ") && !s.contains("f1 01 20 "), "never polled: " + s);
        T.ok(r.vehicleAnswering() && r.goodReads() == 6, "answering");
        T.eq(Arrays.asList(0x0128, 0x0341, 0x0430), r.readCodes(), "codes through the runner");
    }
}
