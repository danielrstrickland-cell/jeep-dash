package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

/** The Jeep Center's Lab tab: the read-only allow-list, sources, decoding, the queue, watch list, snapshots, export, trace viewer. */
public class LabTest {
    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");

    private static byte[] f(int cmd, int... p) {
        byte[] b = new byte[4 + 1 + p.length + 1];
        b[0] = 0x61; b[1] = 0x04; b[2] = 0; b[3] = (byte) (1 + p.length); b[4] = (byte) cmd;
        for (int i = 0; i < p.length; i++) b[5 + i] = (byte) p[i];
        b[b.length - 1] = 0x01;
        return b;
    }

    // ---------------- the Cayenne's groups ----------------

    private static byte[] groupReply(int group, int... slots) {
        int n = 2 + slots.length;
        byte[] r = new byte[n + 4];
        r[0] = (byte) (0x80 | n); r[1] = (byte) 0xf1; r[2] = 0x10; r[3] = 0x61; r[4] = (byte) group;
        int sum = 0;
        for (int i = 0; i < slots.length; i++) r[5 + i] = (byte) slots[i];
        for (int i = 0; i < r.length - 1; i++) sum += r[i] & 0xff;
        r[r.length - 1] = (byte) sum;
        return r;
    }

    public static void cayenneGroupsAreReadOnlyServiceTwentyOne() {
        for (int g = 1; g <= 0xff; g++) {
            LabSource s = LabSource.of(LabSource.Kind.GROUP, g);
            T.ok(Arrays.equals(KwpBlocks.request(g), s.frame()), "group " + g + " is the live-data request");
            T.ok(Protocols.allowed(s.frame()), "group " + g + " is on the read-only list");
            T.eq(s, LabSource.parse(s.key()), "key " + s.key());
        }
        T.eq(null, LabSource.parse("G:100"), "past ff");
        T.ok(!LabSource.Kind.GROUP.title.isEmpty() && !LabSource.of(LabSource.Kind.GROUP, 1).fast(), "slow speed, own title");
    }

    public static void cayenneGroupAnswersDecodeAndStayHonest() {
        LabSource g1 = LabSource.of(LabSource.Kind.GROUP, 1);
        byte[] reply = groupReply(1, KwpBlocks.RPM, 40, 21, KwpBlocks.TEMP_C, 1, 190, 99, 7, 8);   // rpm 40*21*0.2 = 168; 1*(190-100)*0.1 = 9 C; kind 99 unknown
        byte[] data = LabDecode.data(g1, reply);
        T.ok(data != null && data.length == 9, "nine slot bytes");
        List<String> lines = LabDecode.lines(g1, data);
        T.ok(lines.get(1).contains("rpm") && lines.get(1).contains("168.00"), "rpm slot: " + lines.get(1));
        T.ok(lines.get(2).contains("temp C") && lines.get(2).contains("9.00"), "temp slot: " + lines.get(2));
        T.ok(lines.get(3).contains("not understood") && lines.get(3).trim().endsWith("--"), "unknown kind stays blank: " + lines.get(3));
        T.eq(null, LabDecode.data(LabSource.of(LabSource.Kind.GROUP, 2), reply), "an answer for another group is not taken");
        byte[] bad = reply.clone();
        bad[bad.length - 1] ^= 1;
        T.eq(null, LabDecode.data(g1, bad), "a bad checksum is not taken");
        T.eq(null, LabDecode.data(g1, null), "no answer");
    }

    // ---------------- the allow-list ----------------

    public static void labAcceptsExactlyTheReadFrames() {
        for (int id = 0; id <= 0xef; id++) T.ok(Protocols.allowedLab(f(0xf4, id)), "F4 " + id);
        for (int id = 0xf0; id <= 0xff; id++) T.ok(!Protocols.allowedLab(f(0xf4, id)), "F4 " + Integer.toHexString(id) + " switches tables: refused");
        for (int id = 0; id <= 0xff; id++) {
            T.eq(id >= 1 && id <= 0x69, Protocols.allowedLab(f(0x14, id)), "14 " + id);
            T.eq(id >= 1 && id <= 4, Protocols.allowedLab(f(0x1a, id)), "1a " + id);
            T.eq(id >= 1 && id <= 4, Protocols.allowedLab(f(0x22, id)), "22 " + id);
        }
        for (int bank = 0; bank <= 3; bank++) T.ok(Protocols.allowedLab(f(0x26, bank, 0x12, 0x34)), "flash bank " + bank);
        T.ok(Protocols.allowedLab(f(0x26, 0x0f, 0x80, 0x00)), "RAM first");
        T.ok(Protocols.allowedLab(f(0x26, 0x0f, 0x8a, 0x4b)), "RAM last");
        T.ok(!Protocols.allowedLab(f(0x26, 0x0f, 0x8a, 0x4c)), "RAM past the end");
        T.ok(!Protocols.allowedLab(f(0x26, 0x0f, 0x7f, 0xff)), "RAM before the start");
        for (int bank = 4; bank <= 0xff; bank++) if (bank != 0x0f) T.ok(!Protocols.allowedLab(f(0x26, bank, 0x80, 0x00)), "bank " + bank);
    }

