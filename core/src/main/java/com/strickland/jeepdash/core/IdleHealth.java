package com.strickland.jeepdash.core;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Idle control health (Jeep only, reads only). The engine computer's idle target ({@code F4 35 36}, word / 8 rpm) is
 * compared with the engine speed, and the idle air motor's commanded position ({@code F4 37}) with where it actually is
 * ({@code F4 3e}). At warm idle it warns once per event when the speed sits more than {@link #LOW_RPM} under the target for
 * {@link #LOW_MS}, or the motor is pegged ({@link #PEG_HIGH} steps or more, {@link #PEG_LOW} or fewer) for {@link #PEG_MS}:
 * a vacuum leak, a dirty throttle body or a tired idle air motor. A warning is armed again after the reading is back in range.
 * Readings missing, or the Jeep leaving warm idle, stop the clocks. Nothing is guessed.
 */
public final class IdleHealth {
    public static final String TARGET_VS = "idle_vs", IAC_VS = "iac_vs";
    /** Warm idle: coolant at least this, stopped, engine speed between {@link #MIN_RPM} and {@link #MAX_RPM}. */
    public static final double WARM_F = 170, STOPPED_MPH = 1, MIN_RPM = 300, MAX_RPM = 1100;
    public static final double LOW_RPM = 100;
    public static final long LOW_MS = 10_000, PEG_MS = 30_000;
    public static final double PEG_HIGH = 200, PEG_LOW = 5;
    /** The advice in both warnings. */
    public static final String WHY = "idle air motor / vacuum leak?";

    private long lowSince = -1, pegSince = -1;
    private boolean lowRaised, pegRaised;
    private String line = "";

    /** What to read: the idle values, only while the Jeep is at warm idle; the speed and coolant tell when that is. */
    public static Set<String> withInputs(Set<String> ids, boolean atIdle) {
        Set<String> out = new LinkedHashSet<>(ids);
        out.add("rpm"); out.add("speed"); out.add("coolant");
        if (atIdle) { out.add("target_idle"); out.add("iac"); out.add("iac_cmd"); }
        return out;
    }

    /** What the two gauges need read while they are on screen. */
    public static boolean ownsGauge(String id) { return TARGET_VS.equals(id) || IAC_VS.equals(id); }

    /** True at warm idle: running, stopped, warm. Missing readings are not idle. */
    public static boolean warmIdle(LiveValues v, long now) {
        Double rpm = v.get("rpm", now), mph = v.get("speed", now), coolant = v.get("coolant", now);
        return rpm != null && mph != null && coolant != null && rpm >= MIN_RPM && rpm <= MAX_RPM && mph <= STOPPED_MPH && coolant >= WARM_F;
    }

    /** The warning that stands now ("" when none). */
    public synchronized String line() { return line; }

    /** Call about once a second; returns a warning when a new one just began, else null. */
    public synchronized String sample(LiveValues v, long now) {
        String out = null;
        Double rpm = v.get("rpm", now), target = v.get("target_idle", now), act = v.get("iac", now);
        boolean idle = warmIdle(v, now);
        boolean low = idle && rpm != null && target != null && rpm < target - LOW_RPM;
        boolean peg = idle && act != null && (act >= PEG_HIGH || act <= PEG_LOW);
        lowSince = low ? (lowSince < 0 ? now : lowSince) : -1;
        pegSince = peg ? (pegSince < 0 ? now : pegSince) : -1;
        if (low && !lowRaised && now - lowSince >= LOW_MS) {
            lowRaised = true;
            out = String.format(Locale.US, "Idle low: %.0f rpm, target %.0f (%s)", rpm, target, WHY);
        }
        if (peg && !pegRaised && now - pegSince >= PEG_MS) {
            pegRaised = true;
            String m = String.format(Locale.US, "Idle air motor pegged at %.0f steps (%s)", act, WHY);
            out = out == null ? m : out + "; " + m;
        }
        // armed again once back in range (a reading that is missing leaves it as it was)
        if (lowRaised && rpm != null && target != null && rpm >= target - LOW_RPM / 2) lowRaised = false;
        if (pegRaised && act != null && act < PEG_HIGH - 20 && act > PEG_LOW + 5) pegRaised = false;
        StringBuilder sb = new StringBuilder();
        if (lowRaised && rpm != null && target != null) sb.append(String.format(Locale.US, "Idle low: %.0f rpm, target %.0f (%s)", rpm, target, WHY));
        if (pegRaised && act != null) sb.append(sb.length() == 0 ? "" : "; ").append(String.format(Locale.US, "Idle air motor pegged at %.0f steps", act));
        line = sb.toString();
        return out;
    }

    // ---------------- the gauges ----------------

    /** "Idle target vs actual": the speed against the computer's target. Null when either is not read. */
    public static PanelData targetPanel(LiveValues v, long now) {
        Double rpm = v.get("rpm", now), target = v.get("target_idle", now);
        if (rpm == null || target == null) return null;
        double diff = rpm - target;
        PanelData d = new PanelData(PanelData.Kind.TEXT);
        d.head = String.format(Locale.US, "%.0f / %.0f rpm", rpm, target);
        boolean idle = warmIdle(v, now);
        d.level = idle ? (diff < -LOW_RPM ? PanelData.WARN : PanelData.GOOD) : PanelData.PLAIN;
        d.line(String.format(Locale.US, "now %.0f rpm, target %.0f rpm", rpm, target));
        d.line(Math.abs(diff) < 0.5 ? "on target" : String.format(Locale.US, "%.0f rpm %s target", Math.abs(diff), diff < 0 ? "under" : "over"));
        if (!idle) d.line("not at warm idle: no judgement");
        return d;
    }

    /** "IAC commanded vs actual": the idle air motor's steps asked for against where it is. Null when either is not read. */
    public static PanelData iacPanel(LiveValues v, long now) {
        Double cmd = v.get("iac_cmd", now), act = v.get("iac", now);
        if (cmd == null || act == null) return null;
        PanelData d = new PanelData(PanelData.Kind.TEXT);
        d.head = String.format(Locale.US, "%.0f / %.0f steps", act, cmd);
        boolean idle = warmIdle(v, now);
        boolean pegged = act >= PEG_HIGH || act <= PEG_LOW;
        d.level = idle ? (pegged ? PanelData.WARN : PanelData.GOOD) : PanelData.PLAIN;
        d.line(String.format(Locale.US, "actual %.0f steps, commanded %.0f", act, cmd));
        double diff = act - cmd;
        d.line(Math.abs(diff) < 0.5 ? "motor is where it was told" : String.format(Locale.US, "motor %.0f steps %s the command", Math.abs(diff), diff < 0 ? "short of" : "past"));
        if (idle && pegged) d.line("pegged: " + WHY);
        return d;
    }
}
