package com.strickland.jeepdash.core;

import java.util.Locale;

/**
 * The "Sensor volts" panel (Jeep only, reads only): the raw sensor voltages the engine computer reads, one line each,
 * from F4 ids that docs/sci-decode-3.md marks Confirmed (each is {@code A x 5 / 255} volts): throttle (12) and its learned
 * closed-throttle minimum (13), manifold pressure (17), coolant (15), intake air (1d), upstream O2 (1b), downstream
 * O2 (48) and knock (1f). All are ordinary F4 reads already on the allow-list, so no new frame exists. A line is left
 * out when its value has no reading. Where a factory spec can be cited ({@link Specs}) the line ends with a check mark
 * or an exclamation mark.
 */
public final class SensorVolts {
    private SensorVolts() { }

    public static final String PANEL = "sensor_volts";
    public static final String TPS = "tps_v", TPS_MIN = "tps_min_v", COOLANT = "coolant_v", IAT = "iat_v";
    /** The value ids the panel reads (map_v, o2_front, o2_rear and knock_v are the Jeep's existing ones). */
    public static final String[] IDS = {TPS, TPS_MIN, "map_v", COOLANT, IAT, "o2_front", "o2_rear", "knock_v"};
    private static final String[] NAMES = {"Throttle", "Throttle min (learned)", "MAP", "Coolant sensor", "Intake air sensor",
            "O2 upstream", "O2 downstream", "Knock sensor"};

    /** What the panel needs read. */
    public static java.util.Set<String> inputs(java.util.Set<String> ids) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>(ids);
        if (!ids.contains(PANEL)) return out;
        for (String id : IDS) out.add(id);
        out.add("rpm");                       // the spec tag for the throttle needs to know the engine is idling
        out.add("speed");
        return out;
    }

    /** The panel, or null when no voltage has a reading. */
    public static PanelData panel(LiveValues v, long now) {
        PanelData d = new PanelData(PanelData.Kind.TEXT);
        int n = 0;
        int level = PanelData.PLAIN;
        for (int i = 0; i < IDS.length; i++) {
            Double x = v.get(IDS[i], now);
            if (x == null) continue;
            n++;
            String tag = Specs.tag(IDS[i], v, now);
            if ("!".equals(tag)) level = Math.max(level, PanelData.WARN);
            else if (tag != null && level == PanelData.PLAIN) level = PanelData.GOOD;
            d.line(String.format(Locale.US, "%-22s %.2f V%s", NAMES[i], x, tag == null ? "" : "  " + tag));
        }
        if (n == 0) return null;
        d.head = n + (n == 1 ? " sensor" : " sensors");
        d.level = level;
        Double tps = v.get(TPS, now);
        if (tps != null) d.head = String.format(Locale.US, "TPS %.2f V", tps);
        return d;
    }
}
