package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The Jeep Center's Live data tab: every real value, grouped (Engine, Fuel, Ignition and idle, Trans, Electrical, Switches),
 * with its unit, where it comes from (the SCI id) and its spec flag. Only real readings or sums of real readings are listed;
 * nothing is invented. Other vehicles get one list of their own catalog's values. The Android screen only draws these rows.
 */
public final class CenterRows {
    private CenterRows() { }

    /** How a row's value is shown. */
    public enum Kind { NUMBER, BINARY, MISFIRES, COUNT, PSI_RAW }

    public static final class Row {
        public final String id, label, unit;
        public final int decimals;
        public final Kind kind;
        public Row(String id, String label, String unit, int decimals, Kind kind) {
            this.id = id; this.label = label; this.unit = unit; this.decimals = decimals; this.kind = kind;
        }
    }

    public static final class Group {
        public final String title;
        public final List<Row> rows;
        Group(String title, List<Row> rows) { this.title = title; this.rows = Collections.unmodifiableList(rows); }
    }

    /** A value as drawn: text, unit, raw id and answer bytes, spec flag (null = no tag), and whether it is current. */
    public static final class Cell {
        public final String text, unit, source, flag;
        public final boolean live;
        Cell(String text, String unit, String source, String flag, boolean live) {
            this.text = text; this.unit = unit; this.source = source; this.flag = flag; this.live = live;
        }
    }

    private static Row n(String id, String label, int decimals) {
        Param p = Catalog.jeep(id);
        return new Row(id, label, p == null ? "" : p.unit, decimals, Kind.NUMBER);
    }

    private static Row n(String id, int decimals) {
        Param p = Catalog.jeep(id);
        return new Row(id, p == null ? id : p.name, p == null ? "" : p.unit, decimals, Kind.NUMBER);
    }

    /** The Jeep's groups, in the order they are drawn. */
    public static List<Group> jeep() {
        List<Group> g = new ArrayList<>();
        g.add(new Group("Engine", rows(n("rpm", "RPM", 0), n("target_idle", "Target idle", 0), n("load", "Load", 1), n("map_kpa", "Manifold", 0),
                n("map_v", "MAP sensor", 2), n("baro", "Barometer", 1), n("throttle", "Throttle", 1), n("coolant", "Coolant", 0), n("iat", "Intake air", 0),
                n("speed", "Road speed", 0), n("since_start_min", "Since start", 1), n("closed_loop_min", "Closed loop", 1))));
        g.add(new Group("Fuel", rows(n("stft", "STFT", 1), n("ltft", "LTFT", 1), n(LearnedTrim.CELL, "Trim cell", 0), n("inj_ms", "Injector", 2),
                n(InjectorFlow.DUTY, "Inj duty", 1), n("o2_front", "O2 up", 2), n("o2_rear", "O2 down", 2), n("fuel_v", "Fuel sender", 2))));
        g.add(new Group("Ignition · idle", rows(n("spark", "Timing", 1), n("iac", "IAC actual", 0), n("iac_cmd", "IAC cmd", 0),
                n("knock_v", "Knock sensor", 2), n(SensorVolts.TPS, "Throttle sensor", 2), n(SensorVolts.TPS_MIN, "TPS learned min", 2),
                new Row(Misfire.CYLS, "Misfires", "cyl:count", 0, Kind.MISFIRES))));
        g.add(new Group("Trans", rows(n("gear", "Gear (rpm/speed)", 0), n(Gears.SLIP, "Converter slip", 0), n(TransLog.TEMP, "Trans temp", 0),
                new Row(GovPressure.TARGET, "Gov press tgt", "raw", 0, Kind.PSI_RAW),
                new Row(GovPressure.ACTUAL, "Gov press act", "raw", 0, Kind.PSI_RAW),
                new Row(GovPressure.ERROR, "Gov press err", "raw", 0, Kind.PSI_RAW))));
        g.add(new Group("Electrical", rows(n("batt_v", "Battery (PCM)", 1), n("charge_v", "Charge target", 1), n(Catalog.SOCKET_V, "Socket (dongle)", 2),
                n("batt_temp", "Battery temp", 0), n(SensorVolts.COOLANT, "Coolant sensor", 2), n(SensorVolts.IAT, "Intake air sensor", 2),
                n(CrankTest.PANEL, "Last start", 1))));
        g.add(new Group("Switches", rows(new Row(Switches.RAW, "Input word $110", "", 0, Kind.BINARY),
                new Row(Switches.RAW, "bit 6 P/N or brake", "", 0, Kind.BINARY),
                new Row(JeepPanels.CODE_COUNT, "Codes, 30 days", "codes", 0, Kind.COUNT))));
        return Collections.unmodifiableList(g);
    }