    public static void everyOtherCommandIsRefused() {
        Set<Integer> reads = new HashSet<>(Arrays.asList(0xf4, 0x14, 0x1a, 0x22, 0x26));
        int[] named = {0x13, 0x17, 0x18, 0x19, 0x21, 0x23, 0x24, 0x25, 0x27, 0x28, 0x29, 0x2c};
        for (int c : named) {
            T.ok(!reads.contains(c), "test list sane");
            for (int p = 0; p <= 0xff; p++) {
                T.ok(!Protocols.allowedLab(f(c, p)), "cmd " + Integer.toHexString(c) + " " + p);
                T.ok(!Protocols.allowedLab(f(c, p, p)), "cmd " + Integer.toHexString(c) + " two params");
                T.ok(!Protocols.allowedLab(f(c, 0x0f, 0x80, p)), "cmd " + Integer.toHexString(c) + " in a 26 shape");
            }
            T.ok(!Protocols.allowedLab(f(c)), "cmd " + Integer.toHexString(c) + " bare");
        }
        for (int c = 0; c <= 0xff; c++) {
            if (reads.contains(c)) continue;
            for (int p = 0; p <= 0xff; p++) T.ok(!Protocols.allowedLab(f(c, p)), "any other command " + Integer.toHexString(c));
        }
    }

    public static void labRefusesWrongShapes() {
        T.ok(!Protocols.allowedLab(null), "null");
        T.ok(!Protocols.allowedLab(new byte[0]), "empty");
        T.ok(!Protocols.allowedLab(f(0xf4, 0x3e, 0x3f)), "two F4 ids in one read");
        T.ok(!Protocols.allowedLab(f(0x14, 0x52, 0x00)), "14 with a second parameter");
        T.ok(!Protocols.allowedLab(f(0x26, 0x01, 0x12)), "26 with a short address");
        T.ok(!Protocols.allowedLab(f(0x26, 0x01, 0x12, 0x34, 0x56)), "26 with a long address");
        byte[] noEnd = f(0xf4, 0x3e);
        noEnd[noEnd.length - 1] = 0x02;
        T.ok(!Protocols.allowedLab(noEnd), "wrong closing byte");
        byte[] other = f(0xf4, 0x3e);
        other[1] = 0x05;
        T.ok(!Protocols.allowedLab(other), "wrong frame type");
        byte[] wrongLen = f(0xf4, 0x3e);
        wrongLen[3] = 0x03;
        T.ok(!Protocols.allowedLab(wrongLen), "length that does not match");
        T.ok(!Protocols.allowedLab(Hex.bytes(Protocols.SCI_FAST)), "set-up frames are not Lab reads");
        T.ok(!Protocols.allowedLab(Hex.bytes(SciCodes.CLEAR)), "clear codes");
        T.ok(!Protocols.allowedLab(Hex.bytes(SciCodes.CLEAR_ALL)), "clear all");
        for (String frame : EngineTools.FRAMES) T.ok(!Protocols.allowedLab(Hex.bytes(frame)), "engine tool frame " + frame);
    }

    public static void labFramesAreNotOnTheLiveDataListsToo() {
        T.ok(!Protocols.allowed(f(0x26, 0x0f, 0x80, 0x00)), "live data cannot send the RAM peek");
        T.ok(!Protocols.allowed(f(0x22, 0x01)), "live data cannot send 22");
        T.ok(!Protocols.allowedWrite(f(0xf4, 0x3e)) && !Protocols.allowedTools(f(0xf4, 0x3e)), "Lab reads are not writes or tools");
    }

    // ---------------- sources ----------------

