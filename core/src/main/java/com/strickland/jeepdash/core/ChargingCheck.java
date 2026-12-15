package com.strickland.jeepdash.core;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Charging check (Jeep only, reads only). While the engine has run more than {@link #RUN_MS}, warns once if the
 * battery volts stay more than {@link #UNDER_V} under the engine computer's own charge target ({@code charge_v})
 * for {@link #UNDER_MS}, or are above {@link #OVER_V} for {@link #OVER_MS}. The warning is raised once and is
 * armed again only after the volts are back near target (and under 15.0 V). The link service's ticker calls it.
 */
public final class ChargingCheck {
    public static final long RUN_MS = 60_000, UNDER_MS = 30_000, OVER_MS = 5_000;
    public static final double RUN_RPM = 400, UNDER_V = 0.6, OVER_V = 15.2, REARM_UNDER_V = 0.3, REARM_OVER_V = 15.0;
    public static final String LOW = "Charging low: alternator, belt or battery cables";
    public static final String HIGH = "Charging too high: check the alternator and battery";

    private long runningSince = -1, underSince = -1, overSince = -1;
    private boolean raised, high;
    private String line = "";

    /** What to read: engine speed, battery volts and the computer's charge target. */
    public static Set<String> withInputs(Set<String> ids) {
        Set<String> out = new LinkedHashSet<>(ids);
        out.add("rpm");
        out.add("batt_v");
        out.add("charge_v");
        return out;
    }

    /** The warning that stands right now ("" when none). */
    public synchronized String line() { return line; }

    /** Call about once a second; returns the warning text when a new one just began, else null. */
    public synchronized String sample(LiveValues v, long now) {
        Double rpm = v.get("rpm", now), batt = v.get("batt_v", now), target = v.get("charge_v", now);
        if (rpm == null || rpm < RUN_RPM) {
            runningSince = underSince = overSince = -1;
            raised = false;
            line = "";
            return null;
        }
        if (runningSince < 0) runningSince = now;
        if (batt == null) {                      // no fresh volts: neither clock runs on a guess
            underSince = overSince = -1;
            return null;
        }
        boolean under = target != null && batt < target - UNDER_V;
        boolean over = batt > OVER_V;
        underSince = under ? (underSince < 0 ? now : underSince) : -1;
        overSince = over ? (overSince < 0 ? now : overSince) : -1;
        String out = null;
        if (now - runningSince > RUN_MS && !raised) {
            if (over && now - overSince >= OVER_MS) { raised = true; high = true; out = String.format(Locale.US, HIGH + " (%.1f V)", batt); }
            else if (under && now - underSince >= UNDER_MS) {
                raised = true;
                high = false;
                out = String.format(Locale.US, LOW + " (%.1f V, target %.1f V)", batt, target);
            }
        } else if (raised) {
            boolean recovered = high ? batt < REARM_OVER_V : target != null && batt >= target - REARM_UNDER_V && batt < REARM_OVER_V;
            if (recovered) raised = false;
        }
        line = raised ? (high ? HIGH : LOW) + String.format(Locale.US, " (%.1f V)", batt) : "";
        return out;
    }

    /** Where the charging stands right now (no waiting): the engine off, no target, fine, under target or over. */
    public enum State { OFF, NO_TARGET, OK, LOW, HIGH }

    /** The state from one set of readings; the same thresholds the warning uses, without its timers. Null without volts. */
    public static State state(Double rpm, Double batt, Double target) {
        if (rpm == null || batt == null) return null;
        if (rpm < RUN_RPM) return State.OFF;
        if (batt > OVER_V) return State.HIGH;
        if (target == null) return State.NO_TARGET;
        return batt < target - UNDER_V ? State.LOW : State.OK;
    }
}
