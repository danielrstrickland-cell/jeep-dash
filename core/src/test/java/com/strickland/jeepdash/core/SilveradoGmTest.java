package com.strickland.jeepdash.core;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The confirmed GM readings (mode 22 + rate byte) on the live link, the read-only list, other modules' broadcast frames that
 * the dongle hands back instead of an answer (retry, never a miss), the pending-code fallback and the new default layout.
 * All replies are the owner's real ones from the 2026-12-11 full test log.
 */
public class SilveradoGmTest {
    private static byte[] b(String hex) { return Hex.bytes(hex); }

    static final String BROADCAST_A = "88 25 29 07 00 97";      // what the mode 03 read got first in the log
    static final String PENDING_REPLY = "48 6b 10 47 01 28 03 41 04 30 1b";
    static final String REQ_00 = "61 04 00 06 68 6a f1 01 00 17 01";
    static final String REQ_RPM = "61 04 00 06 68 6a f1 01 0c 8b 01";
    static final String REQ_03 = "61 04 00 05 68 6a f1 03 cd 01";
    static final String REQ_07 = "61 04 00 05 68 6a f1 07 b9 01";

    /** The truck as logged, with scripted replies per request: a queue is walked through and its last entry repeats; "none" is no reply. */
    static final class Script implements SilveradoProbe.Transport {
        final List<String> sent = new ArrayList<>();
        final Map<String, ArrayDeque<String>> replies = new HashMap<>();
        boolean line;

        Script on(String request, String... answers) {
            replies.put(request, new ArrayDeque<>(Arrays.asList(answers)));
            return this;
        }

        int count(String request) {
            int n = 0;
            for (String s : sent) if (s.equals(request)) n++;
            return n;
        }

        @Override
        public DongleSession.Result send(byte[] inner, boolean wantReply, int timeoutMs) throws IOException {
            String hex = Hex.str(inner);
            sent.add(hex);
            DongleSession.Result r = new DongleSession.Result();
            r.acked = true;
            if (hex.equals("60 05 03 01")) line = true;
            if (!wantReply) return r;
            ArrayDeque<String> q = replies.get(hex);
            if (!line || q == null) { r.noResponse = true; return r; }
            String a = q.size() > 1 ? q.poll() : q.peek();
            if (a.equals("none")) r.noResponse = true;
            else r.data = b(a);
            return r;
        }
    }

    private static Script truck() {
        return new Script().on(REQ_00, SilveradoRealTest.BITMAP).on(REQ_RPM, SilveradoRealTest.RPM)
                .on("61 04 00 08 6c 10 f1 22 19 40 01 ec 01", "6c f1 10 62 19 40 7a 67")
                .on("61 04 00 08 6c 10 f1 22 11 a6 01 03 01", "6c f1 10 62 11 a6 00 03")
                .on("61 04 00 08 6c 10 f1 22 19 9a 01 b9 01", "6c f1 10 62 19 9a 01 a4")
                .on("61 04 00 08 6c 10 f1 22 11 5c 01 23 01", "6c f1 10 62 11 5c 39 9c")
                .on("61 04 00 08 6c 10 f1 22 13 2a 01 be 01", "6c f1 10 62 13 2a 18 9b 3b")
                .on("61 04 00 08 6c 10 f1 22 11 41 01 ac 01", "6c f1 10 62 11 41 89 7f");
    }

    private static SilveradoRunner runner(Script t, LiveValues v, long[] clock, Trace trace) {
        SilveradoRunner r = new SilveradoRunner(t, v, () -> clock[0], SilveradoProtocol.Link.parse("03A"));
        r.setTimeouts(50, 50);
        if (trace != null) r.setTrace(trace);
        return r;
    }

    // ---------------- the read-only list ----------------