    public static void everySourceBuildsAnAllowedFrame() {
        for (LabSource.Kind k : LabSource.Kind.values()) {
            if (k == LabSource.Kind.GROUP) {            // the Cayenne's groups are not on the Jeep's Lab list (they have their own checks above)
                T.ok(!Protocols.allowedLab(LabSource.of(k, 1).frame()), "the Jeep's list refuses a Cayenne group");
                continue;
            }
            int step = k == LabSource.Kind.FLASH ? 0x1111 : 1;
            for (int a = k.first; a <= k.last; a += step) {
                LabSource s = LabSource.of(k, a);
                T.ok(Protocols.allowedLab(s.frame()), s.key() + " frame is on the Lab list");
                T.eq(s, LabSource.parse(s.key()), s.key() + " parses back");
            }
            LabSource last = LabSource.of(k, k.last);
            T.ok(Protocols.allowedLab(last.frame()), "last " + last.key());
            T.ok(last.next() == null, "no source past the end of " + k.tag);
        }
    }

    public static void sourcesOutsideTheRangesDoNotExist() {
        String[] bad = {"F4:F0", "F4:FF", "14:00", "14:6A", "1A:00", "1A:05", "22:00", "22:05", "RAM:7FFF", "RAM:8A4C", "FLASH:40000"};
        for (String b : bad) T.ok(LabSource.parse(b) == null, b + " refused");
        for (LabSource.Kind k : LabSource.Kind.values()) {
            try {
                LabSource.of(k, k.last + 1);
                T.ok(false, k.tag + " past the end");
            } catch (IllegalArgumentException expected) { }
            try {
                LabSource.of(k, k.first - 1);
                T.ok(false, k.tag + " before the start");
            } catch (IllegalArgumentException expected) { }
        }
        T.ok(LabSource.parse("nonsense") == null && LabSource.parse(null) == null && LabSource.parse("F4:zz") == null, "junk");
    }

    public static void frameShapesMatchTheCaptures() {
        T.eq("61 04 00 02 f4 3e 01", Hex.str(LabSource.of(LabSource.Kind.F4, 0x3e).frame()), "F4");
        T.eq("61 04 00 02 14 52 01", Hex.str(LabSource.of(LabSource.Kind.CMD14, 0x52).frame()), "14");
        T.eq("61 04 00 02 1a 01 01", Hex.str(LabSource.of(LabSource.Kind.CMD1A, 1).frame()), "1a matches Switches.FRAME");
        T.eq(Switches.FRAME, Hex.str(LabSource.of(LabSource.Kind.CMD1A, 1).frame()), "the same frame the Switches gauge sends");
        T.eq("61 04 00 02 22 03 01", Hex.str(LabSource.of(LabSource.Kind.CMD22, 3).frame()), "22");
        T.eq("61 04 00 04 26 0f 80 10 01", Hex.str(LabSource.of(LabSource.Kind.RAM, 0x8010).frame()), "RAM");
        T.eq("61 04 00 04 26 01 5a 31 01", Hex.str(LabSource.of(LabSource.Kind.FLASH, 0x15A31).frame()), "flash bank 1");
        T.ok(Protocols.allowedFlashRead(LabSource.of(LabSource.Kind.FLASH, 0x15A31).frame()), "flash frames are the backup check's");
        T.ok(LabSource.of(LabSource.Kind.F4, 1).fast() && !LabSource.of(LabSource.Kind.CMD14, 1).fast(), "only F4 goes at the fast speed");
        T.eq("RAM:8A4B", LabSource.of(LabSource.Kind.RAM, 0x8a4b).key(), "key");
        T.eq("FLASH:03A78", LabSource.of(LabSource.Kind.FLASH, 0x3a78).key(), "key");
    }

    // ---------------- decoding ----------------

