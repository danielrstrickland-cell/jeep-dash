package com.strickland.jeepdash.core;

/**
 * The Holo look's Drive scene: which of its two places shows and how the road goes by. Parked, the Jeep sits in
 * the garage. Once it rolls, it pulls out of the garage, the picture dips to black and comes back as a rolling shot on the highway: the
 * camera rides alongside, so the Jeep holds still while the road and roadside slide past, smeared more the
 * faster it goes (the scenery is painted at several smear lengths; see tools/scene). Stopped for a while, it
 * dips back to the garage and backs in. Scene units: the truck is TruckModel.LENGTH (4) long, a real one about 4.5 m.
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

    /**
     * The cut between the places, as a short drive. Leaving the garage the Jeep pulls forward PULL_M over OUT_S
     * and the picture dims at the end of it; on the highway it comes up from CATCH_M behind over IN_S. Stopping,
     * the highway dips out in FADE_S and the Jeep backs into the garage from PULL_M ahead over BACK_S.
     */
    public static final double OUT_S = 1.3, IN_S = 1.1, BACK_S = 1.6, PULL_M = 3.6, CATCH_M = 3.0;

    private boolean highway, target, arriving;
    private double since, t, travelled, speed;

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
            if (arriving) {
                arriving = false;
                t = 0;
            }
            if ((t += dtSec) >= leaveS()) {
                highway = target;
                arriving = true;
                t = 0;
            }
        } else if (arriving) {
            if ((t += dtSec) >= arriveS()) {
                arriving = false;
                t = 0;
            }
        } else {
            t = 0;
        }
        if (highway) travelled = (travelled + speed * dtSec) % LOOP_M;
    }

    private double leaveS() { return highway ? FADE_S : OUT_S; }

    private double arriveS() { return highway ? IN_S : BACK_S; }

    private boolean leaving() { return target != highway; }

    /** True on the highway, false in the garage (what is on screen now, mid-dip included). */
    public boolean highway() { return highway; }

    /** The picture's brightness through a dip: 1 normally, 0 at the moment the place changes. */
    public double light() {
        double f = leaving() ? (leaveS() - t) / FADE_S : arriving ? t / FADE_S : 1;
        f = Math.max(0, Math.min(1, f));
        return f * f * (3 - 2 * f);
    }

    /**
     * How far along its own length the Jeep is from its usual spot, metres, forward positive: pulling out of the
     * garage, coming up from behind on the highway, backing into the garage. 0 the rest of the time.
     */
    public double offset() {
        if (leaving()) {
            if (highway) return 0;
            double u = t / OUT_S;
            return PULL_M * u * u;
        }
        if (!arriving) return 0;
        double left = 1 - t / arriveS();
        return (highway ? -CATCH_M : PULL_M) * left * left;
    }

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
    public boolean moving() { return target != highway || arriving || since > 0 || highway && speed > 0.02; }
}
