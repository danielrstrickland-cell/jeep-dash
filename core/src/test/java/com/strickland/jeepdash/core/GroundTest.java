package com.strickland.jeepdash.core;

import java.util.List;

/** Map ground: the square round the Jeep, its tiles, heights, mesh, the truck's tilt, the baked lines, and the position between fixes. */
public class GroundTest {
    private static final double LAT = 26.7145, LON = -80.0535;       // downtown West Palm Beach

    private static GroundPatch patch() { return new GroundPatch(LAT, LON, GroundPatch.SIZE_M, GroundPatch.TEX_SHARP); }

    public static void localMetresAndBack() {
        GroundPatch p = patch();
        double[] mid = p.toLocal(LAT, LON);
        T.near(0, mid[0], 1e-6, "middle east");
        T.near(0, mid[1], 1e-6, "middle north");
        double[] ll = p.toLatLon(200, -150);
        // against the great-circle sum: 200 m east and 150 m south is 250 m away
        T.near(250, TrailLog.metres(LAT, LON, ll[0], ll[1]), 0.6, "local metres are real metres");
        T.ok(ll[0] < LAT && ll[1] > LON, "south is a lower latitude, east a higher longitude");
        double[] back = p.toLocal(ll[0], ll[1]);
        T.near(200, back[0], 1e-6, "east and back");
        T.near(-150, back[1], 1e-6, "north and back");
        T.near(LAT, GroundPatch.latOf(GroundPatch.mapY(LAT)), 1e-9, "map y and back");
        T.near(0.5, GroundPatch.mapY(0), 1e-12, "the equator is half way down the map");
    }

    public static void pixelsRunEastAndSouth() {
        GroundPatch p = patch();
        double[] mid = p.toPixel(LAT, LON);
        T.near(1024, mid[0], 1e-6, "middle x");
        T.near(1024, mid[1], 1e-6, "middle y");
        double[] nw = p.toLatLon(-300, 300), px = p.toPixel(nw[0], nw[1]);
        T.near(0, px[0], 1e-6, "north-west corner x");
        T.near(0, px[1], 1e-6, "north-west corner y");
        double[] ll = p.pixelToLatLon(2048, 2048), se = p.toLocal(ll[0], ll[1]);
        T.near(300, se[0], 1e-6, "south-east corner east");
        T.near(-300, se[1], 1e-6, "south-east corner north");
        T.near(2048 / 600.0, p.pxPerM(), 1e-9, "pixels a metre");
    }

    public static void tilesCoverThePictureEdgeToEdge() {
        GroundPatch p = patch();
        List<GroundPatch.Tile> tiles = p.tiles(18);
        // 600 m at about 0.53 m a pixel is about 4.4 tiles: 5 or 6 a side
        T.ok(tiles.size() >= 25 && tiles.size() <= 36, "tile count " + tiles.size());
        double left = 1e9, top = 1e9, right = -1e9, bottom = -1e9;
        for (GroundPatch.Tile t : tiles) {
            left = Math.min(left, t.left); top = Math.min(top, t.top);
            right = Math.max(right, t.left + t.size); bottom = Math.max(bottom, t.top + t.size);
            // the tile's own north-west corner lands where the tile says
            double n = 1 << 18;
            double[] px = p.toPixel(GroundPatch.latOf(t.y / n), GroundPatch.lonOf(t.x / n));
            T.near(t.left, px[0], 1e-3, "tile left");
            T.near(t.top, px[1], 1e-3, "tile top");
        }
        T.ok(left <= 0 && top <= 0 && right >= 2048 && bottom >= 2048, "covered");
        T.ok(left > -tiles.get(0).size && right < 2048 + tiles.get(0).size, "no tile wholly outside");
        GroundPatch.Tile a = tiles.get(0), b = tiles.get(1);
        T.near(a.left + a.size, b.left, 1e-6, "neighbours touch");
        T.near(0.533, p.metresPerTilePixel(18), 0.002, "zoom 18 is about half a metre a pixel here");
        T.near(256 * p.metresPerTilePixel(18) * p.pxPerM(), a.size, 1e-6, "a tile's size in the picture");
        // a coarser zoom: one tile holds the whole square or two share it
        T.ok(p.tiles(14).size() <= 4, "zoom 14 tiles");
        int[] r = p.tileRange(12, 70);
        T.ok(r[2] - r[0] <= 1 && r[3] - r[1] <= 1, "terrain tiles at zoom 12");
    }