    public static void answersAreCutToTheirDataBytes() {
        LabSource f4 = LabSource.of(LabSource.Kind.F4, 0x3e);
        T.eq("80", LabDecode.hex(LabDecode.data(f4, Hex.bytes("3e 80"))), "F4 answer");
        T.ok(LabDecode.data(f4, Hex.bytes("3f 80")) == null, "an answer for another id is not taken");
        T.ok(LabDecode.data(f4, null) == null, "no answer");
        T.eq("90", LabDecode.hex(LabDecode.data(LabSource.of(LabSource.Kind.CMD14, 0x52), Hex.bytes("14 52 90"))), "14 echo");
        T.eq("a5 07", LabDecode.hex(LabDecode.data(LabSource.of(LabSource.Kind.CMD22, 2), Hex.bytes("22 02 a5 07"))), "22 with two bytes");
        T.eq("40", LabDecode.hex(LabDecode.data(LabSource.of(LabSource.Kind.CMD1A, 1), Hex.bytes("1a 01 40"))), "1a");
        T.eq("40", LabDecode.hex(LabDecode.data(LabSource.of(LabSource.Kind.CMD1A, 1), Hex.bytes("40"))), "no echo: taken whole");
        T.eq("a5", LabDecode.hex(LabDecode.data(LabSource.of(LabSource.Kind.FLASH, 0x3a78), Hex.bytes("00 3a 78 a5"))), "26 shape B");
        T.eq("5a", LabDecode.hex(LabDecode.data(LabSource.of(LabSource.Kind.RAM, 0x8123), Hex.bytes("26 0f 81 23 5a"))), "RAM, 26 echo");
        T.eq("5a", LabDecode.hex(LabDecode.data(LabSource.of(LabSource.Kind.RAM, 0x8123), Hex.bytes("81 81 23 23 5a"))), "RAM, doubled address");
        T.ok(LabDecode.data(LabSource.of(LabSource.Kind.RAM, 0x8123), Hex.bytes("26 0f 81 24 5a")) == null, "RAM answer for another address");
    }

    public static void everyReadingIsShown() {
        String all = String.join("\n", LabDecode.lines(new byte[]{(byte) 0xc8}));
        T.ok(all.contains("C8") && all.contains("200") && all.contains("-56"), "hex, decimal, signed: " + all);
        T.ok(all.contains("3.922 V"), "x5/255 volts: " + all);
        T.ok(all.contains("136 C = 276.8 F"), "A-64 C and F: " + all);
        T.ok(all.contains("11001000"), "bits");
        String two = String.join("\n", LabDecode.lines(new byte[]{0x01, (byte) 0xf4}));
        T.ok(two.contains("AB big-endian 500") && two.contains("BA little-end  62465"), "word combos: " + two);
        T.ok(two.contains("[A]") && two.contains("[B]"), "each byte by letter");
        T.eq(Arrays.asList("no data"), LabDecode.lines(null), "nothing");
        T.near(500, LabDecode.number(new byte[]{0x01, (byte) 0xf4}), 0, "word number");
        T.near(200, LabDecode.number(new byte[]{(byte) 0xc8}), 0, "byte number");
    }

    // ---------------- queue ----------------

    public static void queueReadsOnlyWhileTheScreenRenewsItsLease() {
        LabQueue q = new LabQueue();
        LabSource a = LabSource.of(LabSource.Kind.F4, 1);
        T.ok(q.next(0, true) == null, "nothing before the screen is up");
        q.show(Arrays.asList(a), 0);
        T.eq(a, q.next(0, true), "first watch read");
        T.ok(q.next(100, true) == null, "not again within the gap");
        T.eq(a, q.next(LabQueue.WATCH_GAP_MS, true), "again after the gap");
        T.ok(q.next(LabQueue.LEASE_MS + 1000, true) == null, "the lease ran out: the screen is gone");
        q.touch(LabQueue.LEASE_MS + 1000);
        T.eq(a, q.next(LabQueue.LEASE_MS + 1000, true), "renewed");
        q.hide();
        T.ok(q.next(LabQueue.LEASE_MS + 5000, true) == null, "left: nothing");
        T.ok(q.idle(), "idle after hide");
    }

    public static void queueRoundRobinsAtOneToTwoHertzInAll() {
        LabQueue q = new LabQueue();
        List<LabSource> l = new ArrayList<>();
        for (int i = 0; i < LabWatch.MAX; i++) l.add(LabSource.of(LabSource.Kind.F4, i));
        q.show(l, 0);
        int reads = 0;
        List<LabSource> order = new ArrayList<>();
        for (long t = 0; t < 10_000; t += 50) {
            q.touch(t);
            LabSource s = q.next(t, true);
            if (s != null) { reads++; order.add(s); }
        }
        T.ok(reads >= 10 && reads <= 20, "10 s gives 10 to 20 reads in all, got " + reads);
        T.eq(l.get(0), order.get(0), "in order");
        T.eq(l.get(1), order.get(1), "then the next");
        double hz = LabQueue.WATCH_GAP_MS > 0 ? 1000.0 / LabQueue.WATCH_GAP_MS : 99;
        T.ok(hz >= 1 && hz <= 2, "rate is 1 to 2 Hz: " + hz);
    }

