package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class LinkReportTest {
    public static void connectionKeepsTheBluetoothSnapshotAndEveryTry() {
        String log = "x\n    1.00  DEBUG round 0: porsche\n    2.00  connect (way 0) failed after 3100 ms: IOException: read failed\n    3.00  something else\n    4.00  connected (way 4) in 12 ms\n";
        List<String> l = LinkReport.connection(log);
        T.ok(l.stream().anyMatch(s -> s.startsWith(" ") && s.contains("DEBUG round 0")), "snapshot kept");
        T.ok(l.stream().anyMatch(s -> s.startsWith("!") && s.contains("failed after 3100 ms")), "a failed try is red");
        T.ok(l.stream().anyMatch(s -> s.startsWith("+") && s.contains("connected (way 4)")), "a good try is green");
    }

    public static void aScanAnswerIsShownAsItsSlots() {
        T.eq("01 20 e1 | 15 32 c8", LinkReport.shortAnswer("88 f1 10 61 0a 01 20 e1 15 32 c8 aa"), "two slots");
        T.eq("refused 12", LinkReport.shortAnswer("83 f1 10 7f 21 12 77"), "a refusal");
        T.eq(null, LinkReport.shortAnswer("no answer"), "silence");
        T.eq("01 20 e1*", LinkReport.shortAnswer("86 f1 10 61 0a 01 20 e1 aa (retry)"), "a retried read is starred");
    }

    public static void theScanListsUnknownGroupsFirstAndCountsTheRest() {
        String csv = "id,known_as,pass_1,pass_2\n0x00,,skipped,skipped\n0x0a,rpm,86 f1 10 61 0a 01 20 e1 aa,86 f1 10 61 0a 01 21 e1 aa\n"
                + "0x41,,86 f1 10 61 41 34 05 90 aa,86 f1 10 61 41 34 05 90 aa\n0x42,,83 f1 10 7f 21 12 77,83 f1 10 7f 21 12 77\n0x43,,no answer,no answer\n";
        List<String> l = LinkReport.scan(csv);
        T.ok(l.stream().anyMatch(s -> s.contains("answered 2, refused 1, silent 1")), "counts: " + l);
        int unknown = l.indexOf(".NOT READ BY THE DASH YET (1):");
        T.ok(unknown >= 0 && l.get(unknown + 1).startsWith("~41"), "the unknown group is amber and first");
        T.ok(l.stream().anyMatch(s -> s.startsWith("+0a rpm") && s.contains("chg")), "a known group names its value and shows change");
    }

    public static void pagesNeverStrandAHeading() {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 9; i++) lines.add(" line" + i);
        lines.add(".HEADING");
        lines.add(" after");
        List<List<String>> p = LinkReport.pages(lines, 10);
        T.eq(2, p.size(), "two pages");
        T.ok(!p.get(0).get(p.get(0).size() - 1).startsWith(".H"), "heading starts the next page");
        T.eq(1, LinkReport.pages(Arrays.asList(" a", " b"), 10).size(), "short fits one");
    }
}
