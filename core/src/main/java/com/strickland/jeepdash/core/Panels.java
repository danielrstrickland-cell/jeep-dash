package com.strickland.jeepdash.core;

import java.util.HashMap;
import java.util.Map;

/**
 * Which gauges are panels (drawn from a {@link PanelData} instead of one number) and what shape each takes. The
 * themes ask {@link #kind}; an id that is not here is an ordinary dial, readout or bar.
 */
public final class Panels {
    private Panels() { }

    private static final Map<String, PanelData.Kind> KINDS = new HashMap<>();
    static {
        KINDS.put(Misfire.STRIP, PanelData.Kind.STRIP);
        KINDS.put(Misfire.WORST, PanelData.Kind.TEXT);
        KINDS.put(Switches.PANEL, PanelData.Kind.LAMPS);
        KINDS.put(JeepPanels.CONVERTER, PanelData.Kind.TEXT);
        KINDS.put(JeepPanels.CHARGING, PanelData.Kind.TEXT);
        KINDS.put(JeepPanels.KEYON, PanelData.Kind.TEXT);
        KINDS.put(JeepPanels.LAST_DRIVE, PanelData.Kind.TEXT);
        KINDS.put(JeepPanels.IDLE_TRIM_TREND, PanelData.Kind.TREND);
        KINDS.put(JeepPanels.IDLE_MAP_TREND, PanelData.Kind.TREND);
        KINDS.put(LearnedTrim.MAP, PanelData.Kind.HEAT);
        KINDS.put(LearnedTrim.TEXT, PanelData.Kind.TEXT);
        KINDS.put(IdleHealth.TARGET_VS, PanelData.Kind.TEXT);
        KINDS.put(IdleHealth.IAC_VS, PanelData.Kind.TEXT);
        KINDS.put(ParkedDrain.PANEL, PanelData.Kind.TREND);
        KINDS.put(CrankTest.PANEL, PanelData.Kind.TEXT);
        KINDS.put(GovPressure.PANEL, PanelData.Kind.TEXT);
        KINDS.put(SensorVolts.PANEL, PanelData.Kind.TEXT);
        KINDS.put(PowerRun.LAST, PanelData.Kind.TEXT);
        KINDS.put(BrakeTest.LAST, PanelData.Kind.TEXT);
    }

    /** The panel shape of this value, or null for an ordinary gauge. */
    public static PanelData.Kind kind(String paramId) { return paramId == null ? null : KINDS.get(paramId); }

    public static boolean isPanel(String paramId) { return kind(paramId) != null; }

    public static java.util.Set<String> ids() { return java.util.Collections.unmodifiableSet(KINDS.keySet()); }
}