    public static void theLiveListTakesExactlyTheConfirmedWrappedRateByteReads() {
        for (SilveradoCatalog.Value v : SilveradoCatalog.values()) {
            if (!v.isGm()) continue;
            byte[] ok = SilveradoProtocol.wrap(SilveradoProtocol.enhancedRead(SilveradoProtocol.PHYSICAL_HEADER, v.pid, true));
            T.ok(Protocols.allowed(ok), "allowed: " + v.param.id + " " + Hex.str(ok));
            byte[] noRate = SilveradoProtocol.wrap(SilveradoProtocol.enhancedRead(SilveradoProtocol.PHYSICAL_HEADER, v.pid, false));
            T.ok(!Protocols.allowed(noRate), "not without the rate byte: " + Hex.str(noRate));
            byte[] functional = SilveradoProtocol.wrap(SilveradoProtocol.enhancedRead(SilveradoProtocol.REQUEST_HEADER, v.pid, true));
            T.ok(!Protocols.allowed(functional), "not with the functional header: " + Hex.str(functional));
            byte[] badCrc = ok.clone();
            badCrc[10] ^= 0x55;
            T.ok(!Protocols.allowed(badCrc), "not with a wrong CRC");
        }
        // PIDs the truck answered in the scan but the catalog does not list (1155 fuel guess, 115E cam, 1991 TCC) are refused
        for (int pid : new int[]{0x1155, 0x115e, 0x1991, 0x1100, 0x2800, 0x0000, 0xffff}) {
            byte[] req = SilveradoProtocol.wrap(SilveradoProtocol.enhancedRead(SilveradoProtocol.PHYSICAL_HEADER, pid, true));
            T.ok(!Protocols.allowed(req), "not a confirmed PID: " + Integer.toHexString(pid));
        }
        // nothing else of the scan's or the test's additions
        T.ok(!Protocols.allowed(b(REQ_07)) && Protocols.allowedPending(b(REQ_07)), "mode 07 only through its own read-only check");
        T.ok(!Protocols.allowedPending(b("61 04 00 05 68 6a f1 04 12 01")) && !Protocols.allowedPending(null), "and nothing near it");
        // writes and other modes in the same wrapper stay refused
        for (String mode : new String[]{"2e", "3b", "27", "31", "10", "14", "04", "ae"}) {
            byte[] m = b("6c 10 f1 " + mode + " 19 40 01");
            byte[] full = Arrays.copyOf(m, 8);
            full[7] = (byte) SilveradoProtocol.crc(m, 7);
            T.ok(!Protocols.allowed(SilveradoProtocol.wrap(full)), "mode " + mode + " refused");
        }
        T.eq("61 04 00 08 6c 10 f1 22 19 40 01 ec 01", Hex.str(SilveradoProtocol.wrap(SilveradoProtocol.enhancedRead(SilveradoProtocol.PHYSICAL_HEADER, 0x1940, true))), "bytes as logged");
    }

    // ---------------- broadcast frames ----------------

    public static void expectedRepliesAreRecognised() {
        byte[] rpm = b(REQ_RPM), codes = b(REQ_03), pend = b(REQ_07), gm = b("61 04 00 08 6c 10 f1 22 19 40 01 ec 01");
        T.ok(SilveradoProtocol.isExpectedReply(rpm, b(SilveradoRealTest.RPM)), "mode 01 answer");
        T.ok(SilveradoProtocol.isExpectedReply(codes, b(SilveradoRealTest.CODES)), "mode 03 answer");
        T.ok(SilveradoProtocol.isExpectedReply(pend, b(PENDING_REPLY)), "mode 07 answer");
        T.ok(SilveradoProtocol.isExpectedReply(gm, b("6c f1 10 62 19 40 7a 67")), "mode 22 answer");
        T.ok(SilveradoProtocol.isExpectedReply(gm, b("6c f1 10 7f 22 19 40 12 aa")), "mode 22 refusal is an answer");
        T.ok(SilveradoProtocol.isExpectedReply(rpm.length > 4 ? Arrays.copyOfRange(rpm, 4, rpm.length - 1) : rpm, b("41 0c 0b 19")), "headerless answer for a bare message");
        for (String junk : new String[]{"88 25 29 07 00 97", "88 4b 10 11 22 ab", "88 83 10 0a ba ce b2", "08 ff 60 03 73", "e8 ff 10 03 b3",
                "28 ff 40 06 07 0b 0b 83", "89 72 60 48 42"}) {
            T.ok(!SilveradoProtocol.isExpectedReply(rpm, b(junk)), "not an answer to mode 01: " + junk);
            T.ok(!SilveradoProtocol.isExpectedReply(codes, b(junk)), "not an answer to mode 03: " + junk);
            T.ok(!SilveradoProtocol.isExpectedReply(gm, b(junk)), "not an answer to mode 22: " + junk);
        }
        T.ok(!SilveradoProtocol.isExpectedReply(codes, b(SilveradoRealTest.RPM)), "a mode 01 answer is not the mode 03 answer");
        T.ok(!SilveradoProtocol.isExpectedReply(gm, null) && !SilveradoProtocol.isExpectedReply(gm, new byte[0]), "nothing is not an answer");
    }

