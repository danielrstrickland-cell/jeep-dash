package com.strickland.jeepdash.core;

public final class LampLogicTest {
    /** Runs at 50 steps a second with the speed changing by accel m/s2; returns the final speed. */
    private static double run(LampLogic l, double seconds, double from, double accel) {
        double v = from;
        for (int i = 0; i < Math.round(seconds * 50); i++) {
            v = Math.max(0, v + accel * 0.02);
            l.step(0.02, v);
        }
        return v;
    }

    public static void firmSlowingLightsTheBrakes() {
        LampLogic l = new LampLogic();
        double v = run(l, 3, 25, 0);
        T.eq(0.0, l.brake(), "steady speed: off");
        v = run(l, 2, v, -0.3);
        T.eq(0.0, l.brake(), "coasting down: still off");
        v = run(l, 2, v, -2.5);
        T.eq(1.0, l.brake(), "braking: full");
        run(l, 2, v, 0);
        T.eq(0.0, l.brake(), "released: off again");
    }

    public static void stoppedIsOffAndJitterDoesNothing() {
        LampLogic l = new LampLogic();
        run(l, 6, 10, -2.5);
        run(l, 1, 0, 0);
        T.eq(0.0, l.brake(), "standing still: off");
        for (int i = 0; i < 200; i++) l.step(0.02, 20 + (i % 2 == 0 ? 0.01 : -0.01));
        T.eq(0.0, l.brake(), "speed jitter does not flash them");
    }

    public static void glowLevels() {
        T.ok(LampLogic.tail(0, false) < LampLogic.tail(0, true), "running lights are brighter than off");
        T.ok(LampLogic.tail(1, true) > 2 * LampLogic.tail(0, true), "brakes stand out over running lights");
        T.eq(LampLogic.tail(1, false), LampLogic.tail(1, true), "brakes are the same day or night");
        T.eq(0.0, LampLogic.head(false), "headlamps off by day");
    }
}