    /** Any other vehicle: its catalog's own readings from the car, one group, nothing worked out from tablet sensors. */
    public static List<Group> generic(List<Param> params) {
        List<Row> rows = new ArrayList<>();
        for (Param p : params) if (!p.tablet) rows.add(new Row(p.id, p.name, p.unit, p.unit.equals("rpm") ? 0 : 1, Kind.NUMBER));
        List<Group> g = new ArrayList<>();
        g.add(new Group("Values", rows));
        return g;
    }

    private static List<Row> rows(Row... r) {
        List<Row> l = new ArrayList<>();
        Collections.addAll(l, r);
        return l;
    }

    /** Every id the tab has to have read, plus those the spec flags look at (engine speed, road speed). */
    public static Set<String> readIds(List<Group> groups) {
        Set<String> ids = new LinkedHashSet<>();
        for (Group g : groups) for (Row r : g.rows) {
            ids.add(r.id);
            if (r.kind == Kind.MISFIRES) { ids.addAll(java.util.Arrays.asList(Misfire.IDS)); ids.add(Misfire.CYLS); }
            if (r.kind == Kind.PSI_RAW) ids.add("speed");
        }
        if (groups.size() > 1) { ids.add("rpm"); ids.add("speed"); }
        return ids;
    }

    /** The ids that are logged by REC and graphed: every row id, once, in tab order. */
    public static List<Row> flat(List<Group> groups) {
        List<Row> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Group g : groups) for (Row r : g.rows) if (seen.add(r.id)) out.add(r);
        return out;
    }

    /** "SCI F4 0a 0b" (the ids the Jeep is asked), "SCI 14 53", "generic PID 0C", "tablet / worked out", or "dongle 60 20". */
    public static String source(String id) {
        if (id.equals(Catalog.SOCKET_V)) return "dongle 60 20 (OBD socket volts, key off works)";
        if (id.equals(GovPressure.TARGET)) return "SCI 14 53 (slow read)";
        if (id.equals(GovPressure.ACTUAL)) return "SCI 14 54 (slow read)";
        if (id.equals(GovPressure.ERROR)) return "worked out: target less actual";
        if (id.equals(TransLog.TEMP)) return "SCI 14 25 (slow read)";
        if (id.equals(Switches.RAW)) return "SCI 1a 01 (slow read, only while shown)";
        if (id.equals(Misfire.CYLS) || Misfire.owns(id)) return "SCI 2e / 2f 01-08 (slow reads, only while shown)";
        Param p = Catalog.jeep(id);
        if (p == null) return "worked out by the app";
        if (EngineComputer.ram() && !p.tablet && (p = RamLive.byId(id)) == null) return "not mapped on the Ram computer";
        if (p.tablet) return "worked out by the app from real readings";
        StringBuilder sb = new StringBuilder();
        if (p.sciIds != null) {
            sb.append(p.sciPage == RamLive.PAGE ? "SCI F3" : "SCI F4");
            for (int i : p.sciIds) sb.append(String.format(Locale.US, " %02x", i));
        }
        if (p.pid != null) sb.append(sb.length() > 0 ? "; " : "").append(String.format(Locale.US, "generic mode 01 PID %02X", p.pid));
        return sb.toString();
    }

    /** The short raw id for the Raw column: "0a 0b" or "14 53". */
    public static String rawId(String id) {
        Param p = EngineComputer.ram() ? RamLive.byId(id) : Catalog.jeep(id);
        if (id.equals(GovPressure.TARGET)) return "14 53";
        if (id.equals(GovPressure.ACTUAL)) return "14 54";
        if (id.equals(GovPressure.ERROR)) return "calc";
        if (id.equals(TransLog.TEMP)) return "14 25";
        if (id.equals(Switches.RAW)) return "1a 01";
        if (id.equals(Catalog.SOCKET_V)) return "60 20";
        if (Misfire.owns(id)) return "2e/2f";
        if (p == null || p.tablet || p.sciIds == null) return "calc";
        StringBuilder sb = new StringBuilder();
        for (int i : p.sciIds) sb.append(sb.length() > 0 ? " " : "").append(String.format(Locale.US, "%02x", i));
        return sb.toString();
    }

    /** "0100 0010" for a byte. */
    public static String binary(int b) {
        String s = String.format("%8s", Integer.toBinaryString(b & 0xff)).replace(' ', '0');
        return s.substring(0, 4) + " " + s.substring(4);
    }

    /** "1:31 3:22 8:4": cylinders with a misfire count, or "none". Counts come from the misfire values. */
    public static String misfires(LiveValues v, long now) {
        StringBuilder sb = new StringBuilder();
        boolean any = false;
        for (int i = 0; i < Misfire.CYLINDERS; i++) {
            Double c = v.get(Misfire.IDS[i], now);
            if (c == null) continue;
            any = true;
            if (c > 0) sb.append(sb.length() > 0 ? " " : "").append(i + 1).append(':').append(Math.round(c));
        }
        if (!any) return null;
        return sb.length() == 0 ? "none" : sb.toString();
    }

    /** One row as drawn now; the text is "--" when there is no current reading. */
    public static Cell cell(Row r, LiveValues v, long now) {
        String src = rawId(r.id), ans = v.answer(r.id);
        Double x = r.kind == Kind.MISFIRES ? v.get(Misfire.CYLS, now) : v.get(r.id, now);
        if (r.kind == Kind.MISFIRES) {
            String m = misfires(v, now);
            return new Cell(m == null ? "--" : m, "", src, m != null && !m.equals("none") ? Specs.CHECK : m == null ? null : Specs.OK, m != null);
        }
        if (x == null) return new Cell("--", r.unit, src, null, false);
        String flag = Specs.tag(r.id, v, now);
        switch (r.kind) {
            case BINARY:
                if (r.label.startsWith("bit 6")) {
                    boolean on = (x.intValue() & (1 << Switches.PN_BRAKE_BIT)) != 0;
                    return new Cell(on ? "ON" : "off", "", ans == null ? src : src + " " + ans, null, true);
                }
                return new Cell(binary(x.intValue()), "", ans == null ? src : src + " " + ans, null, true);
            case COUNT:
                return new Cell(String.valueOf(Math.round(x)), r.unit, src, x > 0 ? Specs.CHECK : Specs.OK, true);
            case PSI_RAW: {
                Double psi = GovPressure.psi(x);
                String t = psi != null && !r.id.equals(GovPressure.ERROR) ? String.format(Locale.US, "%.0f psi", psi) : String.valueOf(Math.round(x));
                return new Cell(t, psi != null && !r.id.equals(GovPressure.ERROR) ? "" : r.unit, ans == null ? src : src + " " + ans, flag, true);
            }
            default:
                return new Cell(String.format(Locale.US, "%." + r.decimals + "f", x), r.unit, ans == null ? src : src + " " + ans, flag, true);
        }
    }
}