    public static void squareShiftsWhenTheJeepLeavesTheMiddle() {
        GroundPatch p = patch();
        T.ok(GroundPatch.needsShift(null, LAT, LON), "no square yet");
        double[] near = p.toLatLon(60, 60), far = p.toLatLon(0, 111);
        T.ok(!GroundPatch.needsShift(p, near[0], near[1]), "85 m out stays");
        T.ok(GroundPatch.needsShift(p, far[0], far[1]), "111 m out shifts");
        double[] parked = GroundPatch.centreFor(LAT, LON, 90, 0);
        T.near(LAT, parked[0], 1e-12, "parked: on the Jeep");
        T.near(LON, parked[1], 1e-12, "parked: on the Jeep");
        double[] noBearing = GroundPatch.centreFor(LAT, LON, Double.NaN, 20);
        T.near(LON, noBearing[1], 1e-12, "no bearing: on the Jeep");
        double[] east = GroundPatch.centreFor(LAT, LON, 90, 20), l = p.toLocal(east[0], east[1]);
        T.near(GroundPatch.LEAD_M, l[0], 0.01, "rolling east: the middle is ahead");
        T.near(0, l[1], 0.01, "and not to a side");
        // straight on, the new square lasts LEAD + SHIFT metres, and its edge is never nearer than the haze
        GroundPatch next = GroundPatch.around(LAT, LON, 90, 20);
        double[] later = p.toLatLon(GroundPatch.LEAD_M + GroundPatch.SHIFT_M - 1, 0);
        T.ok(!GroundPatch.needsShift(next, later[0], later[1]), "still inside after 199 m");
        T.ok(GroundPatch.SIZE_M / 2 - GroundPatch.SHIFT_M - 10 >= GroundPatch.HAZE_FROM_M + GroundPatch.HAZE_OVER_M, "the haze hides the edge");
        T.eq(GroundPatch.TEX_FAST, next.tex, "small picture at speed");
        T.eq(GroundPatch.TEX_SHARP, GroundPatch.around(LAT, LON, 90, 3).tex, "sharp picture while slow");
        T.ok(GroundPatch.TEX_SHARP <= 2048 && GroundPatch.TRIANGLES <= 16_000, "the tablet's budget");
    }

    /** A terrain grid whose height is a plane: 100 m at the grid's west edge, rising 0.5 m per terrain pixel eastward, 0.25 southward. */
    private static Contours.Grid plane(GroundPatch p, int zoom) {
        int[] r = p.tileRange(zoom, 2 * p.metresPerTilePixel(zoom));
        Contours.Grid g = new Contours.Grid(zoom, r[0], r[1], r[2] - r[0] + 1, r[3] - r[1] + 1);
        for (int ty = r[1]; ty <= r[3]; ty++) {
            for (int tx = r[0]; tx <= r[2]; tx++) {
                int[] argb = new int[256 * 256];
                for (int j = 0; j < 256; j++) {
                    for (int i = 0; i < 256; i++) {
                        double h = 100 + 0.5 * ((tx - r[0]) * 256 + i) + 0.25 * ((ty - r[1]) * 256 + j);
                        int v = (int) Math.round((h + 32768) * 256);
                        argb[j * 256 + i] = 0xff000000 | ((v >> 16) & 255) << 16 | ((v >> 8) & 255) << 8 | (v & 255);
                    }
                }
                g.put(tx, ty, argb);
            }
        }
        return g;
    }

