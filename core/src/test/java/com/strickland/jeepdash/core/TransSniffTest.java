package com.strickland.jeepdash.core;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * The trans sniff drive: what it may read, its schedule, the file, and the report. The report is run over the owner's real
 * Dec 16 2026 drive (engine and road speed as logged). No recording of the transmission bytes themselves exists yet, so the
 * byte columns here are made from that same real drive (a bit that is set whenever the logged road speed is 3 mph or more, and
 * a byte that only counts) to prove the matching finds a relation that is really in the data and reports nothing for one that is not.
 */
public class TransSniffTest {
    /** Engine rpm per mph in 4th with the converter locked, from the owner's earlier logs. */
    private static final double TOP = 31.8;

    private static List<String> realDrive() throws IOException {
        String name = "core/src/test/data/jeep-drive-20261216-1722-rpm-speed.csv";
        for (String base : new String[]{"", "../"}) {
            File f = new File(base + name);
            if (f.isFile()) return Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
        }
        throw new IOException(name + " not found from " + new File(".").getAbsolutePath());
    }

    public static void everySourceIsALabRead() {
        List<LabSource> all = TransSniff.sources();
        T.eq(11, all.size(), "sources");
        for (LabSource s : all) {
            T.ok(Protocols.allowedLab(s.frame()), s.key() + " is on the Lab's read list");
            T.ok(!EngineTools.forbidden(s.frame()), s.key() + " is not a write");
            int cmd = s.frame()[4] & 0xff;
            T.ok(cmd == 0xf4 || cmd == 0x14, s.key() + " is an F4 or 14 read");
            T.ok(!TransSniff.what(s.key()).isEmpty() && !TransSniff.what(s.key()).contains(","), s.key() + " has a plain name");
        }
    }

