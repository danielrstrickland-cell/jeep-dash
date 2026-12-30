package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Where every painted picture of the Drive scene hangs: the garage's walls, floor and ceiling, its wall TV, and
 * the highway's ground, sky, roadside trees and guard rail. Each is a flat sheet: a corner, an edge the picture's
 * width runs along and an edge its height runs along. Metres; the Jeep stands on the origin facing +z with its
 * left toward +x; the 3D view scales by DriveScene.UNIT. The pictures come from tools/scene, which paints them
 * to these same sizes, and {@link #json} feeds that tool's preview so both always agree.
 */
public final class DriveArt {
    private DriveArt() { }

    public static final int GARAGE = 1, HIGHWAY = 2, BOTH = 3;
    /** The garage: 16 m wide (x), 14 m deep (z), 3.6 m high. */
    public static final double GW = 16, GD = 14, GH = 3.6;
    /** The wall TV's screen: its picture is drawn live (speed, revs, gear). Pixels of that picture. */
    public static final String TV = "tv";

    /** The sheets that are the truck's own shadow and reflection on the ground (they move with it). */
    public static boolean isShadow(String name) { return "blob".equals(name) || "g_shadow".equals(name) || "g_gloss".equals(name); }

    /** The patch of garage floor that carries the truck's reflection, metres, centred under it. */
    public static final double GLOSS_W = 9, GLOSS_L = 11;
    public static final int TV_W = 768, TV_H = 428;

    public static final class Sheet {
        public final String name, picture;
        public final int where;
        /** Painted at each smear length (name_0..name_3) and slid along as the road goes by. */
        public final boolean smeared;
        /** See-through in places (trees against the sky, the shadow). */
        public final boolean blend;
        /** Seen from one side only: the garage's walls vanish when the camera is behind them. */
        public final boolean oneSided;
        public final double[] corner, across, up;
        /** The picture's share at the corner and at the far ends (u along across, v along up; v 0 is its top row). */
        public final double u0, u1, v0, v1;
        /** Metres of road per repeat of the picture along its u (slideU) or v (slideV); 0 when it does not slide. */
        public final double slideU, slideV;
        /** True where the picture repeats along that way; else its edge is held. */
        public final boolean repeatU, repeatV;
        /** Fades into the haze with distance. */
        public final boolean hazy;
        /** Drawn earlier (lower) or later among the see-through sheets. */
        public final int order;

        Sheet(String name, String picture, int where, boolean smeared, boolean blend, boolean oneSided, double[] corner,
              double[] across, double[] up, double u0, double u1, double v0, double v1, double slideU, double slideV,
              boolean repeatU, boolean repeatV, boolean hazy, int order) {
            this.name = name; this.picture = picture; this.where = where; this.smeared = smeared; this.blend = blend;
            this.oneSided = oneSided; this.corner = corner; this.across = across; this.up = up;
            this.u0 = u0; this.u1 = u1; this.v0 = v0; this.v1 = v1; this.slideU = slideU; this.slideV = slideV;
            this.repeatU = repeatU; this.repeatV = repeatV; this.hazy = hazy; this.order = order;
        }

        /** The four corners (x, y, z each): the corner, along across, the far corner, along up. */
        public double[] corners() {
            double[] p = new double[12];
            for (int i = 0; i < 3; i++) {
                p[i] = corner[i];
                p[3 + i] = corner[i] + across[i];
                p[6 + i] = corner[i] + across[i] + up[i];
                p[9 + i] = corner[i] + up[i];
            }
            return p;
        }

        /** The picture's u, v at those four corners. */
        public double[] uvs() { return new double[]{u0, v0, u1, v0, u1, v1, u0, v1}; }
    }

    private static Sheet wall(String name, double[] corner, double[] across) {
        return new Sheet("g_" + name, "g_" + name, GARAGE, false, false, true, corner, across, new double[]{0, GH, 0},
                0, 1, 1, 0, 0, 0, false, false, false, 4);
    }

    /** Half the length of road laid out ahead of and behind the Jeep, and how far off the sky stands. */
    static final double REACH = 288, SKY = 340;
    static final double ROAD_TILE = 12, ROAD_WIDE = 32, TREE_TILE = 96, TREE_HIGH = 18, RAIL_TILE = 4;

    public static List<Sheet> sheets() {
        List<Sheet> s = new ArrayList<>();
        double w = GW / 2, d = GD / 2;
        // ---- garage: each wall faces into the room ----
        s.add(new Sheet("g_floor", "g_floor", GARAGE, false, false, true, new double[]{-w, 0, d}, new double[]{GW, 0, 0},
                new double[]{0, 0, -GD}, 0, 1, 1, 0, 0, 0, false, false, false, 4));
        s.add(new Sheet("g_ceil", "g_ceil", GARAGE, false, false, true, new double[]{-w, GH, -d}, new double[]{GW, 0, 0},
                new double[]{0, 0, GD}, 0, 1, 1, 0, 0, 0, false, false, false, 4));
        s.add(wall("back", new double[]{-w, 0, -d}, new double[]{GW, 0, 0}));
        s.add(wall("front", new double[]{w, 0, d}, new double[]{-GW, 0, 0}));
        s.add(wall("left", new double[]{-w, 0, d}, new double[]{0, 0, -GD}));
        s.add(wall("right", new double[]{w, 0, -d}, new double[]{0, 0, GD}));
        s.add(new Sheet(TV, TV, GARAGE, false, false, true, new double[]{0.38, 1.52, -d + 0.1}, new double[]{2.44, 0, 0},
                new double[]{0, 1.36, 0}, 0, 1, 1, 0, 0, 0, false, false, false, 4));
        // ---- highway ----
        int sides = 12;
        for (int i = 0; i < sides; i++) {
            double a0 = 2 * Math.PI * i / sides, a1 = 2 * Math.PI * (i + 1) / sides;
            double[] p = {SKY * Math.sin(a0), -6, SKY * Math.cos(a0)};
            s.add(new Sheet("hw_sky" + i, "hw_sky", HIGHWAY, false, false, false, p,
                    new double[]{SKY * Math.sin(a1) - p[0], 0, SKY * Math.cos(a1) - p[2]}, new double[]{0, 150, 0},
                    0.5, 0.5, 1, 0, 0, 0, false, false, false, 4));
        }
        // the picture is ROAD_WIDE across, centred on the Jeep's lane; beyond it the grass at its edge carries on
        double g = 300;
        s.add(new Sheet("hw_ground", "hw_ground", HIGHWAY, true, false, false, new double[]{-g, 0, -g}, new double[]{2 * g, 0, 0},
                new double[]{0, 0, 2 * g}, 0.5 - g / ROAD_WIDE, 0.5 + g / ROAD_WIDE, g / ROAD_TILE, -g / ROAD_TILE, 0, -ROAD_TILE,
                false, true, true, 4));
        s.add(new Sheet("hw_trees_far", "hw_trees", HIGHWAY, true, true, false, new double[]{-30, 0, -REACH}, new double[]{0, 0, 2 * REACH},
                new double[]{0, TREE_HIGH, 0}, -REACH / TREE_TILE, REACH / TREE_TILE, 1, 0, TREE_TILE, 0, true, false, true, 1));
        s.add(new Sheet("hw_trees_near", "hw_trees", HIGHWAY, true, true, false, new double[]{45, 0, -REACH}, new double[]{0, 0, 2 * REACH},
                new double[]{0, TREE_HIGH, 0}, -REACH / TREE_TILE + 0.37, REACH / TREE_TILE + 0.37, 1, 0, TREE_TILE, 0, true, false, true, 1));
        s.add(new Sheet("hw_rail", "hw_rail", HIGHWAY, true, true, false, new double[]{-6, 0, -REACH}, new double[]{0, 0, 2 * REACH},
                new double[]{0, 1, 0}, -REACH / RAIL_TILE, REACH / RAIL_TILE, 1, 0, RAIL_TILE, 0, true, false, true, 2));
        // ---- the shadow under the truck: a soft blob on the road, the truck's own ray-traced shadow in the garage ----
        s.add(new Sheet("blob", "blob", HIGHWAY, false, true, false, new double[]{-1.3, 0.02, -2.95}, new double[]{2.6, 0, 0},
                new double[]{0, 0, 5.9}, 0, 1, 1, 0, 0, 0, false, false, false, 3));
        // the truck's faint reflection in the sealed floor, as the camera sees it (tools/scene/gloss.py); under the shadow
        s.add(new Sheet("g_gloss", "g_gloss", GARAGE, false, true, false, new double[]{-GLOSS_W / 2, 0.01, -GLOSS_L / 2},
                new double[]{GLOSS_W, 0, 0}, new double[]{0, 0, GLOSS_L}, 0, 1, 1, 0, 0, 0, false, false, false, 2));
        s.add(new Sheet("g_shadow", "g_shadow", GARAGE, false, true, false, new double[]{-2.0, 0.02, -3.75}, new double[]{4.0, 0, 0},
                new double[]{0, 0, 7.5}, 0, 1, 1, 0, 0, 0, false, false, false, 3));
        return s;
    }

    /** How far a sliding picture has moved after this much road, as a share of itself (0..1), along u and along v. */
    public static double[] slide(Sheet s, double travelledM) {
        return new double[]{frac(s.slideU == 0 ? 0 : travelledM / s.slideU), frac(s.slideV == 0 ? 0 : travelledM / s.slideV)};
    }

    private static double frac(double x) { return x - Math.floor(x); }

    /** Every sheet as JSON, for tools/scene/preview.html. */
    public static String json() {
        StringBuilder b = new StringBuilder("[");
        for (Sheet s : sheets()) {
            if (b.length() > 1) b.append(",\n");
            b.append(String.format(Locale.US, "{\"name\":\"%s\",\"picture\":\"%s\",\"where\":%d,\"smeared\":%b,\"blend\":%b,"
                            + "\"oneSided\":%b,\"corners\":%s,\"uvs\":%s,\"slideU\":%s,\"slideV\":%s,\"repeatU\":%b,\"repeatV\":%b,"
                            + "\"hazy\":%b,\"order\":%d}", s.name, s.picture, s.where, s.smeared, s.blend, s.oneSided,
                    java.util.Arrays.toString(s.corners()), java.util.Arrays.toString(s.uvs()), s.slideU, s.slideV, s.repeatU,
                    s.repeatV, s.hazy, s.order));
        }
        return b.append("]").toString();
    }

    public static void main(String[] args) { System.out.println(json()); }
}
