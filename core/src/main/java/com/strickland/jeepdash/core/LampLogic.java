package com.strickland.jeepdash.core;

/**
 * When the 3D truck's lamps glow: brake lights while the Jeep is slowing firmly, running lights and headlights
 * after dark while it is rolling. Only speed is known, so "braking" is the speed falling faster than coasting does.
 */
public final class LampLogic {
    /** Slowing harder than this (m/s2) lights the brake lamps; they go out again once it eases below BRAKE_OFF. */
    public static final double BRAKE_ON = 1.0, BRAKE_OFF = 0.4;
    /** Speed readings step and jitter, so the slowing rate is smoothed over about this long. */
    static final double SMOOTH_S = 0.3;
    /** How fast the lamps fade up and down (per second). */
    static final double FADE = 10;

    private double last = Double.NaN, decel, level;
    private boolean braking;

    /** @param speedMps the Jeep's speed now */
    public void step(double dt, double speedMps) {
        if (dt <= 0) return;
        if (!Double.isNaN(last)) {
            double now = (last - speedMps) / dt;
            decel += (now - decel) * Math.min(1, dt / SMOOTH_S);
        }
        last = speedMps;
        braking = decel > BRAKE_ON || braking && decel > BRAKE_OFF;
        if (speedMps < 0.2) braking = false;            // stopped: nothing is slowing any more
        double want = braking ? 1 : 0;
        level += (want - level) * Math.min(1, dt * FADE);
        if (Math.abs(want - level) < 0.01) level = want;
    }

    /** Brake lamps, 0 (off) to 1 (full). */
    public double brake() { return level; }

    /** True while the lamps are still fading, so the view keeps drawing. */
    public boolean changing() { return level > 0 && level < 1; }

    /** How strongly the red lenses glow: dim by day, running lights by night, bright on the brakes. */
    public static double tail(double brake, boolean lightsOn) {
        double base = lightsOn ? 0.45 : 0.08;
        return base + (2.2 - base) * Math.max(0, Math.min(1, brake));
    }

    /** How strongly the headlamps glow. */
    public static double head(boolean lightsOn) { return lightsOn ? 1.6 : 0; }
}
