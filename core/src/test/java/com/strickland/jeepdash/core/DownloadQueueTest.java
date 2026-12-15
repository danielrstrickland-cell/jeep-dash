package com.strickland.jeepdash.core;

/** The shared download service's persisted queue and wording. */
public class DownloadQueueTest {
    private static DownloadQueue.Entry e(String id) { return new DownloadQueue.Entry("charm", id, "Title " + id, true); }

    public static void jobsRunInTheOrderAddedAndRepeatsAreIgnored() {
        DownloadQueue q = new DownloadQueue();
        T.ok(q.add(e("a")), "first");
        T.ok(q.add(e("b")), "second");
        T.ok(!q.add(e("a")), "same id twice is ignored");
        T.eq("a", q.current().id, "current is the oldest");
        T.eq(1, q.waiting().size(), "one waiting");
        T.eq("b", q.waiting().get(0).id, "b waits");
        T.ok(q.remove("a"), "a done");
        T.eq("b", q.current().id, "b is next");
        T.ok(!q.remove("a"), "already gone");
        T.eq(0, q.waiting().size(), "none waiting");
    }

    public static void textFormKeepsOrderFlagsAndOddTitles() {
        DownloadQueue q = new DownloadQueue();
        q.setWantRunning(true);
        q.add(new DownloadQueue.Entry("charm.pages", "charm.pages", "Manual", true));
        q.add(new DownloadQueue.Entry("maps", "map:4", "Map\tarea\nOne \\ two", false));
        DownloadQueue r = DownloadQueue.parse(q.serialize());
        T.ok(r.wantRunning(), "want kept");
        T.eq(2, r.size(), "two jobs");
        T.eq("charm.pages", r.current().kind, "order kept");
        T.ok(r.current().wifiOnly, "wifi flag kept");
        DownloadQueue.Entry m = r.waiting().get(0);
        T.eq("Map\tarea\nOne \\ two", m.title, "title escapes round trip");
        T.ok(!m.wifiOnly, "non-wifi job kept");
        T.eq("map:4", m.id, "id kept");
    }

    public static void damagedOrMissingTextGivesAnEmptyQueue() {
        T.eq(0, DownloadQueue.parse(null).size(), "null");
        T.eq(0, DownloadQueue.parse("").size(), "empty");
        T.eq(0, DownloadQueue.parse("garbage\nx\ty").size(), "no header");
        DownloadQueue q = DownloadQueue.parse("v1 want=1\nbad line\nk\ti\t1\tT\n\t\t\t\n");
        T.eq(1, q.size(), "bad lines skipped");
        T.ok(q.wantRunning(), "want read");
        T.ok(!DownloadQueue.parse("v1 want=0\n").wantRunning(), "want off");
    }

    public static void restartOnlyWhenWantedWaitingAndNotRunning() {
        DownloadQueue q = new DownloadQueue();
        q.add(e("a"));
        T.ok(!q.shouldRestart(false), "not wanted (paused or stopped)");
        q.setWantRunning(true);
        T.ok(q.shouldRestart(false), "wanted, waiting, not running");
        T.ok(!q.shouldRestart(true), "already running");
        q.remove("a");
        T.ok(!q.shouldRestart(false), "nothing to run");
    }

    public static void sameFileSurvivesPauseStopCycles() {
        DownloadQueue q = new DownloadQueue();
        q.add(e("a"));
        q.add(e("b"));
        q.setWantRunning(true);
        String saved = q.serialize();
        DownloadQueue back = DownloadQueue.parse(saved);
        back.setWantRunning(false);                         // Pause
        DownloadQueue again = DownloadQueue.parse(back.serialize());
        T.ok(!again.wantRunning(), "paused stays paused after a restart");
        T.eq(2, again.size(), "pause keeps both jobs");
        again.clear();                                      // Stop
        T.ok(DownloadQueue.parse(again.serialize()).isEmpty(), "stop empties it");
    }

    public static void policyRulesAndWording() {
        T.ok(DownloadPolicy.mayRun(true, true, true), "wifi job on wifi");
        T.ok(!DownloadPolicy.mayRun(true, false, true), "wifi job on mobile data waits");
        T.ok(DownloadPolicy.mayRun(false, false, true), "any-network job on mobile data runs");
        T.ok(!DownloadPolicy.mayRun(false, false, false), "nothing connected");
        T.eq(5_000L, DownloadPolicy.ioRetryDelayMs(1), "first retry");
        T.eq(45_000L, DownloadPolicy.ioRetryDelayMs(3), "third retry");
        T.eq(-1L, DownloadPolicy.ioRetryDelayMs(4), "then back off for everyone");
        T.eq("Manual: 2,345 of 9,870 \u00b7 engine and fuel ready", DownloadPolicy.line("Manual", 2345, 9870, "engine and fuel ready"), "line");
        T.eq("Diagrams: 1 of 20", DownloadPolicy.line("Diagrams", 1, 20, ""), "line without detail");
        T.eq("", DownloadPolicy.waitingNote(0), "none waiting");
        T.eq("2 more waiting", DownloadPolicy.waitingNote(2), "two waiting");
        T.ok(DownloadPolicy.WAKE_TIMEOUT_MS > DownloadPolicy.BATCH_MS, "lock outlasts a batch");
    }
}
