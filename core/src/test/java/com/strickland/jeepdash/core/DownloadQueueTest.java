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

    private static DownloadQueue.Entry m(String id) { return new DownloadQueue.Entry("map", id, "Map " + id, true); }

    private static DownloadQueue.Entry c(String id) { return new DownloadQueue.Entry("charm", id, "Manual " + id, true); }

    private static java.util.Set<String> none() { return new java.util.HashSet<>(); }

    public static void lanesFollowWhatAJobTalksTo() {
        T.eq(DownloadQueue.LANE_MANUAL, DownloadQueue.laneOf("charm", "charm.pages"), "manual pages");
        T.eq(DownloadQueue.LANE_MANUAL, DownloadQueue.laneOf("charm", "charm.images"), "manual diagrams share the charm.li lane");
        T.eq(DownloadQueue.LANE_MAPS, DownloadQueue.laneOf("map", "map:area-4"), "map area");
        T.eq(DownloadQueue.LANE_MAPS, DownloadQueue.laneOf("map", "map:index"), "search index stays behind the map");
        T.eq(DownloadQueue.LANE_ROUTING, DownloadQueue.laneOf("map", "map:routing"), "BRouter data");
        T.eq(DownloadQueue.LANE_VOICE, DownloadQueue.laneOf("butler", "butler:voice"), "voice model");
        T.eq(DownloadQueue.LANE_OTHER, DownloadQueue.laneOf("zzz", "x"), "unknown kind");
    }

    public static void aLongManualDoesNotHoldUpTheMap() {
        DownloadQueue q = new DownloadQueue();
        q.setWantRunning(true);
        q.add(c("charm.pages"));
        q.add(m("map:a"));
        q.add(new DownloadQueue.Entry("butler", "butler:voice", "Voice", true));
        java.util.Set<String> running = none();
        T.eq("charm.pages", q.next("manual", running, null).id, "manual lane starts the manual");
        T.eq("map:a", q.next("maps", running, null).id, "maps lane starts the map at the same time");
        T.eq("butler:voice", q.next("voice", running, null).id, "voice lane too");
        java.util.Set<String> lanes = q.lanesWithWork(running);
        T.eq(3, lanes.size(), "three lanes have work");
        running.add("charm.pages");
        T.ok(q.next("manual", running, null) == null, "a running job is not started twice");
        T.eq("map:a", q.next("maps", running, null).id, "the map is untouched by the manual running");
        T.ok(!q.lanesWithWork(running).contains("manual"), "no more work in the manual lane");
    }

    public static void insideALaneJobsKeepTheirOrder() {
        DownloadQueue q = new DownloadQueue();
        q.setWantRunning(true);
        q.add(m("map:a"));
        q.add(c("charm.pages"));
        q.add(m("map:b"));
        T.eq("map:a", q.next("maps", none(), null).id, "first map first");
        java.util.Set<String> r = none();
        r.add("map:a");
        T.eq("map:b", q.next("maps", r, null).id, "next map once the first is taken");
        q.remove("map:a");
        T.eq("map:b", q.next("maps", none(), null).id, "then the second");
        T.eq(2, q.inLane("maps").size() + q.inLane("manual").size(), "lane lists");
    }

    public static void aJobThatCanRunNowBeatsOneThatWouldWait() {
        DownloadQueue q = new DownloadQueue();
        q.setWantRunning(true);
        q.add(new DownloadQueue.Entry("map", "map:wifi", "Wifi job", true));
        q.add(new DownloadQueue.Entry("map", "map:any", "Any net job", false));
        T.eq("map:any", q.next("maps", none(), e -> !e.wifiOnly).id, "no Wi-Fi: the job that may use mobile data goes first");
        T.eq("map:wifi", q.next("maps", none(), e -> true).id, "all ready: queue order");
        T.eq("map:wifi", q.next("maps", none(), e -> false).id, "none ready: queue order, it waits for its network");
    }

    public static void pausedFailedAndPausedAllJobsAreNotScheduled() {
        DownloadQueue q = new DownloadQueue();
        q.setWantRunning(true);
        q.add(m("map:a"));
        q.add(m("map:b"));
        T.ok(q.setPaused("map:a", true), "pause a");
        T.eq("map:b", q.next("maps", none(), null).id, "b runs while a is paused");
        T.ok(q.setFailure("map:b", "server said 403"), "b fails");
        T.ok(q.next("maps", none(), null) == null, "nothing eligible");
        T.ok(!q.eligible("map:b") && !q.eligible("map:a"), "not eligible");
        T.ok(q.has("map:b"), "a failed job stays in the list");
        T.ok(q.retry("map:b"), "retry b");
        T.eq(null, q.get("map:b").failure, "failure cleared");
        T.eq("map:b", q.next("maps", none(), null).id, "b is eligible again");
        q.pauseAll(true);
        T.ok(q.next("maps", none(), null) == null, "paused all: nothing runs");
        T.ok(q.lanesWithWork(none()).isEmpty(), "no lane has work");
        T.ok(!q.shouldRestart(false), "paused all does not restart the service");
        q.pauseAll(false);
        T.ok(q.shouldRestart(false), "resumed: restart");
        T.ok(q.setPaused("map:a", false), "a resumed on its own");
        T.ok(!q.setPaused("nope", true), "unknown job");
    }

    public static void moveToTopOnlyReordersWithinItsLane() {
        DownloadQueue q = new DownloadQueue();
        q.setWantRunning(true);
        q.add(m("map:a"));
        q.add(c("charm.pages"));
        q.add(m("map:b"));
        q.add(m("map:c"));
        T.ok(q.moveToTop("map:c"), "c to the top of the maps lane");
        T.eq("map:c", q.next("maps", none(), null).id, "c first in its lane");
        T.eq("map:c", q.all().get(0).id, "it took the lane's first place");
        T.eq("charm.pages", q.all().get(2).id, "the other lane did not move");
        T.ok(!q.moveToTop("map:c"), "already first in its lane");
        T.ok(!q.moveToTop("zzz"), "unknown");
        T.ok(!q.moveToTop("charm.pages") , "only job of its lane");
        T.eq("map:a", q.inLane("maps").get(1).id, "the rest keep their order");
    }

    public static void textFormV2KeepsPausesFailuresProgressAndRecent() {
        DownloadQueue q = new DownloadQueue();
        q.setWantRunning(false);
        q.add(c("charm.pages"));
        q.add(new DownloadQueue.Entry("map", "map:a", "Map\tOne", false));
        q.setPaused("map:a", true);
        q.setFailure("charm.pages", "less than 1 GB free");
        q.setProgress("charm.pages", 5, 10, 1234, -1);
        q.recordEnded("map:old", "Old map", 1000L, "Done", "all layers");
        q.recordEnded("x", "X", 2000L, "Cancelled", "");
        DownloadQueue r = DownloadQueue.parse(q.serialize());
        T.ok(!r.wantRunning(), "paused all kept");
        T.eq(2, r.size(), "two jobs");
        T.eq("less than 1 GB free", r.get("charm.pages").failure, "failure kept");
        T.eq(5L, r.get("charm.pages").done, "done kept");
        T.eq(1234L, r.get("charm.pages").bytes, "bytes kept");
        T.eq(-1L, r.get("charm.pages").bytesTotal, "unknown total kept");
        T.ok(r.get("map:a").paused, "own pause kept");
        T.eq("Map\tOne", r.get("map:a").title, "title kept");
        T.eq(2, r.recent().size(), "recent kept");
        T.eq("x", r.recent().get(0).id, "newest first");
        T.eq("Done", r.recent().get(1).result, "result kept");
        T.eq(DownloadQueue.LANE_MAPS, r.get("map:a").lane, "lane rebuilt");
    }

    public static void olderV1FileStillReads() {
        DownloadQueue q = DownloadQueue.parse("v1 want=1\ncharm\tcharm.pages\t1\tManual\nmap\tmap:4\t0\tMap four\n");
        T.ok(q.wantRunning(), "want");
        T.eq(2, q.size(), "two entries");
        T.ok(!q.get("map:4").wifiOnly, "wifi flag");
        T.eq(null, q.get("map:4").failure, "no failure");
    }

    public static void recentListIsShortAndReplacesRepeats() {
        DownloadQueue q = new DownloadQueue();
        for (int i = 0; i < 20; i++) q.recordEnded("j" + i, "J", i, "Done", "");
        T.eq(12, q.recent().size(), "capped");
        T.eq("j19", q.recent().get(0).id, "newest first");
        q.recordEnded("j15", "J", 99, "Cancelled", "");
        T.eq("j15", q.recent().get(0).id, "repeat moves to the front");
        T.eq(12, q.recent().size(), "and does not duplicate");
        q.forgetRecent("j15");
        T.eq(11, q.recent().size(), "forgotten");
    }

    public static void downloadsScreenWording() {
        T.eq("2.4 MB/s", DownloadPolicy.speedText(2_400_000), "mb speed");
        T.eq("340 KB/s", DownloadPolicy.speedText(340_000), "kb speed");
        T.eq("", DownloadPolicy.speedText(100), "too slow to say");
        T.eq("45 s left", DownloadPolicy.etaText(45), "seconds");
        T.eq("5 min left", DownloadPolicy.etaText(300), "minutes");
        T.eq("1 h 12 min left", DownloadPolicy.etaText(4320), "hours");
        T.eq("", DownloadPolicy.etaText(-1), "unknown");
        T.eq("120 MB of 340 MB", DownloadPolicy.sizeText(120L << 20, 340L << 20), "size");
        T.eq("", DownloadPolicy.sizeText(0, -1), "nothing counted");
        T.eq(0.5, DownloadPolicy.fraction(50, 100, 0, 0), "bytes first");
        T.eq(0.25, DownloadPolicy.fraction(-1, -1, 25, 100), "then counts");
        T.eq(-1.0, DownloadPolicy.fraction(-1, -1, 0, 0), "unknown");
        T.ok(DownloadPolicy.needsCancelConfirm(100L << 20, -1), "big by what is stored");
        T.ok(DownloadPolicy.needsCancelConfirm(0, 200L << 20), "big by what is expected");
        T.ok(!DownloadPolicy.needsCancelConfirm(1 << 20, 2 << 20), "small job goes without asking");
        T.eq("cancel | map:a | big", DownloadPolicy.logLine("cancel", "map:a", "big"), "log line");
        T.eq("pause | all", DownloadPolicy.logLine("pause", null, ""), "log line for all");
        T.eq("Failed: no space", DownloadPolicy.waitReason(false, false, "no space", false, false, null), "failure first");
        T.eq("Waiting for Wi-Fi", DownloadPolicy.waitReason(false, false, null, true, false, null), "wifi");
        T.eq("Waiting for Manual to finish", DownloadPolicy.waitReason(false, false, null, false, false, "Manual"), "behind another");
        T.eq("Paused (all downloads)", DownloadPolicy.waitReason(true, false, null, false, false, null), "paused all");
    }
}
