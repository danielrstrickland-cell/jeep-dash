package com.strickland.jeepdash.core;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;

/** The per-drive code record and the read plan; the plan is replayed over the real Dec 16 2026 drive (engine speed, road speed and the Codes gauge only). */
public class CodeDrivesTest {
    private static final TimeZone NY = TimeZone.getTimeZone("America/New_York");
    /** Dec 16 2026 5:22:00 PM in West Palm Beach. */
    private static final long START = 1797459720000L;

    private static List<String> realDrive() throws IOException {
        String name = "core/src/test/data/jeep-drive-20261216-1722-rpm-speed.csv";
        for (String base : new String[]{"", "../"}) {
            File f = new File(base + name);
            if (f.isFile()) return Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
        }
        throw new IOException(name + " not found from " + new File(".").getAbsolutePath());
    }

    private static Double num(String s) { return s.isEmpty() ? null : Double.valueOf(s); }

    /**
     * The real drive: the app that made it read the codes once, at the key-on after the 5:54 PM stop, 32:37 in (the
     * Codes gauge's first value). The plan would have read them at the first stop (0:33 in; the Jeep pulled away after 8 s), then at a stop after 10 minutes,
     * never moving and never while the engine was cranking or dying.
     */
    public static void planOverTheRealDec16DriveReadsAtTheStartAndOnlyStopped() throws IOException {
        List<String> rows = realDrive();
        T.eq("time_ms,rpm,speed,code_count", rows.get(0), "header");
        CodeReadPlan plan = new CodeReadPlan();
        plan.driveStarted(0);
        List<Long> asks = new ArrayList<>();
        long firstGauge = -1, keyOnRead = -1;
        Double rpm = null, speed = null;
        long rpmAt = 0, speedAt = 0;
        for (int i = 1; i < rows.size(); i++) {
            String[] f = rows.get(i).split(",", -1);
            long t = Long.parseLong(f[0]);
            if (!f[1].isEmpty()) { rpm = num(f[1]); rpmAt = t; }
            if (!f[2].isEmpty()) { speed = num(f[2]); speedAt = t; }
            if (!f[3].isEmpty() && firstGauge < 0) firstGauge = t;
            if (firstGauge == t) { keyOnRead = t; plan.done(t, true); }        // the read the app really made (the key-on check's)
            Double r = t - rpmAt <= 3000 ? rpm : null, s = t - speedAt <= 3000 ? speed : null;      // a reading older than 3 s is not fresh
            if (plan.want(t, r, s)) {
                asks.add(t);
                T.ok(s != null && s < 0.5, "asked only at a standstill, at " + t);
                T.ok(r != null && (r <= CodeReadPlan.CRANK_LO_RPM || r >= CodeReadPlan.CRANK_HI_RPM), "not while cranking, at " + t);
                plan.done(t + 1000, true);
            }
        }
        T.eq(1957179L, keyOnRead, "the real drive's only read: 32:37 in");
        T.eq(32874L, asks.get(0), "the Jeep pulled away 8 s in, so the first read is at its first 5 s stop, 0:33 in");
        for (int i = 1; i < asks.size(); i++) T.ok(asks.get(i) - asks.get(i - 1) >= CodeReadPlan.REPEAT_MS, "at least 10 min apart: " + asks);
        T.ok(asks.size() >= 2 && asks.size() <= 4, "a few reads in a 39 min drive: " + asks);
        for (long a : asks) T.ok(Math.abs(a - keyOnRead) > 1000 && !(a > keyOnRead && a - keyOnRead < CodeReadPlan.REPEAT_MS), "the key-on read counts as a read: " + asks);
    }

    public static void planWaitsForAStopAndRetriesAfterNoAnswer() {
        CodeReadPlan p = new CodeReadPlan();
        T.ok(!p.want(60_000, 700.0, 0.0), "no drive log: nothing asked");
        p.driveStarted(0);
        T.ok(!p.want(20_000, 1800.0, 30.0), "moving");
        T.ok(!p.want(21_000, 700.0, 0.0), "just stopped");
        T.ok(!p.want(23_000, 200.0, 0.0), "cranking or dying resets the wait");
        T.ok(!p.want(24_000, 700.0, 0.0), "stopped again");
        T.ok(!p.want(26_000, null, 0.0), "no engine speed reading");
        T.ok(!p.want(27_000, 700.0, 0.0) && !p.want(31_000, 700.0, 0.0), "under 5 s stopped");
        T.ok(p.want(32_000, 700.0, 0.0), "5 s stopped: ask");
        T.ok(!p.want(33_000, 700.0, 0.0), "asked once until it is done");
        p.done(34_000, false);
        T.ok(!p.want(60_000, 700.0, 0.0), "no answer: wait a minute");
        T.ok(p.want(94_000, 700.0, 0.0), "then try again");
        p.done(95_000, true);
        T.ok(!p.want(95_000 + CodeReadPlan.REPEAT_MS - 1000, 0.0, 0.0), "not yet 10 min");
        T.ok(p.want(95_000 + CodeReadPlan.REPEAT_MS, 0.0, 0.0), "10 min on, engine off at a stop: ask");
        p.driveEnded();
        T.ok(!p.want(9_000_000, 700.0, 0.0), "log closed: nothing asked");
    }

