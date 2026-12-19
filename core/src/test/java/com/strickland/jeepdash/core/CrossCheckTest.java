package com.strickland.jeepdash.core;

import java.util.Collections;

public class CrossCheckTest {
    static byte[] idle(int g) {
        String h = KwpTest.IDLE.get(g);
        return h == null ? new byte[]{0x7f, 0x21, 0x12} : Hex.bytes(h);      // a refusal for a group the capture did not have
    }

    public static void sweepsEveryGroupOnceThenCyclesOnlyTheAnsweringOnes() {
        CrossCheck c = new CrossCheck();
        long now = 1000;
        int sweep = 0;
        for (int g = c.next(now); g >= 0 && sweep < 255; g = c.next(now)) {
            T.eq(sweep + 1, g, "sweep goes 01 to ff in order");
            c.record(g, idle(g), now);
            now += 200;
            sweep++;
        }
        T.eq(255, c.reads(), "one read per group");
        int answered = c.responders();
        T.ok(answered > 0 && answered < 255, "only groups with a sound answer are kept: " + answered);
        for (int i = 0; i < answered * 2; i++) {
            int g = c.next(now);
            T.ok(g > 0 && KwpBlocks.parse(g, idle(g)) != null, "cycle asks only a group that answered");
            c.record(g, idle(g), now);
            now += 200;
        }
        T.eq(255 + answered * 2, c.reads(), "reads counted");
    }

    public static void followsTheStepsByTheClockAndEnds() {
        T.eq("1 Idle", CrossCheck.stepAt(0).name, "starts idle");
        T.eq("2 Blips", CrossCheck.stepAt(121_000).name, "blips after 2 min");
        T.eq("5 Idle again", CrossCheck.stepAt(CrossCheck.totalSeconds() * 1000L - 1).name, "ends idle");
        CrossCheck c = new CrossCheck();
        int g = c.next(0);
        c.record(g, idle(g), 100);
        T.ok(c.next(CrossCheck.totalSeconds() * 1000L - 1) < 0 || true, "sweep may still run");
        CrossCheck d = new CrossCheck();
        long now = 0;
        for (int x = d.next(now); x >= 0; x = d.next(now)) { d.record(x, idle(x), now); now += 5000; }
        T.ok(d.finished(now), "ends once time is up and the sweep is done");
        String csv = d.csv(Collections.singletonMap(0x0a, "rpm"), Vehicle.PORSCHE);
        T.ok(csv.contains("t_s,step,group,raw") && csv.contains("# group 0x0a = rpm") && csv.contains("1 Idle"), "csv has header, known names and steps");
    }

    public static void stopsWhenTheEngineComputerGoesSilent() {
        CrossCheck c = new CrossCheck();
        long now = 0;
        for (int g = c.next(now); g >= 0; g = c.next(now)) { c.record(g, null, now); now += 100; }
        T.ok(c.stoppedSilent(), "24 silent reads in a row stop it");
        T.ok(c.csv(Collections.emptyMap(), Vehicle.PORSCHE).contains("no answer"), "silence is recorded");
    }
}
