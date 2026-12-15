package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The Jeep Center's System tab: link and dongle, engine computer, trip, motion and GPS, history, tablet and service, as
 * labelled lines with the same check mark / exclamation mark as the Live data tab. The Android side fills in {@link Info} from
 * the link service and the saved state; this turns it into lines. A figure that is not known shows "--", never a guess.
 */
public final class CenterSystem {
    private CenterSystem() { }

    public static final String PART = "56041519AE";     // the engine computer's part number, as read from it

    /** Everything the tab shows. Null (or NaN) means not known. */
    public static final class Info {
        public String link;                 // LIVE, SEARCHING ...
        public double readsPerSec = Double.NaN;
        public Integer missed5min;
        public String line;                 // "SCI 7812 / fast 62500"
        public String dongle;               // dongle name or info the app has; never an address
        public Double socketVolts, engineRpm;
        public String backupResult;         // "matches 17/17", "differs ...", null = not run
        public Long backupAtMs;
        public Integer flashChecksumByte;
        public Double revLimitRpm;
        public String toolsLock;
        public Double distanceMi, driveMin, fuelGal, mpg, maxCoolantF;
        public Integer stalls, glitches;
        public Double gpsMph, speedoErrPct, altitudeFt, gradePct, rollDeg, pitchDeg, gNow;
        public String codesSeen;            // "P0303 since 11/30 (9 reads)" or null
        public Double lastStartVolts, lastStartSecs;
        public Double parkedFromV, parkedToV;
        public Double idleTrimFrom, idleTrimTo; public Integer idleTrimDrives;
        public String lastPower, lastBrake;
        public Double tabletTempF, tabletBatteryPct; public Boolean charging;
        public Double freeGb; public Integer unsentLogs; public Double oilDueMi;
        public String build;
    }

    public static final class Line {
        public final String label, value, flag;
        Line(String label, String value, String flag) { this.label = label; this.value = value; this.flag = flag; }
    }

    public static final class Group {
        public final String title;
        public final List<Line> lines;
        Group(String title, List<Line> lines) { this.title = title; this.lines = Collections.unmodifiableList(lines); }
    }

    /** Fills the engine-computer lines from the last backup check (matches or differs, when, checksum byte, rev limit from the flash). */
    public static void applyBackup(Info i, FlashCheck.Result r, long atMs) {
        if (r == null) return;
        i.backupAtMs = atMs > 0 ? atMs : null;
        int n = r.lines.size();
        switch (r.outcome) {
            case MATCH: i.backupResult = "matches " + r.matched() + "/" + n; break;
            case MISMATCH: i.backupResult = "DIFFERS " + r.mismatched() + " of " + n; break;
            default: i.backupResult = "not run (" + r.outcome.name().toLowerCase(Locale.US).replace('_', ' ') + ")"; break;
        }
        int hi = -1, lo = -1;
        for (FlashCheck.Line l : r.lines) {
            if (!l.answered()) continue;
            if (l.item.addr == 0x2742) i.flashChecksumByte = l.got;
            if (l.item.addr == 0x3A78) hi = l.got;
            if (l.item.addr == 0x3A79) lo = l.got;
        }
        if (hi >= 0 && lo >= 0) i.revLimitRpm = (hi * 256 + lo) / 8.0;
    }

    private static String f(Double x, String fmt, String unit) {
        return x == null || x.isNaN() ? "--" : String.format(Locale.US, fmt, x) + (unit.isEmpty() ? "" : " " + unit);
    }

    private static String ok(boolean good) { return good ? Specs.OK : Specs.CHECK; }

