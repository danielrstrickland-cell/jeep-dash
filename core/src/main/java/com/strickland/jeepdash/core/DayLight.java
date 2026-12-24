package com.strickland.jeepdash.core;

/**
 * The Drive scene's highway by the clock: dawn, day, dusk or night, picked from the sun's height where the Jeep
 * is. The scenery is painted once, under a low late sun (the dusk look); the other looks multiply that paint by a
 * colour, swap the sky's picture and the truck's lighting map, and move the sun. At night the truck's own lamps
 * light the road (LAMP_*, done in the scenery's material). tools/scene/env.py reads {@link #json} so the baked
 * skies and lighting maps use these same numbers.
 */
public final class DayLight {
    private DayLight() { }

    public static final int DAWN = 0, DAY = 1, DUSK = 2, NIGHT = 3;
    public static final String[] NAMES = {"dawn", "day", "dusk", "night"};
    /** The Holo settings' choices: by the clock, or held at one look (to see them all from the driveway). */
    public static final String[] CHOICES = {"Auto (by the clock)", "Dawn", "Day", "Dusk", "Night"};
    /** Night below this sun height (degrees); day above the other; between them dawn (rising) or dusk (setting). */
    public static final double NIGHT_BELOW_DEG = -5, DAY_ABOVE_DEG = 12;
    /** Where the sun is worked out for until the GPS says otherwise: South Florida. */
    public static final double HOME_LAT = 26.7, HOME_LON = -80.1;

    /** One look. Colours are linear RGB; directions are in the scenery's own space (the Jeep's nose along +z). */
    public static final class Look {
        public final String name;
        /** Multiplies the painted scenery. */
        public final double[] tint;
        /** What the far road fades into. */
        public final double[] haze;
        /** The sun (or moon): where its light travels, its colour and strength (lux). */
        public final double[] sunDir, sunColor;
        public final double sunLux;
        /** Strength of the look's lighting map (lux). */
        public final double iblLux;
        /** The sky's picture, top to horizon to ground: position 0..1 then sRGB 0..255. */
        public final double[][] sky;
        /** The truck's lamps are on, and how strongly they light the road (0 off, 1 at night's full). */
        public final boolean lamps;
        public final double lampGain;

        Look(String name, double[] tint, double[] haze, double[] sunDir, double[] sunColor, double sunLux, double iblLux,
             double lampGain, double[][] sky) {
            this.name = name;
            this.tint = tint;
            this.haze = haze;
            this.sunDir = sunDir;
            this.sunColor = sunColor;
            this.sunLux = sunLux;
            this.iblLux = iblLux;
            this.lampGain = lampGain;
            this.lamps = lampGain > 0;
            this.sky = sky;
        }
    }

    private static final Look[] LOOKS = {
            // dawn: cool and pink, the sun just up behind the Jeep's right shoulder
            new Look("dawn", new double[]{0.62, 0.60, 0.74}, new double[]{0.62, 0.50, 0.56},
                    new double[]{-7, -3, 8}, new double[]{1.0, 0.72, 0.62}, 22_000, 14_000, 0.3,
                    new double[][]{{0, 30, 44, 92}, {0.45, 96, 110, 160}, {0.76, 226, 168, 170}, {0.86, 255, 190, 150},
                            {0.875, 104, 100, 104}, {1, 66, 72, 62}}),
            // day: the warm cast taken out, a high white sun
            new Look("day", new double[]{0.96, 1.04, 1.14}, new double[]{0.66, 0.76, 0.90},
                    new double[]{-4, -10, -3}, new double[]{1.0, 0.98, 0.94}, 95_000, 26_000, 0,
                    new double[][]{{0, 30, 84, 172}, {0.45, 86, 148, 220}, {0.78, 176, 208, 236}, {0.86, 206, 224, 240},
                            {0.875, 128, 138, 118}, {1, 96, 108, 76}}),
            // dusk: as painted, the low sun ahead and to the Jeep's left
            new Look("dusk", new double[]{1, 1, 1}, new double[]{0.72, 0.58, 0.42},
                    new double[]{-8, -6, -7}, new double[]{1.0, 0.86, 0.70}, 60_000, 20_000, 0,
                    new double[][]{{0, 38, 74, 138}, {0.45, 92, 138, 190}, {0.78, 214, 186, 150}, {0.86, 255, 206, 150},
                            {0.875, 140, 130, 104}, {1, 96, 100, 70}}),
            // night: moonlight, the last of the glow low in the sky
            new Look("night", new double[]{0.115, 0.145, 0.26}, new double[]{0.030, 0.042, 0.075},
                    new double[]{5, -8, 4}, new double[]{0.62, 0.74, 1.0}, 2_800, 3_600, 1.0,
                    new double[][]{{0, 3, 5, 14}, {0.5, 7, 12, 30}, {0.80, 16, 24, 50}, {0.86, 30, 34, 60},
                            {0.875, 8, 10, 14}, {1, 5, 7, 8}})};

    public static Look look(int which) { return LOOKS[Math.max(0, Math.min(LOOKS.length - 1, which))]; }

    /** The look for a sun height (degrees) and whether the sun is climbing. */
    public static int forSun(double elevationDeg, boolean rising) {
        if (elevationDeg < NIGHT_BELOW_DEG) return NIGHT;
        if (elevationDeg > DAY_ABOVE_DEG) return DAY;
        return rising ? DAWN : DUSK;
    }

    /** The look at a place and clock time (UTC milliseconds). */
    public static int at(double latDeg, double lonDeg, long utcMs) {
        double now = SunTimes.elevationDeg(latDeg, lonDeg, utcMs);
        return forSun(now, SunTimes.elevationDeg(latDeg, lonDeg, utcMs + 600_000) > now);
    }

    /** The look for a Holo setting (an index into CHOICES; 0 is by the clock). */
    public static int chosen(int choice, double latDeg, double lonDeg, long utcMs) {
        return choice >= 1 && choice <= LOOKS.length ? choice - 1 : at(latDeg, lonDeg, utcMs);
    }

    // The truck's lamps on the painted road, as the scenery's material works them out (scene metres, the Jeep's
    // nose along +z from the origin): where the headlamps and tail lamps sit, and how far their light carries.
    public static final double HEAD_Z = 2.1, HEAD_Y = 0.95, HEAD_REACH_M = 26, TAIL_Z = -2.25, TAIL_Y = 0.95, TAIL_REACH_M = 2.6;
    /** How bright the lamps' pools are next to the painted road in full light. */
    public static final double HEAD_GAIN = 2.0, TAIL_GAIN = 0.9;

    public static String json() {
        StringBuilder b = new StringBuilder("[");
        for (Look l : LOOKS) {
            if (b.length() > 1) b.append(",\n");
            b.append("{\"name\":\"").append(l.name).append("\",\"tint\":").append(java.util.Arrays.toString(l.tint))
                    .append(",\"haze\":").append(java.util.Arrays.toString(l.haze))
                    .append(",\"sunDir\":").append(java.util.Arrays.toString(l.sunDir))
                    .append(",\"sunColor\":").append(java.util.Arrays.toString(l.sunColor))
                    .append(",\"sunLux\":").append(l.sunLux).append(",\"iblLux\":").append(l.iblLux)
                    .append(",\"lampGain\":").append(l.lampGain)
                    .append(",\"sky\":").append(java.util.Arrays.deepToString(l.sky)).append("}");
        }
        return b.append("]").toString();
    }

    public static void main(String[] args) { System.out.println(json()); }
}