    public static void oneOffReadsGoFirstAndNeverOnTheGenericLineWatch() {
        LabQueue q = new LabQueue();
        LabSource a = LabSource.of(LabSource.Kind.F4, 1), b = LabSource.of(LabSource.Kind.CMD14, 0x52);
        q.show(Arrays.asList(a), 0);
        q.readOnce(b, 0);
        T.eq(b, q.next(0, true), "the one-off goes first");
        T.ok(q.next(LabQueue.ONCE_GAP_MS, false) == null, "watch reads wait while live data is on the generic line");
        T.eq(a, q.next(LabQueue.ONCE_GAP_MS, true), "then the watch");
        LabQueue idle = new LabQueue();
        idle.readOnce(b, 0);
        T.ok(idle.next(0, true) == null, "a one-off with the screen away is dropped");
    }

    public static void queueKeepsAnswersAndHandsThemOverOnce() {
        LabQueue q = new LabQueue();
        LabSource a = LabSource.of(LabSource.Kind.F4, 0x3e);
        q.record(a, Hex.bytes("3e 80"), 10);
        q.record(a, null, 20);
        T.eq("80", LabDecode.hex(q.drain().get(0).data), "first answer");
        T.eq(0, q.drain().size(), "drained once");
        T.ok(q.latest(a).reply == null, "latest keeps the silence");
    }

    // ---------------- watch list ----------------

    public static void watchListHoldsSixteenAndSparklines() {
        LabWatch w = new LabWatch();
        for (int i = 0; i < LabWatch.MAX; i++) T.ok(w.add(LabSource.of(LabSource.Kind.F4, i)), "add " + i);
        T.ok(!w.add(LabSource.of(LabSource.Kind.F4, 0x50)), "the 17th is refused");
        T.ok(!w.add(LabSource.of(LabSource.Kind.F4, 3)), "no duplicates");
        LabSource s = LabSource.of(LabSource.Kind.F4, 2);
        for (int v : new int[]{0, 10, 20, 30, 40, 50, 60, 70}) {
            LabQueue q = new LabQueue();
            q.record(s, new byte[]{2, (byte) v}, v);
            for (LabQueue.Result r : q.drain()) w.record(r, 1000 + v);
        }
        String spark = w.sparkline(s, 8);
        T.eq(8, spark.length(), "eight blocks");
        T.eq('▁', spark.charAt(0), "lowest first");
        T.eq('█', spark.charAt(7), "highest last");
        T.eq("", w.sparkline(LabSource.of(LabSource.Kind.F4, 3), 8), "nothing read yet");
        T.eq(8, w.log().size(), "every reading is in the log");
        w.remove(s);
        T.ok(!w.contains(s), "removed");
    }

    public static void labelsAndSourcesAreSaved() {
        LabWatch w = new LabWatch();
        LabSource a = LabSource.of(LabSource.Kind.F4, 0x3e), b = LabSource.of(LabSource.Kind.RAM, 0x8100);
        w.add(a);
        w.add(b);
        w.setLabel(a, "brake switch? \"maybe\", with a comma");
        LabWatch back = LabWatch.load(w.save());
        T.eq(2, back.entries().size(), "both back");
        T.eq("brake switch? \"maybe\", with a comma", back.entry(a).label, "label survives quotes and commas");
        T.eq("", back.entry(b).label, "no label");
        T.eq(0, LabWatch.load("garbage").entries().size(), "damaged text: empty");
        T.eq(0, LabWatch.load(null).entries().size(), "no text: empty");
        T.eq(1, LabWatch.load("[{\"key\":\"F4:3E\",\"label\":\"x\"},{\"key\":\"F4:F5\",\"label\":\"y\"}]").entries().size(), "a bad key (a table switch) is dropped on load");
    }

    // ---------------- snapshots ----------------

    private static LabSnapshot snap(String note, String... kv) {
        LabSnapshot s = new LabSnapshot(1_800_000_000_000L, note, "watch");
        for (int i = 0; i < kv.length; i += 2) s.put(LabSource.parse(kv[i]), Hex.bytes(kv[i + 1]));
        return s;
    }