    public static void theRunnerRetriesABroadcastFrameAndTakesTheAnswer() throws IOException {
        Script t = truck().on(REQ_RPM, BROADCAST_A, "08 ff 60 03 73", SilveradoRealTest.RPM);
        LiveValues v = new LiveValues();
        long[] clock = {1000};
        Trace trace = new Trace(200);
        SilveradoRunner r = runner(t, v, clock, trace);
        r.setActive(Arrays.asList("rpm"));
        r.poll();                                              // set up
        clock[0] += 100;
        r.poll();
        T.near(710.25, v.get("rpm", clock[0]), 1e-9, "the third try's answer is the reading");
        T.eq(3, t.count(REQ_RPM), "the same request, three times");
        String log = trace.snapshot();
        T.ok(log.contains("another module's frame") && log.contains("88 25 29 07 00 97") && log.contains("08 ff 60 03 73"), "logged: " + log);
        T.ok(r.vehicleAnswering(), "still answering");
    }

    public static void onlyNoReplyAtAllCountsTowardKeyOff() throws IOException {
        Script t = truck().on(REQ_RPM, BROADCAST_A);          // nothing but other modules' frames
        LiveValues v = new LiveValues();
        long[] clock = {1000};
        SilveradoRunner r = runner(t, v, clock, null);
        r.setActive(Arrays.asList("rpm"));
        r.poll();
        int before = t.count(REQ_RPM);
        for (int i = 0; i < 20; i++) { clock[0] += 100; T.ok(r.poll(), "working"); }
        T.eq(before + 20 * SilveradoRunner.TRIES, t.count(REQ_RPM), "each read tried " + SilveradoRunner.TRIES + " times, no more");
        T.ok(r.vehicleAnswering(), "20 reads of nothing but broadcast frames: not a key-off");
        T.eq(0, r.goodReads(), "and no reading");
        T.eq(1, t.count("60 05 03 01"), "the line was not set up again");
        // real silence still ends in a key-off
        Script quiet = truck().on(REQ_RPM, "none");
        SilveradoRunner q = runner(quiet, new LiveValues(), clock, null);
        q.setActive(Arrays.asList("rpm"));
        q.poll();
        for (int i = 0; i < SilveradoRunner.MISSES_BEFORE_KEY_OFF; i++) { clock[0] += 100; q.poll(); }
        T.ok(!q.vehicleAnswering(), "no reply at all five times: key off");
        T.eq(SilveradoRunner.MISSES_BEFORE_KEY_OFF, quiet.count(REQ_RPM), "silence is not retried");
    }

    public static void codesAreReadAfterABroadcastFrameAsInTheLog() throws IOException {
        Script t = truck().on(REQ_03, BROADCAST_A, SilveradoRealTest.CODES);
        SilveradoRunner r = runner(t, new LiveValues(), new long[]{1000}, null);
        T.eq(Arrays.asList(0x0128, 0x0341, 0x0430), r.readCodes(), "the log's mode 03 request: 88 25 29 07 00 97 first, then the list");
        T.eq(2, t.count(REQ_03), "retried once");
        T.eq(0, t.count(REQ_07), "pending is not read when stored codes were found");
    }

