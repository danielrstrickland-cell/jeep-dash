package com.strickland.jeepdash.scene;

import android.graphics.Bitmap;

import com.strickland.jeepdash.core.GroundPatch;

import java.nio.ByteBuffer;

/**
 * What the Map ground needs from the rest of the app: the GPS position, and the square's picture and heights made
 * from what is stored on the tablet (never from the network). The 3D side (MapGround) decides when; the app side
 * reads the map's offline database and paints.
 */
public interface GroundSource {
    /** A GPS fix as the live values hold it. */
    final class Fix {
        public double lat, lon;
        /** Compass degrees, or NaN when the GPS gave none (standing still). */
        public double bearingDeg;
        /** Metres a second, or NaN. */
        public double speedMps;
        /** When it was read, on the elapsed clock. */
        public long atMs;
    }

    /** One finished square. */
    final class Result {
        /** Null on success, else why there is no ground here ("no offline imagery here"). */
        public String failure;
        public GroundPatch.Surface surface;
        /** The picture with the route and breadcrumb baked in (surface.patch.tex square, ARGB_8888), and the same without them. */
        public Bitmap picture, base;
        /** The mesh corners (GroundPatch.Surface.vertices), ready to hand to the graphics chip. */
        public ByteBuffer vertices;
        /** What the lines were baked from, so a change is noticed. */
        public int routeVersion;
        public double trailM;
        /** What it was made from and how long it took, for the log and Holo settings. */
        public String detail = "";
        public long builtMs;
    }

    /** Main thread, every frame: the latest fix into out; false when there is no position (no fix, location off). */
    boolean fix(long nowMs, Fix out);

    /** Main thread, cheap: changes when the route does. */
    int routeVersion();

    /** Main thread, cheap: metres of breadcrumb recorded so far. */
    double trailM();

    /** Main thread: the route and breadcrumb as they are now, for {@link #build} to bake. */
    Object lines();

    /**
     * Background thread: makes the square. With same set (the square on show), only its lines are baked again over
     * same.base. spare is an older result whose bitmaps may be painted over instead of making new ones, or null.
     */
    Result build(GroundPatch patch, Object lines, Result same, Result spare);

    /** Main thread: where Map ground stands, in plain words (shown in Holo settings). */
    void note(String text);
}