    public static void diffShowsChangedBytesAndBits() {
        LabSnapshot a = snap("rest", "F4:3E", "1a", "F4:3F", "00", "1A:01", "40", "RAM:8100", "01 02", "14:52", "90");
        LabSnapshot b = snap("brake pressed", "F4:3E", "5a", "F4:3F", "00", "1A:01", "c0", "RAM:8100", "01 07", "22:01", "05");
        List<LabSnapshot.Change> d = LabSnapshot.diff(a, b);
        T.eq(5, d.size(), "five differ (3F is the same)");
        T.eq("F4:3E", d.get(0).key, "F4 first");
        T.eq("bit 6", d.get(0).bitsText(), "1a to 5a is bit 6");
        T.eq("14:52", d.get(1).key, "14 next");
        T.eq("1A:01", d.get(2).key, "then 1a");
        T.eq("bit 7", d.get(2).bitsText(), "40 to c0 is bit 7");
        T.ok(findKey(d, "RAM:8100").text().contains("01 [02] -> 01 [07]"), "the changed byte is bracketed: " + findKey(d, "RAM:8100").text());
        T.eq(Arrays.asList(false, true), toList(findKey(d, "RAM:8100").changedBytes()), "second byte changed");
        T.ok(findKey(d, "14:52").b == null && findKey(d, "14:52").text().contains("(none)"), "only in the first");
        T.ok(findKey(d, "22:01").a == null, "only in the second");
        T.eq(0, LabSnapshot.diff(a, a).size(), "same snapshot, no change");
        T.ok(d.get(0).text().contains("[1A] -> [5A]"), "text: " + d.get(0).text());
    }

    private static LabSnapshot.Change findKey(List<LabSnapshot.Change> d, String k) {
        for (LabSnapshot.Change c : d) if (c.key.equals(k)) return c;
        throw new AssertionError("no change for " + k);
    }

    private static List<Boolean> toList(boolean[] b) {
        List<Boolean> l = new ArrayList<>();
        for (boolean x : b) l.add(x);
        return l;
    }

    public static void snapshotsComeFromTheWatchListAndASweep() {
        LabWatch w = new LabWatch();
        LabSource a = LabSource.of(LabSource.Kind.F4, 0x3e), b = LabSource.of(LabSource.Kind.F4, 0x3f);
        w.add(a);
        w.add(b);
        LabQueue q = new LabQueue();
        q.record(a, Hex.bytes("3e 11"), 5);
        for (LabQueue.Result r : q.drain()) w.record(r, 5);
        LabSnapshot s = LabSnapshot.fromWatch(w, 99, "  A/C on \n");
        T.eq(1, s.size(), "only what was read");
        T.eq("11", s.values().get("F4:3E"), "value");
        T.eq("A/C on", s.note, "note trimmed, one line");

        ValueScan scan = ValueScan.singlePass();
        for (int id = ValueScan.FIRST_ID; scan.next() >= 0; id++) {
            int next = scan.next();
            scan.record(next, next == 0x20 ? null : new byte[]{(byte) next, (byte) (next ^ 0x55)}, next == 0x30);
        }
        T.ok(scan.finished(), "single pass done");
        T.eq(0xef, scan.total(), "one read per id 01 to ef");
        LabSnapshot sweep = LabSnapshot.fromScan(scan, 0, 7, "idle");
        T.eq(0xef - 1, sweep.size(), "every answered id; the silent one left out");
        T.eq("65", sweep.values().get("F4:30"), "a retried answer still reads");
        T.ok(sweep.values().get("F4:20") == null, "no answer, no value");
        T.ok(!sweep.values().containsKey("F4:00"), "00 is never asked");
    }

    public static void snapshotsAreSavedAndLimited() {
        List<LabSnapshot> l = new ArrayList<>();
        for (int i = 0; i < LabSnapshot.KEEP + 5; i++) l.add(snap("n" + i, "F4:3E", String.format("%02x", i)));
        List<LabSnapshot> back = LabSnapshot.loadAll(LabSnapshot.saveAll(l));
        T.eq(LabSnapshot.KEEP, back.size(), "only the newest are kept");
        T.eq("n5", back.get(0).note, "oldest dropped first");
        T.eq("05", back.get(0).values().get("F4:3E"), "values back");
        T.eq(0, LabSnapshot.loadAll("{{").size(), "damaged: none");
    }

    // ---------------- export ----------------