    public static void withNothingStoredThePendingCodesAreShownAsPending() throws IOException {
        // the log: mode 03 never answered properly (only the broadcast frame), mode 07 gave P0128 P0341 P0430
        Script t = truck().on(REQ_03, BROADCAST_A).on(REQ_07, PENDING_REPLY);
        SilveradoRunner r = runner(t, new LiveValues(), new long[]{1000}, null);
        List<Integer> codes = r.readCodes();
        T.eq(3, t.count(REQ_03), "mode 03 tried three times");
        T.eq(1, t.count(REQ_07), "then mode 07");
        T.eq(3, codes.size(), "three codes");
        for (int c : codes) T.ok(SilveradoCodes.isPending(c), "flagged pending");
        T.eq(Arrays.asList("P0128", "P0341", "P0430"), Arrays.asList(SilveradoCodes.label(codes.get(0)), SilveradoCodes.label(codes.get(1)), SilveradoCodes.label(codes.get(2))), "labels");
        String listing = SilveradoCodes.listing(codes);
        T.ok(listing.startsWith("P0128 (pending)  Thermostat") && listing.contains("P0341 (pending)") && listing.contains("P0430 (pending)"), listing);
        T.ok(CodeText.listing(codes) != null && SilveradoCodes.searchQuery(codes.get(0)).startsWith("P0128 "), "search query ignores the flag");
        T.eq("Cam position sensor range/performance", SilveradoCodes.text(codes.get(1)), "name looked up without the flag");
        // an empty stored list also falls through; with neither: empty; with neither answered: null
        Script none = truck().on(REQ_03, "48 6b 10 43 00 00 00 00 00 00 b1").on(REQ_07, "48 6b 10 47 00 00 00 00 00 00 00");
        SilveradoRunner r2 = runner(none, new LiveValues(), new long[]{1000}, null);
        List<Integer> empty = r2.readCodes();
        T.ok(empty != null && empty.isEmpty(), "nothing stored, nothing pending: empty list");
        T.eq(1, none.count(REQ_07), "pending was read after an empty stored list");
        Script dead = truck().on(REQ_03, "none").on(REQ_07, "none");
        T.eq(null, runner(dead, new LiveValues(), new long[]{1000}, null).readCodes(), "neither answered: null");
        T.eq(Arrays.asList(0x0128, 0x0341, 0x0430), SilveradoCodes.combine(Arrays.asList(0x0128, 0x0341, 0x0430), Arrays.asList(0x0999)), "stored codes win");
    }

    // ---------------- live polling of the GM readings ----------------

    public static void theRunnerReadsTheGmReadingsOnScreenWithTheirOwnPeriods() throws IOException {
        Script t = truck();
        LiveValues v = new LiveValues();
        long[] clock = {1000};
        SilveradoRunner r = runner(t, v, clock, null);
        r.setActive(Arrays.asList("rpm", "trans_temp", "knock_retard", "gear", "oil_press", "fuel_level", "ign_volts"));
        r.poll();
        for (int i = 0; i < 200; i++) { clock[0] += 50; r.poll(); }          // 10 s
        T.near(180, v.get("trans_temp", clock[0]), 0.5, "trans temp 180 F");
        T.near(0, v.get("knock_retard", clock[0]), 1e-9, "knock 0");
        T.near(1, v.get("gear_gm", clock[0]), 1e-9, "the computer's gear (asked for by the Gear tile)");
        T.near(19.76, v.get("oil_press", clock[0]), 0.05, "oil pressure 19.8 psi");
        T.near(63.0, v.get("fuel_level", clock[0]), 0.01, "fuel 63 %");
        T.near(13.7, v.get("ign_volts", clock[0]), 1e-9, "ignition volts 13.7");
        int knock = t.count("61 04 00 08 6c 10 f1 22 11 a6 01 03 01"), gear = t.count("61 04 00 08 6c 10 f1 22 19 9a 01 b9 01");
        int oil = t.count("61 04 00 08 6c 10 f1 22 11 5c 01 23 01"), trans = t.count("61 04 00 08 6c 10 f1 22 19 40 01 ec 01");
        T.ok(oil >= 3 && oil <= 5, "oil pressure about every 2.5 s: " + oil + " reads in 10 s");
        T.ok(trans >= 8 && trans <= 11, "trans temp about every second: " + trans);
        T.ok(knock > 3 * oil && gear > 3 * oil, "knock and gear are fast: " + knock + " / " + gear + " against " + oil);
        T.ok(r.vehicleAnswering(), "answering");
        // stale times come from the cycle: a slow value stays shown between its reads
        clock[0] += 3000;
        T.ok(v.get("oil_press", clock[0]) != null, "a slow reading outlives its period");
        for (String s : t.sent) T.ok(Protocols.allowed(b(s)) || s.startsWith("60 0"), "sent only the live list: " + s);
    }

