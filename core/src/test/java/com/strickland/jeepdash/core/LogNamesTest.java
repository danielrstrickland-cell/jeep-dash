package com.strickland.jeepdash.core;

import java.util.TimeZone;

public final class LogNamesTest {
    private static final TimeZone ET = TimeZone.getTimeZone("America/New_York");
    private static final long T0 = 1797027960000L;   // 2026-12-11 17:26 ET

    public static void whenReadsInPlainWords() {
        T.eq("Fri Dec 11 5.26pm", LogNames.when(T0, ET), "date and 12-hour time");
        T.eq("Sat Dec 12 12.05am", LogNames.when(T0 + 6 * 3600_000L + 39 * 60_000L, ET), "midnight is 12");
    }

    public static void vehicleNamesGoInFrontOfEveryLog() {
        T.eq("Jeep ", LogNames.tag(Vehicle.JEEP), "Jeep");
        T.eq("Cayenne ", LogNames.tag(Vehicle.PORSCHE), "Cayenne, not Porsche");
        T.eq("Silverado ", LogNames.tag(Vehicle.SILVERADO), "Silverado");
        T.eq("Jeep Fri Dec 11 5.26pm, 20 min drive.csv", LogNames.drive(Vehicle.JEEP, T0, 20 * 60_000L, ET), "Jeep drive");
        T.eq("Cayenne Fri Dec 11 5.26pm, 20 min drive.csv", LogNames.drive(Vehicle.PORSCHE, T0, 20 * 60_000L, ET), "Cayenne drive");
        T.eq("Silverado Fri Dec 11 5.26pm, mark.csv", LogNames.capture(Vehicle.SILVERADO, 0, T0, "mark", ET), "Silverado mark");
        T.eq("Jeep Fri Dec 11 5.26pm, end engine stopped 5.46pm.csv",
                LogNames.capture(Vehicle.JEEP, T0, T0 + 20 * 60_000L, "engine-stopped", ET), "Jeep stall capture");
        T.eq("Jeep engine-test-20261211-172600-purge.csv", LogNames.named(Vehicle.JEEP, "engine-test-20261211-172600-purge.csv"), "any file");
        T.eq("# vehicle=Silverado\n", LogNames.commentLine(Vehicle.SILVERADO), "first line of a text log");
        T.ok(LogNames.tagged("Jeep x.csv") && LogNames.tagged("Cayenne x.csv") && LogNames.tagged("Silverado x.txt"), "tagged");
        T.ok(!LogNames.tagged("drive-20261211-1726.csv") && !LogNames.tagged("Fri Dec 11 5.26pm, 20 min drive.csv"), "old names are not");
        T.ok(!LogNames.drive(Vehicle.JEEP, T0, 1000, ET).matches(".*[:/\\\\].*"), "still safe characters");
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