    public static void readsTheTwoBitFieldsEveryRound() {
        TransSniff t = new TransSniff();
        T.eq(null, t.next(0, true), "nothing before start");
        t.start(1000, 5000, TOP);
        T.eq(null, t.next(1000, false), "nothing on the generic line");
        long now = 1000;
        int d4 = 0, d6 = 0, other = 0;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < 27; i++) {
            LabSource s = t.next(now, true);
            T.ok(s != null, "one is due");
            T.eq(null, t.next(now + TransSniff.GAP_MS - 1, true), "and no other inside the gap");
            if (s.key().equals("F4:D4")) d4++; else if (s.key().equals("F4:D6")) d6++; else other++;
            seen.add(s.key());
            now += TransSniff.GAP_MS;
        }
        T.eq(9, d4, "d4 every third read");
        T.eq(9, d6, "d6 every third read");
        T.eq(11, seen.size(), "every source came round in 27 reads");
        t.stop(now, null);
        T.eq(null, t.next(now + 5000, true), "nothing after stop");
    }

    public static void endsByItself() {
        TransSniff t = new TransSniff();
        t.start(0, 0, 0);
        T.eq(null, t.due(1000), "carries on");
        T.ok(t.due(TransSniff.SILENT_MS) != null, "silent computer ends it");
        t.record(LabSource.parse("F4:D4"), new byte[]{1}, TransSniff.SILENT_MS - 1, null, null, null, null, null);
        T.eq(null, t.due(TransSniff.SILENT_MS + 5), "an answer keeps it going");
        t.record(LabSource.parse("F4:D4"), null, TransSniff.SILENT_MS, null, null, null, null, null);
        T.eq(1, t.size(), "no answer, no row");
        T.ok(t.due(TransSniff.MAX_MS) != null, "time limit");
        T.ok(TransSniff.withInputs(new java.util.HashSet<>(), true).contains("speed"), "road speed is read while recording");
        T.ok(TransSniff.withInputs(new java.util.HashSet<>(), false).isEmpty(), "and nothing is added otherwise");
        T.eq("Jeep trans-sniff-20261216-172200.csv", TransSniff.fileName(Vehicle.JEEP, 1797459720000L, java.util.TimeZone.getTimeZone("America/New_York"), "csv"), "file name");
        T.eq(CenterLogs.Kind.LAB, CenterLogs.classify("Jeep trans-sniff-20261216-172200.csv"), "listed with the Lab files");
    }

    /** The real drive replayed through a recording: the logged rpm and mph beside each answer. */
    private static String replay() throws IOException {
        TransSniff t = new TransSniff();
        t.start(0, 1797459720000L, TOP);
        List<LabSource> src = TransSniff.sources();
        int i = 0;
        for (String line : realDrive()) {
            String[] c = line.split(",", -1);
            if (c[0].equals("time_ms") || c[1].isEmpty() || c[2].isEmpty()) continue;
            long ms = Long.parseLong(c[0]);
            double rpm = Double.parseDouble(c[1]), mph = Double.parseDouble(c[2]);
            // from the real readings: bit 2 set at 3 mph and over (bit 0 always set), and a byte that only counts
            t.record(src.get(0), new byte[]{(byte) (mph >= 3 ? 0x05 : 0x01)}, ms, rpm, mph, null, null, null);
            t.record(src.get(1), new byte[]{(byte) (i++ & 0xff)}, ms + 300, rpm, mph, null, null, null);
        }
        t.stop(0, null);
        return t.csv(Vehicle.JEEP);
    }

    public static void reportOnTheRealDrive() throws IOException {
        String csv = replay();
        T.ok(csv.startsWith(TransSniff.HEADER + "\n"), "header");
        String row = csv.split("\n")[1];
        T.eq(12, row.split(",", -1).length, "twelve columns: " + row);
        T.ok(row.startsWith("0,F4:D4,trans shift and solenoid flags ($605),01,1,747.3,0.00,,,,31.800,Jeep"), "first row: " + row);

        TransSniffReport r = TransSniffReport.analyze(csv);
        T.ok(r.rows > 4000, "both answers of every logged second: " + r.rows);
        T.ok(r.gearingLearned, "gearing came from the file");
        // what the 39 minute city drive really held (rpm per mph: a peak at 31 = 4th locked, 43 to 46 = 3rd)
        T.ok(r.seconds.get("stopped") > 120, "stops: " + r.seconds);
        T.ok(r.seconds.get("4th gear (overdrive)") > 120, "4th: " + r.seconds);
        T.ok(r.seconds.get("3rd gear") > 120, "3rd: " + r.seconds);
        T.ok(r.seconds.get("converter locked") > 30, "locked: " + r.seconds);
        T.ok(r.shifts > 20 && r.lockups > 3, "shifts " + r.shifts + ", lockups " + r.lockups);

        TransSniffReport.Match best = r.matches.get(0);
        T.eq("F4:D4", best.source, "the bit made from road speed is found");
        T.eq(2, best.bit, "bit");
        T.eq("moving", best.state, "state");
        T.ok(!best.inverted && best.agreement > 0.99, "agreement " + best.agreement);
        for (TransSniffReport.Match m : r.matches) {
            T.ok(!(m.source.equals("F4:D4") && m.bit == 0), "a bit that never changes is never a match");
            T.ok(!(m.source.equals("F4:D6") && m.agreement >= TransSniffReport.STRONG), "the counting byte gives no strong match: bit " + m.bit + " " + m.state + " " + m.agreement);
        }
        T.ok(r.follows.isEmpty(), "neither byte follows a reading: " + r.follows.size());
        T.eq(java.util.Arrays.asList("F4:D4", "F4:D6"), r.changed(), "both changed");
        String text = r.text();
        T.ok(text.contains("F4:D4  bit 2 is set while moving"), text);
        T.ok(text.contains("candidates, confirm on a second drive"), "says what a match is");
    }

    public static void reportSaysWhenTheDriveIsTooShort() {
        TransSniff t = new TransSniff();
        t.start(0, 0, 0);
        for (int i = 0; i < 30; i++) t.record(LabSource.parse("F4:D4"), new byte[]{0x40}, i * 500L, 700.0, 0.0, 0.0, 45.0, 190.0);
        TransSniffReport r = TransSniffReport.analyze(t.csv(Vehicle.JEEP));
        T.ok(!r.gearingLearned, "no gearing in the file");
        T.ok(r.matches.isEmpty(), "a parked recording matches nothing");
        String text = r.text();
        T.ok(text.contains("Under 20 s in 4th") && text.contains("gearing is not learned"), text);
        T.ok(TransSniffReport.analyze("").text().contains("Nothing was recorded"), "empty");
    }

    // ---------------- wide drive and sections ----------------

    public static void wideReadsEveryUnmappedValueAndNothingElse() {
        List<LabSource> un = TransSniff.unmapped();
        java.util.Set<Integer> known = Catalog.jeepSciIds();
        T.ok(known.contains(0x0a) && known.contains(0x0c) && known.contains(0x12), "rpm, speed and throttle are mapped");
        T.ok(un.size() > 100 && un.size() < 239, "unmapped ids: " + un.size());
        for (LabSource s : un) {
            T.ok(s.kind == LabSource.Kind.F4 && Protocols.allowedLab(s.frame()), s.key() + " is a Lab F4 read");
            T.ok(!known.contains(s.addr), s.key() + " is not a value the dash already decodes");
            T.ok(TransSniff.ram(s.addr) != TransSniff.DEAD_RAM, s.key() + " is not a placeholder");
        }
        for (int dead : new int[]{0x30, 0x31, 0x61, 0x92, 0xe7, 0xef}) T.ok(!un.contains(LabSource.of(LabSource.Kind.F4, dead)), "placeholder " + dead);
        T.ok(un.contains(LabSource.parse("F4:D4")) && un.contains(LabSource.parse("F4:D6")), "the trans bit fields are in it");
        T.eq(0x605, TransSniff.ram(0xd4), "d4 reads $605");
        T.eq(0x3D3, TransSniff.ram(0xd6), "d6 reads $3D3");
        T.eq(0x5C, TransSniff.ram(0x0a), "0a reads $5C (engine speed)");
        T.eq("unmapped ($888)", TransSniff.what("F4:01"), "name of an unmapped id");
        T.eq("unmapped ($6EE) flash trace: output driver bits: ASD and fuel pump relays", TransSniff.what("F4:40"), "the flash trace's hint rides along");
        T.eq("", TransSniff.traceHint(0x01), "no hint where the trace has none");
        int hinted = 0;
        for (LabSource s : un) { T.ok(!TransSniff.what(s.key()).contains(","), "plain name for the CSV: " + s.key()); if (!TransSniff.traceHint(s.addr).isEmpty()) hinted++; }
        T.ok(hinted >= 40, "unmapped values the trace has a hint for: " + hinted);

        TransSniff.Plan w = TransSniff.Plan.wide();
        TransSniff t = new TransSniff();
        t.start(0, 0, 0, w);
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        long now = 0;
        for (int i = 0; i < un.size(); i++, now += TransSniff.GAP_MS) seen.add(t.next(now, true).key());
        T.eq(un.size(), seen.size(), "one pass reads each once");
        T.near(un.size() * 0.45, w.secondsPerValue(), 0.01, "seconds per value");
        T.ok(t.status(now).startsWith("Wide: recording"), t.status(now));
        T.eq("Jeep sniff-wide-20261216-172200.csv", TransSniff.fileName(Vehicle.JEEP, w.tag, 1797459720000L, java.util.TimeZone.getTimeZone("America/New_York"), "csv"), "file name");
        T.eq(CenterLogs.Kind.LAB, CenterLogs.classify("Jeep sniff-section-2of7-20261216-172200.csv"), "listed with the Lab files");
    }

    public static void sectionsAreMemoryNeighboursOfTheSizePicked() {
        List<String> moving = new java.util.ArrayList<>();
        for (LabSource s : TransSniff.unmapped().subList(0, 40)) moving.add(s.key());
        moving.add("14:52");                                    // not an F4 id: never in a section
        moving.add("F4:D4");
        List<List<LabSource>> six = TransSniff.sections(moving, 6), twelve = TransSniff.sections(moving, 12);
        T.eq(7, six.size(), "41 values in sixes");
        T.eq(4, twelve.size(), "41 values in twelves");
        int last = -1, n = 0;
        for (List<LabSource> sec : six) {
            T.ok(sec.size() <= 6, "at most six");
            for (LabSource s : sec) { T.ok(TransSniff.ram(s.addr) >= last, "in memory order"); last = TransSniff.ram(s.addr); n++; }
        }
        T.eq(41, n, "every moving F4 value is in exactly one section");
        TransSniff.Plan p = TransSniff.Plan.section(2, moving, 6);
        T.eq("Section 2 of 7", p.title, "title");
        T.eq("sniff-section-2of7", p.tag, "tag");
        T.near(2.7, p.secondsPerValue(), 0.01, "six values: each every 2.7 s");
        T.near(5.4, TransSniff.Plan.section(1, moving, 12).secondsPerValue(), 0.01, "twelve: every 5.4 s");
        T.eq(null, TransSniff.Plan.section(8, moving, 6), "no section 8");
        T.eq(null, TransSniff.Plan.section(1, new java.util.ArrayList<String>(), 6), "no sections before a wide drive");
    }

    /** The real drive through a section recording: a byte made from the logged road speed must come out as following mph, and a constant as never changed. */
    public static void reportSaysWhatAValueFollowsOnTheRealDrive() throws IOException {
        TransSniff t = new TransSniff();
        List<String> keys = java.util.Arrays.asList("F4:01", "F4:02", "F4:03");
        t.start(0, 0, TOP, TransSniff.Plan.section(1, keys, 6));
        int i = 0;
        for (String line : realDrive()) {
            String[] c = line.split(",", -1);
            if (c[0].equals("time_ms") || c[1].isEmpty() || c[2].isEmpty()) continue;
            long ms = Long.parseLong(c[0]);
            double rpm = Double.parseDouble(c[1]), mph = Double.parseDouble(c[2]);
            int k = i++ % 3;
            byte b = k == 0 ? (byte) Math.round(mph * 2) : k == 1 ? (byte) Math.min(255, Math.round(rpm / 16)) : 0x42;
            t.record(LabSource.parse(keys.get(k)), new byte[]{b}, ms, rpm, mph, null, null, null);
        }
        TransSniffReport r = TransSniffReport.analyze(t.csv(Vehicle.JEEP));
        T.eq(java.util.Arrays.asList("F4:01", "F4:02"), r.changed(), "the constant is not in the changed list");
        boolean mph = false, rpmF = false;
        for (TransSniffReport.Follows f : r.follows) {
            if (f.source.equals("F4:01") && f.signal.equals("mph")) { mph = true; T.near(2.0, f.perUnit, 0.01, "two counts per mph"); T.ok(f.r > 0.999, "r " + f.r); }
            if (f.source.equals("F4:02") && f.signal.equals("rpm")) { rpmF = true; T.near(1 / 16.0, f.perUnit, 0.001, "a count per 16 rpm"); }
            T.ok(!f.source.equals("F4:03"), "a constant follows nothing");
            T.ok(!f.signal.equals("throttle") && !f.signal.equals("coolant"), "no reading, no claim");
        }
        T.ok(mph && rpmF, "both relations found");
        String text = r.text("Section 1 of 1 sniff report");
        T.ok(text.startsWith("Section 1 of 1 sniff report\n"), "title");
        T.ok(text.contains("high: follows mph") && text.contains("Never changed (1 of 3 sources, source=value)\n  F4:03=42"), text);
    }

    // ---------------- the drives in order ----------------

    /** One drive of a plan over the real Dec 16 readings; {@code byteOf} makes each source's byte from the logged rpm and mph. */
    private interface ByteOf { int of(String key, double rpm, double mph, int n); }

    private static TransSniffReport drive(TransSniff.Plan plan, ByteOf b, int maxRows) throws IOException {
        TransSniff t = new TransSniff();
        t.start(0, 0, TOP, plan);
        List<LabSource> src = plan.sources();
        int i = 0;
        for (String line : realDrive()) {
            String[] c = line.split(",", -1);
            if (c[0].equals("time_ms") || c[1].isEmpty() || c[2].isEmpty()) continue;
            if (i >= maxRows) break;
            double rpm = Double.parseDouble(c[1]), mph = Double.parseDouble(c[2]);
            LabSource s = src.get(i % src.size());
            t.record(s, new byte[]{(byte) b.of(s.key(), rpm, mph, i / src.size())}, Long.parseLong(c[0]), rpm, mph, null, null, null);
            i++;
        }
        return TransSniffReport.analyze(t.csv(Vehicle.JEEP));
    }

    public static void theDrivesNarrowByThemselves() throws IOException {
        SniffCampaign c = new SniffCampaign();
        TransSniff.Plan wide = c.next();
        T.eq("sniff-wide", wide.tag, "the wide drive first");
        T.ok(c.nextLine().startsWith("Next: wide drive ("), c.nextLine());
        // made from the real drive: 20 unmapped values change (01 follows mph, 02 follows rpm, the rest count), the others stand still
        List<LabSource> un = TransSniff.unmapped();
        java.util.Set<String> live = new java.util.HashSet<>();
        for (LabSource s : un.subList(0, 20)) live.add(s.key());
        ByteOf b = (key, rpm, mph, n) -> !live.contains(key) ? 0x10 : key.equals("F4:01") ? (int) Math.round(mph * 2)
                : key.equals("F4:02") ? (int) Math.min(255, Math.round(rpm / 16)) : key.equals("F4:03") ? 0x33 + (n == 2 ? 1 : 0) : (n * 7 + key.hashCode()) & 0x7f;

        T.ok(c.apply(wide, drive(wide, b, 300)).startsWith("Too short to count"), "a short wide drive does not count");
        T.eq(-1, c.stage(), "still on the wide drive");
        T.eq("", c.apply(TransSniff.Plan.trans(), drive(TransSniff.Plan.trans(), b, 2000)), "a Trans recording changes nothing");
        String said = c.apply(wide, drive(wide, b, 5000));
        T.ok(said.startsWith("Wide drive done: 20 of " + un.size() + " values changed. Next: 2 sections of 12."), said);
        T.eq(0, c.stage(), "sections of 12 next");

        c = SniffCampaign.load(c.save());                       // survives the app closing
        TransSniff.Plan s1 = c.next();
        T.eq("Section 1 of 2", s1.title, "first section");
        T.eq(12, s1.sources().size(), "twelve values");
        T.ok(c.apply(s1, drive(s1, b, 100)).startsWith("Too short to count"), "a short section does not count");
        T.eq("Section 1 of 2", c.next().title, "and comes round again");
        said = c.apply(s1, drive(s1, b, 5000));
        T.ok(said.startsWith("Section 1 of 2 done: ") && said.contains("Next: Section 2 of 2"), said);
        TransSniff.Plan s2 = c.next();
        T.eq(8, s2.sources().size(), "the other eight");
        // on its own section drive one value stands still: it is dropped (sections go by memory address, so pick one that is in this one)
        String pick = null;
        for (LabSource s : s2.sources()) if (!s.key().equals("F4:01") && !s.key().equals("F4:02")) { pick = s.key(); break; }
        final String still = pick;
        ByteOf b2 = (key, rpm, mph, n) -> key.equals(still) ? 0x55 : b.of(key, rpm, mph, n);
        said = c.apply(s2, drive(s2, b2, 5000));
        T.ok(said.contains("1 did not change") && said.contains("sections of 6"), said);
        T.ok(c.findings().get("F4:01").startsWith("high: follows mph"), "explained: " + c.findings().get("F4:01"));
        T.ok(c.findings().get("F4:02").startsWith("high: follows rpm"), "explained: " + c.findings().get("F4:02"));
        T.eq(1, c.stage(), "sections of 6 next");
        T.ok(c.findings().get(still).startsWith("changes rarely"), "dropped");
        T.eq(17, c.open().size(), "20 less two explained and one dropped");

        c = SniffCampaign.load(c.save());
        int drives = 0;
        while (!c.finished() && drives < 20) {
            TransSniff.Plan p = c.next();
            T.ok(p.sources().size() <= (c.stage() == 1 ? 6 : 3), "section size " + p.sources().size() + " at stage " + c.stage());
            for (LabSource s : p.sources()) T.ok(Protocols.allowedLab(s.frame()), "only Lab reads");
            T.ok(!c.apply(p, drive(p, b, 5000)).isEmpty(), "counted");
            drives++;
        }
        T.eq(3 + 6, drives, "17 values: three drives of 6, then six of 3");
        T.ok(c.finished() && c.next() == null, "finished");
        T.eq(17, c.open().size(), "the counting bytes stay unknown");
        String sum = c.summary();
        T.ok(sum.contains("All sections done: 3 values settled, 17 still unknown") && sum.contains("Still unknown (17)") && sum.contains("F4:01  unmapped ($888)  high: follows mph"), sum);
        T.eq(-1, SniffCampaign.load("junk").stage(), "junk starts over");
        T.eq(-1, SniffCampaign.load(null).stage(), "nothing saved starts with the wide drive");
    }

    public static void guessesNameTheNeighbourAndTheScale() throws IOException {
        int near = -1;
        for (LabSource s : TransSniff.unmapped()) if (!TransSniff.neighbour(s.addr, 4).isEmpty()) { near = s.addr; break; }
        T.ok(near > 0, "some unmapped value has a mapped neighbour");
        T.ok(TransSniff.neighbour(near, 4).matches(".+, [1-4] bytes? away"), TransSniff.neighbour(near, 4));
        T.eq("", TransSniff.neighbour(near, 0), "none within 0 bytes");
        TransSniff.Plan p = TransSniff.Plan.section(1, java.util.Arrays.asList("F4:01", "F4:02", "F4:03"), 3);
        TransSniffReport r = drive(p, (key, rpm, mph, n) -> key.equals("F4:01") ? (int) Math.round(mph * 2) : key.equals("F4:02") ? n & 0xff : n / 40 % 2, 5000);
        T.ok(r.guesses("F4:01").get(0).startsWith("high: follows mph (r +1.00") && r.guesses("F4:01").get(0).endsWith("one count is about 0.500 mph"), r.guesses("F4:01").toString());
        T.ok(r.guesses("F4:02").toString().contains("only counts up and rolls over: a counter or timer"), r.guesses("F4:02").toString());
        T.ok(r.guesses("F4:03").toString().contains("only two values: a flag or an on/off state"), r.guesses("F4:03").toString());
        T.eq("high", TransSniffReport.confidence(-0.96), "confidence");
        T.eq("low", TransSniffReport.confidence(0.7), "confidence");
        T.ok(r.text().contains("Best guess for each value that changed"), "the report has the guesses");
    }
}