    public static List<Group> groups(Info i, TimeZone tz, Vehicle v) {
        List<Group> out = new ArrayList<>();
        List<Line> l = new ArrayList<>();
        l.add(new Line("Link", i.link == null ? "--" : i.link, null));
        l.add(new Line("Reads/s", f(i.readsPerSec, "%.1f", ""), null));
        l.add(new Line("Missed (last 5 min)", i.missed5min == null ? "--" : String.valueOf(i.missed5min), null));
        l.add(new Line("Line", i.line == null ? "--" : i.line, null));
        l.add(new Line("Dongle", i.dongle == null ? "--" : i.dongle, null));
        String sv = null;
        if (i.socketVolts != null && i.engineRpm != null && i.engineRpm >= Specs.CHARGING_RPM)
            sv = ok(i.socketVolts >= Specs.CHARGE_LO && i.socketVolts <= Specs.CHARGE_HI);
        l.add(new Line("Socket volts", f(i.socketVolts, "%.2f", "V"), sv));
        out.add(new Group("LINK · DONGLE", l));

        if (v == Vehicle.JEEP) {
            l = new ArrayList<>();
            l.add(new Line("Part", PART, null));
            String b = i.backupResult == null ? "not checked yet" : i.backupResult
                    + (i.backupAtMs == null ? "" : ", " + LogNames.when(i.backupAtMs, tz));
            l.add(new Line("Matches backup", b, i.backupResult == null ? null : ok(i.backupResult.startsWith("matches"))));
            l.add(new Line("Flash checksum byte", i.flashChecksumByte == null ? "--" : String.format(Locale.US, "0x%02X", i.flashChecksumByte), null));
            l.add(new Line("Rev limit (flash)", f(i.revLimitRpm, "%.0f", "rpm"), null));
            l.add(new Line("Engine tools", i.toolsLock == null ? "--" : i.toolsLock, null));
            out.add(new Group("ENGINE COMPUTER", l));
        }

        l = new ArrayList<>();
        l.add(new Line("Distance", f(i.distanceMi, "%.1f", "mi"), null));
        l.add(new Line("Drive time", f(i.driveMin, "%.0f", "min"), null));
        l.add(new Line("Fuel used", f(i.fuelGal, "%.2f", "gal"), null));
        l.add(new Line("MPG this drive", f(i.mpg, "%.1f", ""), null));
        l.add(new Line("Max coolant", f(i.maxCoolantF, "%.0f", "°F"),
                i.maxCoolantF == null ? null : ok(i.maxCoolantF <= Specs.COOLANT_HI_F)));
        l.add(new Line("Stalls · glitches", (i.stalls == null ? "--" : i.stalls) + " · " + (i.glitches == null ? "--" : i.glitches),
                i.stalls == null ? null : ok(i.stalls == 0 && (i.glitches == null || i.glitches == 0))));
        out.add(new Group("TRIP", l));

        l = new ArrayList<>();
        l.add(new Line("GPS speed", f(i.gpsMph, "%.1f", "mph"), null));
        l.add(new Line("Speedo vs GPS", i.speedoErrPct == null ? "--" : String.format(Locale.US, "%+.1f %%", i.speedoErrPct), null));
        l.add(new Line("Altitude", f(i.altitudeFt, "%.0f", "ft"), null));
        l.add(new Line("Grade", f(i.gradePct, "%.1f", "%"), null));
        l.add(new Line("Roll · pitch", i.rollDeg == null || i.pitchDeg == null ? "--"
                : String.format(Locale.US, "%.1f° · %.1f°", i.rollDeg, i.pitchDeg), null));
        l.add(new Line("G now", f(i.gNow, "%.2f", "g"), null));
        out.add(new Group("MOTION · GPS", l));

        l = new ArrayList<>();
        l.add(new Line("Codes seen", i.codesSeen == null ? "none on record" : i.codesSeen, i.codesSeen == null ? Specs.OK : Specs.CHECK));
        l.add(new Line("Last start", i.lastStartVolts == null ? "--" : String.format(Locale.US, "%.1f V%s", i.lastStartVolts,
                i.lastStartSecs == null ? "" : String.format(Locale.US, " · %.1f s", i.lastStartSecs)), null));
        l.add(new Line("Parked overnight", i.parkedFromV == null || i.parkedToV == null ? "--"
                : String.format(Locale.US, "%.2f → %.2f V", i.parkedFromV, i.parkedToV), null));
        l.add(new Line("Idle trim, " + (i.idleTrimDrives == null ? "drives" : i.idleTrimDrives + " drives"), i.idleTrimFrom == null || i.idleTrimTo == null ? "--"
                : String.format(Locale.US, "%.0f → %.0f %%", i.idleTrimFrom, i.idleTrimTo), null));
        l.add(new Line("Last power run", i.lastPower == null ? "--" : i.lastPower, null));
        l.add(new Line("Last brake test", i.lastBrake == null ? "--" : i.lastBrake, null));
        out.add(new Group("HISTORY", l));

        l = new ArrayList<>();
        l.add(new Line("Tablet temp", f(i.tabletTempF, "%.0f", "°F"), i.tabletTempF == null ? null : ok(i.tabletTempF < 113)));
        l.add(new Line("Tablet battery", i.tabletBatteryPct == null ? "--" : String.format(Locale.US, "%.0f %%%s", i.tabletBatteryPct,
                Boolean.TRUE.equals(i.charging) ? " charging" : ""), null));
        l.add(new Line("Free storage", f(i.freeGb, "%.1f", "GB"), null));
        l.add(new Line("Logs not yet shared", i.unsentLogs == null ? "--" : String.valueOf(i.unsentLogs), i.unsentLogs == null ? null : ok(i.unsentLogs == 0)));
        if (v == Vehicle.JEEP) l.add(new Line("Oil change due", i.oilDueMi == null ? "not set in Maintenance"
                : i.oilDueMi >= 0 ? String.format(Locale.US, "in %,d mi", Math.round(i.oilDueMi)) : String.format(Locale.US, "%,d mi over", Math.round(-i.oilDueMi)),
                i.oilDueMi == null ? null : ok(i.oilDueMi >= 0)));
        l.add(new Line("App build", i.build == null ? "--" : i.build, null));
        out.add(new Group("TABLET · SERVICE", l));
        return out;
    }

    /** All lines as "label,value,flag" text for the REC file's companion and the debug bundle. */
    public static String text(List<Group> groups) {
        StringBuilder sb = new StringBuilder();
        for (Group g : groups) {
            sb.append(g.title).append('\n');
            for (Line ln : g.lines) sb.append("  ").append(ln.label).append(": ").append(ln.value).append(ln.flag == null ? "" : " " + ln.flag).append('\n');
        }
        return sb.toString();
    }
}