    public static void heightsComeFromTerrariumPixels() {
        T.near(0, Contours.elevation(128, 0, 0), 1e-6, "terrarium zero");
        T.near(4.5, Contours.elevation(128, 4, 128), 1e-6, "terrarium 4.5 m");
        GroundPatch p = patch();
        Contours.Grid g = plane(p, 12);
        GroundPatch.Surface s = p.surface(g);
        T.ok(s.real, "real terrain");
        // a plane stays a plane through the smooth read: the slope in metres is the pixel slope over the pixel's size
        double mpp = p.metresPerTilePixel(12);
        T.near(0.5 / mpp * 100, s.heightAt(100, 0) - s.heightAt(0, 0), 0.01, "rises eastward");
        T.near(0.25 / mpp * 100, s.heightAt(0, -100) - s.heightAt(0, 0), 0.01, "rises southward");
        // the height at the middle is the plane's height at the middle's own terrain pixel
        double n = 1 << 12;
        double px = (GroundPatch.mapX(LON) * n - g.x0) * 256 - 0.5, py = (GroundPatch.mapY(LAT) * n - g.y0) * 256 - 0.5;
        T.near(100 + 0.5 * px + 0.25 * py, s.ref, 0.01, "middle height");
        T.ok(s.min < s.ref && s.max > s.ref, "min and max");
        T.ok(!p.surface(null).real, "no terrain: flat");
        T.near(0, p.flat().heightAt(120, -40), 1e-9, "flat is level");
        Contours.Grid half = new Contours.Grid(12, g.x0, g.y0, g.tilesX + 1, g.tilesY);
        T.ok(!p.surface(half).real, "a missing terrain tile: flat rather than a cliff");
    }

    public static void seaFloorIsNotDrawn() {
        GroundPatch p = patch();
        int[] r = p.tileRange(12, 80);
        Contours.Grid g = new Contours.Grid(12, r[0], r[1], r[2] - r[0] + 1, r[3] - r[1] + 1);
        int[] deep = new int[256 * 256];
        java.util.Arrays.fill(deep, 0xff000000 | 127 << 16 | 246 << 8);      // -10 m
        for (int ty = r[1]; ty <= r[3]; ty++) for (int tx = r[0]; tx <= r[2]; tx++) g.put(tx, ty, deep);
        GroundPatch.Surface s = p.surface(g);
        T.near(0, s.min, 1e-6, "water is level 0");
        T.near(0, s.max, 1e-6, "water is level 0");
    }

    public static void meshIsOneSheetUnderTheBudget() {
        GroundPatch p = patch();
        GroundPatch.Surface s = p.surface(plane(p, 12));
        float[] v = s.vertices();
        short[] idx = GroundPatch.indices();
        T.eq(GroundPatch.VERTS * 5, v.length, "five floats a corner");
        T.eq(15_488, idx.length / 3, "triangles");
        T.eq(0, GroundPatch.VERTEX_FLOATS * 4 % 4, "stride is a multiple of 4");
        // corners: north-west first, south-east last; u and v run with x and z
        T.near(-300, v[0], 1e-4, "first x");
        T.near(-300, v[2], 1e-4, "first z (north is -z)");
        T.near(0, v[3], 1e-6, "first u");
        T.near(0, v[4], 1e-6, "first v");
        int last = v.length - 5;
        T.near(300, v[last], 1e-4, "last x");
        T.near(300, v[last + 2], 1e-4, "last z");
        T.near(1, v[last + 3], 1e-6, "last u");
        T.near(1, v[last + 4], 1e-6, "last v");
        // the middle corner sits at height 0: the mesh is built round the middle
        int mid = (GroundPatch.CELLS / 2 * (GroundPatch.CELLS + 1) + GroundPatch.CELLS / 2) * 5;
        T.near(0, v[mid + 1], 1e-3, "middle y");
        // every triangle faces up and every index is a corner
        for (int t = 0; t < idx.length; t += 3) {
            int a = idx[t] * 5, b = idx[t + 1] * 5, c = idx[t + 2] * 5;
            T.ok(idx[t] >= 0 && idx[t] < GroundPatch.VERTS, "index in range");
            double ux = v[b] - v[a], uy = v[b + 1] - v[a + 1], uz = v[b + 2] - v[a + 2];
            double wx = v[c] - v[a], wy = v[c + 1] - v[a + 1], wz = v[c + 2] - v[a + 2];
            if (!(uz * wx - ux * wz > 0)) throw new AssertionError("triangle " + t / 3 + " faces down");
        }
        // a corner's height is the surface's height there
        int k = (10 * (GroundPatch.CELLS + 1) + 70) * 5;
        T.near(s.heightAt(v[k], -v[k + 2]) - s.ref, v[k + 1], 1e-3, "corner height");
    }

