package com.strickland.jeepdash.core;

import java.util.List;
import java.util.Locale;

/**
 * Makes the Jeep's panel gauges from real readings (see {@link PanelData}) and the figures that go with them. Called
 * about once a second by the link service. A panel whose readings are missing is taken off (its gauge shows a dash);
 * nothing is filled in.
 */
public final class JeepPanels {
    private JeepPanels() { }

    public static final String CONVERTER = "converter", CHARGING = "charging", KEYON = "keyon_check", LAST_DRIVE = "last_drive",
            IDLE_TRIM_TREND = "idle_trim_trend", IDLE_MAP_TREND = "idle_map_trend", CODE_COUNT = "code_count";

    /** The worked-out values the link service has to feed for these gauges. */
    public static boolean owns(String id) {
        return Panels.isPanel(id) || id.equals(CODE_COUNT) || id.equals(Switches.RAW) || Misfire.owns(id)
                || id.equals(InjectorFlow.DUTY) || id.equals(InjectorFlow.GPH) || GovPressure.owns(id) || id.equals(TransLog.TEMP)
                || id.equals(TrailLog.GRADE) || id.equals(TrailLog.ALTITUDE);
    }

    /** What each panel and value reads from the car, so it is read while the gauge is on screen. */
    public static java.util.Set<String> inputs(java.util.Set<String> ids) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>(ids);
        for (String id : ids) {
            if (id.equals(CONVERTER)) { out.add("rpm"); out.add("speed"); }
            else if (id.equals(CHARGING)) { out.add("rpm"); out.add("batt_v"); out.add("charge_v"); }
            else if (id.equals(LearnedTrim.MAP) || id.equals(LearnedTrim.TEXT)) { out.add("rpm"); out.add(LearnedTrim.CELL); out.add("ltft"); }
            else if (id.equals(IdleHealth.TARGET_VS)) { out.add("rpm"); out.add("target_idle"); out.add("speed"); out.add("coolant"); }
            else if (id.equals(IdleHealth.IAC_VS)) { out.add("iac"); out.add("iac_cmd"); out.add("rpm"); out.add("speed"); out.add("coolant"); }
            else if (id.equals(InjectorFlow.DUTY) || id.equals(InjectorFlow.GPH)) { out.add("inj_ms"); out.add("rpm"); }
            else if (id.equals(SensorVolts.PANEL)) out.addAll(SensorVolts.inputs(java.util.Collections.singleton(SensorVolts.PANEL)));
            else if (id.equals(ParkedDrain.PANEL)) out.add(Catalog.SOCKET_V);
            else if (id.equals(CrankTest.PANEL)) { out.add("rpm"); out.add(Catalog.SOCKET_V); out.add("batt_v"); }
        }
        return out;
    }

    /** The new drive report values behind every screen: the recorder's inputs (map, trim, volts). */
    public static java.util.Set<String> driveInputs(java.util.Set<String> ids) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>(ids);
        out.add("rpm"); out.add("speed"); out.add("coolant"); out.add("map_kpa"); out.add("ltft"); out.add("batt_v");
        return out;
    }

    /** Remakes every panel from the readings. {@code codes30} is the codes seen in the last 30 days (null = never read). */
    public static void publish(LiveValues v, long now, Gears gears, List<JeepDriveReport> drives, Integer codes30, KeyOnCheck keyOn) {
        publish(v, now, gears, drives, codes30, keyOn, null, null, null);
    }

    /** Release 3's panels: the learned trim map, the idle control pair, the parked volts and the last start (each may be null). */
    public static void publish(LiveValues v, long now, Gears gears, List<JeepDriveReport> drives, Integer codes30, KeyOnCheck keyOn,
                               LearnedTrim trim, ParkedDrain parked, CrankTest crank) {
        InjectorFlow.publish(v, now);
        put(v, LearnedTrim.MAP, trim == null ? null : trim.strip(v, now), now);
        put(v, LearnedTrim.TEXT, trim == null ? null : trim.text(v, now), now);
        put(v, IdleHealth.TARGET_VS, IdleHealth.targetPanel(v, now), now);
        put(v, IdleHealth.IAC_VS, IdleHealth.iacPanel(v, now), now);
        put(v, ParkedDrain.PANEL, parked == null ? null : parked.panel(), now);
        put(v, CrankTest.PANEL, crank == null ? null : crank.panel(), now);
        put(v, GovPressure.PANEL, GovPressure.panel(v, now), now);
        put(v, SensorVolts.PANEL, SensorVolts.panel(v, now), now);
        misfire(v, now);
        switches(v, now);
        converter(v, now, gears);
        charging(v, now);
        PanelData k = keyOn == null ? null : keyOn.panel();
        if (k != null) v.putPanel(KEYON, k, now); else v.removePanel(KEYON);
        drives(v, now, drives);
        if (codes30 != null) v.put(CODE_COUNT, codes30, now);
    }

    /** Release 4: the last power run and brake test (kept by the link service across drives; null = none yet) and the trail's grade and altitude. */
    public static void publishRelease4(LiveValues v, long now, PowerRun.Result power, BrakeTest.Result brake, TrailLog trail) {
        put(v, PowerRun.LAST, power == null ? null : power.panel(), now);
        if (power != null) v.put(PowerRun.LAST, power.peakWhp, now); else v.remove(PowerRun.LAST);
        put(v, BrakeTest.LAST, brake == null ? null : brake.panel(), now);
        if (brake != null) v.put(BrakeTest.LAST, brake.peakG, now); else v.remove(BrakeTest.LAST);
        if (trail != null) trail.publish(v, now);
    }

    private static void put(LiveValues v, String id, PanelData d, long now) {
        if (d == null) v.removePanel(id);
        else v.putPanel(id, d, now);
    }

    // ---------------- misfires ----------------

    static void misfire(LiveValues v, long now) {
        int read = Misfire.read(v, now);
        if (read == 0) {
            v.removePanel(Misfire.STRIP);
            v.removePanel(Misfire.WORST);
            v.remove(Misfire.WORST);
            return;
        }
        PanelData strip = new PanelData(PanelData.Kind.STRIP);
        strip.series = new double[Misfire.CYLINDERS];
        strip.labels = new String[Misfire.CYLINDERS];
        double max = 0;
        for (int i = 0; i < Misfire.CYLINDERS; i++) {
            Double d = v.get(Misfire.IDS[i], now);
            strip.series[i] = d == null ? Double.NaN : d;
            strip.labels[i] = String.valueOf(i + 1);
            if (d != null) max = Math.max(max, d);
        }
        strip.full = 7;           // the count is three bits: 0 to 7
        int[] w = Misfire.worst(v, now);
        boolean any = w != null && w[1] > 0;
        strip.level = any ? PanelData.WARN : PanelData.GOOD;
        strip.head = any ? "Cyl " + w[0] + ": " + w[1] : read == Misfire.CYLINDERS ? "none" : read + " of 8 read";
        v.putPanel(Misfire.STRIP, strip, now);
        if (any) {
            PanelData t = new PanelData(PanelData.Kind.TEXT).head("Cyl " + w[0] + ": " + w[1]).level(PanelData.WARN);
            t.line("worst of " + read + " cylinders read");
            Double cyls = v.get(Misfire.CYLS, now);
            if (cyls != null) t.line(Math.round(cyls) + (Math.round(cyls) == 1 ? " cylinder" : " cylinders") + " misfiring now");
            v.putPanel(Misfire.WORST, t, now);
            v.put(Misfire.WORST, w[1], now);
        } else if (read == Misfire.CYLINDERS) {
            v.putPanel(Misfire.WORST, new PanelData(PanelData.Kind.TEXT).head("No misfires").level(PanelData.GOOD).line("all 8 cylinders read zero"), now);
            v.put(Misfire.WORST, 0, now);
        } else {
            v.removePanel(Misfire.WORST);
            v.remove(Misfire.WORST);
        }
    }

    // ---------------- switches ----------------

    static void switches(LiveValues v, long now) {
        Double raw = v.get(Switches.RAW, now);
        if (raw == null) v.removePanel(Switches.PANEL);
        else v.putPanel(Switches.PANEL, Switches.panel((int) Math.round(raw)), now);
    }

    // ---------------- converter ----------------

    static void converter(LiveValues v, long now, Gears gears) {
        Long rpmAt = v.timeOf("rpm"), mphAt = v.timeOf("speed");
        Gears.Converter c = gears == null || rpmAt == null || mphAt == null || Math.abs(rpmAt - mphAt) > 1500 ? null
                : gears.converter(v.get("rpm", now), v.get("speed", now), now);
        if (c == null) {
            v.removePanel(CONVERTER);
            v.remove(CONVERTER);
            return;
        }
        PanelData d = new PanelData(PanelData.Kind.TEXT);
        d.head = c.locked ? "LOCKED" : String.format(Locale.US, "SLIP %.0f%%", c.slipPct);
        d.level = c.locked ? PanelData.GOOD : c.slipPct >= 12 && c.gear >= 3 ? PanelData.WARN : PanelData.PLAIN;
        d.line("gear " + c.gear + (c.locked ? "" : c.gear >= 3 ? ", clutch not holding" : ", clutch does not lock in this gear"));
        v.putPanel(CONVERTER, d, now);
        v.put(CONVERTER, c.locked ? 0 : c.slipPct, now);
    }

    // ---------------- charging ----------------

    static void charging(LiveValues v, long now) {
        Double rpm = v.get("rpm", now), batt = v.get("batt_v", now), target = v.get("charge_v", now);
        ChargingCheck.State s = ChargingCheck.state(rpm, batt, target);
        if (s == null) {
            v.removePanel(CHARGING);
            v.remove(CHARGING);
            return;
        }
        PanelData d = new PanelData(PanelData.Kind.TEXT);
        String tag = Specs.tag("batt_v", v, now);
        d.head = String.format(Locale.US, "%.1f V%s", batt, tag == null ? "" : " " + tag);
        switch (s) {
            case OFF: d.line("engine off: battery only"); break;
            case NO_TARGET: d.line("charging, no target read"); break;
            case OK: d.level = PanelData.GOOD; d.line(String.format(Locale.US, "charging OK, target %.1f V", target)); d.line("spec " + Specs.describe("batt_v") + " (service manual)"); break;
            case LOW: d.level = PanelData.WARN; d.line(String.format(Locale.US, "LOW: %.1f V under the target %.1f V", target - batt, target)); break;
            default: d.level = PanelData.BAD; d.line("HIGH: over " + ChargingCheck.OVER_V + " V"); break;
        }
        v.putPanel(CHARGING, d, now);
        if (target != null && s != ChargingCheck.State.OFF) v.put(CHARGING, batt - target, now);
        else v.remove(CHARGING);
    }

    // ---------------- drive report ----------------

    static void drives(LiveValues v, long now, List<JeepDriveReport> drives) {
        if (drives == null || drives.isEmpty()) {
            v.removePanel(LAST_DRIVE);
            v.removePanel(IDLE_TRIM_TREND);
            v.removePanel(IDLE_MAP_TREND);
            return;
        }
        JeepDriveReport last = drives.get(0);
        PanelData d = new PanelData(PanelData.Kind.TEXT).head("Last drive: " + last.head());
        for (String l : last.lines()) d.line(l);
        v.putPanel(LAST_DRIVE, d, now);
        v.put(LAST_DRIVE, last.minutes, now);
        trend(v, now, IDLE_TRIM_TREND, JeepDriveReport.series(drives, r -> r.idleLtft), "%+.1f %%", "idle fuel trim");
        trend(v, now, IDLE_MAP_TREND, JeepDriveReport.series(drives, r -> r.idleMap), "%.0f kPa", "idle MAP");
    }

    private static void trend(LiveValues v, long now, String id, double[] series, String fmt, String what) {
        int have = 0;
        double newest = Double.NaN;
        for (double s : series) if (!Double.isNaN(s)) { have++; newest = s; }
        if (have == 0) {
            v.removePanel(id);
            v.remove(id);
            return;
        }
        PanelData d = new PanelData(PanelData.Kind.TREND);
        d.series = series;
        d.head = String.format(Locale.US, fmt, newest);
        d.line(what + ", last " + series.length + (series.length == 1 ? " drive" : " drives"));
        v.putPanel(id, d, now);
        v.put(id, newest, now);
    }
}
