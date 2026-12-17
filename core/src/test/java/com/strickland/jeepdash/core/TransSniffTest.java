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
        t.record(LabSource.parse("F4:D4"), new byte[]{1}, TransSniff.SILENT_MS - 1, null, null, null, null);
        T.eq(null, t.due(TransSniff.SILENT_MS + 5), "an answer keeps it going");
        t.record(LabSource.parse("F4:D4"), null, TransSniff.SILENT_MS, null, null, null, null);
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
            t.record(src.get(0), new byte[]{(byte) (mph >= 3 ? 0x05 : 0x01)}, ms, rpm, mph, null, null);
            t.record(src.get(1), new byte[]{(byte) (i++ & 0xff)}, ms + 300, rpm, mph, null, null);
        }
        t.stop(0, null);
        return t.csv(Vehicle.JEEP);
    }

    public static void reportOnTheRealDrive() throws IOException {
        String csv = replay();
        T.ok(csv.startsWith(TransSniff.HEADER + "\n"), "header");
        String row = csv.split("\n")[1];
        T.eq(11, row.split(",", -1).length, "eleven columns: " + row);
        T.ok(row.startsWith("0,F4:D4,trans shift and solenoid flags ($605),01,1,747.3,0.00,,,31.800,Jeep"), "first row: " + row);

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
        T.ok(r.follows.isEmpty(), "neither byte follows road speed");
        String text = r.text();
        T.ok(text.contains("F4:D4  bit 2 is set while moving"), text);
        T.ok(text.contains("candidates, confirm on a second drive"), "says what a match is");
    }

    public static void reportSaysWhenTheDriveIsTooShort() {
        TransSniff t = new TransSniff();
        t.start(0, 0, 0);
        for (int i = 0; i < 30; i++) t.record(LabSource.parse("F4:D4"), new byte[]{0x40}, i * 500L, 700.0, 0.0, 0.0, 45.0);
        TransSniffReport r = TransSniffReport.analyze(t.csv(Vehicle.JEEP));
        T.ok(!r.gearingLearned, "no gearing in the file");
        T.ok(r.matches.isEmpty(), "a parked recording matches nothing");
        String text = r.text();
        T.ok(text.contains("Under 20 s in 4th") && text.contains("gearing is not learned"), text);
        T.ok(TransSniffReport.analyze("").text().contains("Nothing was recorded"), "empty");
    }
}