    public static void slopeTiltsTheTruck() {
        GroundPatch p = patch();
        GroundPatch.Surface s = p.surface(plane(p, 12));
        double mpp = p.metresPerTilePixel(12), east = Math.toDegrees(Math.atan(0.5 / mpp)), south = Math.toDegrees(Math.atan(0.25 / mpp));
        double[] facingEast = s.slope(20, 30, 90, 2.7, 1.5);
        T.near(east, facingEast[0], 0.01, "facing uphill east: nose up");
        // facing east its left is north, the low side: it leans left
        T.near(-south, facingEast[1], 0.01, "leans to the low side");
        double[] facingWest = s.slope(20, 30, 270, 2.7, 1.5);
        T.near(-east, facingWest[0], 0.01, "facing downhill: nose down");
        T.near(south, facingWest[1], 0.01, "leans right");
        double[] facingNorth = s.slope(20, 30, 0, 2.7, 1.5);
        T.near(-south, facingNorth[0], 0.01, "north is downhill");
        T.near(-east, facingNorth[1], 0.01, "its right (east) is the high side: leans left");
        double[] level = p.flat().slope(0, 0, 45, 2.7, 1.5);
        T.near(0, level[0], 1e-9, "flat pitch");
        T.near(0, level[1], 1e-9, "flat roll");
    }

    public static void tiltAndYawPointTheTruck() {
        // bearing east: the nose (+Z before the turn) points +X; north is -Z
        double yaw = GroundPatch.yawFor(90);
        double[] nose = Mat4.dir(Mat4.rotate(new double[]{0, 1, 0}, yaw), new double[]{0, 0, 1});
        T.near(1, nose[0], 1e-9, "east is +x");
        T.near(0, nose[2], 1e-9, "east is +x");
        nose = Mat4.dir(Mat4.rotate(new double[]{0, 1, 0}, GroundPatch.yawFor(0)), new double[]{0, 0, 1});
        T.near(-1, nose[2], 1e-9, "north is -z");
        // nose up 10 degrees: a point ahead rises; leaning right 5: a point on its left rises
        double[] up = GroundPatch.tilt(yaw, 10, 0);
        double[] ahead = Mat4.point(up, new double[]{2, 0, 0});
        T.near(2 * Math.sin(Math.toRadians(10)), ahead[1], 1e-9, "nose up");
        double[] lean = GroundPatch.tilt(yaw, 0, 5);
        // facing east (+x) the left is north (-z)
        double[] leftSide = Mat4.point(lean, new double[]{0, 0, -1});
        T.near(Math.sin(Math.toRadians(5)), leftSide[1], 1e-9, "left side up when leaning right");
        double[] none = GroundPatch.tilt(yaw, 0, 0);
        T.near(1, none[0], 1e-12, "no slope, no turn");
        // the tilted truck's up is the slope's normal: on a plane rising east, facing east, wheels front and back sit on it
        double[] t = GroundPatch.tilt(yaw, 10, 0), front = Mat4.point(t, new double[]{1.35, 0, 0}), rear = Mat4.point(t, new double[]{-1.35, 0, 0});
        T.near(Math.tan(Math.toRadians(10)), (front[1] - rear[1]) / (front[0] - rear[0]), 1e-9, "axles on the slope");
    }

