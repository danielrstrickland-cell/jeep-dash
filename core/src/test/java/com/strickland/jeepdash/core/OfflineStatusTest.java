package com.strickland.jeepdash.core;

import java.util.Arrays;
import java.util.List;

/** The offline status line and the order the one-time downloads run in. */
public class OfflineStatusTest {

    public static void nothingDownloadedListsEverythingNeeded() {
        List<OfflineStatus.Item> l = Arrays.asList(OfflineStatus.manual(0, false), OfflineStatus.diagrams(0, 0),
                OfflineStatus.milkdrop(false), OfflineStatus.map(false, false, false));
        T.ok(!OfflineStatus.ready(l), "not ready");
        T.eq("[manual, diagrams, milkdrop]", OfflineStatus.needed(l).toString(), "run order, map skipped while unavailable");
        T.ok(OfflineStatus.line(l).startsWith("Still needed: Manual text, Manual diagrams, Visualizer preset pack"), OfflineStatus.line(l));
        T.ok(!OfflineStatus.line(l).contains("map"), "no map on this car: not listed");
    }

    public static void everythingDownloadedIsReady() {
        List<OfflineStatus.Item> l = Arrays.asList(OfflineStatus.manual(6193, true), OfflineStatus.diagrams(500, 500),
                OfflineStatus.milkdrop(true), OfflineStatus.map(true, true, true));
        T.ok(OfflineStatus.ready(l), "ready");
        T.eq("Offline ready: Manual text (6,193 pages), Manual diagrams (500 of 500), Visualizer preset pack (installed), Offline map (downloaded).",
                OfflineStatus.line(l), "line");
        T.eq(null, OfflineStatus.next(OfflineStatus.needed(l), null), "nothing to run");
    }

    public static void partialCountsAsNeededAndMixedLineSaysBoth() {
        List<OfflineStatus.Item> l = Arrays.asList(OfflineStatus.manual(100, false), OfflineStatus.diagrams(10, 40), OfflineStatus.milkdrop(true));
        T.eq("[manual, diagrams]", OfflineStatus.needed(l).toString(), "partial is needed");
        T.eq("Downloaded: Visualizer preset pack (installed). Still needed: Manual text (100 pages), Manual diagrams (10 of 40).", OfflineStatus.line(l), "line");
    }

    public static void mapAreasArePickedByTheOwner() {
        List<OfflineStatus.Item> l = Arrays.asList(OfflineStatus.manual(6193, true), OfflineStatus.map(true, false, false));
        T.ok(OfflineStatus.ready(l), "a map the owner picks does not hold up 'ready'");
        T.eq("Offline ready: Manual text (6,193 pages). Offline map: pick areas in the Map tab (Download area).", OfflineStatus.line(l), "line");
        T.eq("[]", OfflineStatus.needed(l).toString(), "not run by download everything");
    }

    public static void nextWalksTheSequence() {
        List<String> n = Arrays.asList("manual", "milkdrop", "map");
        T.eq("manual", OfflineStatus.next(n, null), "first");
        T.eq("milkdrop", OfflineStatus.next(n, "manual"), "second");
        T.eq(null, OfflineStatus.next(n, "map"), "end");
        T.eq("manual", OfflineStatus.next(n, "gone"), "unknown key restarts? no: unknown gives first");
    }
}
