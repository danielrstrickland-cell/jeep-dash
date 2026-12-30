package com.strickland.jeepdash.core;

import java.util.Arrays;

/** The "Album" colour profile's pick from a cover. */
public class AlbumColorsTest {

    private static int[] cover(int... colors) {
        int[] px = new int[900];
        for (int i = 0; i < px.length; i++) px[i] = colors[i * colors.length / px.length];
        return px;
    }

    private static float hue(int argb) {
        float[] h = new float[3];
        AlbumColors.hsv(argb, h);
        return h[0];
    }

    public static void theCoversStrongColoursBecomeTheProfile() {
        int[] p = AlbumColors.pick(cover(0xFFC01818, 0xFFC01818, 0xFF1830C0));
        T.near(0, hue(p[0]), 3, "mostly red: low is red");
        T.near(231, hue(p[1]), 3, "then the blue");
    }

    public static void aDarkCoverIsBrightenedToReadOnBlack() {
        int[] p = AlbumColors.pick(cover(0xFF0A400A));
        float[] h = new float[3];
        AlbumColors.hsv(p[1], h);
        T.near(1, h[2], 0.01, "full brightness");
    }

    public static void blackAndWhiteCoversAndNoCoverKeepTheUsualColours() {
        T.eq(null, AlbumColors.pick(cover(0xFF000000, 0xFF808080, 0xFFFFFFFF)), "no hue to take");
        T.eq(null, AlbumColors.pick(null), "no cover");
        int[] px = cover(0xFF707070);
        Arrays.fill(px, 0, 5, 0xFFFF0000);
        T.eq(null, AlbumColors.pick(px), "a speck of red is not the cover's colour");
    }
}
