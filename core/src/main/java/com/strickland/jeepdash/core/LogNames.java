package com.strickland.jeepdash.core;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Plain-words names for saved logs, so a list of them reads at a glance:
 * "Fri Dec 11 5.26pm, 20 min drive.csv", "Fri Dec 11 5.26pm, end engine stopped 5.46pm.csv",
 * "Fri Dec 11 2.10pm, mark.csv". No colons or slashes (safe for Drive and Android). The drive's start time
 * ties a capture to its drive; times are the tablet's own clock.
 */
public final class LogNames {
    private LogNames() { }

    private static final String[] DAYS = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
    private static final String[] MONTHS = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};

    /** "Jeep ", "Cayenne " or "Silverado ": the start of every saved log's file name, so logs of different vehicles sort apart. */
    public static String tag(Vehicle v) { return (v == null ? Vehicle.JEEP : v).logTag() + " "; }

    /** The file name with the vehicle in front: {@code named(JEEP, "engine-test-1.csv")} is "Jeep engine-test-1.csv". */
    public static String named(Vehicle v, String fileName) { return tag(v) + fileName; }

    /** The same name for a file already tagged (a second call does not tag twice). */
    public static boolean tagged(String fileName) {
        if (fileName == null) return false;
        for (Vehicle v : Vehicle.values()) if (fileName.startsWith(tag(v))) return true;
        return false;
    }

    /** The vehicle's own "# vehicle=Jeep" first line for a log that is not a CSV (probe, scan and test reports). */
    public static String commentLine(Vehicle v) { return "# vehicle=" + (v == null ? Vehicle.JEEP : v).logTag() + "\n"; }

    /** "Fri Dec 11 5.26pm". */
    public static String when(long ms, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz, Locale.US);
        c.setTimeInMillis(ms);
        int h = c.get(Calendar.HOUR);
        return String.format(Locale.US, "%s %s %d %d.%02d%s", DAYS[c.get(Calendar.DAY_OF_WEEK) - 1],
                MONTHS[c.get(Calendar.MONTH)], c.get(Calendar.DAY_OF_MONTH), h == 0 ? 12 : h, c.get(Calendar.MINUTE),
                c.get(Calendar.AM_PM) == Calendar.AM ? "am" : "pm");
    }

    /** The drive's name with the vehicle in front: "Jeep Fri Dec 11 5.26pm, 20 min drive.csv". */
    public static String drive(Vehicle v, long startMs, long durationMs, TimeZone tz) { return tag(v) + drive(startMs, durationMs, tz); }

    /** A capture's name with the vehicle in front. */
    public static String capture(Vehicle v, long driveStartMs, long atMs, String reason, TimeZone tz) {
        return tag(v) + capture(driveStartMs, atMs, reason, tz);
    }

    /** "Fri Dec 11 5.26pm, 20 min drive.csv" (at least 1 min). */
    public static String drive(long startMs, long durationMs, TimeZone tz) {
        long min = Math.max(1, Math.round(durationMs / 60000.0));
        String len = min >= 60 ? (min / 60) + " h " + (min % 60) + " min" : min + " min";
        return when(startMs, tz) + ", " + len + " drive.csv";
    }

    /** What a capture's trigger is called in words: "mark", "engine stopped", "stall", "key off", "misfire P0303", or the reason as given. */
    public static String reasonWords(String reason) {
        if (reason == null) return "capture";
        if (reason.equals("mark")) return "mark";
        if (reason.equals("engine-stopped")) return "engine stopped";
        if (reason.equals("key-off")) return "key off";
        if (reason.equals("rpm-dropout")) return "rpm dropout";
        if (reason.matches("[PBCU][0-9A-Fa-f]{4}")) return "misfire " + reason;
        return reason.replaceAll("[^A-Za-z0-9 .-]", " ").trim();
    }

    /**
     * A capture's name. With a drive going, it starts with that drive's start time and carries the moment it
     * happened: "Fri Dec 11 5.26pm, end engine stopped 5.46pm.csv"; with no drive, "Fri Dec 11 2.10pm, mark.csv".
     */
    public static String capture(long driveStartMs, long atMs, String reason, TimeZone tz) {
        String words = reasonWords(reason);
        if (driveStartMs <= 0) return when(atMs, tz) + ", " + words + ".csv";
        String kind = words.equals("mark") ? "mark" : "end " + words;
        return when(driveStartMs, tz) + ", " + kind + " " + when(atMs, tz).substring(when(atMs, tz).lastIndexOf(' ') + 1) + ".csv";
    }
}
