package com.strickland.jeepdash.core;

public final class CayenneWatchTest {
    private static void feed(CayenneWatch w, LiveValues v, long t, double mph, double rpm, double boost, double target, double oil) {
        v.put("speed", mph, t);
        v.put("rpm", rpm, t);
        v.put("boost_c", boost, t);
        v.put("baro", 14.5, t);
        v.put("boost_set", target + 14.5, t);               // the target is absolute, like the engine computer sends it
        v.put("oil_temp", oil, t);
        w.tick(v, t);
    }

    public static void twoShortPullsGiveABoostNotice() {
        CayenneWatch w = new CayenneWatch();
        LiveValues v = new LiveValues();
        long t = 0;
        for (int pull = 0; pull < 2; pull++) {
            for (int i = 0; i < 30; i++, t += 100) feed(w, v, t, 50 + i, 4500, 8, 13, 200);   // 5 psi short for 3 s
            for (int i = 0; i < 10; i++, t += 100) feed(w, v, t, 70, 2000, 0, 2, 200);
        }
        T.ok(w.notice(70.0) != null && w.notice(70.0).startsWith("Boost fell 5 psi short"), "notice: " + w.notice(70.0));
        w.dismiss(70.0);
        T.ok(w.notice(70.0) == null, "dismissed for this drive");
        CayenneWatch ok = new CayenneWatch();
        for (int i = 0; i < 60; i++, t += 100) feed(ok, v, t, 60, 4500, 12.5, 13, 200);
        for (int i = 0; i < 5; i++, t += 100) feed(ok, v, t, 60, 2000, 0, 2, 200);
        T.ok(ok.notice(60.0) == null, "half a psi under target is normal");
    }

    public static void absoluteTargetIsNotBoostWhenEngineIsOff() {
        // Dec 24 drive log: engine off, target 14.5038 psi absolute (1000 mbar), combined boost -0.145: nothing short, no cool-down
        CayenneWatch w = new CayenneWatch();
        LiveValues v = new LiveValues();
        for (long t = 0; t < 10_000; t += 100) {
            v.put("speed", 0.0, t); v.put("rpm", 3000.0, t); v.put("oil_temp", 200.0, t);
            v.put("boost_c", -0.145038, t); v.put("boost_set", 14.5038, t); v.put("baro", 14.5038, t);
            w.tick(v, t);
        }
        T.ok(w.notice(0.0) == null && w.coolDownSeconds() < 0.01, "an absolute target of one atmosphere is not a boost request");
    }

    public static void theWatchAsksForOutsidePressureWithTheBoostPair() {
        java.util.Set<String> in = CayenneWatch.withInputs(new java.util.LinkedHashSet<>(), false);
        T.ok(in.contains("boost_c") && in.contains("boost_set") && in.contains("baro"), "baro is read whenever the boost pair is: " + in);
        T.ok(PorscheCatalog.byId("baro") != null, "baro is a catalog value");
        // without outside pressure the boost check stays quiet rather than guess
        CayenneWatch w = new CayenneWatch();
        LiveValues v = new LiveValues();
        for (long t = 0; t < 20_000; t += 100) {
            v.put("speed", 60.0, t); v.put("rpm", 4500.0, t); v.put("oil_temp", 200.0, t);
            v.put("boost_c", 0.0, t); v.put("boost_set", 29.0, t);
            w.tick(v, t);
        }
        T.ok(w.notice(60.0) == null, "no outside pressure, no boost notice");
    }

    public static void boostBuildsCoolDownAndIdlingRunsItDown() {
        CayenneWatch w = new CayenneWatch();
        LiveValues v = new LiveValues();
        long t = 0;
        for (int i = 0; i < 100; i++, t += 100) feed(w, v, t, 80, 5000, 14, 14, 210);    // 10 s on boost
        T.near(40, w.coolDownSeconds(), 0.6, "four seconds of idle per second on boost");
        for (int i = 0; i < 50; i++, t += 100) feed(w, v, t, 0, 750, 0, 0, 210);
        T.near(35, w.coolDownSeconds(), 0.6, "five seconds of idle took five off");
        T.ok(w.notice(0.0).startsWith("Turbo cool-down: idle 35 s"), w.notice(0.0));
        T.ok(w.notice(40.0) == null || !w.notice(40.0).startsWith("Turbo"), "not while driving");
    }

    public static void timersAndOilWarmUp() {
        CayenneWatch w = new CayenneWatch();
        LiveValues v = new LiveValues();
        long t = 0;
        for (int i = 0; i < 20; i++, t += 100) feed(w, v, t, 0, 800, 0, 0, 60);
        T.near(0, v.get("warmup", t - 100), 1e-9, "cold oil: 0%");
        // a steady 5 mph/s launch from a stop: 60 at 12 s, 130 at 26 s
        for (int i = 1; i <= 270; i++, t += 100) feed(w, v, t, i * 0.5, 5000, 10, 10, 200);
        Double s = v.get("sixty_130", t - 100);
        T.ok(s != null && Math.abs(s - 14) < 0.15, "60-130 in 14 s: " + s);
        Double q = v.get("quarter", t - 100), trap = v.get("quarter_mph", t - 100);
        // distance 0.5*a*t^2 with a = 5 mph/s = 7.333 ft/s^2: 1320 ft at 18.97 s
        T.ok(q != null && Math.abs(q - 18.97) < 0.25, "quarter mile time: " + q);
        T.ok(trap != null && Math.abs(trap - 95) < 2, "trap speed: " + trap);
        T.near(100, v.get("warmup", t - 100), 1e-9, "oil at 200 °F: warm");
    }

    public static void bankAndCamChecksAtWarmIdle() {
        CayenneWatch w = new CayenneWatch();
        LiveValues v = new LiveValues();
        long t = 0;
        for (int i = 0; i < 400; i++, t += 100) {
            v.put("cam_r", 10, t);
            v.put("cam_l", 2, t);
            v.put("trim_1", 1, t);
            v.put("trim_2", 14, t);
            feed(w, v, t, 0, 720, 0, 0, 190);
        }
        String n = w.notice(0.0);
        T.ok(n != null && n.startsWith("Camshafts 8°"), "cam gap: " + n);
        w.dismiss(0.0);
        n = w.notice(0.0);
        T.ok(n != null && n.startsWith("Bank 2 is adding 13%"), "bank 2 leaner: " + n);
        T.ok(CayenneWatch.withInputs(new java.util.HashSet<>(), true).contains("cam_l")
                && !CayenneWatch.withInputs(new java.util.HashSet<>(), false).contains("cam_l"), "idle values read only at warm idle");
    }

    public static void serviceCountdownCountsAndSurvivesARestart() {
        ServiceCountdown c = ServiceCountdown.parse(null);
        T.eq(5000, c.interval(), "five thousand by default");
        boolean saved = false;
        for (int i = 0; i < 3600; i++) saved |= c.add(60, 1);        // an hour at 60
        T.ok(saved, "asks to be saved as tenths go by");
        T.near(4940, c.milesLeft(), 0.01, "sixty miles used");
        ServiceCountdown back = ServiceCountdown.parse(c.format());
        T.near(4940, back.milesLeft(), 0.01, "back after a restart");
        back.setInterval(7500);
        back.oilChanged();
        T.near(7500, back.milesLeft(), 1e-9, "oil changed: the whole interval again");
        T.ok(ServiceCountdown.parse("junk line").milesLeft() == 5000, "a damaged line starts again");
        T.ok(!c.add(60, 30), "a long gap (asleep) is not counted");
    }
}
