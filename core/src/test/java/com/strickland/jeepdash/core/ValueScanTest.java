package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class ValueScanTest {

    /** Runs the scan, answering each id with what the given rule says (null = no answer). */
    interface Answer { byte[] of(int id, int pass); }

    static ValueScan run(Answer a) {
        ValueScan s = new ValueScan();
        for (int id = s.next(); id >= 0; id = s.next()) s.record(id, a.of(id, s.pass()));
        return s;
    }

    static byte[] echo(int id, int value) { return new byte[]{(byte) id, (byte) value}; }

    public static void asksEveryIdOfTheTableThreeTimesInOrder() {
        ValueScan s = new ValueScan();
        T.eq(717, s.total(), "239 ids (00 skipped), three passes");
        List<Integer> asked = new ArrayList<>();
        for (int id = s.next(); id >= 0; id = s.next()) {
            asked.add(id);
            s.record(id, echo(id, 0));
        }
        T.eq(717, asked.size(), "every one asked");
        T.eq(0x01, asked.get(0), "starts at 01: 00 is not asked");
        T.ok(!asked.contains(0x00), "00 never asked");
        T.eq(0xef, asked.get(238), "first pass ends at ef");
        T.eq(0x01, asked.get(239), "second pass starts again");
        T.eq(0xef, asked.get(716), "last");
        T.ok(s.finished() && !s.cancelled() && !s.stoppedSilent(), "finished");
        T.eq(717, s.done(), "all done");
    }

    public static void anIdIsAskedAgainUntilItsAnswerIsRecorded() {
        ValueScan s = new ValueScan();
        T.eq(1, s.next(), "first");
        T.eq(1, s.next(), "still the first: nothing recorded yet");
        s.record(1, null);
        T.eq(2, s.next(), "then the next");
        s.record(7, echo(7, 1));
        T.eq(2, s.next(), "an answer for another id does not move it on");
    }

    public static void progressSaysWhichPassAndHowFar() {
        ValueScan s = new ValueScan();
        T.eq("Pass 1 of 3: id 01 of ef (0%)", s.progress(), "start");
        for (int i = 0; i < 358; i++) {
            int id = s.next();
            s.record(id, echo(id, 0));
        }
        T.eq("Pass 2 of 3: id 78 of ef (50%)", s.progress(), "halfway");
    }

    public static void csvHasOneRowPerIdWithEachPasssAnswer() {
        ValueScan s = run((id, pass) -> id == 0x1c ? null : id == 0x18 ? echo(0x18, 0x7c + pass) : echo(id, 0));
        Map<Integer, String> known = ValueScan.knownAs(jeepParams());
        String[] lines = s.csv(known).split("\n");
        T.eq(241, lines.length, "a header and one row per id");
        T.eq("id,vehicle,known_as,pass_1,pass_2,pass_3", lines[0], "header");
        T.eq("0x00,Jeep,,skipped,skipped,skipped", lines[1], "00 is not asked");
        T.eq("0x01,Jeep,,01 00,01 00,01 00", lines[2], "an id the dash does not use");
        T.eq("0x0a,Jeep,rpm (high byte),0a 00,0a 00,0a 00", lines[1 + 0x0a], "half of a two-id value");
        T.eq("0x18,Jeep,map_kpa,18 7d,18 7e,18 7f", lines[1 + 0x18], "each pass's raw answer");
        T.eq("0x1c,Jeep,,no answer,no answer,no answer", lines[1 + 0x1c], "no answer is said so");
        T.eq("0xef,Jeep,,ef 00,ef 00,ef 00", lines[240], "last id");
    }

    public static void knownAsNamesTheDashsOwnValues() {
        Map<Integer, String> k = ValueScan.knownAs(jeepParams());
        T.eq("coolant", k.get(0x16), "one-id value");
        T.eq("rpm (low byte)", k.get(0x0b), "second id of a two-id value");
        T.eq("load", k.get(0xe3), "high id");
        T.eq(null, k.get(0x30), "not used by the dash");
    }

    public static void cancelStopsAtOnceAndKeepsWhatWasRead() {
        ValueScan s = new ValueScan();
        for (int i = 0; i < 242; i++) {
            int id = s.next();
            s.record(id, echo(id, 1));
        }
        s.cancel();
        T.eq(-1, s.next(), "nothing more to ask");
        T.ok(s.cancelled() && s.finished(), "cancelled");
        T.eq("Cancelled after 242 of 717 reads", s.progress(), "says so");
        String[] lines = s.csv(ValueScan.knownAs(jeepParams())).split("\n", -1);
        T.eq("0x03,Jeep,,03 01,03 01,", lines[1 + 0x03], "read twice before the cancel");
        T.eq("0x20,Jeep,,20 01,,", lines[1 + 0x20], "read once");
    }

    public static void stopsWhenTheEngineComputerGoesSilent() {
        ValueScan s = run((id, pass) -> pass == 1 && id < 0x40 ? echo(id, 0) : null);
        T.ok(s.stoppedSilent() && s.finished(), "stopped by itself");
        T.eq(0x40 - 1 + ValueScan.SILENT_IN_A_ROW, s.done(), "after that many ids in a row with no answer");
        T.ok(s.progress().startsWith("Stopped: the engine computer stopped answering"), s.progress());
    }

    public static void aFewSilentIdsDoNotStopIt() {
        ValueScan s = run((id, pass) -> id >= 0x80 && id < 0x80 + ValueScan.SILENT_IN_A_ROW - 1 ? null : echo(id, 0));
        T.ok(!s.stoppedSilent(), "a run of silent ids shorter than the limit");
        T.eq(717, s.done(), "all read");
    }

    private static List<Param> jeepParams() {
        try {
            Catalog.useVehicle("jeep");
            return Catalog.all();
        } finally {
            Catalog.useVehicle("jeep");
        }
    }

    public static void aRetriedReadIsMarkedInTheCsv() {
        ValueScan s = new ValueScan();
        s.record(1, echo(1, 5), true);
        s.record(2, null, true);
        String[] lines = s.csv(ValueScan.knownAs(jeepParams())).split("\n", -1);
        T.eq("0x01,Jeep,,01 05 (retry),,", lines[2], "answered on the second ask");
        T.eq("0x02,Jeep,,no answer (retry),,", lines[3], "silent both times");
    }

    public static void theCayenneScanReadsGroups01ToFfTwiceAndNamesTheOnesTheDashKnows() {
        ValueScan s = ValueScan.cayenne();
        T.eq(255 * 2, s.total(), "255 groups, two passes");
        T.eq(1, s.next(), "starts at group 01");
        s.record(1, new byte[]{1, 2, 3});
        T.eq(2, s.next(), "then 02");
        String csv = s.csv(ValueScan.knownAsCayenne());
        T.eq(256 + 1 + 1, csv.split("\n", -1).length, "header, rows 00 to ff, trailing newline");
        T.ok(csv.startsWith("id,vehicle,known_as,pass_1,pass_2\n"), "two pass columns");
        T.ok(csv.contains("rpm"), "a group the dash reads is named");
    }
}
