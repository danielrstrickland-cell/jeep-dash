package com.strickland.jeepdash.core;

public final class DriveArtTest {
    public static void garageWallsFaceIntoTheRoom() {
        int walls = 0;
        for (DriveArt.Sheet s : DriveArt.sheets()) {
            if (s.where != DriveArt.GARAGE || s.name.equals("g_shadow")) continue;
            walls++;
            T.ok(s.oneSided, s.name + " is seen from inside only");
            double[] n = Mat4.cross(s.across, s.up);
            double[] c = s.corners();
            double[] mid = {(c[0] + c[6]) / 2, (c[1] + c[7]) / 2, (c[2] + c[8]) / 2};
            double[] toRoom = {0 - mid[0], DriveArt.GH / 2 - mid[1], 0 - mid[2]};
            T.ok(Mat4.dot(n, toRoom) > 0, s.name + " faces the middle of the room");
        }
        T.eq(7, walls, "floor, ceiling, four walls and the TV");
    }

    public static void eachPlaceHasOneShadowUnderTheTruck() {
        int garage = 0, highway = 0;
        for (DriveArt.Sheet s : DriveArt.sheets()) {
            if (!s.name.equals("blob") && !s.name.equals("g_shadow")) continue;
            if ((s.where & DriveArt.GARAGE) != 0) garage++;
            if ((s.where & DriveArt.HIGHWAY) != 0) highway++;
            double[] c = s.corners();
            T.ok(Math.abs(c[0] + c[3]) < 1e-9 && Math.abs(c[2] + c[8]) < 1e-9, s.name + " is centred under the truck");
            T.ok(s.blend, s.name + " is see-through");
        }
        T.eq(1, garage, "one shadow in the garage");
        T.eq(1, highway, "one shadow on the highway");
    }

    public static void theRoadSlidesByWholeRepeats() {
        for (DriveArt.Sheet s : DriveArt.sheets()) {
            for (double tile : new double[]{Math.abs(s.slideU), Math.abs(s.slideV)}) {
                if (tile == 0) continue;
                T.ok(s.smeared, s.name + " is painted at every smear length");
                double n = DriveScene.LOOP_M / tile;
                T.ok(Math.abs(n - Math.round(n)) < 1e-9, s.name + " repeats a whole number of times before the road wraps");
            }
            double[] a = DriveArt.slide(s, 5), b = DriveArt.slide(s, 5 + DriveScene.LOOP_M);
            T.ok(Math.abs(a[0] - b[0]) < 1e-6 && Math.abs(a[1] - b[1]) < 1e-6, s.name + " shows the same after a wrap");
        }
    }

    public static void theGroundIsCentredOnTheJeepsLane() {
        for (DriveArt.Sheet s : DriveArt.sheets()) {
            if (!s.name.equals("hw_ground")) continue;
            double[] c = s.corners(), uv = s.uvs();
            double uAtZero = uv[0] + (0 - c[0]) / (c[3] - c[0]) * (uv[2] - uv[0]);
            T.ok(Math.abs(uAtZero - 0.5) < 1e-9, "the picture's middle is under the Jeep");
            double uPerM = (uv[2] - uv[0]) / (c[3] - c[0]);
            T.ok(Math.abs(uPerM - 1 / 32.0) < 1e-9, "32 m of road across the picture");
        }
    }
}
