package com.strickland.jeepdash.core;

/**
 * The Holo look's Drive scene: which of its two places shows and how the road goes by. Parked, the Jeep sits in
 * the garage. Once it rolls, the picture dips to black and comes back as a rolling shot on the highway: the
 * camera rides alongside, so the Jeep holds still while the road and roadside slide past, smeared more the
 * faster it goes (the scenery is painted at several smear lengths; see tools/scene). Stopped for a while, it
 * dips back to the garage. Scene units: the truck is TruckModel.LENGTH (4) long, a real one about 4.5 m.
 */
public final class DriveScene {
    /** Scene units per metre. */
    public static final double UNIT = 4.0 / 4.5;
    /** Rolling faster than GO for GO_S starts the drive; slower than STOP for STOP_S ends it. */
    public static final double GO_MPS = 1.8, GO_S = 0.5, STOP_MPS = 0.3, STOP_S = 6;
    /** Each half of the dip to black. */
    public static final double FADE_S = 0.4;
    /** How long the picture's shutter stays open: the smear is the distance covered in that time. */
    public static final double SHUTTER_S = 1 / 12.0;
    /** The smear lengths (metres) the scenery is painted at. */
    public static final double[] LEVELS = {0, 0.4, 1.2, 3.6};
    /** The road repeats over this many metres (every scenery strip's length divides it). */
    public static final double LOOP_M = 768;
    /** The highway demo's pretend speed: 55 mph. */
    public static final double DEMO_MPS = 55 * 0.44704;

    /** The speed the scene shows: the real one, or at least the demo's while the highway demo is on. */
    public static double shown(double speedMps, boolean demo) {
        return demo ? Math.max(speedMps, DEMO_MPS) : speedMps;
    }

    private boolean highway, target;
    private double since, fade = 1, travelled, speed;

    /** One frame: dt seconds at speedMps. */
    public void step(double dtSec, double speedMps) {
        if (!(dtSec > 0)) return;
        speed = Math.max(0, speedMps);
        boolean want = target ? !(speed < STOP_MPS) : speed > GO_MPS;
        if (want == target) since = 0;
        else if ((since += dtSec) >= (target ? STOP_S : GO_S)) {
            target = want;
            since = 0;
        }
        if (target != highway) {
            fade -= dtSec / FADE_S;
            if (fade <= 0) {
                fade = 0;
                highway = target;
            }
        } else if (fade < 1) {
            fade = Math.min(1, fade + dtSec / FADE_S);
        }
        if (highway) travelled = (travelled + speed * dtSec) % LOOP_M;
    }

    /** True on the highway, false in the garage (what is on screen now, mid-dip included). */
    public boolean highway() { return highway; }

    /** The picture's brightness through a dip: 1 normally, 0 at the moment the place changes. */
    public double light() { return fade * fade * (3 - 2 * fade); }

    /** Metres of road gone by, wrapped at LOOP_M. */
    public double travelled() { return travelled; }

    /** The smear length now, metres. */
    public double blur() { return highway ? Math.min(LEVELS[LEVELS.length - 1], speed * SHUTTER_S) : 0; }

    /** The painted level at or under a smear length; the picture blends it with the next one up by {@link #blend}. */
    public static int level(double blurM) {
        int i = 0;
        while (i < LEVELS.length - 2 && blurM >= LEVELS[i + 1]) i++;
        return i;
    }

    /** 0..1: how far a smear length is from its level toward the next. */
    public static double blend(double blurM) {
        int i = level(blurM);
        return Math.max(0, Math.min(1, (blurM - LEVELS[i]) / (LEVELS[i + 1] - LEVELS[i])));
    }

    /** True while anything in the scene changes or is about to: a dip, the road going by, the wait before a cut. */
    public boolean moving() { return target != highway || fade < 1 || since > 0 || highway && speed > 0.02; }
}