    public static void routeIsCutToThePicture() {
        GroundPatch p = patch();
        // a route from 5 km west to 5 km east through the middle, with a kink inside
        double[] a = p.toLatLon(-5000, 0), b = p.toLatLon(-100, 0), c = p.toLatLon(100, 50), d = p.toLatLon(5000, 50);
        double[] lat = {a[0], b[0], c[0], d[0]}, lon = {a[1], b[1], c[1], d[1]};
        List<float[]> lines = p.lines(lat, lon, 4, 20);
        T.eq(1, lines.size(), "one piece");
        float[] l = lines.get(0);
        T.eq(8, l.length, "four points");
        T.near(-20, l[0], 0.01, "cut at the west margin");
        T.near(1024, l[1], 0.05, "through the middle row");
        T.near((300 - 100) * p.pxPerM(), l[2], 0.01, "the kink's x");
        T.near((300 - 50) * p.pxPerM(), l[5], 0.01, "the second kink's y (north is up)");
        T.near(2068, l[6], 0.01, "cut at the east margin");
        // a route that misses the square gives nothing; one that leaves and comes back gives two pieces
        double[] f = p.toLatLon(-5000, 2000), g = p.toLatLon(5000, 2000);
        T.eq(0, p.lines(new double[]{f[0], g[0]}, new double[]{f[1], g[1]}, 2, 20).size(), "far away: nothing");
        double[] out = p.toLatLon(0, 3000);
        List<float[]> two = p.lines(new double[]{b[0], out[0], c[0]}, new double[]{b[1], out[1], c[1]}, 3, 20);
        T.eq(2, two.size(), "out and back in: two pieces");
        T.eq(0, p.lines(lat, lon, 1, 20).size(), "one point is no line");
        double[] s = {0, 15, 30, 15};
        T.ok(GroundPatch.clip(s, 10, 20), "crosses");
        T.near(10, s[0], 1e-9, "clipped start");
        T.near(20, s[2], 1e-9, "clipped end");
        T.ok(!GroundPatch.clip(new double[]{0, 0, 5, 30}, 10, 20), "misses");
    }

    public static void breadcrumbDotsStayPutFromSquareToSquare() {
        GroundPatch p = patch();
        double[] a = p.toLatLon(-1000, 20), b = p.toLatLon(200, 20);
        double[] lat = {a[0], b[0]}, lon = {a[1], b[1]};
        float[] dots = p.dots(lat, lon, 2, GroundPatch.DOT_EVERY_M, 4);
        // 500 m of the path is inside: about 84 dots, 6 m apart, all on the row 20 m north of the middle
        T.ok(dots.length / 2 >= 83 && dots.length / 2 <= 86, "dot count " + dots.length / 2);
        for (int i = 0; i < dots.length; i += 2) {
            T.near((300 - 20) * p.pxPerM(), dots[i + 1], 0.3, "on the path");
            if (i > 0) T.near(GroundPatch.DOT_EVERY_M * p.pxPerM(), dots[i] - dots[i - 2], 0.05, "6 m apart");
        }
        // another square over the same ground: the same dots on the ground
        GroundPatch q = new GroundPatch(p.toLatLon(40, -30)[0], p.toLatLon(40, -30)[1], GroundPatch.SIZE_M, GroundPatch.TEX_SHARP);
        float[] other = q.dots(lat, lon, 2, GroundPatch.DOT_EVERY_M, 4);
        double[] mine = p.pixelToLatLon(dots[20], dots[21]);
        double best = 1e9;
        for (int i = 0; i < other.length; i += 2) {
            double[] ll = q.pixelToLatLon(other[i], other[i + 1]);
            best = Math.min(best, TrailLog.metres(mine[0], mine[1], ll[0], ll[1]));
        }
        T.ok(best < 0.05, "a dot is at the same place in both squares: " + best);
        T.eq(0, p.dots(lat, lon, 0, 6, 4).length, "no path, no dots");
    }

    public static void vectorPictureKnowsItsRoads() {
        T.ok(GroundPatch.roadWidthM("motorway") > GroundPatch.roadWidthM("minor"), "motorway wider");
        T.ok(GroundPatch.roadWidthM("minor") > GroundPatch.roadWidthM("track"), "track narrower");
        T.near(0, GroundPatch.roadWidthM("ferry"), 0, "not painted");
        T.near(0, GroundPatch.roadWidthM(null), 0, "no class");
        T.ok(GroundPatch.dirt("track") && !GroundPatch.dirt("primary"), "dirt");
    }

