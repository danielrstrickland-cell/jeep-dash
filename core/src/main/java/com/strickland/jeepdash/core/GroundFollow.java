package com.strickland.jeepdash.core;

/**
 * Where the Map ground shows the Jeep between GPS fixes. The GPS reports about once a second; drawn as it comes
 * the ground would jump once a second. So each fix is carried forward along its own bearing at its own speed for
 * as long as it is fresh (plain dead reckoning, never more than AHEAD_S), and the shown position eases onto that.
 * Standing still it does not move (so nothing is redrawn), and with no fix for LOST_MS there is no position at all. The bearing is the
 * GPS's last one (a standing GPS has none, so the last one made while rolling is kept).
 */
public final class GroundFollow {
    /** No fix for this long: the position is gone (the scene goes back to the garage or highway). */
    public static final long LOST_MS = 10_000;
    /** A fix is carried forward at most this long; the shown position and bearing close on theirs in about these times. */
    public static final double AHEAD_S = 1.5, EASE_S = 0.35, TURN_S = 0.6;
    /** Slower than this the fix is not carried forward (GPS speed is noise near zero). */
    public static final double MOVING_MPS = 0.7;
    /** A fix this far from the shown position is taken at once (first fix, GPS back after a tunnel). */
    public static final double JUMP_M = 60;
    /** Standing still, fixes within this of the one held are the GPS wandering, not the Jeep: the position stays put. */
    public static final double STILL_M = 4;
    private static final double M_PER_DEG = 111_320;

    private double fixLat, fixLon, fixBearing = Double.NaN, fixSpeed;
    private long fixMs = -1;
    private double lat, lon, bearing;
    private boolean shown;

    /** A GPS fix read at atMs (elapsed clock). bearingDeg NaN: none with this fix. speedMps NaN: unknown, taken as standing. */
    public void fix(double latDeg, double lonDeg, double bearingDeg, double speedMps, long atMs) {
        if (Double.isNaN(latDeg) || Double.isNaN(lonDeg)) return;
        double speed = Double.isNaN(speedMps) ? 0 : Math.max(0, speedMps);
        if (fixMs >= 0 && speed < MOVING_MPS && fixSpeed < MOVING_MPS && TrailLog.metres(fixLat, fixLon, latDeg, lonDeg) < STILL_M) {
            // standing: the GPS wanders a metre or two each second, the Jeep does not
            fixMs = atMs;
            fixSpeed = speed;
            return;
        }
        fixLat = latDeg;
        fixLon = lonDeg;
        if (!Double.isNaN(bearingDeg)) fixBearing = ((bearingDeg % 360) + 360) % 360;
        fixSpeed = Double.isNaN(speedMps) ? 0 : Math.max(0, speedMps);
        fixMs = atMs;
    }

    /** When the fix in hand was read, or -1 before the first. */
    public long fixMs() { return fixMs; }

    public boolean hasFix(long nowMs) { return fixMs >= 0 && nowMs - fixMs <= LOST_MS; }

    /** One frame. */
    public void step(long nowMs, double dtSec) {
        if (fixMs < 0) return;
        double tLat = fixLat, tLon = fixLon;
        if (fixSpeed >= MOVING_MPS && !Double.isNaN(fixBearing)) {
            double age = Math.max(0, Math.min(AHEAD_S, (nowMs - fixMs) / 1000.0)), b = Math.toRadians(fixBearing), d = fixSpeed * age;
            tLat += d * Math.cos(b) / M_PER_DEG;
            tLon += d * Math.sin(b) / (M_PER_DEG * Math.cos(Math.toRadians(fixLat)));
        }
        double tb = Double.isNaN(fixBearing) ? bearing : fixBearing;
        if (!shown || TrailLog.metres(lat, lon, tLat, tLon) > JUMP_M) {
            lat = tLat;
            lon = tLon;
            bearing = tb;
            shown = true;
            return;
        }
        if (!(dtSec > 0)) return;
        double k = 1 - Math.exp(-dtSec / EASE_S);
        lat += (tLat - lat) * k;
        lon += (tLon - lon) * k;
        double turn = ((tb - bearing + 540) % 360) - 180;
        bearing = ((bearing + turn * (1 - Math.exp(-dtSec / TURN_S))) % 360 + 360) % 360;
    }

    /** True once there is a position to show. */
    public boolean shown() { return shown; }

    public double lat() { return lat; }

    public double lon() { return lon; }

    /** Compass degrees, 0 north (also before any bearing was reported). */
    public double bearingDeg() { return bearing; }

    /** The last fix's speed, metres a second. */
    public double speedMps() { return fixSpeed; }

    /** True while the shown position is still closing on the fix or being carried forward: worth another frame. */
    public boolean moving(long nowMs) {
        if (!shown || fixMs < 0) return false;
        if (fixSpeed >= MOVING_MPS && nowMs - fixMs <= LOST_MS) return true;
        double tb = Double.isNaN(fixBearing) ? bearing : fixBearing;
        return TrailLog.metres(lat, lon, fixLat, fixLon) > 0.05 || Math.abs(((tb - bearing + 540) % 360) - 180) > 0.2;
    }
}