    public static void gearPrefersTheComputersOwnWhenItIsThere() {
        T.eq(new java.util.LinkedHashSet<>(Arrays.asList("gear_gm")), SilveradoCatalog.pollable(Arrays.asList("gear")), "Gear tile reads gear_gm too");
        T.ok(SilveradoCatalog.pollable(Arrays.asList("mpg", "tcc_slip")).isEmpty(), "computed tiles are not read");
    }

    // ---------------- Scan GM and the Full truck test ----------------

    public static void gmScanRetriesABroadcastFrame() {
        GmScanTest.Truck base = new GmScanTest.Truck();
        base.data.put(0x1940, "7a");
        base.needRate = true;
        final int[] hits = {0};
        // the truck hands back a broadcast frame first, then the answer, for every request of 1940
        SilveradoProbe.Transport t = (inner, wantReply, timeoutMs) -> {
            DongleSession.Result r = base.send(inner, wantReply, timeoutMs);
            String hex = Hex.str(inner);
            if (wantReply && hex.contains("22 19 40") && hits[0]++ % 2 == 0 && r.data != null) r.data = b(BROADCAST_A);
            return r;
        };
        long[] c = {0};
        GmScan.Outcome o = new GmScan(t, SilveradoProtocol.Link.parse("03A"), () -> c[0] += 5, "20261212-1000").run();
        T.eq(GmScan.End.DONE, o.end, "done");
        T.eq("7a", Hex.str(o.answered.get(0x1940)), "the answer after the retry");
        T.ok(o.log.contains("other traffic on the line, not the answer (try 1 of 3): 88 25 29 07 00 97"), "logged");
        T.eq(0, o.odd, "no broadcast counted as an odd reply");
    }

    public static void theFullTestReadsStoredCodesAfterABroadcastFrame() {
        TruckTestTest.Truck inner = new TruckTestTest.Truck();
        final boolean[] first = {true};
        SilveradoProbe.Transport t = (frame, wantReply, timeoutMs) -> {
            DongleSession.Result r = inner.send(frame, wantReply, timeoutMs);
            if (wantReply && Hex.str(frame).equals(REQ_03) && first[0]) { first[0] = false; r.data = b(BROADCAST_A); }
            return r;
        };
        long[] c = {0};
        TruckTest x = new TruckTest(t, SilveradoProtocol.Link.parse("03A"), () -> c[0] += 5, "20261212-1000");
        x.setSleeper(ms -> { });
        TruckTest.Outcome o = x.run();
        T.eq(TruckTest.Status.OK, o.steps.get(4).status, "codes step ok after the retry: " + o.steps.get(4).facts);
        T.ok(o.steps.get(4).facts.startsWith("stored: P0128"), o.steps.get(4).facts);
        T.ok(o.log.contains("other traffic on the line, not the answer (try 1 of 3): 88 25 29 07 00 97"), "logged");
        int n = 0;
        for (String s : inner.sent) if (s.equals(REQ_03)) n++;
        T.eq(2, n, "mode 03 sent twice");
    }

    // ---------------- the default layout ----------------