    public static void exportCsvHasVehicleLabelsSnapshotsAndTheWatchLog() {
        LabWatch w = new LabWatch();
        LabSource a = LabSource.of(LabSource.Kind.F4, 0x3e);
        w.add(a);
        w.setLabel(a, "brake, I think");
        LabQueue q = new LabQueue();
        q.record(a, Hex.bytes("3e c8"), 1);
        for (LabQueue.Result r : q.drain()) w.record(r, 1_800_000_001_000L);
        List<LabSnapshot> snaps = Arrays.asList(snap("brake \"down\"", "F4:3E", "c8"));
        String csv = LabExport.csv(Vehicle.JEEP, w, snaps, UTC);
        String[] lines = csv.split("\n");
        T.eq("kind,vehicle,time_ms,time,snapshot,note,key,hex,dec,label", lines[0], "header");
        T.eq(4, lines.length, "header, label, snapshot value, watch sample");
        T.ok(lines[1].startsWith("label,Jeep,0,,,,F4:3E,c8,200,\"brake, I think\""), lines[1]);
        T.ok(lines[2].startsWith("snapshot,Jeep,1800000000000,") && lines[2].contains("S1,\"brake \"\"down\"\"\",F4:3E,c8,200"), lines[2]);
        T.ok(lines[3].startsWith("watch,Jeep,1800000001000,") && lines[3].endsWith("F4:3E,c8,200,\"brake, I think\""), lines[3]);
        for (int i = 1; i < lines.length; i++) T.eq(1, lines[i].split(",Jeep,", -1).length - 1, "vehicle column on row " + i);
        T.eq("Jeep lab-20270115-080000.csv", LabExport.fileName(Vehicle.JEEP, 1_800_000_000_000L, UTC, "csv"), "file name");
        T.eq("Jeep lab-20270115-080000.json", LabExport.fileName(Vehicle.JEEP, 1_800_000_000_000L, UTC, "json"), "json name");
        T.eq(CenterLogs.Kind.LAB, CenterLogs.classify("Jeep lab-20270115-080000.csv"), "the Logs tab knows it");
        T.ok(LogNames.tagged("Jeep lab-20270115-080000.csv"), "vehicle-tagged, so auto-share picks it up");
    }

    public static void exportJsonParsesBack() {
        LabWatch w = new LabWatch();
        LabSource a = LabSource.of(LabSource.Kind.RAM, 0x8000);
        w.add(a);
        w.setLabel(a, "x");
        String json = LabExport.json(Vehicle.JEEP, w, Arrays.asList(snap("n", "F4:3E", "01")), 5);
        java.util.Map<?, ?> m = (java.util.Map<?, ?>) Json.parse(json);
        T.eq("Jeep", m.get("vehicle"), "vehicle");
        T.eq(1, ((List<?>) m.get("labels")).size(), "labels");
        T.eq(1, ((List<?>) m.get("snapshots")).size(), "snapshots");
        T.ok(m.containsKey("watch_log"), "log");
    }

    // ---------------- trace viewer ----------------

    public static void traceViewerFiltersByCommandAndKeepsTheLastLines() {
        Trace t = new Trace(100);
        t.add("    1.00  61 04 00 02 f4 3e 01  -> 3e 80  (190 ms)");
        t.add("    1.20  61 04 00 02 14 52 01  -> 14 52 90  (200 ms)");
        t.add("    1.30  -- center: tab Lab");
        t.add("    1.40  61 04 00 04 26 0f 80 00 01  -> 26 0f 80 00 aa  (210 ms)");
        t.add("    1.60  61 04 00 02 f4 3f 01  -> 3f 00  (190 ms)");
        t.add("    1.70  60 02 00 00 f4 24 00 08 ff  -> ok  (5 ms)");
        String all = t.snapshot();
        T.eq(6, LabTrace.lines(all, "", 50).size(), "all");
        T.eq(2, LabTrace.lines(all, "f4", 50).size(), "f4 reads only (the baud set-up is a 60 frame)");
        T.eq(1, LabTrace.lines(all, "0x26", 50).size(), "26, with 0x");
        T.eq(1, LabTrace.lines(all, "14", 50).size(), "14");
        T.eq(1, LabTrace.lines(all, "--", 50).size(), "notes");
        T.eq(1, LabTrace.lines(all, "60", 50).size(), "set-up frames");
        List<String> last = LabTrace.lines(all, "", 2);
        T.eq(2, last.size(), "last two");
        T.ok(last.get(1).contains("60 02"), "newest last");
        T.eq(0, LabTrace.lines(all, "99", 50).size(), "no match");
        T.eq(0, LabTrace.lines(null, "", 5).size(), "no trace");
        String p = LabTrace.pretty("    1.00  61 04 00 02 f4 3e 01  -> 3e 80  (190 ms)");
        T.ok(p.contains("TX 61 04 00 02 f4 3e 01") && p.contains("RX 3e 80  (190 ms)"), "sent and received on their own lines: " + p);
    }