    public static void drivesFoldEqualReadsAndSayWhatIsNewAndGone() {
        CodeDrives c = new CodeDrives();
        c.record(0, 5, 5, Arrays.asList(1));
        c.record(START, START + 10_000, 10_000, null);
        T.ok(c.isEmpty(), "no drive log or no answer: not kept");
        long d1 = START - 86_400_000L;
        c.record(d1, d1 + 12_000, 12_000, Arrays.asList(0x2B, 0x2B));
        c.record(d1, d1 + 700_000, 700_000, Arrays.asList(0x2B));
        c.named(d1, "Jeep Tue Dec 15 5.22pm, 20 min drive.csv");
        c.record(START, START + 12_000, 12_000, Arrays.asList(0x2B));
        c.record(START, START + 1_957_179, 1_957_179, Arrays.asList(0x2B, 0x6A));
        c.record(START, START + 2_300_000, 2_300_000, Arrays.asList(0x6A));
        List<CodeDrives.Drive> ds = c.drives();
        T.eq(2, ds.size(), "two drives");
        CodeDrives.Drive today = ds.get(0), before = ds.get(1);
        T.eq(START, today.startMs, "newest first");
        T.eq(1, before.reads.size(), "equal reads fold into one");
        T.eq(2, before.reads.get(0).count, "counted");
        T.eq(700_000L, before.reads.get(0).lastLogMs, "last time kept");
        T.eq(Arrays.asList(0x2B), before.codes(), "listed once");
        T.eq(0, c.newIn(before).size(), "nothing to compare the oldest drive with");
        T.eq(Arrays.asList(0x6A), c.newIn(today), "new against the drive before");
        T.eq(Arrays.asList(0x2B), c.goneIn(today), "gone by the last read");
        T.eq("2 codes, 1 new, 1 gone", c.driveLine(today), "line");
        T.eq("1 code", c.driveLine(before), "line, oldest");
        T.eq(Arrays.asList(today, before).size(), c.drivesWith(0x2B).size(), "both drives had it");
        T.eq(1, c.drivesWith(0x6A).size(), "one drive");

        CodeDrives.Moment m = c.lastSet(0x6A);
        T.ok(m.drive == today && m.read.logMs == 1_957_179 && m.duringDrive(), "set during today's drive");
        T.eq(12_000L, m.before.lastLogMs, "the read before it");
        T.eq("First read 32:37 into the Dec 16, 5:22 PM drive (5:54 PM). The read before, at 0:12 (5:22 PM), did not have it, so it set in that part of the drive log.",
                c.setLine(0x6A, NY), "words, during the drive");
        CodeDrives.Moment old = c.lastSet(0x2B);
        T.ok(old.drive == before && old.before == null, "already there at the oldest read");
        T.eq("First read 0:12 into the Dec 15, 5:22 PM drive (5:22 PM). It was already stored at the oldest read on record, so when it set is not known.",
                c.setLine(0x2B, NY), "words, unknown");
        T.ok(c.lastSet(0x01) == null && c.setLine(0x01, NY) == null, "never read");

        long d3 = START + 86_400_000L;
        c.record(d3, d3 + 11_000, 11_000, Arrays.asList(0x6A, 0x2B));
        T.eq("First read 0:11 into the Dec 17, 5:22 PM drive (5:22 PM). It was not stored at the read before (Dec 16, 6:00 PM), so it set between the two.",
                c.setLine(0x2B, NY), "words, came back between drives");
        T.eq("1:02:05", CodeDrives.logClock(3_725_000), "hours");
        T.eq("", CodeDrives.logClock(-1), "no log time");
    }

    public static void drivesRoundTripCsvAndBounds() {
        CodeDrives c = new CodeDrives();
        c.record(START, START + 12_000, 12_000, Collections.<Integer>emptyList());
        c.record(START, START + 1_957_179, 1_957_179, Arrays.asList(0x2B, 0x6A));
        c.named(START, "Jeep Wed Dec 16 5.22pm, 39 min drive.csv");
        CodeDrives back = CodeDrives.parse(c.toText());
        T.eq(c.toText(), back.toText(), "round trip");
        T.eq("Jeep Wed Dec 16 5.22pm, 39 min drive.csv", back.drives().get(0).logName, "name with its comma");
        T.eq(0, back.drives().get(0).reads.get(0).codes.size(), "an empty read stays a read");
        T.eq("no codes", CodeDrives.parse("code-drives 1\nD," + START + ",\nR,1,1,1,1,1,\n").driveLine(CodeDrives.parse("code-drives 1\nD," + START + ",\nR,1,1,1,1,1,\n").drives().get(0)), "no codes");
        T.ok(CodeDrives.parse("junk").isEmpty() && CodeDrives.parse(null).isEmpty(), "bad text is empty");
        T.eq(1, CodeDrives.parse("code-drives 1\nD,5,x\nR,bad\nR,1,1,1,1,1,7 8\nnope\n").drives().get(0).reads.size(), "damaged lines skipped");
        String csv = c.csv(c.drives().get(0), NY);
        String[] lines = csv.split("\n");
        T.eq(3, lines.length, "header and two rows");
        T.eq("2026-12-16 17:22:12,12.0,2026-12-16 17:22:12,12.0,1,0,,", lines[1], "first read: no codes, nothing earlier to compare");
        T.ok(lines[2].startsWith("2026-12-16 17:54:37,1957.2,") && lines[2].endsWith("," + CodeDrives.labels(Arrays.asList(0x2B, 0x6A))), "second row lists both as new: " + lines[2]);
        for (int i = 0; i < CodeDrives.MAX_DRIVES + 5; i++) c.record(START + (i + 1) * 3_600_000L, START + (i + 1) * 3_600_000L + 1, 1, Arrays.asList(i));
        T.eq(CodeDrives.MAX_DRIVES, c.drives().size(), "bounded");
        T.ok(c.drive(START) == null, "oldest dropped");
    }
}
