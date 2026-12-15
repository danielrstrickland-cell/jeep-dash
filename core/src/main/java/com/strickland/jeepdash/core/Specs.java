package com.strickland.jeepdash.core;

import java.util.Locale;

/**
 * Factory specifications for the 1998 Grand Cherokee 5.9 (JTEC) that can be checked against a reading, shown as a small
 * check mark (inside the spec) or exclamation mark (outside it) next to the reading. Only figures with a source are
 * here; a reading with no spec, or with the engine not in the state the spec is for, gets no tag at all. The source of each
 * is in its comment; the tags tell the owner to look, they never say a part is bad.
 */
public final class Specs {
    private Specs() { }

    public static final String OK = "✓", CHECK = "!";

    /**
     * Throttle position sensor, closed throttle: 0.35 to 1.0 V. Source: Chrysler 1998 Grand Cherokee (ZJ) service manual,
     * fuel system, throttle position sensor (closed throttle output); the figure is the one the owner gave from that manual.
     */
    public static final double TPS_CLOSED_LO = 0.35, TPS_CLOSED_HI = 1.0;
    /** The throttle is taken as closed (for the tag) when the engine idles and the Jeep is stopped. */
    public static final double IDLE_RPM_LO = 450, IDLE_RPM_HI = 1100, STOPPED_MPH = 1;

    /**
     * Charging, engine running: 13.9 to 14.7 V at the battery. Source: Chrysler 1998 ZJ service manual, charging system
     * (regulated voltage test); the figure is the one the owner gave from that manual.
     */
    public static final double CHARGE_LO = 13.9, CHARGE_HI = 14.7;
    public static final double CHARGING_RPM = 600;

    /**
     * Thermostat opens at 195 F (5.9 Magnum, Chrysler service manual, cooling system specifications). A warmed-up engine
     * under normal load sits from a little under that to about 220 F; the tag begins once the coolant is past
     * {@link #WARM_F} so the warm-up is not flagged.
     */
    public static final double THERMOSTAT_F = 195, WARM_F = 185, COOLANT_HI_F = 220;

    /**
     * Fuel pressure with the engine running and the regulator's vacuum line off: 49 psi, plus or minus 5 (Chrysler 1998 ZJ
     * service manual, fuel system pressure test). The Jeep has no fuel pressure reading; the figure is kept for the
     * key-on check's notes and the owner's own gauge test.
     */
    public static final double FUEL_PSI = 49, FUEL_PSI_TOL = 5;

    /** True when the throttle should be closed now (engine idling, Jeep stopped): the only time the TPS spec applies. */
    static boolean throttleClosed(LiveValues v, long now) {
        Double rpm = v.get("rpm", now), mph = v.get("speed", now);
        return rpm != null && rpm >= IDLE_RPM_LO && rpm <= IDLE_RPM_HI && mph != null && mph < STOPPED_MPH;
    }

    /** "✓" inside the spec, "!" outside it, null when this value has no spec or is not in its state. */
    public static String tag(String id, LiveValues v, long now) {
        Double x = v.get(id, now);
        if (x == null) return null;
        switch (id) {
            case "tps_v":
                if (!throttleClosed(v, now)) return null;
                return x >= TPS_CLOSED_LO && x <= TPS_CLOSED_HI ? OK : CHECK;
            case "batt_v":
                Double rpm = v.get("rpm", now);
                if (rpm == null || rpm < CHARGING_RPM) return null;
                return x >= CHARGE_LO && x <= CHARGE_HI ? OK : CHECK;
            case "coolant":
                if (x < WARM_F) return null;
                return x <= COOLANT_HI_F ? OK : CHECK;
            default:
                return null;
        }
    }

    /** The tag for a throttle voltage at key-on, engine off, foot off the pedal: same band as at idle. */
    public static String throttleAtRest(double volts) {
        return volts >= TPS_CLOSED_LO && volts <= TPS_CLOSED_HI ? OK : CHECK;
    }

    /** The spec as words, for the Help text and the key-on check's lines. */
    public static String describe(String id) {
        switch (id) {
            case "tps_v": return String.format(Locale.US, "%.2f to %.1f V, throttle closed", TPS_CLOSED_LO, TPS_CLOSED_HI);
            case "batt_v": return String.format(Locale.US, "%.1f to %.1f V, engine running", CHARGE_LO, CHARGE_HI);
            case "coolant": return String.format(Locale.US, "thermostat %.0f F; warm engine up to %.0f F", THERMOSTAT_F, COOLANT_HI_F);
            default: return null;
        }
    }
}