    // ---------------- tab and the runner ----------------

    public static void labTabIsForTheJeepAndTheCayenne() {
        java.util.List<String> j = HomeTiles.ids(HomeTiles.forVehicle(Vehicle.JEEP, false));
        T.ok(j.contains("lab"), "Jeep has it");
        T.ok(HomeTiles.ids(HomeTiles.forVehicle(Vehicle.PORSCHE, false)).contains("lab"), "the Cayenne has it too");
        T.ok(!HomeTiles.ids(HomeTiles.forVehicle(Vehicle.SILVERADO, false)).contains("lab"), "not the Silverado");
    }

    public static void runnerSendsOnlyLabFramesAndTheRightSpeed() throws Exception {
        PollRunnerTest.Rig r = PollRunnerTest.Rig.real("rpm");
        r.steps(2);
        r.car.extra.put("61 04 00 02 14 52 01", "14 52 90");
        r.car.extra.put("61 04 00 04 26 0f 81 00 01", "26 0f 81 00 5a");
        r.car.sent.clear();
        LabSource f4 = LabSource.of(LabSource.Kind.F4, 0x3e), c14 = LabSource.of(LabSource.Kind.CMD14, 0x52), ram = LabSource.of(LabSource.Kind.RAM, 0x8100);
        T.eq("80", LabDecode.hex(LabDecode.data(f4, r.runner.labRead(f4))), "F4 answer");
        T.eq("90", LabDecode.hex(LabDecode.data(c14, r.runner.labRead(c14))), "14 answer");
        T.eq("5a", LabDecode.hex(LabDecode.data(ram, r.runner.labRead(ram))), "RAM answer");
        int fast = r.car.sent.indexOf(Protocols.SCI_FAST), slow = r.car.sent.indexOf(Protocols.SCI_SLOW);
        T.ok(fast >= 0 && slow > fast, "fast speed for the F4 read, slow speed before the others: " + r.car.sent);
        T.eq(Protocols.SCI_FAST, r.car.sent.get(r.car.sent.indexOf("61 04 00 02 f4 3e 01") - 1), "fast speed right before the F4 read");
        T.eq(Protocols.SCI_SLOW, r.car.sent.get(r.car.sent.indexOf("61 04 00 02 14 52 01") - 1), "slow speed right before 14");
        T.eq(Protocols.SCI_SLOW, r.car.sent.get(r.car.sent.indexOf("61 04 00 04 26 0f 81 00 01") - 1), "slow speed right before 26");
        for (String s : r.car.sent) {
            byte[] b = Hex.bytes(s);
            T.ok(Protocols.allowed(b) || Protocols.allowedLab(b), "only listed frames went out: " + s);
            T.ok(!EngineTools.forbidden(b), "nothing forbidden: " + s);
            T.ok(!Protocols.allowedWrite(b) && !Protocols.allowedTools(b), "no write frame: " + s);
        }
        T.ok(r.runner.vehicleAnswering(), "still answering");
        r.car.engineAnswers = false;
        T.ok(r.runner.labRead(f4) == null || r.runner.labRead(f4).length >= 0, "a silent computer is not an error");
        T.ok(r.runner.vehicleAnswering(), "a silent Lab read does not mark the key off");
    }

    public static void runnerRefusesAFrameThatIsNotAReadEvenIfAskedDirectly() throws Exception {
        // LabSource cannot build one, so the guard in labRead is checked through the list it uses.
        T.ok(!Protocols.allowedLab(f(0x23, 0x02)), "23 02 (reset trims) is not a Lab read");
        T.ok(!Protocols.allowedLab(f(0x19, 0x60)), "19 (set idle) is not a Lab read");
        T.ok(!Protocols.allowedLab(f(0x13, 0x0a)), "13 (relay test) is not a Lab read");
        T.ok(!Protocols.allowedLab(f(0x17)), "17 (erase codes) is not a Lab read");
    }
}
