package com.strickland.jeepdash.core;

/** Which visualizer looks can be chosen, and what an old saved choice becomes. */
public class VizLooksTest {

    public static void theBoomMetersAreNoLongerAChoice() {
        T.eq("[0, 1, 3, 4, 6, 7, 9, 11, 12]", java.util.Arrays.toString(VizTune.CHOICES), "no ferrofluid, lava lamp or street racer");
    }

    public static void aSavedBoomMeterOrNonsenseBecomesSmooth() {
        T.eq(VizTune.SMOOTH, VizTune.savedLook(2), "the boom meters");
        T.eq(VizTune.SMOOTH, VizTune.savedLook(15), "out of range");
        T.eq(VizTune.SMOOTH, VizTune.savedLook(-1), "below range");
        T.eq(4, VizTune.savedLook(4), "swirl stays swirl");
        T.eq(0, VizTune.savedLook(0), "blocks stay blocks");
    }

    public static void theLookButtonStepsThroughTheChoices() {
        T.eq(1, VizTune.nextLook(0), "blocks to smooth");
        T.eq(3, VizTune.nextLook(1), "smooth skips the old meters to the ring");
        T.eq(4, VizTune.nextLook(3), "ring to swirl");
        T.eq(6, VizTune.nextLook(4), "swirl to MilkDrop");
        T.eq(VizTune.SMOOTH, VizTune.savedLook(5), "a saved ferrofluid becomes smooth");
        
        T.eq(9, VizTune.nextLook(7), "road to Mandelbrot");
        T.eq(11, VizTune.nextLook(9), "Mandelbrot to sub cam");
        T.eq(0, VizTune.nextLook(12), "dolphins round to blocks");
        T.eq(3, VizTune.nextLook(2), "from the old meters, on to the ring");
    }

    public static void theCayenneGetsTheLightLooks() {
        int[] p = VizTune.porscheChoices(true);
        T.eq("[0, 1, 3, 4, 6, 12]", java.util.Arrays.toString(p), "blocks, smooth, ring, swirl, MilkDrop, dolphins");
        T.eq("[0, 1, 3, 4, 12]", java.util.Arrays.toString(VizTune.porscheChoices(false)), "no MilkDrop where it cannot run");
        T.eq(12, VizTune.nextLook(6, p), "MilkDrop to dolphins");
        T.eq(0, VizTune.nextLook(12, p), "round to blocks");
        T.eq(VizTune.SMOOTH, VizTune.savedLook(7, p), "a saved road becomes smooth on the Cayenne");
    }
}
