package com.strickland.jeepdash.core;

/**
 * The map's drawing budget in one place, tuned for the one tablet this app runs on: the Lenovo Idea Tab Plus (TB361FU), a MediaTek
 * Dimensity 6400 with a small Arm Mali-G57 MC2 graphics chip, eight CPU cores, 12 GB of memory and a 2560x1600 screen at 90 Hz.
 * The graphics chip is the weak part and the CPU the strong one, so the map draws no more often than it has to, the gauge map
 * is drawn into a smaller picture and stretched, lines are thinned on the CPU before the graphics chip sees them, and nothing is
 * sent to the map when it did not change.
 */
public final class MapPerf {
    private MapPerf() { }

    /** Map tab, most frames a second: while the Jeep moves or a finger is on the map; standing still; and how long after a touch counts as "touched". */
    public static final int TAB_FPS_MOVING = 30, TAB_FPS_STILL = 10;
    public static final long TOUCH_HOLD_MS = 2500;
    /** Under this GPS speed (mph) the Jeep counts as standing still. */
    public static final double STILL_MPH = 1.5;

    /** Map gauge on the dash: most frames a second, and the same while the Holo 3D truck is not moving. */
    public static final int GAUGE_FPS = 12;
    /**
     * While the Holo 3D scene runs at its full rate the gauge map stops gliding: it jumps to the new position once in this many
     * milliseconds (one drawn frame each time) and is otherwise left alone.
     */
    public static final long GAUGE_HOLO_STEP_MS = 1000;
    public static final int GAUGE_HOLO_FPS = 2;
    /** The gauge map is drawn at this share of the gauge's pixels each way and stretched to fit (0.6 = about a third of the pixels). */
    public static final float GAUGE_RENDER_SCALE = 0.6f;

    /** The camera is not moved for a change smaller than this (metres, degrees of heading, zoom levels): no frames for GPS jitter at a stop. */
    public static final double CAMERA_MIN_MOVE_M = 0.7, CAMERA_MIN_TURN_DEG = 1.0, CAMERA_MIN_ZOOM = 0.01;
    /** The Jeep arrow is not re-sent for a change smaller than this. */
    public static final double ME_MIN_MOVE_M = 0.4, ME_MIN_TURN_DEG = 1.0;

    /** Lines are thinned (Douglas-Peucker, on the CPU) to this many metres before they go to the map: under a pixel at street zoom. */
    public static final double SIMPLIFY_ROUTE_M = 1.5, SIMPLIFY_BACK_M = 2.0, SIMPLIFY_DRIVE_M = 2.5;
    /** The way back line is re-sent at most this often, and only when it grew. */
    public static final long BACK_PUSH_MS = 3000;
    /** The route line is re-sent (to gray the driven part) only after this many metres of progress. */
    public static final double ROUTE_PUSH_M = 60;

    /** A line every this many seconds in the diagnostics log (tag MAP) with the frames drawn and the time each took. */
    public static final long PERF_LOG_MS = 10000;

    /** Frames a second for the Map tab now. */
    public static int tabFps(boolean moving, boolean touchedLately, boolean animating) {
        return moving || touchedLately || animating ? TAB_FPS_MOVING : TAB_FPS_STILL;
    }

    /** Frames a second for a gauge map now. */
    public static int gaugeFps(boolean holoFullRate) { return holoFullRate ? GAUGE_HOLO_FPS : GAUGE_FPS; }

    /** True when the camera should follow a new fix: it moved, turned or zoomed enough to see. Any NaN "before" value means yes. */
    public static boolean cameraShouldMove(double lat0, double lon0, double brg0, double zoom0, double lat, double lon, double brg, double zoom) {
        if (Double.isNaN(lat0) || Double.isNaN(lon0)) return true;
        if (TrailLog.metres(lat0, lon0, lat, lon) >= CAMERA_MIN_MOVE_M) return true;
        if (Double.isNaN(brg0) != Double.isNaN(brg)) return true;
        if (!Double.isNaN(brg) && Math.abs(LineSimplify.turn(brg0, brg)) >= CAMERA_MIN_TURN_DEG) return true;
        return Math.abs(zoom - zoom0) >= CAMERA_MIN_ZOOM;
    }

    /** True when the Jeep arrow should be re-sent. */
    public static boolean meShouldMove(double lat0, double lon0, double brg0, double lat, double lon, double brg) {
        if (Double.isNaN(lat0) || Double.isNaN(lon0)) return true;
        if (TrailLog.metres(lat0, lon0, lat, lon) >= ME_MIN_MOVE_M) return true;
        return Math.abs(LineSimplify.turn(brg0, brg)) >= ME_MIN_TURN_DEG;
    }
}