    public static void theNewDefaultsAndTheMigrationOfTheOldOnes() {
        Catalog.useVehicle("silverado");
        try {
            for (String look : new String[]{SilveradoFace.GRID, SilveradoFace.TERM_GRID, SilveradoFace.LIST, SilveradoFace.TERM_LIST}) {
                Layout now = LayoutCodec.defaultFor(look, 891, 411);
                List<String> ids = new ArrayList<>();
                for (GaugeSpec g : now.gauges) ids.add(g.paramId);
                T.eq(20, ids.size(), look + ": 20");
                T.ok(ids.contains("oil_press") && ids.contains("target_afr") && ids.contains("ign_volts") && ids.contains("batt_v") && ids.contains("fuel_level"), look + ": the new tiles");
                T.ok(!ids.contains("tcc_slip") && !ids.contains("o2_b1s1") && !ids.contains("mpg_avg") && !ids.contains("fuel_used"), look + ": the old ones are gone");
                // the previous default, as an old install saved it, is replaced
                Layout old = new Layout(891, 411, HoloFace.minSize(look));
                if (SilveradoFace.isList(look)) SilveradoFace.list(old, 891, 411, SilveradoFace.OLD_LIST_IDS);
                else SilveradoFace.grid(old, 891, 411, SilveradoFace.OLD_GRID_IDS);
                Layout migrated = LayoutCodec.decode(LayoutCodec.encode(old), look, 891, 411);
                List<String> got = new ArrayList<>();
                for (GaugeSpec g : migrated.gauges) got.add(g.paramId);
                T.eq(ids, got, look + ": an untouched old default becomes the new one");
                // an edited one is left alone: another reading, or a moved tile
                old.gauges.get(3).paramId = "iat";
                T.eq("iat", LayoutCodec.decode(LayoutCodec.encode(old), look, 891, 411).gauges.get(3).paramId, look + ": a swapped reading is kept");
                Layout moved = new Layout(891, 411, HoloFace.minSize(look));
                if (SilveradoFace.isList(look)) SilveradoFace.list(moved, 891, 411, SilveradoFace.OLD_LIST_IDS);
                else SilveradoFace.grid(moved, 891, 411, SilveradoFace.OLD_GRID_IDS);
                moved.gauges.get(0).x += 30;
                Layout kept = LayoutCodec.decode(LayoutCodec.encode(moved), look, 891, 411);
                T.eq(moved.gauges.get(0).x, kept.gauges.get(0).x, look + ": a moved tile keeps the saved layout");
                T.eq("tcc_slip", kept.gauges.get(19).paramId, look + ": and its other tiles");
                // the new default is stable
                Layout again = LayoutCodec.decode(LayoutCodec.encode(now), look, 891, 411);
                T.eq(ids.get(19), again.gauges.get(19).paramId, look + ": the new default survives saving");
            }
            for (String id : new String[]{"oil_press", "target_afr", "ign_volts"}) T.ok(Catalog.byId(id) != null, "in the catalog: " + id);
        } finally {
            Catalog.useVehicle("jeep");
        }
    }

    public static void namesAndTextForTheNewTiles() {
        T.eq("OIL PRESS", SilveradoFace.tileName("oil_press", "Oil pressure"), "oil pressure tile");
        T.eq("IGN VOLTS", SilveradoFace.tileName("ign_volts", "x"), "ignition volts tile");
        T.eq("TARGET AFR", SilveradoFace.tileName("target_afr", "x"), "target AFR tile");
        T.eq("20", SilveradoFace.figure("oil_press", 19.76, false), "oil pressure figure");
        T.eq("13.7", SilveradoFace.figure("ign_volts", 13.7, false), "ign volts figure");
        T.eq("14.6", SilveradoFace.figure("target_afr", 14.6, false), "AFR figure");
        T.eq("CLOSED", SilveradoFace.rowText("loop_status", 1.0, null, false, ""), "loop status row");
        T.eq("--", SilveradoFace.figure("loop_status", null, false), "no reading");
        T.ok(SilveradoFace.watch("ign_volts", "V", 11.9) && !SilveradoFace.watch("ign_volts", "V", 13.7), "ignition volts watched like the dongle's");
    }
}
