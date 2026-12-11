package com.strickland.jeepdash.core;

public final class DriveSceneTest {
    private static void run(DriveScene s, double seconds, double mps) {
        for (int i = 0; i < Math.round(seconds * 50); i++) s.step(0.02, mps);
    }

    public static void parkedIsTheGarageAndStill() {
        DriveScene s = new DriveScene();
        run(s, 5, 0);
        T.ok(!s.highway(), "garage while parked");
        T.ok(!s.moving(), "nothing moves, so nothing is redrawn");
        T.eq(1.0, s.light(), "full brightness");
        run(s, 0.3, 5);
        run(s, 3, 0);
        T.ok(!s.highway() && !s.moving(), "a blip of speed does not start a drive");
    }

    public static void rollingDipsToTheHighwayAndBack() {
        DriveScene s = new DriveScene();
        run(s, DriveScene.GO_S + DriveScene.FADE_S / 2, 10);
        T.ok(!s.highway() && s.light() < 0.9 && s.light() > 0, "dimming, still the garage: " + s.light());
        run(s, DriveScene.FADE_S * 2, 10);
        T.ok(s.highway(), "now the highway");
        T.eq(1.0, s.light(), "bright again");
        double before = s.travelled();
        run(s, 1, 10);
        T.ok(Math.abs(s.travelled() - before - 10) < 0.05, "the road goes by at the Jeep's speed");
        run(s, 3, 0);
        T.ok(s.highway(), "a stop at a light stays on the highway");
        run(s, DriveScene.STOP_S + 2, 0);
        T.ok(!s.highway() && !s.moving(), "parked for a while: back in the garage, still");
    }

    public static void smearGrowsWithSpeedThroughThePaintedLevels() {
        DriveScene s = new DriveScene();
        run(s, 3, 31);
        T.ok(Math.abs(s.blur() - 31 * DriveScene.SHUTTER_S) < 1e-9, "70 mph smears about 2.6 m");
        T.eq(0, DriveScene.level(0), "sharp at rest");
        T.eq(0.0, DriveScene.blend(0), "all of the sharp picture");
        T.eq(1, DriveScene.level(0.8), "between the second and third");
        T.ok(Math.abs(DriveScene.blend(0.8) - 0.5) < 1e-9, "half way");
        T.eq(2, DriveScene.level(99), "the top pair");
        T.eq(1.0, DriveScene.blend(99), "all of the longest smear");
        run(s, 5, 60);
        T.eq(DriveScene.LEVELS[DriveScene.LEVELS.length - 1], s.blur(), "never past the longest painted smear");
    }

    public static void theWaitBeforeACutKeepsTheSceneAwake() {
        DriveScene s = new DriveScene();
        run(s, DriveScene.GO_S + DriveScene.FADE_S * 3, 10);
        run(s, 1, 0);
        T.ok(s.highway() && s.moving(), "stopped on the highway: still counting down to the garage");
        run(s, DriveScene.STOP_S + DriveScene.FADE_S * 3, 0);
        T.ok(!s.highway() && !s.moving(), "back in the garage and still");
    }

    public static void theDemoShowsTheHighwayWhileParked() {
        T.eq(0.0, DriveScene.shown(0, false), "off: the real speed");
        T.eq(DriveScene.DEMO_MPS, DriveScene.shown(0, true), "on and parked: 55 mph");
        T.eq(40.0, DriveScene.shown(40, true), "on and driving faster: the real speed");
        DriveScene s = new DriveScene();
        run(s, 2, DriveScene.shown(0, true));
        T.ok(s.highway() && s.blur() > 0, "the demo reaches the highway with the road streaking");
    }
}
