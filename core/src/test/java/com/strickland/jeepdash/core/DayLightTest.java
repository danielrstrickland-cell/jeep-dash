package com.strickland.jeepdash.core;

public final class DayLightTest {
    public static void theSunsHeightPicksTheLook() {
        T.eq(DayLight.NIGHT, DayLight.forSun(-20, false), "well below the horizon");
        T.eq(DayLight.DAWN, DayLight.forSun(3, true), "low and climbing");
        T.eq(DayLight.DUSK, DayLight.forSun(3, false), "low and sinking");
        T.eq(DayLight.DAY, DayLight.forSun(40, true), "high");
    }

    public static void aFloridaDayGoesRoundAllFour() {
        // 2026-12-17 in South Florida (UTC-5): sunrise about 07:03, sunset about 17:32
        long midnightUtc = 1_797_465_600_000L;      // 2026-12-17 00:00 UTC
        T.eq(DayLight.NIGHT, at(midnightUtc, 3), "3 am");
        T.eq(DayLight.DAWN, at(midnightUtc, 7.25), "quarter past seven");
        T.eq(DayLight.DAY, at(midnightUtc, 12.5), "lunch");
        T.eq(DayLight.DUSK, at(midnightUtc, 17.2), "just after five");
        T.eq(DayLight.NIGHT, at(midnightUtc, 21), "9 pm");
    }

    private static int at(long midnightUtc, double localHour) {
        return DayLight.at(DayLight.HOME_LAT, DayLight.HOME_LON, midnightUtc + Math.round((localHour + 5) * 3_600_000));
    }

    public static void theSettingHoldsOneLook() {
        T.eq(DayLight.NIGHT, DayLight.chosen(4, 0, 0, 0), "Night");
        T.eq(DayLight.DAWN, DayLight.chosen(1, 0, 0, 0), "Dawn");
        T.eq(DayLight.CHOICES.length, DayLight.NAMES.length + 1, "Auto and one each");
    }

    public static void nightIsDarkAndLampLit() {
        DayLight.Look n = DayLight.look(DayLight.NIGHT), d = DayLight.look(DayLight.DUSK);
        T.ok(n.lamps && !DayLight.look(DayLight.DAY).lamps, "lamps at night, not by day");
        T.ok(n.tint[0] < 0.2 && n.sunLux < d.sunLux / 10, "night is dark");
        T.eq(1.0, d.tint[0] * d.tint[1] * d.tint[2], "dusk is the paint as it is");
        T.ok(DayLight.json().contains("\"name\":\"night\""), "the tool's numbers");
    }
}
