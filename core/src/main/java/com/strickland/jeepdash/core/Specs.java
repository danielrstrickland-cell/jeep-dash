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

    /**
     * Governor pressure (46RE / 42RE, coordinator's figures): the governor sensor reads about 0.66 V at 0 mph rising to about
     * 2.95 V at 60 mph, and the pressure is about 1 psi per mph. Stopped, 7 to 12 psi means a bad governor sensor or solenoid.
     * These apply only where {@link GovPressure#psiPerCount} gives a real conversion. Until it does, the one flag possible is
     * "actual far from target": the error (target less actual, counts) beyond {@link #GOV_ERR_COUNTS}, and only while the target is under
     * {@link #GOV_JUDGE_BELOW}: at cruise the computer asks for more than the line pressure there is, so a big error is normal.
     * The tolerances ({@link #GOV_STOPPED_OK_PSI}, {@link #GOV_TOL_PSI}, {@link #GOV_ERR_COUNTS}) are the app's, not a manual figure.
     */
    public static final double GOV_V_AT_0 = 0.66, GOV_V_AT_60 = 2.95, GOV_PSI_PER_MPH = 1.0;
    public static final double GOV_STOPPED_BAD_LO_PSI = 7, GOV_STOPPED_BAD_HI_PSI = 12;
    public static final double GOV_STOPPED_OK_PSI = 5, GOV_TOL_PSI = 8, GOV_MOVING_MPH = 5, GOV_ERR_COUNTS = 5, GOV_JUDGE_BELOW = 90;

    /** The governor flag for the actual-pressure value or the error value; null when there is nothing to judge. */
    static String govTag(String id, LiveValues v, long now) {
        Double a = v.get(GovPressure.ACTUAL, now), e = v.get(GovPressure.ERROR, now), mph = v.get("speed", now);
        Double psi = a == null ? null : GovPressure.psi(a);
        if (psi != null && mph != null) {
            if (mph < STOPPED_MPH) {
                if (psi >= GOV_STOPPED_BAD_LO_PSI) return CHECK;           // 7 to 12 psi stopped is the fault; more is no better
                return psi <= GOV_STOPPED_OK_PSI ? OK : null;
            }
            if (mph < GOV_MOVING_MPH) return null;
            return Math.abs(psi - mph * GOV_PSI_PER_MPH) <= GOV_TOL_PSI ? OK : CHECK;
        }
        Double t = v.get(GovPressure.TARGET, now);
        if (e == null || t == null || t >= GOV_JUDGE_BELOW) return null;
        return Math.abs(e) > GOV_ERR_COUNTS ? CHECK : OK;
    }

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
            case GovPressure.ACTUAL:
            case GovPressure.ERROR:
                return govTag(id, v, now);
            case Catalog.SOCKET_V:
                Double r = v.get("rpm", now);
                if (r == null || r < CHARGING_RPM) return null;
                return x >= CHARGE_LO && x <= CHARGE_HI ? OK : CHECK;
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
            case GovPressure.ACTUAL: case GovPressure.ERROR:
                return String.format(Locale.US, "about %.0f psi per mph; stopped, %.0f to %.0f psi means a bad sensor or solenoid "
                        + "(needs the psi calibration; otherwise flagged when target and actual differ by over %.0f counts)",
                        GOV_PSI_PER_MPH, GOV_STOPPED_BAD_LO_PSI, GOV_STOPPED_BAD_HI_PSI, GOV_ERR_COUNTS);
            case Catalog.SOCKET_V: return String.format(Locale.US, "%.1f to %.1f V, engine running", CHARGE_LO, CHARGE_HI);
            default: return null;
        }
    }
}