    public static void positionGlidesBetweenFixes() {
        GroundFollow f = new GroundFollow();
        T.ok(!f.hasFix(0) && !f.shown(), "nothing before the first fix");
        f.step(100, 0.016);
        T.ok(!f.shown(), "still nothing");
        // heading east at 20 m/s, a fix each second
        f.fix(LAT, LON, 90, 20, 1000);
        f.step(1000, 0.016);
        T.ok(f.shown() && f.hasFix(1000), "first fix shows at once");
        T.near(LON, f.lon(), 1e-9, "at the fix");
        T.near(90, f.bearingDeg(), 1e-9, "bearing taken");
        double lonPerM = 1 / (111_320 * Math.cos(Math.toRadians(LAT)));
        double lastLon = f.lon();
        long now = 1000;
        for (int sec = 1; sec <= 4; sec++) {
            for (int i = 0; i < 60; i++) {
                now += 1000 / 60;
                f.step(now, 1 / 60.0);
                T.ok(f.lon() >= lastLon - 1e-12, "never backwards");
                T.ok((f.lon() - lastLon) / lonPerM < 1.2, "no jump: " + (f.lon() - lastLon) / lonPerM);
                lastLon = f.lon();
            }
            f.fix(LAT, LON + sec * 20 * lonPerM, 90, 20, 1000 + sec * 1000L);
        }
        // after a few seconds it rides a steady lag behind the carried-forward fix
        double behind = (LON + 4 * 20 * lonPerM - f.lon()) / lonPerM;
        T.ok(behind > 0 && behind < 12, "close behind the fix: " + behind);
        T.near(LAT, f.lat(), 1e-7, "no sideways drift");
        T.ok(f.moving(now), "moving");
    }

    public static void standingStillStaysPutAndKeepsItsBearing() {
        GroundFollow f = new GroundFollow();
        f.fix(LAT, LON, 135, 12, 0);
        f.step(0, 0.016);
        f.fix(LAT, LON, Double.NaN, 0.2, 1000);           // stopped: the GPS gives no bearing
        for (int i = 0; i < 300; i++) f.step(1000 + i * 16, 0.016);
        T.near(LAT, f.lat(), 1e-9, "stays");
        T.near(LON, f.lon(), 1e-9, "stays");
        T.near(135, f.bearingDeg(), 1e-6, "the last bearing made while rolling is kept");
        T.ok(!f.moving(6000), "settled");
        // the GPS wanders two metres while it stands: the ground does not move, and nothing needs drawing
        f.fix(LAT + 2.0 / 111_320, LON, Double.NaN, 0.1, 2000);
        for (int i = 0; i < 100; i++) f.step(2000 + i * 16, 0.016);
        T.near(LAT, f.lat(), 1e-9, "wander ignored");
        T.ok(!f.moving(4000) && f.hasFix(4000), "still settled, fix still fresh");
        // but a real move of ten metres at a crawl is followed
        f.fix(LAT + 10.0 / 111_320, LON, Double.NaN, 0.3, 3000);
        for (int i = 0; i < 300; i++) f.step(3000 + i * 16, 0.016);
        T.near(LAT + 10.0 / 111_320, f.lat(), 1e-7, "a crawl is followed");
        f.fix(LAT, LON, Double.NaN, 0.2, 5000);
        for (int i = 0; i < 300; i++) f.step(5000 + i * 16, 0.016);
        // the turn goes the short way round: 350 to 10 passes north
        f.fix(LAT, LON, 350, 5, 6000);
        for (int i = 0; i < 600; i++) f.step(6000, 0.016);
        f.fix(LAT, LON, 10, 5, 7000);
        f.step(7000, 0.3);
        double b = f.bearingDeg();
        T.ok(b > 350 || b < 10, "short way round: " + b);
    }

    public static void fixIsLostAfterTenSecondsAndJumpsAreTaken() {
        GroundFollow f = new GroundFollow();
        f.fix(LAT, LON, 0, 0, 1000);
        f.step(1000, 0.016);
        T.ok(f.hasFix(1000 + GroundFollow.LOST_MS), "still there at ten seconds");
        T.ok(!f.hasFix(1001 + GroundFollow.LOST_MS), "gone after");
        f.fix(LAT + 0.01, LON, 0, 0, 30_000);             // over a kilometre away
        f.step(30_000, 0.016);
        T.near(LAT + 0.01, f.lat(), 1e-12, "a far fix is taken at once");
        f.fix(Double.NaN, LON, 0, 0, 31_000);
        T.eq(30_000L, f.fixMs(), "a fix without a position is ignored");
    }
}
