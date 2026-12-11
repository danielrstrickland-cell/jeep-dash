package com.strickland.jeepdash.core;

import java.util.TimeZone;

public final class LogNamesTest {
    private static final TimeZone ET = TimeZone.getTimeZone("America/New_York");
    private static final long T0 = 1797027960000L;   // 2026-12-11 17:26 ET

    public static void whenReadsInPlainWords() {
        T.eq("Fri Dec 11 5.26pm", LogNames.when(T0, ET), "date and 12-hour time");
        T.eq("Sat Dec 12 12.05am", LogNames.when(T0 + 6 * 3600_000L + 39 * 60_000L, ET), "midnight is 12");
    }

    public static void driveAndCaptureNames() {
        T.eq("Fri Dec 11 5.26pm, 20 min drive.csv", LogNames.drive(T0, 20 * 60_000L, ET), "drive");
        T.eq("Fri Dec 11 5.26pm, 1 h 5 min drive.csv", LogNames.drive(T0, 65 * 60_000L, ET), "long drive");
        T.eq("Fri Dec 11 5.26pm, end engine stopped 5.46pm.csv",
                LogNames.capture(T0, T0 + 20 * 60_000L, "engine-stopped", ET), "end capture");
        T.eq("Fri Dec 11 5.26pm, mark 5.30pm.csv", LogNames.capture(T0, T0 + 4 * 60_000L, "mark", ET), "mark in a drive");
        T.eq("Fri Dec 11 5.26pm, mark.csv", LogNames.capture(0, T0, "mark", ET), "mark with no drive");
        T.eq("Fri Dec 11 5.26pm, misfire P0303.csv", LogNames.capture(0, T0, "P0303", ET), "misfire");
        T.ok(!LogNames.drive(T0, 1000, ET).matches(".*[:/\\\\].*"), "safe characters");
    }
}
